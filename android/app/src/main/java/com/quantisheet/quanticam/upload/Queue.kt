package com.quantisheet.quanticam.upload

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** A photo waiting to go up. The folder is fixed when the photo is taken, so changing it later moves only new photos. */
data class Waiting(val uri: String, val name: String, val takenAt: Long, val folder: String)

/** The photos still to send, kept on disk so they survive the app closing and the phone restarting. */
class Queue(private val file: File) {
    @Synchronized fun all(): List<Waiting> {
        if (!file.exists()) return emptyList()
        return try {
            val a = JSONArray(file.readText())
            (0 until a.length()).map { a.getJSONObject(it) }.map { Waiting(it.getString("uri"), it.getString("name"), it.getLong("takenAt"), it.getString("folder")) }
        } catch (_: JSONException) { emptyList() }
    }

    @Synchronized fun add(w: Waiting) = write(all() + w)
    @Synchronized fun remove(w: Waiting) = write(all() - w)
    @Synchronized fun clear() = write(emptyList())

    /** Written beside and then swapped in, so a crash halfway leaves the old list whole. */
    private fun write(list: List<Waiting>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("uri", it.uri).put("name", it.name).put("takenAt", it.takenAt).put("folder", it.folder)) }
        val next = File(file.path + ".new")
        FileOutputStream(next).use { it.write(a.toString().toByteArray()); it.fd.sync() }
        check(next.renameTo(file)) { "couldn't save the upload list" }
    }
}

/** What one pass over the queue came to. */
enum class Pass { Done, TryLater, SignInAgain }

/**
 * Sends everything waiting, oldest first. A photo the service refuses stays in the queue and the rest still go; a lost
 * connection or sign-in stops the pass. [read] returns null for a photo that was deleted from the phone, which is skipped.
 */
fun Queue.send(service: Service, read: (Waiting) -> ByteArray?, keepGoing: () -> Boolean = { true }, said: (String?) -> Unit = {}, sent: () -> Unit = {}): Pass {
    var refused: String? = null
    for (w in all()) {
        if (!keepGoing()) return Pass.TryLater
        val jpeg = read(w)
        if (jpeg == null) { remove(w); continue }
        try {
            service.upload(w.folder, w.name, w.takenAt, jpeg)
            remove(w); sent()
        } catch (e: UploadProblem.Refused) { refused = e.message }
        catch (e: UploadProblem.TryLater) { said(refused); return Pass.TryLater }
        catch (e: UploadProblem.SignInAgain) { said(e.message); return Pass.SignInAgain }
    }
    said(refused)
    return if (refused == null) Pass.Done else Pass.TryLater
}
