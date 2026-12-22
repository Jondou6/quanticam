package com.quantisheet.quanticam.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import com.quantisheet.quanticam.upload.AutoUpload
import com.quantisheet.quanticam.upload.Photo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Slides in over Settings to send photos taken earlier. It shows only QuantiCam's own photos, newest first. */
@Composable
fun PhotoPicker(open: Boolean, photos: () -> List<Photo>, onClose: () -> Unit) {
    AnimatedVisibility(open, enter = slideInHorizontally(tween(280)) { it } + fadeIn(), exit = slideOutHorizontally(tween(240)) { it } + fadeOut()) { PhotoPickerBody(photos, onClose) }
}

@Composable
private fun PhotoPickerBody(photos: () -> List<Photo>, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val list by produceState<List<Photo>?>(null) { value = withContext(Dispatchers.IO) { photos() } }
    var chosen by remember { mutableStateOf(emptySet<Photo>()) }

    Column(Modifier.testTag("photo-picker").fillMaxSize().background(P.card).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallRound(Glyph.Back, "Back", Modifier.testTag("photos-back"), onClick = onClose)
            Text("Upload photos", style = Type.headline, color = P.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            Spacer(Modifier.size(36.dp))
        }
        Hairline(0.dp)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val l = list
            when {
                l == null -> Text("Loading…", style = Type.callout, color = P.faint)
                l.isEmpty() -> Text("Photos you take with QuantiCam show up here.", style = Type.callout, color = P.faint, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 40.dp))
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { itemsIndexed(l, key = { _, p -> p.uri.toString() }) { i, p -> Tile(p, p in chosen, Modifier.testTag("photo-$i")) { chosen = if (it) chosen + p else chosen - p } } }
            }
        }
        Hairline(0.dp)
        val n = chosen.size; val shape = RoundedCornerShape(14.dp)
        Text("To ${AutoUpload.where.orEmpty()}", style = Type.footnote, color = P.soft, maxLines = 1, overflow = TextOverflow.StartEllipsis, textAlign = TextAlign.Center, modifier = Modifier.testTag("photos-where").fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp))
        Box(
            Modifier.testTag("photos-send").padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 14.dp).fillMaxWidth().alpha(if (n > 0) 1f else 0.4f).clip(shape)
                .background(Brush.verticalGradient(listOf(RedTop, RedBottom))).border(BorderStroke(0.75.dp, Color.White.copy(alpha = 0.2f)), shape)
                .clickable(enabled = n > 0, role = Role.Button) { AutoUpload.sendByHand(chosen.toList()); onClose() }.padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) { Text(when (n) { 0 -> "Pick photos"; 1 -> "Upload 1 photo"; else -> "Upload $n photos" }, style = Type.headline, color = Color.White) }
    }
}

@Composable
private fun Tile(p: Photo, on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, p.uri) { value = withContext(Dispatchers.IO) { thumbnail(ctx, p.uri, false) } }
    val shape = RoundedCornerShape(12.dp)
    val taken = remember(p) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.takenAt)) }
    Box(
        modifier.aspectRatio(1f).clip(shape).background(P.raised).toggleable(on, role = Role.Checkbox, onValueChange = onChange).semantics { contentDescription = "Photo from $taken" }
            .border(BorderStroke(if (on) 2.dp else 0.75.dp, if (on) P.ink else P.hairline), shape),
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (on) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
        Box(
            Modifier.align(Alignment.TopEnd).padding(7.dp).size(22.dp).clip(CircleShape).background(if (on) P.ink else P.glass).border(BorderStroke(1.dp, Color.White.copy(alpha = if (on) 1f else 0.7f)), CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (on) Icon(Glyph.Check, null, Modifier.size(14.dp), tint = Color.Black) }
    }
}
