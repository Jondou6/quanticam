package com.quantisheet.quanticam.upload

/**
 * A folder on a cloud service. [path] is what the service understands (the top level is empty); [shown] is how to write it
 * for the person.
 */
data class Folder(val name: String, val path: String, val shown: String = path) {
    /** The folder inside this one for photos with [note] on them, or this one when there is no note. */
    fun forNote(note: String): Folder = folderName(note)?.let { Folder(it, "$path/$it", "$shown/$it") } ?: this
}

/** A stamp's note as a folder name that Dropbox, Windows and Mac all accept, or null if nothing of it is left. */
fun folderName(note: String): String? =
    note.map { if (it.isISOControl() || it in "/\\:*?\"<>|") ' ' else it }.joinToString("").trim { it.isWhitespace() || it == '.' }.replace(Regex("\\s+"), " ").ifEmpty { null }

/** Who is signed in, and where their photos go unless they pick another folder. */
data class Account(val label: String, val home: Folder)

/** Somewhere photos can be sent. Every call blocks, so call from a background thread. All throw [UploadProblem]. */
interface Service {
    val name: String
    fun account(): Account
    fun folders(path: String): List<Folder>
    fun createFolder(parent: String, name: String): Folder
    fun upload(folder: String, fileName: String, takenAt: Long, jpeg: ByteArray)
}

/** Why a call failed, sorted by what to do about it. */
sealed class UploadProblem(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No connection, or the service is busy: try again later without bothering anyone. */
    class TryLater(message: String, cause: Throwable? = null) : UploadProblem(message, cause)
    /** Access was removed or has run out: nothing works until the person signs in again. */
    class SignInAgain(message: String) : UploadProblem(message)
    /** The service said no to this one thing, such as a full account or a folder that can't be written to. */
    class Refused(message: String) : UploadProblem(message)
}
