package com.quantisheet.quanticam.upload

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

/**
 * QuantiLink through its integration API (v1). A person connects with an access key they make in QuantiLink, so uploads
 * are theirs in the audit log, folder permissions apply, and revoking the key there cuts QuantiCam off.
 *
 * A folder's path here is "space" or "space/folder" in QuantiLink's own ids, so renaming a folder doesn't break uploads.
 */
class QuantiLink(private val server: String, private val key: String) : Service {
    override val name = "QuantiLink"

    override fun account(): Account {
        val label = call("GET", "/api/v1/me").getString("email")
        val places = folders("")
        val home = places.firstOrNull { it.name == MINE } ?: places.firstOrNull() ?: throw UploadProblem.Refused("This QuantiLink account has no folder you can add files to.")
        return Account(label, home)
    }

    override fun folders(path: String): List<Folder> {
        if (path.isEmpty()) {
            val a = call("GET", "/api/v1/destinations").getJSONArray("destinations")
            return a.objects().filter { it.optBoolean("canUpload") }.map { Folder(it.getString("name"), it.getString("id")) }
        }
        val a = call("GET", "/api/v1/folders?" + place(path)).getJSONArray("folders")
        return a.objects().map { Folder(it.getString("name"), path.substringBefore('/') + "/" + it.getString("id")) }.sortedBy { it.name.lowercase() }
    }

    override fun createFolder(parent: String, name: String): Folder {
        val space = parent.substringBefore('/'); val inside = parent.substringAfter('/', "")
        val args = JSONArray().put(space).put(inside.ifEmpty { JSONObject.NULL }).put(name)
        val made = call("POST", "/api/rpc", JSONObject().put("method", "createFolder").put("args", args).toString().toByteArray(), "application/json").getJSONObject("result")
        return Folder(made.getString("name"), "$space/${made.getString("id")}")
    }

    /** Sending the same photo twice leaves one copy: QuantiLink compares the contents, so it is safe to try again. */
    override fun upload(folder: String, fileName: String, takenAt: Long, jpeg: ByteArray) {
        call("POST", "/api/v1/files?${place(folder)}&path=${enc(fileName)}", jpeg, "image/jpeg")
    }

    private fun place(path: String) = "space=" + enc(path.substringBefore('/')) + path.substringAfter('/', "").let { if (it.isEmpty()) "" else "&parent=" + enc(it) }

    private fun call(method: String, path: String, body: ByteArray? = null, type: String? = null): JSONObject {
        val r = http(name, method, server + path, buildMap { put("Authorization", "Bearer $key"); put("Accept", "application/json"); put("X-QuantiLink-Source", "QuantiCam"); if (type != null) put("Content-Type", type) }, body)
        if (r.code == 200) return r.json()
        // QuantiLink writes its errors to be shown to people as they are.
        val said = r.field("error").take(160)
        throw when {
            r.code == 401 -> UploadProblem.SignInAgain(SIGN_IN)
            r.code == 507 -> UploadProblem.Refused(said.ifBlank { "Your QuantiLink storage is full." })
            r.code == 429 || r.code >= 500 -> UploadProblem.TryLater("QuantiLink is busy.")
            else -> UploadProblem.Refused(said.ifBlank { "That address didn't answer like QuantiLink (${r.code})." })
        }
    }

    companion object {
        const val HOME = "https://consensusportal.com"
        const val SIGN_IN = "Your QuantiLink key no longer works. Connect again with a new one."
        /** What QuantiLink calls a person's own space. */
        private const val MINE = "My files"

        /** Tidies a typed address to "https://host", or null if it can't be one. The key is only ever sent over https. */
        fun address(typed: String): String? {
            val t = typed.trim().let { if ("://" in it) it else "https://$it" }
            val u = try { URI(t) } catch (_: URISyntaxException) { return null }
            if (!u.scheme.equals("https", ignoreCase = true) || u.host == null || u.userInfo != null) return null
            return "https://" + u.host.lowercase() + if (u.port > 0) ":${u.port}" else ""
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    }
}
