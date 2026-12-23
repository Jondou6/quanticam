package com.quantisheet.quanticam

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.quantisheet.quanticam.upload.AutoUpload
import com.quantisheet.quanticam.upload.FakeDropbox
import com.quantisheet.quanticam.upload.Folder
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Auto-upload from shutter to server on an emulator. Dropbox and QuantiLink are played by a small server on the phone
 * itself, so this proves the queue, the background work and the screens, but not a real account.
 */
@RunWith(AndroidJUnit4::class)
class UploadTour {
    @get:Rule(order = 0) val perms: GrantPermissionRule = GrantPermissionRule.grant(
        *listOfNotNull(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, if (Build.VERSION.SDK_INT < 29) Manifest.permission.WRITE_EXTERNAL_STORAGE else null).toTypedArray(),
    )
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val shots = File(ctx.getExternalFilesDir(null), "shots-upload").apply { mkdirs() }
    private val engine get() = compose.activity.engine!!
    @Volatile private var busy = false

    private val dropbox = FakeDropbox {
        when (it.path) {
            "/oauth2/token" -> 200 to """{"access_token":"a","expires_in":14400}"""
            "/2/files/upload" -> if (busy) 503 to "busy" else 200 to "{}"
            "/2/files/list_folder" -> 200 to JSONObject().put("has_more", false).put("entries", org.json.JSONArray(
                (if (JSONObject(it.text).getString("path").isEmpty()) listOf("Jobs", "Office", "QuantiCam", "Scans") else emptyList<String>())
                    .map { n -> JSONObject().put(".tag", "folder").put("name", n).put("path_display", "/$n") })).toString()
            "/2/files/create_folder_v2" -> JSONObject(it.text).getString("path").let { p -> 200 to """{"metadata":{"name":"${p.substringAfterLast('/')}","path_display":"$p"}}""" }
            else -> 200 to "null"
        }
    }
    private val quantiLink = FakeDropbox {
        when {
            it.headers["authorization"] != "Bearer qlt_good" -> 401 to """{"error":"Not signed in"}"""
            it.path == "/api/v1/me" -> 200 to """{"id":"u1","name":"Ann","email":"ann@example.com"}"""
            it.path == "/api/v1/destinations" -> 200 to """{"destinations":[{"id":"s1","name":"My files","canUpload":true},{"id":"s2","name":"Jobs","canUpload":true},{"id":"s3","name":"Read only","canUpload":false}]}"""
            it.path == "/api/v1/folders?space=s2" -> 200 to """{"folders":[{"id":"f1","name":"12 Main St"},{"id":"f2","name":"40 Oak Ave"}],"files":[]}"""
            it.path.startsWith("/api/v1/folders?") -> 200 to """{"folders":[],"files":[]}"""
            it.path.startsWith("/api/v1/files?") -> 200 to """{"file":{"id":"x"}}"""
            else -> 404 to """{"error":"Item not found"}"""
        }
    }

    private fun screen(name: String) {
        compose.waitForIdle(); ins.waitForIdleSync(); Thread.sleep(700)
        ins.uiAutomation.takeScreenshot()?.let { b -> File(shots, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
    private fun uploads() = dropbox.seen.filter { it.path == "/2/files/upload" }
    private fun shoot() {
        val before = engine.last
        compose.onNodeWithTag("shutter").performClick()
        compose.waitUntil(20_000) { engine.last != before && !engine.busy }
    }
    private fun waitFor(tag: String) = compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    /** Reads the words on the app's own thread: Compose crashes if two threads look at the screen's contents at once. */
    private fun says(start: String) = compose.waitUntil(15_000) {
        val found = compose.onAllNodesWithTag("upload-line-status", useUnmergedTree = true).fetchSemanticsNodes()
        compose.runOnUiThread { found.any { n -> n.config.getOrNull(SemanticsProperties.Text)?.first()?.text?.startsWith(start) == true } }
    }
    /** Opens Settings and lets it finish sliding in before anything looks at what is on it. */
    private fun openSettings() { compose.onNodeWithTag("settings").performClick(); compose.waitForIdle(); Thread.sleep(800) }
    private fun seesText(t: String) = compose.waitUntil(15_000) { runCatching { compose.onNodeWithText(t).assertExists() }.isSuccess }
    private fun keyboardUp(): Boolean {
        var up = true
        ins.runOnMainSync { up = ViewCompat.getRootWindowInsets(compose.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
        return up
    }
    /** Opens the keyboard on a field, as a person has to before typing. Without this, a check that it went away can pass before it was ever up. */
    private fun openKeyboard(tag: String) {
        // Android 14 on a slow emulator sometimes refuses the first request to show it, so tap again as a person would.
        for (tap in 1..4) {
            compose.onNodeWithTag(tag).performClick()
            if (runCatching { compose.waitUntil(5_000) { keyboardUp() } }.isSuccess) { android.util.Log.i("QuantiCamTest", "keyboard up for $tag after $tap tap(s)"); return }
        }
        throw AssertionError("the keyboard never opened for $tag")
    }
    /** The keyboard must go away and stay away, not come back for another field. */
    private fun keyboardGone() {
        compose.waitUntil(10_000) { !keyboardUp() }
        repeat(10) { Thread.sleep(200); compose.waitForIdle(); assertEquals("the keyboard came back", false, keyboardUp()) }
    }

    @After fun tidy() { ins.runOnMainSync { AutoUpload.signOut(); AutoUpload.standIn = null; Prefs.stamp(Prefs.stamp.copy(note = "")) }; dropbox.close(); quantiLink.close() }

    @Test fun photosGoToTheChosenFolder() {
        compose.waitUntil(20_000) { compose.activity.engine != null }
        ins.runOnMainSync { AutoUpload.pretend(dropbox.hosts, "refresh", "jobs@example.com", Folder("QuantiCam", "/QuantiCam")) }
        Thread.sleep(6000)

        // A photo arrives whole, named after the moment it was taken.
        shoot()
        compose.waitUntil(60_000) { uploads().isNotEmpty() && AutoUpload.waiting == 0 }
        val sent = uploads().last()
        val arg = JSONObject(sent.headers["dropbox-api-arg"]!!)
        assertEquals(true, Regex("/QuantiCam/QuantiCam \\d{4}-\\d\\d-\\d\\d \\d\\d-\\d\\d-\\d\\d\\.jpg").matches(arg.getString("path")))
        assertArrayEquals("the upload differs from the photo in the gallery", ctx.contentResolver.openInputStream(engine.last!!)!!.use { it.readBytes() }, sent.body)
        assertNotNull(BitmapFactory.decodeByteArray(sent.body, 0, sent.body.size))
        compose.onNodeWithTag("upload-line-where", useUnmergedTree = true).assertTextEquals("Dropbox / QuantiCam")
        says("Uploaded "); screen("1-uploaded")

        // Pick another folder, making a new one inside it.
        openSettings()
        compose.onNodeWithTag("upload-status").performScrollTo(); screen("2-settings")
        compose.onNodeWithTag("upload-folder").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("folder-picker").fetchSemanticsNodes().isNotEmpty() && runCatching { compose.onNodeWithText("Jobs").assertExists() }.isSuccess }
        screen("3-folders")
        compose.onNodeWithText("Jobs").performClick()
        compose.waitUntil(15_000) { runCatching { compose.onNodeWithText("No folders in here").assertExists() }.isSuccess }
        compose.onNodeWithTag("folder-new").performClick(); waitFor("folder-name")
        openKeyboard("folder-name"); compose.onNodeWithTag("folder-name").performTextInput("12 Main St"); screen("4-new-folder")
        compose.onNodeWithTag("folder-create").performClick()
        compose.waitUntil(15_000) { runCatching { compose.onNodeWithText("Upload to 12 Main St").assertExists(); compose.onNodeWithText("No folders in here").assertExists() }.isSuccess }
        compose.onNodeWithTag("folder-use").performClick()
        compose.waitUntil(5_000) { AutoUpload.folder?.path == "/Jobs/12 Main St" }
        keyboardGone()
        compose.onNodeWithTag("done").performScrollTo().performClick(); Thread.sleep(2500)

        // Dropbox can't be reached: the photo waits, then goes when things are tried again.
        busy = true
        shoot()
        compose.waitUntil(60_000) { uploads().size >= 2 }
        says("1 photo waiting to try again"); assertEquals(1, AutoUpload.waiting); screen("5-waiting")
        busy = false
        compose.onNodeWithTag("upload-line-retry", useUnmergedTree = true).performClick()
        compose.waitUntil(60_000) { AutoUpload.waiting == 0 }
        says("2 uploaded, last "); screen("5b-sent")
        assertEquals(true, JSONObject(uploads().last().headers["dropbox-api-arg"]!!).getString("path").startsWith("/Jobs/12 Main St/"))

        // Off means off.
        val n = uploads().size
        ins.runOnMainSync { AutoUpload.turn(false) }
        shoot(); Thread.sleep(4000)
        assertEquals(n, uploads().size); assertEquals(0, AutoUpload.waiting)
    }

    @Test fun photosCanBeSentByHandIntoAFolderForTheNote() {
        compose.waitUntil(20_000) { compose.activity.engine != null }
        ins.runOnMainSync {
            AutoUpload.pretend(dropbox.hosts, "refresh", "jobs@example.com", Folder("QuantiCam", "/QuantiCam")); AutoUpload.turn(false)
            Prefs.stamp(Prefs.stamp.copy(note = "12 Main St: roof"))
        }
        Thread.sleep(6000)
        fun paths() = uploads().map { JSONObject(it.headers["dropbox-api-arg"]!!).getString("path") }

        // Auto-upload is off, so nothing goes by itself, and the camera offers to send the last photo.
        repeat(3) { shoot(); Thread.sleep(1200) }
        assertEquals(0, uploads().size)
        compose.onNodeWithTag("upload-line-where", useUnmergedTree = true).assertTextEquals("Dropbox / QuantiCam / 12 Main St roof"); screen("12-offer")
        compose.onNodeWithTag("upload-line-last", useUnmergedTree = true).performClick()
        compose.waitUntil(60_000) { uploads().size == 1 && AutoUpload.waiting == 0 }
        assertEquals(paths().single(), true, paths().single().startsWith("/QuantiCam/12 Main St roof/QuantiCam 2"))
        assertArrayEquals(ctx.contentResolver.openInputStream(engine.last!!)!!.use { it.readBytes() }, uploads().single().body)
        says("Uploaded "); screen("13-last-sent")

        // The two before it, picked from a grid of QuantiCam's own photos. With no connection to Dropbox they wait.
        openSettings()
        compose.onNodeWithTag("upload-photos").performScrollTo(); screen("14-settings-by-hand")
        compose.onNodeWithTag("upload-photos").performClick(); waitFor("photo-2")
        compose.onNodeWithTag("photos-send").assertIsNotEnabled()
        compose.onNodeWithTag("photo-1").performClick(); compose.onNodeWithTag("photo-2").performClick()
        Thread.sleep(1500); screen("15-picked")
        busy = true
        compose.onNodeWithTag("photos-send").performClick()
        compose.waitUntil(15_000) { AutoUpload.waiting == 2 }
        compose.waitUntil(60_000) { uploads().size >= 2 }
        compose.waitUntil(15_000) { AutoUpload.canRetry }; assertEquals(2, AutoUpload.waiting)
        busy = false
        compose.onNodeWithTag("upload-retry").performScrollTo().performClick()
        compose.waitUntil(60_000) { AutoUpload.waiting == 0 }
        // Settings says they arrived, though auto-upload is off.
        compose.waitUntil(15_000) { runCatching { compose.onNodeWithTag("upload-status").assertTextContains("3 uploaded", substring = true) }.isSuccess }
        compose.onNodeWithTag("upload-status").performScrollTo(); screen("16-picked-sent")
        assertEquals("three different photos", 3, paths().distinct().size); assertEquals(true, paths().all { it.startsWith("/QuantiCam/12 Main St roof/") })

        // Without a folder for each note, or after picking a folder, photos go right where it says.
        compose.onNodeWithTag("upload-by-note").performScrollTo().performClick()
        assertEquals("Dropbox / QuantiCam", AutoUpload.where)
    }

    @Test fun photosGoToQuantiLink() {
        compose.waitUntil(20_000) { compose.activity.engine != null }
        ins.runOnMainSync { AutoUpload.standIn = quantiLink.hosts.api }
        Thread.sleep(6000)
        openSettings()
        compose.onNodeWithTag("upload-status").performScrollTo(); screen("6-signed-out")
        compose.onNodeWithTag("upload-quantilink").performClick(); waitFor("quantilink-key")
        screen("7-connect")

        // A wrong key says so and connects nothing.
        openKeyboard("quantilink-key"); compose.onNodeWithTag("quantilink-key").performTextInput("qlt_bad")
        compose.onNodeWithTag("quantilink-go").performClick(); waitFor("quantilink-problem")
        assertNull(AutoUpload.account); keyboardGone(); screen("8-wrong-key")

        openKeyboard("quantilink-key"); compose.onNodeWithTag("quantilink-key").performTextReplacement("qlt_good")
        compose.onNodeWithTag("quantilink-go").performClick()
        compose.waitUntil(15_000) { AutoUpload.account == "ann@example.com" }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("quantilink-connect").fetchSemanticsNodes().isEmpty() }
        assertEquals("s1", AutoUpload.folder?.path); keyboardGone()
        compose.onNodeWithTag("upload-status").performScrollTo(); screen("9-connected")

        // Only places that take files are listed, and one of them has to be opened before it can be picked.
        compose.onNodeWithTag("upload-folder").performClick(); seesText("Jobs")
        compose.onNodeWithText("Read only").assertDoesNotExist()
        compose.onNodeWithTag("folder-use").assertIsNotEnabled(); keyboardGone(); screen("10-places")
        compose.onNodeWithText("Jobs").performClick(); seesText("12 Main St")
        compose.onNodeWithText("12 Main St").performClick(); seesText("Upload to 12 Main St"); seesText("No folders in here")
        compose.onNodeWithTag("folder-use").performClick()
        compose.waitUntil(5_000) { AutoUpload.folder == Folder("12 Main St", "s2/f1", "Jobs / 12 Main St") }
        compose.onNodeWithTag("done").performScrollTo().performClick(); Thread.sleep(2500)

        shoot()
        fun sent() = quantiLink.seen.filter { it.path.startsWith("/api/v1/files?") }
        compose.waitUntil(60_000) { sent().isNotEmpty() && AutoUpload.waiting == 0 }
        val up = sent().single()
        assertEquals(up.path, true, Regex("/api/v1/files\\?space=s2&parent=f1&path=QuantiCam\\+\\d{4}-\\d\\d-\\d\\d\\+\\d\\d-\\d\\d-\\d\\d\\.jpg").matches(up.path))
        assertArrayEquals("the upload differs from the photo in the gallery", ctx.contentResolver.openInputStream(engine.last!!)!!.use { it.readBytes() }, up.body)
        compose.onNodeWithTag("upload-line-where", useUnmergedTree = true).assertTextEquals("QuantiLink / Jobs / 12 Main St")
        says("Uploaded "); screen("11-sent-to-quantilink")
        assertEquals("nothing may go to Dropbox", 0, dropbox.seen.size)
    }
}
