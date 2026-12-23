package com.quantisheet.quanticam.upload

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UploadTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Memory(override var refreshToken: String? = "refresh-1", override var teamRoot: String? = null) : Dropbox.Store
    private val token = 200 to """{"access_token":"access-1","expires_in":14400}"""
    private val jpeg = ByteArray(5000) { it.toByte() }

    private fun error(code: Int, summary: String) = code to """{"error_summary":"$summary","error":{}}"""

    // ---- Dropbox ----

    @Test fun signInPageAsksForLastingAccessWithPkce() {
        val u = Dropbox("key1", Memory()).signInPage("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "st", "db-key1://oauth")
        assertTrue(u, u.startsWith("https://www.dropbox.com/oauth2/authorize?client_id=key1&response_type=code&"))
        // The worked example in RFC 7636, appendix B.
        assertTrue(u, "code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256" in u)
        assertTrue(u, "token_access_type=offline&redirect_uri=db-key1%3A%2F%2Foauth&state=st" in u)
    }

    @Test fun signInKeepsTheRefreshTokenAndSendsNoSecret() = FakeDropbox { 200 to """{"access_token":"a","refresh_token":"r","expires_in":100}""" }.use { d ->
        val m = Memory(null)
        Dropbox("key1", m, d.hosts).finishSignIn("code9", "ver", "db-key1://oauth")
        assertEquals("r", m.refreshToken)
        assertEquals("grant_type=authorization_code&code=code9&code_verifier=ver&client_id=key1&redirect_uri=db-key1%3A%2F%2Foauth", d.seen.single().text)
    }

    @Test fun uploadSendsThePhotoWithItsNameFolderAndTime() = FakeDropbox { if (it.path == "/oauth2/token") token else 200 to "{}" }.use { d ->
        Dropbox("k", Memory(), d.hosts).upload("/Jobs/Café 12", "QuantiCam 2026-12-20 16-51-07.jpg", 1797871867000, jpeg)
        val up = d.seen.last()
        assertEquals("/2/files/upload", up.path)
        assertEquals("Bearer access-1", up.headers["authorization"])
        val raw = up.headers["dropbox-api-arg"]!!
        assertTrue(raw, raw.all { it.code in 0x20..0x7E })
        val arg = JSONObject(raw)
        assertEquals("/Jobs/Café 12/QuantiCam 2026-12-20 16-51-07.jpg", arg.getString("path"))
        assertEquals("2026-12-21T16:51:07Z", arg.getString("client_modified"))
        assertEquals("add", arg.getString("mode")); assertTrue(arg.getBoolean("autorename"))
        assertNull(up.headers["dropbox-api-path-root"])
        assertArrayEquals(jpeg, up.body)
    }

    @Test fun anExpiredAccessTokenIsRenewedOnce() {
        var tokens = 0
        FakeDropbox { when { it.path == "/oauth2/token" -> 200 to """{"access_token":"access-${++tokens}","expires_in":14400}"""; it.headers["authorization"] == "Bearer access-1" -> error(401, "expired_access_token/"); else -> 200 to "{}" } }.use { d ->
            val box = Dropbox("k", Memory(), d.hosts)
            box.upload("", "a.jpg", 0, jpeg); box.upload("", "b.jpg", 0, jpeg)
            assertEquals(2, tokens)
        }
    }

    @Test fun removedAccessAsksToSignInAgain() = FakeDropbox { 400 to """{"error":"invalid_grant"}""" }.use { d ->
        assertThrows(UploadProblem.SignInAgain::class.java) { Dropbox("k", Memory(), d.hosts).upload("", "a.jpg", 0, jpeg) }; Unit
    }

    @Test fun failuresAreSortedByWhatToDo() {
        for ((answer, kind) in listOf(
            error(409, "path/insufficient_space/..") to UploadProblem.Refused::class.java,
            error(409, "path/no_write_permission/..") to UploadProblem.Refused::class.java,
            error(429, "too_many_requests/") to UploadProblem.TryLater::class.java,
            (503 to "oops") to UploadProblem.TryLater::class.java,
        )) FakeDropbox { if (it.path == "/oauth2/token") token else answer }.use { d ->
            assertThrows(kind) { Dropbox("k", Memory(), d.hosts).upload("/x", "a.jpg", 0, jpeg) }
        }
        val gone = FakeDropbox { token }.also { it.close() }
        assertThrows(UploadProblem.TryLater::class.java) { Dropbox("k", Memory(), gone.hosts).upload("/x", "a.jpg", 0, jpeg) }
    }

    @Test fun teamAccountsUseTheTeamSpaceAndTheirOwnFolderInIt() = FakeDropbox {
        when (it.path) {
            "/oauth2/token" -> token
            "/2/users/get_current_account" -> 200 to """{"email":"a@b.c","name":{"display_name":"A"},"root_info":{".tag":"team","root_namespace_id":"7","home_namespace_id":"1","home_path":"/Ann"}}"""
            else -> 200 to """{"entries":[],"has_more":false}"""
        }
    }.use { d ->
        val box = Dropbox("k", Memory(), d.hosts)
        assertEquals(Account("a@b.c", Folder("QuantiCam", "/Ann/QuantiCam")), box.account())
        assertEquals("null", d.seen.last().text)
        box.folders("")
        assertEquals("7", JSONObject(d.seen.last().headers["dropbox-api-path-root"]!!).getString("root"))
    }

    @Test fun foldersComeFromEveryPageInOrderWithoutFiles() = FakeDropbox {
        when (it.path) {
            "/oauth2/token" -> token
            "/2/files/list_folder" -> 200 to """{"entries":[{".tag":"folder","name":"beta","path_display":"/beta"},{".tag":"file","name":"x.pdf"}],"cursor":"c","has_more":true}"""
            else -> 200 to """{"entries":[{".tag":"folder","name":"Alpha","path_display":"/Alpha"}],"has_more":false}"""
        }
    }.use { d -> assertEquals(listOf("Alpha", "beta"), Dropbox("k", Memory(), d.hosts).folders("").map { it.name }) }

    // ---- QuantiLink ----

    @Test fun theStatusSaysWhatIsHappeningAndWhy() {
        fun words(p: Progress) = p.status().words
        assertEquals("Ready to upload", words(Progress()))
        assertEquals("Uploading 1 photo", words(Progress(waiting = 1, doneToday = 4, lastTime = "8:37 AM")))
        assertEquals("3 photos waiting for a connection", words(Progress(waiting = 3, online = false, wifiOnly = true, onWifi = false)))
        assertEquals("3 photos waiting for Wi-Fi", words(Progress(waiting = 3, wifiOnly = true, onWifi = false)))
        assertEquals("2 photos waiting to try again", words(Progress(waiting = 2, stalled = true)))
        assertEquals("Uploaded 8:37 AM", words(Progress(doneToday = 1, lastTime = "8:37 AM", everDone = true)))
        assertEquals("5 uploaded, last 8:37 AM", words(Progress(doneToday = 5, lastTime = "8:37 AM", everDone = true)))
        assertEquals("Everything is uploaded", words(Progress(everDone = true)))
        assertEquals(Status(Status.Kind.Trouble, "Your Dropbox is full."), Progress(problem = "Your Dropbox is full.", waiting = 1, doneToday = 5).status())
    }

    @Test fun quantiLinkAddressesMustBeHttps() {
        assertEquals("https://consensusportal.com", QuantiLink.address(" ConsensusPortal.com/ "))
        assertEquals("https://files.example.com:8443", QuantiLink.address("https://files.example.com:8443/#/home"))
        for (bad in listOf("http://consensusportal.com", "", "not an address", "https://a@evil.com")) assertNull(bad, QuantiLink.address(bad))
    }

    @Test fun quantiLinkUploadsIntoTheFolderByItsId() = FakeDropbox { 200 to """{"file":{}}""" }.use { d ->
        QuantiLink(d.hosts.api, "qlt_x").upload("sp-1/fo_2", "QuantiCam 2026-12-20 16-51-07.jpg", 0, jpeg)
        val up = d.seen.single()
        assertEquals("/api/v1/files?space=sp-1&parent=fo_2&path=QuantiCam+2026-12-20+16-51-07.jpg", up.path)
        assertEquals("Bearer qlt_x", up.headers["authorization"]); assertEquals("image/jpeg", up.headers["content-type"])
        assertArrayEquals(jpeg, up.body)
    }

    @Test fun quantiLinkFailuresAreSortedByWhatToDo() {
        for ((code, kind) in listOf(401 to UploadProblem.SignInAgain::class.java, 403 to UploadProblem.Refused::class.java, 423 to UploadProblem.Refused::class.java,
            507 to UploadProblem.Refused::class.java, 429 to UploadProblem.TryLater::class.java, 502 to UploadProblem.TryLater::class.java))
            FakeDropbox { code to """{"error":"Said by QuantiLink"}""" }.use { d -> assertThrows(kind) { QuantiLink(d.hosts.api, "k").upload("s", "a.jpg", 0, jpeg) } }
    }

    /** Against a real QuantiLink server: set QUANTILINK_TEST_URL and QUANTILINK_TEST_KEY to a throwaway one. Skipped otherwise. */
    @Test fun aRealQuantiLinkTakesAPhoto() {
        val url = System.getenv("QUANTILINK_TEST_URL"); org.junit.Assume.assumeTrue(url != null)
        val q = QuantiLink(url!!, System.getenv("QUANTILINK_TEST_KEY")!!.trim())
        val a = q.account(); assertTrue(a.label, "@" in a.label)
        val job = q.createFolder(a.home.path, "Café ${System.nanoTime()}")
        assertTrue(job in q.folders(a.home.path))
        val inner = q.createFolder(job.path, "Roof"); assertEquals(listOf(inner), q.folders(job.path))
        repeat(2) { q.upload(inner.path, "QuantiCam 2026-12-20 16-51-07.jpg", 0, jpeg) }
        val files = JSONObject(java.net.URL("$url/api/v1/folders?space=${inner.path.replace("/", "&parent=")}").openConnection().run { setRequestProperty("Authorization", "Bearer ${System.getenv("QUANTILINK_TEST_KEY")!!.trim()}"); getInputStream().bufferedReader().readText() }).getJSONArray("files")
        assertEquals(1, files.length()); assertEquals(jpeg.size, files.getJSONObject(0).getInt("size")); assertEquals(1, files.getJSONObject(0).getInt("version"))
        assertThrows(UploadProblem.Refused::class.java) { q.upload(a.home.path + "/gone", "a.jpg", 0, jpeg) }
        assertThrows(UploadProblem.SignInAgain::class.java) { QuantiLink(url, "wrong").account() }
    }

    // ---- The queue ----

    private fun photo(n: Int) = Waiting("content://p/$n", "$n.jpg", n.toLong(), "/f")

    private class Stub(val on: (String) -> Unit = {}) : Service {
        val got = ArrayList<String>()
        override val name = "stub"
        override fun account() = error("")
        override fun folders(path: String) = error("")
        override fun createFolder(parent: String, name: String) = error("")
        override fun upload(folder: String, fileName: String, takenAt: Long, jpeg: ByteArray) { on(fileName); got += fileName }
    }

    @Test fun theQueueSurvivesARestart() {
        val f = File(tmp.root, "q.json")
        Queue(f).apply { add(photo(1)); add(photo(2)); remove(photo(1)) }
        assertEquals(listOf(photo(2)), Queue(f).all())
    }

    @Test fun aListFromAnOlderVersionStillLoads() {
        val f = File(tmp.root, "q.json").apply { writeText("""[{"uri":"content://p/1","name":"1.jpg","takenAt":1,"folder":"/f"}]""") }
        assertEquals(listOf(photo(1)), Queue(f).all())
    }

    @Test fun photosSentByHandGoEvenWhenTheRestAreHeldBack() {
        val f = File(tmp.root, "q.json"); val q = Queue(f); (1..3).forEach { q.add(photo(it)) }
        // 2 is already waiting, so it isn't lined up twice; the same photo for another folder is.
        q.addByHand(listOf(photo(2).copy(byHand = true), photo(3).copy(folder = "/g", byHand = true)))
        assertEquals(listOf(1L to false, 3L to false, 2L to true, 3L to true), Queue(f).all().map { it.takenAt to it.byHand })
        val s = Stub()
        assertEquals(Pass.Done, q.send(s, { jpeg }, wanted = { it.byHand }))
        assertEquals(listOf("2.jpg", "3.jpg"), s.got); assertEquals(listOf(photo(1), photo(3)), q.all())
    }

    @Test fun aNoteNamesTheFolder() {
        val home = Folder("QuantiCam", "/QuantiCam")
        assertEquals(Folder("12 Main St", "/QuantiCam/12 Main St"), home.forNote("  12 Main St. "))
        assertEquals("/QuantiCam/Unit 4 B roof", home.forNote("Unit 4/B: roof?").path)
        assertEquals("/Café Zoë", Folder("Dropbox", "").forNote("Café Zoë").path)
        for (nothing in listOf("", "   ", "..", " / ", "?")) assertEquals(home, home.forNote(nothing))
    }

    @Test fun everythingGoesOldestFirstAndDeletedPhotosAreSkipped() {
        val q = Queue(File(tmp.root, "q.json")); (1..3).forEach { q.add(photo(it)) }
        val s = Stub()
        assertEquals(Pass.Done, q.send(s, { if (it.name == "2.jpg") null else jpeg }))
        assertEquals(listOf("1.jpg", "3.jpg"), s.got); assertTrue(q.all().isEmpty())
    }

    @Test fun aLostConnectionStopsAndKeepsTheRest() {
        val q = Queue(File(tmp.root, "q.json")); (1..3).forEach { q.add(photo(it)) }
        assertEquals(Pass.TryLater, q.send(Stub { if (it == "2.jpg") throw UploadProblem.TryLater("x") }, { jpeg }))
        assertEquals(listOf("2.jpg", "3.jpg"), q.all().map { it.name })
    }

    @Test fun oneRefusedPhotoDoesNotHoldUpTheOthersAndSaysWhy() {
        val q = Queue(File(tmp.root, "q.json")); (1..3).forEach { q.add(photo(it)) }
        var said: String? = null
        assertEquals(Pass.TryLater, q.send(Stub { if (it == "1.jpg") throw UploadProblem.Refused("Full") }, { jpeg }, said = { said = it }))
        assertEquals(listOf("1.jpg"), q.all().map { it.name }); assertEquals("Full", said)
    }
}
