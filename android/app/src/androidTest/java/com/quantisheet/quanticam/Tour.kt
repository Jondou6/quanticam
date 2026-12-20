package com.quantisheet.quanticam

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Walks through QuantiCam on an emulator camera: takes a stamped photo, opens settings, records a stamped video,
 * then does both again with the front camera. Saves a picture of each screen, the photos, a frame of each video
 * and the videos themselves to files/shots, and checks the amber stamp is really in the saved pixels.
 */
@RunWith(AndroidJUnit4::class)
class Tour {
    @get:Rule(order = 0) val perms: GrantPermissionRule = GrantPermissionRule.grant(
        *listOfNotNull(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, if (Build.VERSION.SDK_INT < 29) Manifest.permission.WRITE_EXTERNAL_STORAGE else null).toTypedArray(),
    )
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private val shots = File(ctx.getExternalFilesDir(null), "shots").apply { deleteRecursively(); mkdirs() }
    private val engine get() = compose.activity.engine!!

    private fun screen(name: String) {
        ins.waitForIdleSync(); Thread.sleep(600)
        ins.uiAutomation.takeScreenshot()?.let { b -> File(shots, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun copy(uri: Uri, name: String) = File(shots, name).also { f -> ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } } }

    /** Pixels in the warm amber of the Film stamp: plenty of red, some green, little blue. */
    private fun amber(b: Bitmap, x0: Int = 0, y0: Int = 0): Int {
        var n = 0
        for (y in y0 until b.height step 2) for (x in x0 until b.width step 2) {
            val c = b.getPixel(x, y); val r = (c shr 16) and 255; val g = (c shr 8) and 255; val bl = c and 255
            if (r > 200 && g in 120..215 && bl < 110 && r - g > 30) n++
        }
        return n
    }

    private fun photo(tag: String) {
        val before = engine.last
        compose.onNodeWithTag("shutter").performClick()
        compose.waitUntil(20_000) { engine.last != before && !engine.busy }
        val f = copy(engine.last!!, "$tag.jpg")
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o)
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = maxOf(1, o.outWidth / 1000) })
        // The stamp is set to the bottom right: look there, in the lowest fifth and right half.
        val n = amber(b, b.width / 2, b.height * 4 / 5)
        val elsewhere = amber(Bitmap.createBitmap(b, 0, 0, b.width / 2, b.height / 2))
        Log.i("QuantiCamTest", "$tag ${o.outWidth}x${o.outHeight}, amber pixels in the stamp corner $n, top left $elsewhere")
        File(shots, "$tag.txt").writeText("size ${o.outWidth}x${o.outHeight}\namber pixels in the stamp corner $n, top left $elsewhere\n")
        assertTrue("$tag: no stamp found in the saved photo", n > 15)
    }

    private fun video(tag: String, seconds: Long) {
        val before = engine.last
        // The Android 8.1 emulator's software encoder sometimes delivers no frames at all ("video error 8");
        // there one more try is allowed. Newer systems get one try.
        val tries = if (android.os.Build.VERSION.SDK_INT < 29) 2 else 1
        for (attempt in 1..tries) {
            compose.onNodeWithTag("shutter").performClick()
            compose.waitUntil(10_000) { engine.recordingNow }
            Thread.sleep(seconds * 1000 / 2); screen("$tag-recording"); Thread.sleep(seconds * 1000 / 2)
            compose.onNodeWithTag("shutter").performClick()
            val saved = runCatching {
                compose.waitUntil(30_000) { !engine.recordingNow && engine.last != before && engine.lastIsVideo }
            }.isSuccess
            if (saved) break
            Log.w("QuantiCamTest", "$tag: no video saved on try $attempt")
            if (attempt == tries) throw AssertionError("$tag: no video was saved")
            Thread.sleep(2000)
        }
        val f = copy(engine.last!!, "$tag.mp4")
        val m = MediaMetadataRetriever().apply { setDataSource(f.path) }
        val ms = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0
        val turn = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        val frame = m.getFrameAtTime(ms * 500, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)!!
        m.release()
        File(shots, "$tag-frame.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val ex = MediaExtractor().apply { setDataSource(f.path) }
        val tracks = (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
        ex.release()
        val n = amber(frame)
        Log.i("QuantiCamTest", "$tag: $ms ms, ${frame.width}x${frame.height}, rotation $turn, tracks $tracks, ${f.length() / 1024} KB, amber pixels $n")
        File(shots, "$tag.txt").writeText("duration $ms ms\nsize ${frame.width}x${frame.height}\nrotation $turn\ntracks $tracks\nbytes ${f.length()}\namber pixels $n\n")
        // The Android 8.1 emulator encodes in software and can start several seconds late, so there it only has to be a real video.
        val least = if (android.os.Build.VERSION.SDK_INT < 29) 2000 else (seconds - 1) * 1000
        assertTrue("$tag: video is too short ($ms ms)", ms >= least)
        assertTrue("$tag: no stamp found in the video", n > 15)
    }

    @Test fun tour() {
        Prefs.stamp(Stamp(note = "QuantiCam test", location = true))
        screen("0-start")
        compose.waitUntil(20_000) { compose.activity.engine != null }
        // CI sends the emulator a GPS fix every few seconds.
        ins.runOnMainSync { Where.follow(ctx, true) }
        try { compose.waitUntil(60_000) { Where.place != null } } catch (e: Throwable) { Log.w("QuantiCamTest", "no location fix from the emulator") }
        Thread.sleep(6000) // time for the street address lookup
        Log.i("QuantiCamTest", "place: ${Where.place}")
        File(shots, "place.txt").writeText("${Where.place}\n${Prefs.stamp.lines(java.util.Date(), Where.place)}\n")
        Thread.sleep(4000)
        screen("1-photo")
        photo("2-back-photo")
        screen("3-after-photo")

        compose.onNodeWithTag("settings").performClick()
        Thread.sleep(1500); screen("4-settings")
        compose.onNodeWithTag("done").performClick(); Thread.sleep(1500)

        compose.onNodeWithTag("mode-video").performClick()
        Thread.sleep(3000); screen("5-video")
        video("6-back-video", 10)

        compose.onNodeWithTag("flip").performClick()
        Thread.sleep(4000); screen("7-front-video")
        if (engine.problem == null) {
            video("8-front-video", 6)
            compose.onNodeWithTag("mode-photo").performClick(); Thread.sleep(3000)
            photo("9-front-photo")
            screen("10-front-photo")
        } else Log.w("QuantiCamTest", "no front camera: ${engine.problem}")
        Prefs.front(false); Prefs.mode(Mode.Photo)
    }
}
