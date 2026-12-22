package com.quantisheet.quanticam.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.quantisheet.quanticam.DateStyle
import com.quantisheet.quanticam.Look
import com.quantisheet.quanticam.Prefs
import com.quantisheet.quanticam.Quality
import com.quantisheet.quanticam.Size
import com.quantisheet.quanticam.Spot
import com.quantisheet.quanticam.Stamp
import com.quantisheet.quanticam.StampPainter
import com.quantisheet.quanticam.Where
import com.quantisheet.quanticam.upload.Photo
import kotlinx.coroutines.delay
import java.util.Date

/** A sheet that slides up over the camera. Drawn in the same window, so Back and tests reach it directly. */
@Composable
fun SettingsSheet(open: Boolean, askLocation: () -> Unit, photos: () -> List<Photo>, onClose: () -> Unit) {
    BackHandler(open, onClose)
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null, onClick = onClose))
        }
        AnimatedVisibility(
            open, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it }, exit = slideOutVertically(tween(260)) { it },
        ) {
            val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            Column(
                Modifier.statusBarsPadding().padding(top = 24.dp).fillMaxSize().clip(shape).background(P.card).border(BorderStroke(0.75.dp, P.hairline), shape)
                    // Keeps taps off the camera behind. Not clickable(), which would make a screen reader read the whole sheet as one button.
                    .pointerInput(Unit) { detectTapGestures {} },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Android 8 always gives focus to the first thing that takes it. Without this that is the note, and its keyboard
                // would open by itself whenever the folder or connect screen closes.
                Box(Modifier.focusTarget().padding(top = 10.dp, bottom = 4.dp).size(36.dp, 5.dp).clip(CircleShape).background(P.faint))
                var picking by remember { mutableStateOf(false) }
                var connecting by remember { mutableStateOf(false) }
                var sending by remember { mutableStateOf(false) }
                Box {
                    SettingsBody(askLocation, pickFolder = { picking = true }, connect = { connecting = true }, send = { sending = true }, onClose)
                    FolderPicker(picking) { picking = false }
                    QuantiLinkConnect(connecting) { connecting = false }
                    PhotoPicker(sending, photos) { sending = false }
                }
            }
        }
    }
}

@Composable
private fun SettingsBody(askLocation: () -> Unit, pickFolder: () -> Unit, connect: () -> Unit, send: () -> Unit, onClose: () -> Unit) {
    run {
        val s = Prefs.stamp
        fun set(f: (Stamp) -> Stamp) = Prefs.stamp(f(Prefs.stamp))
        Column(Modifier.testTag("settings-sheet").fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", style = Type.title, color = P.ink, modifier = Modifier.weight(1f))
                Box(Modifier.testTag("done").size(32.dp).clip(CircleShape).background(P.fill).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = "Done" }, contentAlignment = Alignment.Center) {
                    Icon(Glyph.Close, null, Modifier.size(16.dp), tint = P.soft)
                }
            }

            StampPreview(s)

            SectionLabel("Date and time stamp")
            Group {
                ToggleRow("Stamp photos and videos", s.on, Modifier.testTag("stamp-on"), icon = Glyph.Clock) { v -> set { it.copy(on = v) } }
                Hairline(48.dp)
                ToggleRow("Date", s.date, enabled = s.on) { v -> set { it.copy(date = v) } }
                Hairline()
                ToggleRow("Day of the week", s.weekday, enabled = s.on && s.date) { v -> set { it.copy(weekday = v) } }
                Hairline()
                ToggleRow("Time", s.time, enabled = s.on) { v -> set { it.copy(time = v) } }
                Hairline()
                ToggleRow("Seconds", s.seconds, enabled = s.on && s.time) { v -> set { it.copy(seconds = v) } }
                Hairline()
                ToggleRow("24-hour clock", s.clock24, enabled = s.on && s.time) { v -> set { it.copy(clock24 = v) } }
            }

            SectionLabel("Location")
            Group {
                ToggleRow("Stamp the location", s.location, Modifier.testTag("location"), words = placeWords(s.location), icon = Glyph.Pin, enabled = s.on) { v ->
                    set { it.copy(location = v) }; if (v) askLocation() else Where.stop()
                }
                Hairline(48.dp)
                ToggleRow("Street address", s.address, enabled = s.on && s.location) { v -> set { it.copy(address = v) } }
                Hairline()
                ToggleRow("GPS coordinates", s.coords, enabled = s.on && s.location) { v -> set { it.copy(coords = v) } }
            }

            SectionLabel("Date format")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateStyle.entries.forEach { d -> Chip(d.sample, s.dateStyle == d) { set { it.copy(dateStyle = d) } } }
            }

            SectionLabel("Position")
            SpotPicker(s.spot) { p -> set { it.copy(spot = p) } }

            SectionLabel("Look")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Look.entries.forEach { l -> LookTile(l, s, s.look == l, Modifier.weight(1f)) { set { it.copy(look = l) } } }
            }

            SectionLabel("Text size")
            Segmented(Size.entries, s.size, { it.label }) { z -> set { it.copy(size = z) } }

            SectionLabel("Note")
            NoteField(s.note) { t -> set { it.copy(note = t.take(60)) } }
            Text("A line above the date, such as a job, site or name.", style = Type.footnote, color = P.soft, modifier = Modifier.padding(start = 6.dp, top = 8.dp))

            UploadSection(pickFolder, connect, send)

            SectionLabel("Camera")
            Group {
                ToggleRow("Microphone", Prefs.mic, words = "Records sound with videos", icon = if (Prefs.mic) Glyph.Mic else Glyph.MicOff) { Prefs.mic(it) }
                Hairline(48.dp)
                ToggleRow("Grid", Prefs.grid, icon = Glyph.Grid) { Prefs.grid(it) }
            }
            SectionLabel("Video quality")
            Segmented(Quality.entries, Prefs.quality, { it.label }) { Prefs.quality(it) }

            Text(
                "Photos are saved to Pictures/QuantiCam and videos to Movies/QuantiCam, so they appear in Google Photos and your gallery. " +
                    "Nothing is uploaded unless you sign in under Auto-upload, and then only photos, straight to the folder shown there.",
                style = Type.footnote, color = P.faint, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 22.dp),
            )
        }
    }
}

@Composable
private fun placeWords(on: Boolean): String {
    if (!on) return "Off"
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val p = Where.known
    return when {
        !Where.allowed(ctx) -> "Allow location for QuantiCam to use this"
        p == null -> "Finding your location…"
        else -> p.address ?: p.coordinates()
    }
}

/** A sample picture with the stamp exactly as it will be drawn, ticking each second. */
@Composable
private fun StampPreview(s: Stamp) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000 - System.currentTimeMillis() % 1000); now = System.currentTimeMillis() } }
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(shape).border(BorderStroke(0.75.dp, P.hairline), shape)) {
        Scene()
        Canvas(Modifier.fillMaxSize().testTag("stamp-preview")) {
            val lines = s.lines(Date(now), Where.known)
            drawIntoCanvas { StampPainter.draw(it.nativeCanvas, size.width, size.height, lines, s) }
        }
        if (!s.on) Text("Stamp off", style = Type.footnote, color = P.soft, modifier = Modifier.align(Alignment.Center).clip(CircleShape).background(P.glass).padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/** A quiet dusk scene, drawn, so no photo ships in the app. */
@Composable
private fun Scene(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF1C2A44), Color(0xFF4A4D6E), Color(0xFFB0766A))))
        drawCircle(Color(0x55FFD9A8), radius = size.minDimension * 0.16f, center = androidx.compose.ui.geometry.Offset(size.width * 0.72f, size.height * 0.62f))
        val hills = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, size.height * 0.72f)
            cubicTo(size.width * 0.25f, size.height * 0.6f, size.width * 0.45f, size.height * 0.8f, size.width * 0.7f, size.height * 0.7f)
            cubicTo(size.width * 0.85f, size.height * 0.64f, size.width * 0.95f, size.height * 0.7f, size.width, size.height * 0.68f)
            lineTo(size.width, size.height); lineTo(0f, size.height); close()
        }
        drawPath(hills, Color(0xFF15161E))
    }
}

@Composable
private fun SpotPicker(spot: Spot, onPick: (Spot) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().height(132.dp).clip(shape).background(P.raised).border(BorderStroke(0.75.dp, P.hairline), shape).padding(8.dp)) {
        Column(Modifier.fillMaxSize()) {
            listOf(true, false).forEach { top ->
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Spot.entries.filter { it.top == top }.forEach { p ->
                        val on = p == spot
                        Box(
                            Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(10.dp)).clickable(role = Role.RadioButton) { onPick(p) }
                                .semantics { contentDescription = p.label }.padding(10.dp),
                            contentAlignment = when (p) {
                                Spot.TopLeft -> Alignment.TopStart; Spot.TopCenter -> Alignment.TopCenter; Spot.TopRight -> Alignment.TopEnd
                                Spot.BottomLeft -> Alignment.BottomStart; Spot.BottomCenter -> Alignment.BottomCenter; Spot.BottomRight -> Alignment.BottomEnd
                            },
                        ) {
                            Box(Modifier.size(if (on) 44.dp else 26.dp, 8.dp).clip(CircleShape).background(if (on) P.amber else P.fill))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LookTile(look: Look, s: Stamp, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.clickable(role = Role.RadioButton, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.35f).clip(shape).border(BorderStroke(if (on) 2.dp else 0.75.dp, if (on) P.ink else P.hairline), shape)) {
            Scene()
            Canvas(Modifier.fillMaxSize()) {
                val sample = s.copy(on = true, look = look, spot = Spot.BottomCenter, size = Size.Medium, note = "", date = false, time = true, seconds = false)
                drawIntoCanvas { StampPainter.draw(it.nativeCanvas, size.width, size.height, sample.lines(Date()), sample, scale = 3.4f) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(look.label, style = Type.footnote, color = if (on) P.ink else P.soft)
    }
}

@Composable
private fun NoteField(text: String, onChange: (String) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(P.raised).border(BorderStroke(0.75.dp, P.hairline), shape).padding(horizontal = 16.dp, vertical = 14.dp)) {
        if (text.isEmpty()) Text("Add a note", style = Type.body, color = P.faint)
        BasicTextField(
            text, onChange, Modifier.fillMaxWidth().testTag("note"), singleLine = true, textStyle = Type.body.copy(color = P.ink), cursorBrush = SolidColor(Red),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        )
    }
}
