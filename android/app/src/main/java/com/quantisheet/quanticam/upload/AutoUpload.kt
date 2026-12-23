package com.quantisheet.quanticam.upload

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import com.quantisheet.quanticam.Prefs
import java.io.File
import java.io.FileNotFoundException
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Where photos can go. */
enum class Cloud(val label: String) { Dropbox("Dropbox"), QuantiLink("QuantiLink") }

/** A photo QuantiCam saved to the gallery. */
data class Photo(val uri: Uri, val name: String, val takenAt: Long)

/**
 * Auto-upload: when it is on, every photo also goes to a folder the person picked. Off until they turn it on and sign in.
 * Signed in, they can also send photos by hand, whether it is on or off.
 *
 * Photos are saved to the gallery first and only then queued here, so a failed upload never costs a photo. WorkManager
 * sends the queue in the background, when there is a connection, and carries on after a restart.
 */
object AutoUpload {
    private lateinit var app: Context
    private lateinit var sp: SharedPreferences
    private lateinit var queue: Queue
    private lateinit var vault: Vault
    private lateinit var dropbox: Dropbox
    private var quantiLink: QuantiLink? = null
    private val work = Executors.newSingleThreadExecutor()

    /** False in a build made without a Dropbox app key. */
    var dropboxOffered by mutableStateOf(false); private set
    var cloud by mutableStateOf(Cloud.Dropbox); private set
    /** The service in use, for browsing its folders. */
    val service: Service get() = if (cloud == Cloud.QuantiLink) quantiLink ?: QuantiLink(QuantiLink.HOME, "") else dropbox
    var on by mutableStateOf(false); private set
    var wifiOnly by mutableStateOf(false); private set
    /** The signed-in account's email, or null when signed out. */
    var account by mutableStateOf<String?>(null); private set
    var folder by mutableStateOf<Folder?>(null); private set
    /** Photos with a note on them go in a folder of that name inside [folder]. Dropbox only: QuantiLink's folders are ids. */
    var byNote by mutableStateOf(false); private set
    /** The photo just taken, while it hasn't been sent, for sending it by hand. */
    var unsent by mutableStateOf<Photo?>(null); private set
    /** Something was sent by hand since the app opened, so the screens say how it went even while auto-upload is off. */
    var sentByHand by mutableStateOf(false); private set
    var signingIn by mutableStateOf(false); private set
    var waiting by mutableIntStateOf(0); private set
    /** Something the person needs to know or fix, in words for the screen. */
    var problem by mutableStateOf<String?>(null); private set
    /** The last try failed for a passing reason, such as a busy server. */
    private var stalled by mutableStateOf(false)
    private var online by mutableStateOf(true)
    private var onWifi by mutableStateOf(true)
    private var doneToday by mutableIntStateOf(0)
    private var lastDone by mutableLongStateOf(0L)

    /** Where a photo with [note] on it goes. */
    private fun target(note: String) = folder?.let { if (byNote && cloud == Cloud.Dropbox) it.forNote(note) else it }

    /** Where photos go now, in full, such as "Dropbox / QuantiCam / 12 Main St". */
    val where: String? get() = target(Prefs.stamp.note)?.let { f -> (listOf(cloud.label) + f.shown.split("/").map { it.trim() }.filter { it.isNotEmpty() }).joinToString(" / ") }

    /** How uploads are going, in words for the camera and Settings. */
    val status: Status get() {
        val today = DateUtils.isToday(lastDone)
        return Progress(problem, waiting, stalled, online, wifiOnly, onWifi, if (today) doneToday else 0, if (today) DateFormat.getTimeFormat(app).format(Date(lastDone)) else "", lastDone > 0).status()
    }
    /** Whether the camera has anything to say about uploads. */
    val showing get() = account != null && (on || unsent != null || sentByHand || waiting > 0 || problem != null)
    /** True when the camera should offer to send the photo just taken. */
    val offersLast get() = unsent != null && waiting == 0 && problem == null

    /** True when pressing "Try again" can help. */
    val canRetry get() = !signInNeeded && waiting > 0 && (problem != null || stalled)

    /** True when [problem] is that the sign-in no longer works. */
    val signInNeeded get() = account != null && (problem == Dropbox.SIGN_IN || problem == QuantiLink.SIGN_IN)

    @Synchronized fun init(c: Context) {
        if (::app.isInitialized) return
        val ctx = c.applicationContext
        sp = ctx.getSharedPreferences("quanticam-upload", Context.MODE_PRIVATE)
        queue = Queue(File(ctx.filesDir, "uploads.json"))
        vault = Vault(ctx)
        dropbox = Dropbox(BuildConfig.DROPBOX_KEY, vault)
        dropboxOffered = BuildConfig.DROPBOX_KEY.isNotEmpty()
        cloud = if (sp.getString("cloud", null) == Cloud.QuantiLink.name) Cloud.QuantiLink else Cloud.Dropbox
        if (cloud == Cloud.QuantiLink) quantiLink = QuantiLink(vault.quantiLinkServer ?: QuantiLink.HOME, vault.quantiLinkKey ?: "")
        on = sp.getBoolean("on", false); wifiOnly = sp.getBoolean("wifiOnly", false)
        account = sp.getString("account", null)
        folder = sp.getString("folder", null)?.let { Folder(sp.getString("folderName", null) ?: it, it, sp.getString("folderShown", null) ?: it) }
        byNote = sp.getBoolean("byNote", folder?.name == "QuantiCam")
        problem = sp.getString("problem", null)
        count()
        doneToday = sp.getInt("doneToday", 0); lastDone = sp.getLong("lastDone", 0)
        app = ctx
        watchConnection()
    }

    /** Follows the connection, only to say why photos are waiting. WorkManager decides by itself when to send. */
    private fun watchConnection() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        online = cm.activeNetwork != null
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) { online = true; onWifi = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
                override fun onLost(n: Network) { online = false }
            })
        } catch (e: RuntimeException) { Log.w(CameraEngine.TAG, "can't follow the connection", e) }
    }

    // ---- Settings ----

    /** Turning it off holds back photos still waiting, except ones sent by hand. */
    fun turn(v: Boolean) {
        on = v; sp.edit().putBoolean("on", v).apply(); count()
        if (!v) WorkManager.getInstance(app).cancelUniqueWork(WORK)
        kick(restart = !v)
    }
    fun wifiOnly(v: Boolean) { wifiOnly = v; sp.edit().putBoolean("wifiOnly", v).apply(); kick(restart = true) }
    fun folder(f: Folder) { folder = f; sp.edit().putString("folder", f.path).putString("folderName", f.name).putString("folderShown", f.shown).apply() }
    /** The person walked to this very folder, so photos go right there until they ask for a folder for each note again. */
    fun pick(f: Folder) { folder(f); byNote(false) }
    fun byNote(v: Boolean) { byNote = v; sp.edit().putBoolean("byNote", v).apply() }
    private fun count() { waiting = queue.all().count(::wanted) }
    private fun wanted(w: Waiting) = on || w.byHand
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
                connected(Cloud.Dropbox, dropbox.account())
            } catch (e: UploadProblem) {
                Log.w(CameraEngine.TAG, "sign-in", e)
                say(if (e is UploadProblem.TryLater) "Couldn't reach Dropbox. Check the connection and sign in again." else "Dropbox sign-in didn't finish. Try again.")
            } finally { signingIn = false }
        }
    }

    /** Connects to QuantiLink with a key the person made there. [done] gets what went wrong, or null, on the main thread. */
    fun connectQuantiLink(address: String, key: String, done: (String?) -> Unit) {
        val server = standIn ?: QuantiLink.address(address) ?: return done("That isn't a web address QuantiCam can use. It should look like consensusportal.com.")
        val tidy = key.filterNot { it.isWhitespace() }
        if (tidy.any { it.code !in 0x21..0x7E }) return done("That key has characters a QuantiLink key can't have. Copy it again.")
        signingIn = true
        fun answer(p: String?) = Handler(Looper.getMainLooper()).post { done(p) }
        work.execute {
            try {
                val q = QuantiLink(server, tidy); val a = q.account()
                vault.quantiLinkServer = server; vault.quantiLinkKey = tidy; quantiLink = q
                connected(Cloud.QuantiLink, a)
                answer(null)
            } catch (e: UploadProblem) {
                Log.w(CameraEngine.TAG, "QuantiLink", e)
                answer(if (e is UploadProblem.SignInAgain) "QuantiLink didn't accept that key. Check that you copied all of it." else e.message)
            } finally { signingIn = false }
        }
    }

    private fun connected(to: Cloud, a: Account) {
        // Photos left over from another account must not land in this one.
        if (cloud != to || (account != null && account != a.label)) { queue.clear(); folder = null }
        cloud = to; account = a.label
        sp.edit().putString("cloud", to.name).putString("account", a.label).apply()
        if (folder == null) { folder(if (to == Cloud.QuantiLink) a.home.copy(shown = a.home.name) else a.home); byNote(to == Cloud.Dropbox) }
        say(null); turn(true)
    }

    /** Signs out and forgets what was waiting. The photos themselves stay in the gallery. */
    fun signOut() {
        turn(false)
        account = null; folder = null; byNote = false; sentByHand = false; waiting = 0; stalled = false; doneToday = 0; lastDone = 0
        sp.edit().clear().apply(); wifiOnly = false; problem = null
        val was = cloud
        work.execute {
            queue.clear()
            if (was == Cloud.Dropbox) dropbox.signOut() else { vault.quantiLinkKey = null; vault.quantiLinkServer = null; quantiLink = null }
        }
    }

    // ---- Sending ----

    /** Called once a photo is safely in the gallery, with the note that was on it. */
    fun photoSaved(p: Photo, note: String) {
        val f = target(note)
        if (!on || account == null || f == null) { unsent = p; return }
        unsent = null
        lineUp { queue.add(Waiting(p.uri.toString(), p.name, p.takenAt, f.path)) }
    }

    /** Sends photos the person picked to where photos go now. */
    fun sendByHand(photos: List<Photo>) {
        val f = target(Prefs.stamp.note) ?: return
        if (account == null || photos.isEmpty()) return
        sentByHand = true
        if (photos.any { it.uri == unsent?.uri }) unsent = null
        val who = account
        work.execute {
            // Signing out while they were being lined up calls it off.
            if (account == who) lineUp { queue.addByHand(photos.map { Waiting(it.uri.toString(), it.name, it.takenAt, f.path, byHand = true) }) }
        }
    }

    private fun lineUp(add: () -> Unit) {
        try { add() } catch (e: Exception) { Log.e(CameraEngine.TAG, "queue", e); say("A photo couldn't be lined up for upload. It's in your gallery."); return }
        count(); kick()
    }

    /**
     * Asks Android to send what is waiting. A pass already going is followed by another, for photos added meanwhile; one
     * sitting out a delay after a failure is replaced, so opening the app or taking a photo tries again right away.
     */
    fun kick(restart: Boolean = false) {
        if (account == null || waiting == 0) return
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, if (sending && !restart) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
    }

    /** The person pressed "Try again": start over now instead of when Android next gets to it. */
    fun retry() { stalled = false; say(null); kick(restart = true) }

    private fun sent() {
        val now = System.currentTimeMillis()
        doneToday = if (DateUtils.isToday(lastDone)) doneToday + 1 else 1
        lastDone = now; count()
        sp.edit().putInt("doneToday", doneToday).putLong("lastDone", now).apply()
    }

    @Volatile private var sending = false
    private val oneAtATime = Any()

    internal fun send(keepGoing: () -> Boolean): Pass = synchronized(oneAtATime) {
        if (account == null) return Pass.Done
        sending = true; stalled = false
        try {
            queue.send(service, ::read, { keepGoing().also { count() } }, ::wanted, ::say, ::sent).also { stalled = it == Pass.TryLater && keepGoing() }
        } finally { sending = false; count() }
    }

    private fun read(w: Waiting): ByteArray? = try { app.contentResolver.openInputStream(Uri.parse(w.uri))?.use { it.readBytes() } }
        catch (_: FileNotFoundException) { null }
        catch (e: SecurityException) { Log.w(CameraEngine.TAG, "can't read ${w.name}", e); null }

    /** For the emulator tests: the address of a stand-in for QuantiLink on this phone, used whatever is typed. */
    @androidx.annotation.VisibleForTesting var standIn: String? = null

    /** For the emulator tests: a stand-in for Dropbox on this phone. */
    @androidx.annotation.VisibleForTesting
    fun pretend(hosts: Dropbox.Hosts, refreshToken: String, who: String, to: Folder) {
        vault.refreshToken = refreshToken; vault.teamRoot = null
        dropbox = Dropbox("test", vault, hosts)
        dropboxOffered = true; cloud = Cloud.Dropbox; account = who; folder(to); byNote(true); say(null); turn(true)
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
