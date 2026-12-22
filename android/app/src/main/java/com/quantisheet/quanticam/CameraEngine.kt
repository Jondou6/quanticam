package com.quantisheet.quanticam

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.RectF
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.effects.OverlayEffect
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.LifecycleOwner
import com.quantisheet.quanticam.upload.AutoUpload
import com.quantisheet.quanticam.upload.Photo
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot
import androidx.camera.video.Quality as VideoQuality

/**
 * The camera: a viewfinder, photos and videos, with the date and time burned in.
 *
 * Video and the viewfinder share one stream with an [OverlayEffect], so the stamp is drawn into every
 * frame on the GPU and the viewfinder shows exactly what is recorded. Photos are stamped at full
 * resolution on the CPU with the same [StampPainter], so both look the same.
 */
@Suppress("DEPRECATION")
class CameraEngine(private val context: Context, val view: PreviewView) {
    private val main = ContextCompat.getMainExecutor(context)
    private val work = Executors.newSingleThreadExecutor()

    private var provider: ProcessCameraProvider? = null
    private var owner: LifecycleOwner? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    var recordingNow by mutableStateOf(false); private set
    var recordedMs by mutableLongStateOf(0L); private set
    var busy by mutableStateOf(false); private set
    var last by mutableStateOf<Uri?>(null)
    var lastIsVideo by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    var zoom by mutableStateOf(1f); private set
    var torch by mutableStateOf(false); private set
    /** Bumped each time a photo is taken, for the shutter blink. */
    var shots by mutableLongStateOf(0L); private set

    /** Surface.ROTATION_* the phone is held at; the UI itself stays portrait. */
    @Volatile var held = Surface.ROTATION_0
        private set
    @Volatile private var stampTurn = 0
    @Volatile private var front = false
    @Volatile private var videoMode = false

    /** Each effect gets its own GL thread: two effects sharing one thread fight over the current GL context. */
    private val glThreads = ArrayList<HandlerThread>()
    private val photoEffect = overlay(CameraEffect.PREVIEW)
    private val videoEffect = overlay(CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE)

    private fun overlay(targets: Int) = OverlayEffect(targets, 0, Handler(HandlerThread("quanticam-stamp-$targets").also { it.start(); glThreads += it }.looper)) { e -> Log.e(TAG, "stamp effect", e); main.execute { problem = "The stamp couldn't be drawn on this camera." } }.apply {
        setOnDrawListener { frame -> drawStamp(frame.overlayCanvas, frame.sensorToBufferTransform, frame.size.width, frame.size.height); true }
    }

    private var lineSecond = -1L
    private var lineCache: List<String> = emptyList()
    private var lineStamp: Stamp? = null
    private var linePlace: Place? = null

    private fun drawStamp(c: Canvas, sensorToBuffer: Matrix, bw: Int, bh: Int) {
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val s = Prefs.stamp
        if (!s.on) return
        val now = System.currentTimeMillis()
        val pl = Where.place
        if (now / 1000 != lineSecond || s != lineStamp || pl != linePlace) { lineSecond = now / 1000; lineStamp = s; linePlace = pl; lineCache = s.lines(Date(now), pl) }
        val (m, uw, uh) = uprightToBuffer(sensorToBuffer, stampTurn, front && MIRROR_FRONT_TEXT, bw.toFloat(), bh.toFloat())
        c.save(); c.setMatrix(m)
        // The shared camera stream can be wider than what is saved (the video or photo is a centred crop of it),
        // so draw within the saved shape: 16:9 for video, 4:3 for photos.
        val ratio = if (videoMode) 16f / 9f else 4f / 3f
        var cw = uw; var ch = uh
        if (uh >= uw) { if (uh / uw > ratio) ch = uw * ratio else cw = uh / ratio } else { if (uw / uh > ratio) cw = uh * ratio else ch = uw / ratio }
        c.translate((uw - cw) / 2f, (uh - ch) / 2f)
        StampPainter.draw(c, cw, ch, lineCache, s)
        c.restore()
    }

    fun start(owner: LifecycleOwner) {
        this.owner = owner
        val f = ProcessCameraProvider.getInstance(context)
        f.addListener({
            try { provider = f.get(); bind() } catch (e: Exception) { Log.e(TAG, "camera", e); problem = "The camera couldn't start." }
        }, main)
        work.execute { findLast() }
    }

    /** Binds the use cases for the current mode and lens. Called again when either changes. */
    fun bind() {
        val p = provider ?: return; val o = owner ?: return
        if (recording != null) return
        front = Prefs.front
        val video = Prefs.mode == Mode.Video
        videoMode = video
        val ratio = ResolutionSelector.Builder().setAspectRatioStrategy(if (video) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
        val preview = Preview.Builder().setResolutionSelector(ratio).build().also { it.setSurfaceProvider(view.surfaceProvider) }
        val group = UseCaseGroup.Builder().addUseCase(preview)
        imageCapture = null; videoCapture = null
        if (video) {
            val q = when (Prefs.quality) { Quality.HD -> VideoQuality.HD; Quality.FHD -> VideoQuality.FHD; Quality.UHD -> VideoQuality.UHD }
            val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(q, FallbackStrategy.lowerQualityOrHigherThan(q))).build()
            val vc = VideoCapture.Builder(recorder).setMirrorMode(MirrorMode.MIRROR_MODE_ON_FRONT_ONLY).setTargetRotation(held).build()
            videoCapture = vc; group.addUseCase(vc).addEffect(videoEffect)
        } else {
            val ic = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setResolutionSelector(ratio)
                .setFlashMode(flashMode()).setTargetRotation(held).build()
            imageCapture = ic; group.addUseCase(ic).addEffect(photoEffect)
        }
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        try {
            p.unbindAll()
            camera = p.bindToLifecycle(o, selector, group.build())
            problem = null; zoom = 1f; torch = false
            updateTurn()
        } catch (e: Exception) {
            Log.e(TAG, "bind", e)
            problem = if (front) "This phone's front camera isn't available." else "The camera couldn't start."
        }
    }

    private fun flashMode() = when (Prefs.flash) { Flash.Off -> ImageCapture.FLASH_MODE_OFF; Flash.Auto -> ImageCapture.FLASH_MODE_AUTO; Flash.On -> ImageCapture.FLASH_MODE_ON }

    fun applyFlash() {
        imageCapture?.flashMode = flashMode()
        if (videoCapture != null) { torch = Prefs.flash == Flash.On; camera?.cameraControl?.enableTorch(torch) }
    }

    /** Follows how the phone is held, so photos, videos and the stamp come out upright. Not during a recording. */
    fun held(rotation: Int) {
        if (rotation == held || recording != null) return
        held = rotation
        imageCapture?.targetRotation = rotation
        videoCapture?.targetRotation = rotation
        updateTurn()
    }

    private fun updateTurn() { stampTurn = camera?.cameraInfo?.getSensorRotationDegrees(held) ?: 0 }

    fun zoomBy(k: Float) {
        val c = camera ?: return; val st = c.cameraInfo.zoomState.value ?: return
        val z = (st.zoomRatio * k).coerceIn(st.minZoomRatio, st.maxZoomRatio)
        c.cameraControl.setZoomRatio(z); zoom = z
    }

    fun focus(x: Float, y: Float) {
        val c = camera ?: return
        val pt = view.meteringPointFactory.createPoint(x, y)
        c.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(pt).build())
    }

    // ---- Photos ----

    fun takePhoto() {
        val ic = imageCapture ?: return
        if (busy) return
        busy = true; shots++
        val at = Date(); val s = Prefs.stamp; val place = Where.place
        ic.takePicture(work, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val uri = try { savePhoto(image, at, s, place) } catch (e: Exception) { Log.e(TAG, "photo", e); null } finally { image.close() }
                if (uri != null) AutoUpload.photoSaved(Photo(uri, photoName(at), at.time), s.note)
                main.execute { busy = false; if (uri != null) { last = uri; lastIsVideo = false } else problem = "The photo couldn't be saved." }
            }
            override fun onError(e: ImageCaptureException) { Log.e(TAG, "photo", e); main.execute { busy = false; problem = "The photo couldn't be taken." } }
        })
    }

    private fun savePhoto(image: ImageProxy, at: Date, s: Stamp, place: Place?): Uri {
        val buf = image.planes[0].buffer; val bytes = ByteArray(buf.remaining()); buf.get(bytes)
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inMutable = true })
        val turn = image.imageInfo.rotationDegrees
        if (turn != 0) {
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
            if (r !== bmp) bmp.recycle(); bmp = r
        }
        if (!bmp.isMutable) bmp = bmp.copy(Bitmap.Config.ARGB_8888, true)
        StampPainter.draw(Canvas(bmp), bmp.width.toFloat(), bmp.height.toFloat(), s.lines(at, place), s)
        val name = photoName(at)

        if (LEGACY) {
            // Android 8.1 and 9: a plain file in Pictures/QuantiCam, then the media scanner lists it in the gallery.
            val f = File(publicDir(Environment.DIRECTORY_PICTURES), name)
            try { FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 93, it) } } finally { bmp.recycle() }
            ExifInterface(f.path).apply { exif(this, at); saveAttributes() }
            return scan(f, "image/jpeg")
        }

        val r = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/QuantiCam")
            put(MediaStore.Images.Media.DATE_TAKEN, at.time)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("no media store row")
        try {
            r.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.JPEG, 93, it) }
            r.openFileDescriptor(uri, "rw")?.use { fd ->
                ExifInterface(fd.fileDescriptor).apply { exif(this, at); saveAttributes() }
            }
            r.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { r.delete(uri, null, null); throw e }
        finally { bmp.recycle() }
        return uri
    }

    private fun photoName(at: Date) = "QuantiCam " + NAME.format(at) + ".jpg"

    private fun exif(ex: ExifInterface, at: Date) {
        val t = EXIF.format(at)
        ex.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, t); ex.setAttribute(ExifInterface.TAG_DATETIME, t)
        ex.setAttribute(ExifInterface.TAG_SOFTWARE, "QuantiCam")
    }

    @Suppress("DEPRECATION")
    private fun publicDir(type: String) = File(Environment.getExternalStoragePublicDirectory(type), "QuantiCam").apply { mkdirs() }

    /** Lists a file in the gallery and returns its content address (waits up to 5 seconds). */
    private fun scan(f: File, mime: String): Uri {
        var out: Uri? = null; val done = CountDownLatch(1)
        MediaScannerConnection.scanFile(context, arrayOf(f.path), arrayOf(mime)) { _, u -> out = u; done.countDown() }
        done.await(5, TimeUnit.SECONDS)
        return out ?: Uri.fromFile(f)
    }

    // ---- Videos ----

    @SuppressLint("MissingPermission")
    fun startVideo(micAllowed: Boolean) {
        val vc = videoCapture ?: return
        if (recording != null) return
        val at = Date()
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "QuantiCam " + NAME.format(at) + ".mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/QuantiCam")
        }
        val legacyFile = if (LEGACY) File(publicDir(Environment.DIRECTORY_MOVIES), "QuantiCam " + NAME.format(at) + ".mp4") else null
        val pending = (if (legacyFile != null) vc.output.prepareRecording(context, FileOutputOptions.Builder(legacyFile).build())
            else vc.output.prepareRecording(context, MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values).build()))
            .apply { if (Prefs.mic && micAllowed) withAudioEnabled() }
        val began = SystemClock.elapsedRealtime()
        recordedMs = 0; recordingNow = true
        recording = pending.start(main) { e ->
            when (e) {
                is VideoRecordEvent.Status -> recordedMs = e.recordingStats.recordedDurationNanos / 1_000_000
                is VideoRecordEvent.Finalize -> {
                    recording = null; recordingNow = false
                    if (e.hasError() && e.error != VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE) {
                        Log.e(TAG, "video error ${e.error}", e.cause)
                        problem = if (e.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) "The camera hadn't started recording yet. Try a longer video." else "The video couldn't be saved."
                    }
                    val u = e.outputResults.outputUri
                    if (legacyFile != null && legacyFile.length() > 0) work.execute { val c = scan(legacyFile, "video/mp4"); main.execute { last = c; lastIsVideo = true } }
                    else if (u != Uri.EMPTY) { last = u; lastIsVideo = true }
                    Log.i(TAG, "video saved $u after ${SystemClock.elapsedRealtime() - began} ms")
                }
                else -> Unit
            }
        }
    }

    fun stopVideo() { recording?.stop() }

    /** The newest photo or video QuantiCam saved, for the thumbnail after a restart. */
    private fun findLast() {
        val r = context.contentResolver
        fun newest(table: Uri, folder: String): Pair<Uri, Long>? = try {
            val (where, arg) = if (LEGACY) "${MediaStore.MediaColumns.DATA} LIKE ?" to "%/$folder/%" else "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to "$folder%"
            r.query(table, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED), where, arrayOf(arg), "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                if (c.moveToFirst()) Uri.withAppendedPath(table, c.getLong(0).toString()) to c.getLong(1) else null
            }
        } catch (e: Exception) { null }
        val img = newest(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/QuantiCam")
        val vid = newest(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Movies/QuantiCam")
        val pick = listOfNotNull(img?.let { Triple(it.first, it.second, false) }, vid?.let { Triple(it.first, it.second, true) }).maxByOrNull { it.second } ?: return
        main.execute { if (last == null) { last = pick.first; lastIsVideo = pick.third } }
    }

    /** Every photo QuantiCam saved, newest first. Needs no permission to read the gallery: Android always shows an app its own. */
    fun photos(): List<Photo> {
        val c = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val (where, arg) = if (LEGACY) "${MediaStore.MediaColumns.DATA} LIKE ?" to "%/Pictures/QuantiCam/%" else "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to "Pictures/QuantiCam%"
        val out = ArrayList<Photo>()
        try {
            context.contentResolver.query(c, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED), where, arrayOf(arg), null)?.use {
                while (it.moveToNext()) {
                    val taken = it.getLong(2)
                    out += Photo(Uri.withAppendedPath(c, it.getLong(0).toString()), it.getString(1) ?: continue, if (taken > 0) taken else it.getLong(3) * 1000)
                }
            }
        } catch (e: Exception) { Log.w(TAG, "can't list photos", e) }
        return out.sortedByDescending { it.takenAt }
    }

    fun close() { recording?.stop(); provider?.unbindAll(); work.shutdown(); photoEffect.close(); videoEffect.close(); glThreads.forEach { it.quitSafely() } }

    companion object {
        const val TAG = "QuantiCam"
        /** Android 8.1 and 9 save plain files; Android 10 and later save through MediaStore. */
        val LEGACY = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        /** The front camera's viewfinder and video are mirrored, so the text is drawn mirrored to read the right way round. */
        const val MIRROR_FRONT_TEXT = true
        private val NAME = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US)
        private val EXIF = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)

        /**
         * Maps an upright picture onto the camera buffer. [turn] is how far the sensor image must turn clockwise to
         * be upright; [sensorToBuffer] adds any turn or flip the buffer has. Returns the matrix and the upright size.
         */
        fun uprightToBuffer(sensorToBuffer: Matrix, turn: Int, mirror: Boolean, bw: Float, bh: Float): Triple<Matrix, Float, Float> {
            val v = FloatArray(9); sensorToBuffer.getValues(v)
            val sx = hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y]).takeIf { it > 0f } ?: 1f
            val sy = hypot(v[Matrix.MSKEW_X], v[Matrix.MSCALE_Y]).takeIf { it > 0f } ?: 1f
            fun snap(f: Float) = if (abs(f) < 0.5f) 0f else if (f > 0) 1f else -1f
            val linear = Matrix().apply { setValues(floatArrayOf(snap(v[Matrix.MSCALE_X] / sx), snap(v[Matrix.MSKEW_X] / sy), 0f, snap(v[Matrix.MSKEW_Y] / sx), snap(v[Matrix.MSCALE_Y] / sy), 0f, 0f, 0f, 1f)) }
            val m = Matrix()
            m.postRotate(-turn.toFloat())
            m.postConcat(linear)
            val axis = floatArrayOf(1f, 0f); m.mapVectors(axis)
            val swapped = abs(axis[0]) < 0.5f
            val uw = if (swapped) bh else bw; val uh = if (swapped) bw else bh
            if (mirror) m.preScale(-1f, 1f, uw / 2f, uh / 2f)
            val rect = RectF(0f, 0f, uw, uh); m.mapRect(rect)
            m.postTranslate(-rect.left, -rect.top)
            return Triple(m, uw, uh)
        }
    }
}
