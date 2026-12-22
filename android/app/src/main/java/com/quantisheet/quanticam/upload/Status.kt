package com.quantisheet.quanticam.upload

/** What the line on the camera and in Settings says about uploads. */
data class Status(val kind: Kind, val words: String) {
    enum class Kind { Ready, Sending, Waiting, Done, Trouble }
}

/** What is known about uploads right now, to be put in words. */
data class Progress(
    val problem: String? = null, val waiting: Int = 0,
    /** The last try failed for a passing reason, such as a busy server, and Android will try again. */
    val stalled: Boolean = false,
    val online: Boolean = true, val wifiOnly: Boolean = false, val onWifi: Boolean = true,
    val doneToday: Int = 0, val lastTime: String = "", val everDone: Boolean = false,
) {
    fun status(): Status {
        val photos = if (waiting == 1) "1 photo" else "$waiting photos"
        return when {
            problem != null -> Status(Status.Kind.Trouble, problem)
            waiting > 0 && !online -> Status(Status.Kind.Waiting, "$photos waiting for a connection")
            waiting > 0 && wifiOnly && !onWifi -> Status(Status.Kind.Waiting, "$photos waiting for Wi-Fi")
            waiting > 0 && stalled -> Status(Status.Kind.Waiting, "$photos waiting to try again")
            waiting > 0 -> Status(Status.Kind.Sending, "Uploading $photos")
            doneToday > 1 -> Status(Status.Kind.Done, "$doneToday uploaded, last $lastTime")
            doneToday == 1 -> Status(Status.Kind.Done, "Uploaded $lastTime")
            everDone -> Status(Status.Kind.Done, "Everything is uploaded")
            else -> Status(Status.Kind.Ready, "Ready to upload")
        }
    }
}
