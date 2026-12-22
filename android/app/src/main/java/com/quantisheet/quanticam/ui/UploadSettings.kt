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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quantisheet.quanticam.upload.AutoUpload
import com.quantisheet.quanticam.upload.Cloud
import com.quantisheet.quanticam.upload.Folder
import com.quantisheet.quanticam.upload.QuantiLink
import com.quantisheet.quanticam.upload.Status
import com.quantisheet.quanticam.upload.UploadProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Auto-upload part of Settings. Signed out it is one row; signed in it shows the folder, Wi-Fi and what is waiting. */
@Composable
fun UploadSection(pickFolder: () -> Unit, connect: () -> Unit, send: () -> Unit) {
    val ctx = LocalContext.current
    val u = AutoUpload
    SectionLabel("Auto-upload")
    Group {
        val who = u.account
        if (who == null) {
            if (u.dropboxOffered) {
                LinkRow("Dropbox", if (u.signingIn) "Signing in…" else "Sign in and pick a folder", Glyph.CloudUp, Modifier.testTag("upload-sign-in"), enabled = !u.signingIn) { u.signIn(ctx) }
                Hairline(48.dp)
            }
            LinkRow("QuantiLink", "Connect with an access key", Glyph.Link, Modifier.testTag("upload-quantilink"), enabled = !u.signingIn, onClick = connect)
        } else {
            ToggleRow("Upload every photo", u.on, Modifier.testTag("upload-on"), words = "To ${u.cloud.label}, in the background", icon = Glyph.CloudUp) { u.turn(it) }
            Hairline(48.dp)
            LinkRow("Folder", u.where ?: "Choose a folder", Glyph.Folder, Modifier.testTag("upload-folder"), onClick = pickFolder)
            Hairline(48.dp)
            if (u.cloud == Cloud.Dropbox) {
                ToggleRow("Folder for each note", u.byNote, Modifier.testTag("upload-by-note"), words = "Each job or site gets its own", icon = Glyph.Note) { u.byNote(it) }
                Hairline(48.dp)
            }
            LinkRow("Upload photos", "Pick ones you took earlier", Glyph.Photos, Modifier.testTag("upload-photos"), onClick = send)
            Hairline(48.dp)
            ToggleRow("Wi-Fi only", u.wifiOnly, words = if (u.wifiOnly) "Photos wait until you're on Wi-Fi" else "Uses mobile data too", icon = Glyph.Wifi) { u.wifiOnly(it) }
            Hairline(48.dp)
            Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(who, style = Type.footnote, color = P.soft, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("Sign out", style = Type.callout, color = P.ink, modifier = Modifier.testTag("upload-sign-out").clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { u.signOut() }.padding(horizontal = 10.dp, vertical = 9.dp))
            }
        }
    }
    val problem = u.problem
    val words = when {
        u.account == null -> problem ?: "Every photo you take also goes to a folder you pick, in the background."
        u.on || u.sentByHand || u.waiting > 0 || problem != null -> u.status.words
        else -> null
    }
    if (words != null) Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(words, style = Type.footnote, color = if (problem != null) P.amber else P.soft, modifier = Modifier.weight(1f).testTag("upload-status"))
        if (u.signInNeeded) TextAction(if (u.cloud == Cloud.QuantiLink) "Connect" else "Sign in") { if (u.cloud == Cloud.QuantiLink) connect() else u.signIn(ctx) }
        else if (u.canRetry) TextAction("Try again", Modifier.testTag("upload-retry")) { u.retry() }
    }
}

@Composable
private fun TextAction(words: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Text(words, style = Type.footnote.copy(fontWeight = FontWeight.SemiBold), color = P.ink, maxLines = 1, modifier = modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp))

/**
 * One line on the camera: how uploads are going, and where the photos go. Pressing it opens Settings. When the photo just
 * taken isn't going by itself, it offers to send it and shows where to.
 */
@Composable
fun UploadLine(modifier: Modifier = Modifier, settings: () -> Unit) {
    val u = AutoUpload
    if (!u.showing) return
    val s = u.status
    val offer = u.offersLast
    val trouble = s.kind == Status.Kind.Trouble
    Row(
        modifier.testTag("upload-line").widthIn(max = 460.dp).fillMaxWidth().heightIn(min = 34.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = "Open settings", onClick = settings).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (s.kind == Status.Kind.Done && !offer) Glyph.Check else Glyph.CloudUp, null, Modifier.size(15.dp), tint = if (trouble) P.amber else P.ink)
        if (offer) {
            Text(u.where.orEmpty(), style = Type.footnote, color = P.soft, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f).testTag("upload-line-where").padding(start = 7.dp, end = 8.dp))
            TextAction("Upload last photo", Modifier.testTag("upload-line-last")) { u.sendByHand(listOfNotNull(u.unsent)) }
        } else Text(
            s.words, style = Type.footnote.copy(fontWeight = FontWeight.SemiBold), color = if (trouble) P.amber else P.ink, maxLines = if (trouble) 2 else 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("upload-line-status").then(if (trouble) Modifier.weight(1f) else Modifier).padding(start = 7.dp, end = 12.dp),
        )
        when {
            offer -> Unit
            u.signInNeeded -> TextAction("Fix", onClick = settings)
            u.canRetry -> { if (!trouble) Spacer(Modifier.weight(1f)); TextAction("Try again", Modifier.testTag("upload-line-retry")) { u.retry() } }
            !trouble -> Text(u.where.orEmpty(), style = Type.footnote, color = P.soft, maxLines = 1, overflow = TextOverflow.StartEllipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f).testTag("upload-line-where"))
        }
    }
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

/** Puts the keyboard away. Closing a screen doesn't always do it, which would leave the keyboard over the camera. */
@Composable
private fun keyboardAway(): () -> Unit {
    val focus = LocalFocusManager.current; val keyboard = LocalSoftwareKeyboardController.current
    return { focus.clearFocus(); keyboard?.hide() }
}

/** Slides in over Settings to walk through the folders and pick one. */
@Composable
fun FolderPicker(open: Boolean, onClose: () -> Unit) {
    AnimatedVisibility(open, enter = slideInHorizontally(tween(280)) { it } + fadeIn(), exit = slideOutHorizontally(tween(240)) { it } + fadeOut()) { PickerBody(onClose) }
}

@Composable
private fun PickerBody(onClose: () -> Unit) {
    val quantiLink = AutoUpload.cloud == Cloud.QuantiLink
    val trail = remember { mutableStateListOf(Folder(AutoUpload.cloud.label, "")) }
    val here = trail.last()
    // QuantiLink's top level only lists its shared folders; files go inside one of them.
    val inside = !quantiLink || trail.size > 1
    // QuantiLink's paths are ids, so the folder is written out as the names walked through.
    fun picked() = if (quantiLink) here.copy(shown = trail.drop(1).joinToString(" / ") { it.name }) else here
    var list by remember { mutableStateOf<List<Folder>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val away = keyboardAway()
    fun back() { away(); when { naming -> naming = false; trail.size > 1 -> trail.removeAt(trail.lastIndex); else -> onClose() } }
    BackHandler(onBack = ::back)

    LaunchedEffect(here, tries) {
        list = null; problem = null
        try { list = withContext(Dispatchers.IO) { AutoUpload.service.folders(here.path) } } catch (e: UploadProblem) { problem = e.message }
    }

    Column(Modifier.testTag("folder-picker").fillMaxSize().background(P.card).navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallRound(Glyph.Back, "Back", Modifier.testTag("folder-back"), onClick = ::back)
            Text(here.name, style = Type.headline, color = P.ink, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            SmallRound(Glyph.Plus, "New folder", Modifier.testTag("folder-new").alpha(if (inside) 1f else 0f), enabled = inside && list != null) { naming = true }
        }
        Hairline(0.dp)

        if (naming) NewFolder { name ->
            away()
            scope.launch {
                try {
                    val made = withContext(Dispatchers.IO) { AutoUpload.service.createFolder(here.path, name) }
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
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { away(); naming = false; trail += f }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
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
        val ready = list != null && inside
        Box(
            Modifier.testTag("folder-use").padding(horizontal = 18.dp, vertical = 14.dp).fillMaxWidth().alpha(if (ready) 1f else 0.4f).clip(RoundedCornerShape(14.dp))
                .background(Brush.verticalGradient(listOf(RedTop, RedBottom))).border(BorderStroke(0.75.dp, Color.White.copy(alpha = 0.2f)), RoundedCornerShape(14.dp))
                .clickable(enabled = ready, role = Role.Button) { away(); AutoUpload.pick(picked()); onClose() }.padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) { Text(if (inside) "Upload to ${here.name}" else "Pick a folder", style = Type.headline, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp)) }
    }
}

/** Slides in over Settings to connect QuantiLink with an access key. */
@Composable
fun QuantiLinkConnect(open: Boolean, onClose: () -> Unit) {
    AnimatedVisibility(open, enter = slideInHorizontally(tween(280)) { it } + fadeIn(), exit = slideOutHorizontally(tween(240)) { it } + fadeOut()) { ConnectBody(onClose) }
}

@Composable
private fun ConnectBody(onClose: () -> Unit) {
    var address by remember { mutableStateOf(QuantiLink.HOME.removePrefix("https://")) }
    var key by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val busy = AutoUpload.signingIn
    val ready = !busy && key.isNotBlank() && address.isNotBlank()
    val away = keyboardAway()
    fun close() { away(); onClose() }
    fun connect() { if (ready) { away(); problem = null; AutoUpload.connectQuantiLink(address, key) { p -> if (p == null) close() else problem = p } } }
    BackHandler(onBack = ::close)
    Column(Modifier.testTag("quantilink-connect").fillMaxSize().background(P.card).navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallRound(Glyph.Back, "Back", onClick = ::close)
            Text("Connect QuantiLink", style = Type.headline, color = P.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(36.dp))
        }
        Hairline(0.dp)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            SectionLabel("Access key")
            Field(key, "Paste your key", Modifier.testTag("quantilink-key"), secret = true, onDone = ::connect) { key = it.take(200) }
            Text(
                "In QuantiLink on the web, choose your name, Account settings, then Desktop sync. Create a key named QuantiCam and copy it. You can disconnect it there at any time.",
                style = Type.footnote, color = P.soft, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp),
            )
            SectionLabel("Address")
            Field(address, "consensusportal.com", Modifier.testTag("quantilink-address"), onDone = ::connect) { address = it.take(200) }
            problem?.let { Text(it, style = Type.footnote, color = P.amber, modifier = Modifier.testTag("quantilink-problem").padding(start = 6.dp, end = 6.dp, top = 14.dp)) }
        }
        Hairline(0.dp)
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier.testTag("quantilink-go").padding(horizontal = 18.dp, vertical = 14.dp).fillMaxWidth().alpha(if (ready) 1f else 0.4f).clip(shape)
                .background(Brush.verticalGradient(listOf(RedTop, RedBottom))).border(BorderStroke(0.75.dp, Color.White.copy(alpha = 0.2f)), shape)
                .clickable(enabled = ready, role = Role.Button) { connect() }.padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) { Text(if (busy) "Connecting…" else "Connect", style = Type.headline, color = Color.White) }
    }
}

@Composable
private fun Field(text: String, hint: String, modifier: Modifier, secret: Boolean = false, onDone: () -> Unit, onChange: (String) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(P.raised).border(BorderStroke(0.75.dp, P.hairline), shape).padding(horizontal = 16.dp, vertical = 14.dp)) {
        if (text.isEmpty()) Text(hint, style = Type.body, color = P.faint)
        BasicTextField(
            text, onChange, modifier.fillMaxWidth(), singleLine = true, textStyle = Type.body.copy(color = P.ink), cursorBrush = SolidColor(Red),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() }),
        )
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
internal fun SmallRound(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.size(36.dp).clip(CircleShape).background(P.fill).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(18.dp), tint = P.ink)
    }
}

/** A small mark on the last-photo picture while photos are waiting, amber when something needs fixing. */
@Composable
fun UploadBadge(modifier: Modifier = Modifier) {
    val trouble = AutoUpload.account != null && AutoUpload.problem != null
    AnimatedVisibility(AutoUpload.waiting > 0 || trouble, modifier, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.testTag("upload-badge").size(22.dp).clip(CircleShape).background(P.raised).border(BorderStroke(0.75.dp, P.hairline), CircleShape)
                .semantics { contentDescription = if (trouble) "Upload needs attention" else "Uploading" },
            contentAlignment = Alignment.Center,
        ) { Icon(Glyph.CloudUp, null, Modifier.size(14.dp), tint = if (trouble) P.amber else P.ink) }
    }
}
