package com.quantisheet.quanticam.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quantisheet.quanticam.upload.AutoUpload
import com.quantisheet.quanticam.upload.Folder
import com.quantisheet.quanticam.upload.UploadProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Auto-upload part of Settings. Signed out it is one row; signed in it shows the folder, Wi-Fi and what is waiting. */
@Composable
fun UploadSection(pickFolder: () -> Unit) {
    val ctx = LocalContext.current
    val u = AutoUpload
    SectionLabel("Auto-upload")
    Group {
        val who = u.account
        if (who == null) {
            LinkRow(if (u.signingIn) "Signing in to Dropbox…" else "Sign in to Dropbox", "Every photo you take also goes to a folder you pick", Glyph.CloudUp, Modifier.testTag("upload-sign-in"), enabled = !u.signingIn) { u.signIn(ctx) }
        } else {
            ToggleRow("Upload every photo", u.on, Modifier.testTag("upload-on"), words = "To Dropbox, in the background", icon = Glyph.CloudUp) { u.turn(it) }
            Hairline(48.dp)
            LinkRow("Folder", u.folder?.path?.ifEmpty { "All of Dropbox" } ?: "Choose a folder", Glyph.Folder, Modifier.testTag("upload-folder"), enabled = u.on, onClick = pickFolder)
            Hairline(48.dp)
            ToggleRow("Wi-Fi only", u.wifiOnly, words = if (u.wifiOnly) "Photos wait until you're on Wi-Fi" else "Uses mobile data too", icon = Glyph.Wifi, enabled = u.on) { u.wifiOnly(it) }
            Hairline(48.dp)
            Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(who, style = Type.footnote, color = P.soft, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("Sign out", style = Type.callout, color = P.ink, modifier = Modifier.testTag("upload-sign-out").clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { u.signOut() }.padding(horizontal = 10.dp, vertical = 9.dp))
            }
        }
    }
    val problem = u.problem
    val signInAgain = u.account != null && problem == com.quantisheet.quanticam.upload.Dropbox.SIGN_IN
    val words = problem ?: when {
        u.account == null -> null
        u.waiting == 1 -> "1 photo waiting to upload"
        u.waiting > 1 -> "${u.waiting} photos waiting to upload"
        u.on -> "Everything is uploaded"
        else -> null
    }
    if (words != null) Text(
        words, style = Type.footnote, color = if (problem != null) P.amber else P.soft,
        modifier = Modifier.testTag("upload-status").then(if (signInAgain) Modifier.clickable(role = Role.Button) { u.signIn(ctx) } else Modifier).padding(start = 6.dp, end = 6.dp, top = 8.dp),
    )
}

/** A row that leads somewhere, with a chevron. */
@Composable
private fun LinkRow(title: String, words: String?, icon: ImageVector, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = P.soft); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.body, color = P.ink)
            if (words != null) Text(words, style = Type.footnote, color = P.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Glyph.Next, null, Modifier.padding(start = 8.dp).size(16.dp), tint = P.faint)
    }
}

/** Slides in over Settings to walk through the folders and pick one. */
@Composable
fun FolderPicker(open: Boolean, onClose: () -> Unit) {
    AnimatedVisibility(open, enter = slideInHorizontally(tween(280)) { it } + fadeIn(), exit = slideOutHorizontally(tween(240)) { it } + fadeOut()) { PickerBody(onClose) }
}

@Composable
private fun PickerBody(onClose: () -> Unit) {
    val top = remember { Folder("Dropbox", "") }
    val trail = remember { mutableStateListOf(top) }
    val here = trail.last()
    var list by remember { mutableStateOf<List<Folder>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun back() { when { naming -> naming = false; trail.size > 1 -> trail.removeAt(trail.lastIndex); else -> onClose() } }
    BackHandler(onBack = ::back)

    LaunchedEffect(here, tries) {
        list = null; problem = null
        try { list = withContext(Dispatchers.IO) { AutoUpload.dropbox.folders(here.path) } } catch (e: UploadProblem) { problem = e.message }
    }

    Column(Modifier.testTag("folder-picker").fillMaxSize().background(P.card).navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallRound(Glyph.Back, "Back", Modifier.testTag("folder-back"), onClick = ::back)
            Text(here.name, style = Type.headline, color = P.ink, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            SmallRound(Glyph.Plus, "New folder", Modifier.testTag("folder-new")) { if (list != null) naming = true }
        }
        Hairline(0.dp)

        if (naming) NewFolder { name ->
            scope.launch {
                try {
                    val made = withContext(Dispatchers.IO) { AutoUpload.dropbox.createFolder(here.path, name) }
                    naming = false; trail += made
                } catch (e: UploadProblem) { naming = false; problem = e.message }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val l = list; val p = problem
            when {
                p != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(p, style = Type.callout, color = P.soft, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 40.dp))
                    Text("Try again", style = Type.headline, color = P.ink, modifier = Modifier.padding(top = 8.dp).clip(CircleShape).clickable(role = Role.Button) { tries++ }.padding(horizontal = 18.dp, vertical = 10.dp))
                }
                l == null -> Text("Loading…", style = Type.callout, color = P.faint)
                l.isEmpty() -> Text("No folders in here", style = Type.callout, color = P.faint)
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(l, key = { it.path }) { f ->
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { naming = false; trail += f }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Glyph.Folder, null, Modifier.size(20.dp), tint = P.soft)
                            Text(f.name, style = Type.body, color = P.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 14.dp))
                            Icon(Glyph.Next, null, Modifier.size(16.dp), tint = P.faint)
                        }
                        Hairline(54.dp)
                    }
                }
            }
        }

        Hairline(0.dp)
        val ready = list != null
        Box(
            Modifier.testTag("folder-use").padding(horizontal = 18.dp, vertical = 14.dp).fillMaxWidth().alpha(if (ready) 1f else 0.4f).clip(RoundedCornerShape(14.dp))
                .background(Brush.verticalGradient(listOf(RedTop, RedBottom))).border(BorderStroke(0.75.dp, Color.White.copy(alpha = 0.2f)), RoundedCornerShape(14.dp))
                .clickable(enabled = ready, role = Role.Button) { AutoUpload.folder(here); onClose() }.padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Upload to ${here.name}", style = Type.headline, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp)) }
    }
}

@Composable
private fun NewFolder(onMake: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun make() { val n = name.trim(); if (n.isNotEmpty()) onMake(n) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp).clip(shape).background(P.raised).border(BorderStroke(0.75.dp, P.hairline), shape).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (name.isEmpty()) Text("Folder name", style = Type.body, color = P.faint)
            BasicTextField(
                name, { name = it.replace("/", "").take(120) }, Modifier.fillMaxWidth().testTag("folder-name").focusRequester(focus), singleLine = true, textStyle = Type.body.copy(color = P.ink), cursorBrush = SolidColor(Red),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { make() }),
            )
        }
        Text("Create", style = Type.headline, color = if (name.isBlank()) P.faint else P.ink, modifier = Modifier.testTag("folder-create").clip(RoundedCornerShape(10.dp)).clickable(enabled = name.isNotBlank(), role = Role.Button) { make() }.padding(horizontal = 12.dp, vertical = 10.dp))
    }
}

@Composable
private fun SmallRound(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(36.dp).clip(CircleShape).background(P.fill).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(18.dp), tint = P.ink)
    }
}

/** A small mark on the last-photo picture while photos are waiting, amber when something needs fixing. */
@Composable
fun UploadBadge(modifier: Modifier = Modifier) {
    val trouble = AutoUpload.on && AutoUpload.problem != null
    AnimatedVisibility(AutoUpload.on && (AutoUpload.waiting > 0 || trouble), modifier, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.testTag("upload-badge").size(22.dp).clip(CircleShape).background(P.raised).border(BorderStroke(0.75.dp, P.hairline), CircleShape)
                .semantics { contentDescription = if (trouble) "Upload needs attention" else "Uploading" },
            contentAlignment = Alignment.Center,
        ) { Icon(Glyph.CloudUp, null, Modifier.size(14.dp), tint = if (trouble) P.amber else P.ink) }
    }
}
