package com.quantisheet.quanticam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.quantisheet.quanticam.ui.CameraScreen
import com.quantisheet.quanticam.ui.Glyph
import com.quantisheet.quanticam.ui.P
import com.quantisheet.quanticam.ui.QuantiTheme
import com.quantisheet.quanticam.ui.Red
import com.quantisheet.quanticam.ui.RedBottom
import com.quantisheet.quanticam.ui.RedTop
import com.quantisheet.quanticam.ui.Type
import com.quantisheet.quanticam.upload.AutoUpload

class MainActivity : ComponentActivity() {
    private var cameraOk by mutableStateOf(false)
    private var micOk by mutableStateOf(false)
    private var askedOnce = false
    private var turn by mutableFloatStateOf(0f)
    internal var engine: CameraEngine? = null

    private val askWhere = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Where.follow(this, Prefs.stamp.location) }

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh(); askedOnce = true }

    private val orientation by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(deg: Int) {
                if (deg == ORIENTATION_UNKNOWN) return
                val r = when (deg) { in 45..134 -> Surface.ROTATION_270; in 135..224 -> Surface.ROTATION_180; in 225..314 -> Surface.ROTATION_90; else -> Surface.ROTATION_0 }
                engine?.held(r)
                // Icons turn upright, the short way round.
                val target = when (r) { Surface.ROTATION_90 -> 90f; Surface.ROTATION_180 -> 180f; Surface.ROTATION_270 -> -90f; else -> 0f }
                turn = target
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app is always dark, whatever the phone's theme, so the bars are too.
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        AutoUpload.init(this)
        ResourcesCompat.getFont(this, R.font.inter_semibold)?.let { StampPainter.typeface = it }
        refresh()
        setContent {
            QuantiTheme {
                if (cameraOk) {
                    val e = engine ?: CameraEngine(this, PreviewView(this).apply {
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }).also { engine = it; it.start(this) }
                    CameraScreen(e, turn, micOk, askMic = { ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }, askLocation = ::askLocation, open = ::open)
                } else Welcome()
            }
        }
        if (!cameraOk) ask.launch(needed())
    }

    override fun onResume() { super.onResume(); refresh(); AutoUpload.kick(); if (orientation.canDetectOrientation()) orientation.enable(); Where.follow(this, Prefs.stamp.on && Prefs.stamp.location) }
    override fun onPause() { super.onPause(); orientation.disable(); engine?.stopVideo(); Where.stop() }

    private fun askLocation() {
        if (Where.allowed(this)) Where.follow(this, true)
        else askWhere.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    override fun onDestroy() { super.onDestroy(); engine?.close() }

    /** What to ask for: camera and microphone, plus storage on Android 8.1 and 9. */
    private fun needed() = buildList {
        add(Manifest.permission.CAMERA); add(Manifest.permission.RECORD_AUDIO)
        if (CameraEngine.LEGACY) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }.toTypedArray()

    private fun refresh() {
        cameraOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            (!CameraEngine.LEGACY || ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
        micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        android.util.Log.i(CameraEngine.TAG, "permissions: camera and storage $cameraOk, microphone $micOk")
    }

    private fun open(uri: Uri, video: Boolean) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, if (video) "video/*" else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(i) } catch (_: Exception) { engine?.problem = "No app here can open it. It's in your gallery." }
    }

    @androidx.compose.runtime.Composable
    private fun Welcome() {
        Box(Modifier.fillMaxSize().background(P.page).padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)).background(Brush.verticalGradient(listOf(RedTop, RedBottom))), contentAlignment = Alignment.Center) {
                    Icon(Glyph.Camera, null, Modifier.size(44.dp), tint = Color.White)
                }
                Spacer(Modifier.height(22.dp))
                Text("QuantiCam", style = Type.title, color = P.ink)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (CameraEngine.LEGACY) "Photos and videos with the date and time on them. QuantiCam needs the camera, storage to save into your gallery, and the microphone for sound in videos." else "Photos and videos with the date and time on them. QuantiCam needs the camera, and the microphone for sound in videos.",
                    style = Type.callout, color = P.soft, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 340.dp),
                )
                Spacer(Modifier.height(28.dp))
                Box(
                    Modifier.testTag("allow").clip(CircleShape).background(Brush.verticalGradient(listOf(RedTop, RedBottom))).border(BorderStroke(0.75.dp, Color.White.copy(alpha = 0.2f)), CircleShape)
                        .clickable(role = Role.Button) {
                            if (askedOnce && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))
                                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                            else ask.launch(needed())
                        }.padding(horizontal = 28.dp, vertical = 14.dp),
                ) { Text("Allow camera", style = Type.headline, color = Color.White) }
            }
        }
    }
}

@Suppress("unused") private val keepRed = Red
