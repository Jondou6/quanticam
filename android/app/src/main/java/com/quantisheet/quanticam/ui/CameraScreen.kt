package com.quantisheet.quanticam.ui

import android.graphics.Bitmap
import android.net.Uri
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.quantisheet.quanticam.CameraEngine
import com.quantisheet.quanticam.Flash
import com.quantisheet.quanticam.Mode
import com.quantisheet.quanticam.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun CameraScreen(engine: CameraEngine, turn: Float, micAllowed: Boolean, askMic: () -> Unit, askLocation: () -> Unit, open: (Uri, Boolean) -> Unit) {
    var settings by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val recording = engine.recordingNow
    val video = Prefs.mode == Mode.Video
    val iconTurn by animateFloatAsState(turn, tween(280), label = "turn")

    Box(Modifier.fillMaxSize().background(P.page)) {
        Column(Modifier.fillMaxSize()) {
            // Top bar: flash, the stamp switch (or the recording time), settings.
            Row(Modifier.statusBarsPadding().fillMaxWidth().height(60.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val flashIcon = when (Prefs.flash) { Flash.Off -> Glyph.FlashOff; Flash.Auto -> Glyph.FlashAuto; Flash.On -> Glyph.Flash }
                Round(flashIcon, if (video) "Light: ${Prefs.flash.label}" else "Flash: ${Prefs.flash.label}", Modifier.testTag("flash"), turn = iconTurn, tint = if (Prefs.flash == Flash.On) P.amber else P.ink) {
                    val next = if (video) (if (Prefs.flash == Flash.On) Flash.Off else Flash.On) else Flash.entries[(Prefs.flash.ordinal + 1) % Flash.entries.size]
                    Prefs.flash(next); engine.applyFlash()
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (recording) RecTime(engine.recordedMs) else StampChip(Prefs.stamp.on) { Prefs.stamp(Prefs.stamp.copy(on = !Prefs.stamp.on)) }
                }
                Round(Glyph.Gear, "Settings", Modifier.testTag("settings"), turn = iconTurn, enabled = !recording) { settings = true }
            }

            // Where photos go and whether they got there. Videos aren't uploaded, so it isn't shown for them.
            if (!video) UploadLine(Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp).padding(bottom = 4.dp)) { settings = true }

            // Viewfinder: 3:4 for photos, 9:16 for videos, exactly the shape that is saved.
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val shape = RoundedCornerShape(if (video) 0.dp else 14.dp)
                Box(
                    Modifier.aspectRatio(if (video) 9f / 16f else 3f / 4f).clip(shape).background(Color(0xFF0B0B0C))
                        .pointerInput(engine) { detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) engine.zoomBy(zoom) } }
                        .pointerInput(engine) { detectTapGestures { o -> engine.focus(o.x, o.y) } },
                ) {
                    AndroidView({ engine.view }, Modifier.fillMaxSize())
                    if (Prefs.grid) Grid()
                    Blink(engine.shots)
                    if (engine.zoom > 1.01f) Text(
                        String.format(Locale.US, "%.1f×", engine.zoom), style = Type.caption, color = P.amber,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).clip(CircleShape).background(P.glass).padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                Problem(engine.problem, Modifier.align(Alignment.TopCenter).padding(top = 12.dp)) { engine.problem = null }
            }

            // Modes, then the shutter row.
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 14.dp, bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModeTab("Photo", !video, !recording, Modifier.testTag("mode-photo")) { if (video) { Prefs.mode(Mode.Photo); engine.bind() } }
                    ModeTab("Video", video, !recording, Modifier.testTag("mode-video")) { if (!video) { Prefs.mode(Mode.Video); engine.bind() } }
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        Box {
                            Thumb(engine.last, engine.lastIsVideo, iconTurn, enabled = !recording, open = open)
                            UploadBadge(Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = (-7).dp))
                        }
                    }
                    Shutter(video, recording, engine.busy) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        when {
                            !video -> engine.takePhoto()
                            recording -> engine.stopVideo()
                            else -> { if (Prefs.mic && !micAllowed) askMic(); engine.startVideo(micAllowed) }
                        }
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        Round(Glyph.Flip, "Switch camera", Modifier.testTag("flip"), turn = iconTurn, size = 52.dp, enabled = !recording) { Prefs.front(!Prefs.front); engine.bind() }
                    }
                }
            }
        }
        SettingsSheet(settings, askLocation, photos = engine::photos, onClose = { settings = false; engine.bind() })
    }
}

@Composable
private fun StampChip(on: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) P.amber.copy(alpha = 0.16f) else P.glass, label = "chip")
    val fg = if (on) P.amber else P.soft
    Row(
        Modifier.testTag("stamp-chip").clip(CircleShape).background(bg).border(BorderStroke(0.75.dp, if (on) P.amber.copy(alpha = 0.4f) else P.hairline), CircleShape)
            .clickable(role = Role.Switch, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics { contentDescription = if (on) "Date stamp on" else "Date stamp off" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Glyph.Clock, null, Modifier.size(16.dp), tint = fg); Spacer(Modifier.width(7.dp))
        Text(if (on) "Stamp on" else "Stamp off", style = Type.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = fg)
    }
}

@Composable
private fun RecTime(ms: Long) {
    val t = rememberInfiniteTransition(label = "rec")
    val a by t.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot")
    val s = ms / 1000
    Row(Modifier.clip(RoundedCornerShape(8.dp)).background(Red).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White.copy(alpha = a))); Spacer(Modifier.width(7.dp))
        Text(String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60), style = Type.mono, color = Color.White, modifier = Modifier.testTag("rec-time"))
    }
}

@Composable
private fun ModeTab(text: String, on: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c by animateColorAsState(if (on) P.ink else P.soft, label = "mode")
    Column(modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text.uppercase(), style = Type.caption.copy(letterSpacing = androidx.compose.ui.unit.TextUnit(0.14f, androidx.compose.ui.unit.TextUnitType.Em)), color = c)
        Spacer(Modifier.height(5.dp))
        Box(Modifier.size(4.dp).clip(CircleShape).background(if (on) Red else Color.Transparent))
    }
}

/** White ring; a white disc for photos, a red disc for video that becomes a rounded square while recording. */
@Composable
private fun Shutter(video: Boolean, recording: Boolean, busy: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val inner by animateDpAsState(if (recording) 28.dp else 62.dp, label = "inner")
    val corner by animateDpAsState(if (recording) 7.dp else 31.dp, label = "corner")
    val fill by animateColorAsState(if (video) Red else Color.White, label = "fill")
    Box(
        Modifier.testTag("shutter").press(src).size(80.dp).border(4.dp, Color.White, CircleShape).padding(5.dp)
            .clip(CircleShape).clickable(src, null, enabled = !busy, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = when { !video -> "Take photo"; recording -> "Stop recording"; else -> "Record video" } },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(inner).clip(RoundedCornerShape(corner)).background(if (busy) fill.copy(alpha = 0.6f) else fill)) }
}

@Composable
private fun Thumb(uri: Uri?, isVideo: Boolean, turn: Float, enabled: Boolean, open: (Uri, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, uri) {
        value = if (uri == null) null else withContext(Dispatchers.IO) { thumbnail(ctx, uri, isVideo) }
    }
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.testTag("thumb").size(52.dp).rotate(turn).clip(shape).background(P.raised).border(BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)), shape)
            .clickable(enabled = enabled && uri != null, role = Role.Button) { uri?.let { open(it, isVideo) } }
            .semantics { contentDescription = "Last photo or video" },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (isVideo && bmp != null) Icon(Glyph.Play, null, Modifier.size(20.dp), tint = Color.White)
    }
}

@Composable
private fun Grid() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color.White.copy(alpha = 0.32f); val w = 0.75.dp.toPx()
        for (i in 1..2) {
            drawLine(c, Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), w)
            drawLine(c, Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), w)
        }
    }
}

/** The quick dark blink of a shutter. */
@Composable
private fun Blink(shots: Long) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(shots) { if (shots > 0) { a.snapTo(0.85f); a.animateTo(0f, tween(260)) } }
    if (a.value > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = a.value)))
}

@Composable
private fun Problem(text: String?, modifier: Modifier, clear: () -> Unit) {
    LaunchedEffect(text) { if (text != null) { delay(3500); clear() } }
    AnimatedVisibility(text != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            text ?: "", style = Type.footnote, color = P.ink,
            modifier = Modifier.offset(y = 0.dp).clip(CircleShape).background(Color(0xE6222225)).border(BorderStroke(0.75.dp, P.hairline), CircleShape).padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/** A small picture of a photo or a video's first frame. Works on Android 8.1 and later. */
internal fun thumbnail(ctx: Context, uri: Uri, video: Boolean): Bitmap? = try {
    if (video) MediaMetadataRetriever().run { try { setDataSource(ctx, uri); getFrameAtTime(0)?.let { Bitmap.createScaledBitmap(it, 240, 240 * it.height / it.width.coerceAtLeast(1), true) } } finally { release() } }
    else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 240) sample *= 2
        val raw = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        // The stamped photo is saved upright, so no EXIF turn is needed.
        raw
    }
} catch (e: Exception) { null }
