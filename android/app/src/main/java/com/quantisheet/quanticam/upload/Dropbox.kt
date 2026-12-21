package com.quantisheet.quanticam.upload

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Dropbox's HTTP API, only the calls QuantiCam needs. Sign-in happens on Dropbox's own page (OAuth with PKCE), so
 * QuantiCam never sees a password and the app holds no secret: the app key is public by design.
 */
class Dropbox(private val appKey: String, private val store: Store, private val hosts: Hosts = Hosts()) : Service {
    /** Where the lasting sign-in is kept between launches. */
    interface Store {
        var refreshToken: String?
        /** The account's root namespace when it belongs to a team with a shared team space, otherwise null. */
        var teamRoot: String?
    }

    data class Hosts(val api: String = "https://api.dropboxapi.com", val content: String = "https://content.dropboxapi.com", val web: String = "https://www.dropbox.com")

    override val name = "Dropbox"
    private var access: String? = null
    private var accessUntil = 0L

    // ---- Sign-in ----

    fun signInPage(verifier: String, state: String, redirect: String): String = "${hosts.web}/oauth2/authorize?" + form(
        "client_id" to appKey, "response_type" to "code", "code_challenge" to challenge(verifier), "code_challenge_method" to "S256",
        "token_access_type" to "offline", "redirect_uri" to redirect, "state" to state,
    )

    /** Swaps the code from the sign-in page for lasting access. */
    @Synchronized fun finishSignIn(code: String, verifier: String, redirect: String) {
        val j = token("grant_type" to "authorization_code", "code" to code, "code_verifier" to verifier, "client_id" to appKey, "redirect_uri" to redirect)
        store.teamRoot = null
        store.refreshToken = j.getString("refresh_token")
    }

    /** Ends QuantiCam's access at Dropbox too, not only on this phone. Forgets it here even when offline. */
    @Synchronized fun signOut() {
        try { if (store.refreshToken != null) request("${hosts.api}/2/auth/token/revoke", mapOf("Authorization" to "Bearer ${accessToken()}", "Content-Type" to "application/json"), NOTHING) } catch (_: UploadProblem) {}
        store.refreshToken = null; store.teamRoot = null; access = null
    }

    @Synchronized private fun accessToken(): String {
        access?.takeIf { System.currentTimeMillis() < accessUntil }?.let { return it }
        val refresh = store.refreshToken ?: throw UploadProblem.SignInAgain(SIGN_IN)
        token("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to appKey)
        return access!!
    }

    @Synchronized private fun forget(token: String) { if (access == token) access = null }

    private fun token(vararg fields: Pair<String, String>): JSONObject {
        val r = request("${hosts.api}/oauth2/token", mapOf("Content-Type" to "application/x-www-form-urlencoded"), form(*fields).toByteArray())
        if (r.code == 400 || r.code == 401) throw UploadProblem.SignInAgain(SIGN_IN)
        if (r.code != 200) throw failure(r)
        return r.json().also {
            access = it.getString("access_token")
            // A minute early, so a token doesn't run out halfway through an upload.
            accessUntil = System.currentTimeMillis() + (it.optLong("expires_in", 14400) - 60) * 1000
        }
    }

    // ---- Files ----

    override fun account(): Account {
        val j = call("users/get_current_account", null, withRoot = false)
        val root = j.getJSONObject("root_info")
        val team = root.getString("root_namespace_id") != root.getString("home_namespace_id")
        store.teamRoot = if (team) root.getString("root_namespace_id") else null
        // In a team space the person's own folder sits beside the team's, and the top level is often closed to them.
        val home = if (team) root.optString("home_path") else ""
        return Account(j.optString("email").ifBlank { j.getJSONObject("name").getString("display_name") }, Folder("QuantiCam", "$home/QuantiCam"))
    }

    override fun folders(path: String): List<Folder> {
        val out = ArrayList<Folder>()
        var page = call("files/list_folder", JSONObject().put("path", path).put("limit", 1000))
        while (true) {
            val entries = page.getJSONArray("entries")
            for (i in 0 until entries.length()) {
                val e = entries.getJSONObject(i)
                if (e.getString(".tag") == "folder") out += Folder(e.getString("name"), e.optString("path_display").ifBlank { "$path/${e.getString("name")}" })
            }
            if (!page.optBoolean("has_more")) break
            page = call("files/list_folder/continue", JSONObject().put("cursor", page.getString("cursor")))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    override fun createFolder(parent: String, name: String): Folder {
        val m = call("files/create_folder_v2", JSONObject().put("path", "$parent/$name").put("autorename", false)).getJSONObject("metadata")
        return Folder(m.getString("name"), m.optString("path_display").ifBlank { "$parent/$name" })
    }

    /**
     * Sends one photo; Dropbox makes the folder if it is missing. Sending the same photo to the same name twice leaves one
     * copy, so it is safe to try again after a dropped connection. A different photo with that name gets a number added.
     */
    override fun upload(folder: String, fileName: String, takenAt: Long, jpeg: ByteArray) {
        val arg = JSONObject().put("path", "$folder/$fileName").put("mode", "add").put("autorename", true).put("mute", true)
            .put("client_modified", utc(takenAt))
        authorized(true) { auth ->
            request("${hosts.content}/2/files/upload", auth + mapOf("Dropbox-API-Arg" to headerSafe(arg.toString()), "Content-Type" to "application/octet-stream"), jpeg)
        }
    }

    // ---- Plumbing ----

    private fun call(what: String, body: JSONObject?, withRoot: Boolean = true): JSONObject = authorized(withRoot) { auth ->
        request("${hosts.api}/2/$what", auth + ("Content-Type" to "application/json"), body?.toString()?.toByteArray() ?: NOTHING)
    }.json()

    /** Runs a request, once more with a new access token if Dropbox no longer takes the one in hand. */
    private fun authorized(withRoot: Boolean, send: (Map<String, String>) -> Reply): Reply {
        repeat(2) {
            val token = accessToken()
            val r = send(buildMap {
                put("Authorization", "Bearer $token")
                store.teamRoot?.takeIf { withRoot }?.let { put("Dropbox-API-Path-Root", JSONObject().put(".tag", "root").put("root", it).toString()) }
            })
            when {
                r.code == 200 -> return r
                r.code == 401 -> { if ("missing_scope" in r.text) throw UploadProblem.Refused("Dropbox didn't give QuantiCam permission for this."); forget(token) }
                // The person joined or left a team, so the root moved: look it up again.
                r.code == 422 && withRoot -> account()
                else -> throw failure(r)
            }
        }
        throw UploadProblem.SignInAgain(SIGN_IN)
    }

    private fun failure(r: Reply): UploadProblem {
        val why = r.summary()
        return when {
            r.code == 429 || r.code >= 500 -> UploadProblem.TryLater("Dropbox is busy.")
            "too_many_write_operations" in why || "too_many_requests" in why -> UploadProblem.TryLater("Dropbox is busy.")
            "insufficient_space" in why -> UploadProblem.Refused("Your Dropbox is full.")
            "no_write_permission" in why || "access_denied" in why || "team_folder" in why -> UploadProblem.Refused("You can't add files to that Dropbox folder.")
            "not_found" in why -> UploadProblem.Refused("That Dropbox folder is gone.")
            "conflict" in why -> UploadProblem.Refused("Something with that name is already there.")
            "malformed_path" in why || "disallowed_name" in why -> UploadProblem.Refused("Dropbox doesn't allow that folder name.")
            else -> UploadProblem.Refused("Dropbox didn't accept this (${r.code}).")
        }
    }

    private class Reply(val code: Int, val text: String) {
        fun json() = try { JSONObject(text) } catch (e: JSONException) { throw UploadProblem.TryLater("Dropbox sent an answer QuantiCam couldn't read.", e) }
        fun summary() = try { JSONObject(text).optString("error_summary") } catch (_: JSONException) { "" }
    }

    private fun request(url: String, headers: Map<String, String>, body: ByteArray): Reply {
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"; c.connectTimeout = 20_000; c.readTimeout = 60_000; c.doOutput = true; c.instanceFollowRedirects = false
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
                val code = c.responseCode
                val stream = if (code in 200..299) c.inputStream else c.errorStream
                return Reply(code, stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
            } finally { c.disconnect() }
        } catch (e: IOException) { throw UploadProblem.TryLater("No connection to Dropbox.", e) }
    }

    companion object {
        const val SIGN_IN = "Sign in to Dropbox again to keep uploading."

        /** What a call that takes no arguments sends. */
        private val NOTHING = "null".toByteArray()

        /** 43 to 128 unguessable characters, as PKCE asks. Also used for the state that ties an answer to its question. */
        fun secret(): String = url64(ByteArray(48).also { SecureRandom().nextBytes(it) })
        fun challenge(verifier: String): String = url64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        private fun url64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

        /** HTTP headers carry plain ASCII only, so other letters go as JSON escapes. */
        fun headerSafe(json: String) = buildString { json.forEach { if (it.code in 0x20..0x7E) append(it) else append(String.format(Locale.US, "\\u%04x", it.code)) } }

        fun utc(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

        private fun form(vararg f: Pair<String, String>) = f.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }
}
