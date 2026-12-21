package com.quantisheet.quanticam.upload

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.quantisheet.quanticam.BuildConfig
import com.quantisheet.quanticam.CameraEngine
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Auto-upload: when it is on, every photo also goes to a folder the person picked. Off until they turn it on and sign in.
 *
 * Photos are saved to the gallery first and only then queued here, so a failed upload never costs a photo. WorkManager
 * sends the queue in the background, when there is a connection, and carries on after a restart.
 */
object AutoUpload {
    private lateinit var app: Context
    private lateinit var sp: SharedPreferences
    private lateinit var queue: Queue
    private lateinit var vault: Vault
    lateinit var dropbox: Dropbox; private set
    private val work = Executors.newSingleThreadExecutor()

    /** False in a build made without a Dropbox app key: the setting isn't shown at all. */
    var offered by mutableStateOf(false); private set
    var on by mutableStateOf(false); private set
    var wifiOnly by mutableStateOf(false); private set
    /** The signed-in account's email, or null when signed out. */
    var account by mutableStateOf<String?>(null); private set
    var folder by mutableStateOf<Folder?>(null); private set
    var signingIn by mutableStateOf(false); private set
    var waiting by mutableIntStateOf(0); private set
    /** Something the person needs to know or fix, in words for the screen. */
    var problem by mutableStateOf<String?>(null); private set

    @Synchronized fun init(c: Context) {
        if (::app.isInitialized) return
        val ctx = c.applicationContext
        sp = ctx.getSharedPreferences("quanticam-upload", Context.MODE_PRIVATE)
        queue = Queue(File(ctx.filesDir, "uploads.json"))
        vault = Vault(ctx)
        dropbox = Dropbox(BuildConfig.DROPBOX_KEY, vault)
        offered = BuildConfig.DROPBOX_KEY.isNotEmpty()
        on = sp.getBoolean("on", false); wifiOnly = sp.getBoolean("wifiOnly", false)
        account = sp.getString("account", null)
        folder = sp.getString("folder", null)?.let { Folder(sp.getString("folderName", null) ?: it, it) }
        problem = sp.getString("problem", null)
        waiting = queue.all().size
        app = ctx
    }

    // ---- Settings ----

    fun turn(v: Boolean) { on = v; sp.edit().putBoolean("on", v).apply(); if (v) kick() else WorkManager.getInstance(app).cancelUniqueWork(WORK) }
    fun wifiOnly(v: Boolean) { wifiOnly = v; sp.edit().putBoolean("wifiOnly", v).apply(); kick(restart = true) }
    fun folder(f: Folder) { folder = f; sp.edit().putString("folder", f.path).putString("folderName", f.name).apply() }
    private fun say(p: String?) { problem = p; sp.edit().putString("problem", p).apply() }

    // ---- Sign-in ----

    /** Opens Dropbox's own sign-in page in the browser. The answer comes back through [SignInReturn]. */
    fun signIn(from: Context) {
        val verifier = Dropbox.secret(); val state = Dropbox.secret()
        vault.verifier = verifier; vault.state = state
        say(null)
        try { CustomTabsIntent.Builder().build().launchUrl(from, Uri.parse(dropbox.signInPage(verifier, state, REDIRECT))) }
        catch (_: android.content.ActivityNotFoundException) { say("There's no browser on this phone to sign in with.") }
    }

    /** Finishes signing in. Ignores an answer to a question QuantiCam didn't ask, such as a link from another app. */
    fun finishSignIn(answer: Uri) {
        val verifier = vault.verifier
        if (verifier == null || answer.getQueryParameter("state") != vault.state) { Log.w(CameraEngine.TAG, "sign-in answer ignored"); return }
        vault.verifier = null; vault.state = null
        val code = answer.getQueryParameter("code") ?: return // the person pressed Cancel
        signingIn = true
        work.execute {
            try {
                dropbox.finishSignIn(code, verifier, REDIRECT)
                val a = dropbox.account()
                // Photos left over from another account must not land in this one.
                if (account != null && account != a.label) { queue.clear(); folder = null }
                account = a.label; sp.edit().putString("account", a.label).apply()
                if (folder == null) folder(a.home)
                waiting = queue.all().size
                say(null); turn(true)
            } catch (e: UploadProblem) {
                Log.w(CameraEngine.TAG, "sign-in", e)
                say(if (e is UploadProblem.TryLater) "Couldn't reach Dropbox. Check the connection and sign in again." else "Dropbox sign-in didn't finish. Try again.")
            } finally { signingIn = false }
        }
    }

    /** Signs out and forgets what was waiting. The photos themselves stay in the gallery. */
    fun signOut() {
        turn(false)
        account = null; folder = null; waiting = 0
        sp.edit().clear().apply(); wifiOnly = false; problem = null
        work.execute { queue.clear(); dropbox.signOut() }
    }

    // ---- Sending ----

    /** Called once a photo is safely in the gallery. */
    fun photoSaved(uri: Uri, name: String, takenAt: Long) {
        val f = folder
        if (!on || account == null || f == null) return
        try { queue.add(Waiting(uri.toString(), name, takenAt, f.path)) }
        catch (e: Exception) { Log.e(CameraEngine.TAG, "queue", e); say("A photo couldn't be lined up for upload. It's in your gallery."); return }
        waiting = queue.all().size
        kick()
    }

    /**
     * Asks Android to send what is waiting. A pass already going is followed by another, for photos added meanwhile; one
     * sitting out a delay after a failure is replaced, so opening the app or taking a photo tries again right away.
     */
    fun kick(restart: Boolean = false) {
        if (!on || account == null || waiting == 0) return
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, if (sending && !restart) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
    }

    @Volatile private var sending = false
    private val oneAtATime = Any()

    internal fun send(keepGoing: () -> Boolean): Pass = synchronized(oneAtATime) {
        if (!on || account == null) return Pass.Done
        sending = true
        try {
            queue.send(dropbox, ::read, { keepGoing().also { waiting = queue.all().size } }, ::say)
        } finally { sending = false; waiting = queue.all().size }
    }

    private fun read(w: Waiting): ByteArray? = try { app.contentResolver.openInputStream(Uri.parse(w.uri))?.use { it.readBytes() } }
        catch (_: FileNotFoundException) { null }
        catch (e: SecurityException) { Log.w(CameraEngine.TAG, "can't read ${w.name}", e); null }

    /** For the emulator tests: a stand-in for Dropbox on this phone. */
    @androidx.annotation.VisibleForTesting
    fun pretend(hosts: Dropbox.Hosts, refreshToken: String, who: String, to: Folder) {
        vault.refreshToken = refreshToken; vault.teamRoot = null
        dropbox = Dropbox("test", vault, hosts)
        offered = true; account = who; folder(to); say(null); turn(true)
    }

    private const val WORK = "auto-upload"
    const val REDIRECT = "db-${BuildConfig.DROPBOX_KEY}://oauth"
}

/** One background pass over the queue. */
class UploadWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        AutoUpload.init(applicationContext)
        return when (AutoUpload.send { !isStopped }) {
            Pass.Done -> Result.success()
            Pass.TryLater -> Result.retry()
            Pass.SignInAgain -> Result.failure()
        }
    }
}
