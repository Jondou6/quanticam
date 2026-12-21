package com.quantisheet.quanticam.upload

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** An answer from a service. */
internal class Reply(val code: Int, val text: String, private val from: String) {
    fun json() = try { JSONObject(text) } catch (e: JSONException) { throw UploadProblem.TryLater("$from sent an answer QuantiCam couldn't read.", e) }
    /** One text field of an error, or an empty string when it isn't there. */
    fun field(name: String) = try { JSONObject(text).optString(name) } catch (_: JSONException) { "" }
}

/** One HTTP request. A lost connection becomes [UploadProblem.TryLater]; every answer, good or bad, comes back as a [Reply]. */
internal fun http(from: String, method: String, url: String, headers: Map<String, String>, body: ByteArray? = null): Reply {
    try {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            // Redirects aren't followed, so a sign-in is never passed on to another address.
            c.requestMethod = method; c.connectTimeout = 20_000; c.readTimeout = 60_000; c.instanceFollowRedirects = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) { c.doOutput = true; c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) } }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            return Reply(code, stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "", from)
        } finally { c.disconnect() }
    } catch (e: IOException) { throw UploadProblem.TryLater("No connection to $from.", e) }
}
