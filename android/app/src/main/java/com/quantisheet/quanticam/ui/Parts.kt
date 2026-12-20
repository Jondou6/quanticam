package com.quantisheet.quanticam.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Presses sink a little, with a spring. */
@Composable
fun Modifier.press(source: MutableInteractionSource): Modifier {
    val down by source.collectIsPressedAsState()
    val k by animateFloatAsState(if (down) 0.92f else 1f, spring(dampingRatio = 0.6f, stiffness = 700f), label = "press")
    return this.scale(k)
}

/** A round glass button over the camera, with a name for screen readers. The icon turns with the phone. */
@Composable
fun Round(icon: ImageVector, label: String, modifier: Modifier = Modifier, turn: Float = 0f, tint: Color = P.ink, size: Dp = 44.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val haptic = LocalHapticFeedback.current
    Box(
        modifier.press(src).size(size).clip(CircleShape).background(P.glass).border(BorderStroke(0.75.dp, P.hairline), CircleShape)
            .clickable(src, null, enabled = enabled, role = Role.Button) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() }
            .alpha(if (enabled) 1f else 0.35f).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size * 0.5f).rotate(turn), tint = tint) }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Type.caption, color = P.soft, modifier = modifier.padding(start = 6.dp, top = 22.dp, bottom = 8.dp))
}

/** A grouped list, as in iOS Settings but with QuantiClip's hairline edges. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(P.raised).border(BorderStroke(0.75.dp, P.hairline), shape), content = content)
}

@Composable
fun Hairline(start: Dp = 16.dp) { Box(Modifier.padding(start = start).fillMaxWidth().height(0.75.dp).background(P.hairline)) }

@Composable
fun ToggleRow(title: String, on: Boolean, modifier: Modifier = Modifier, words: String? = null, icon: ImageVector? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, role = Role.Switch) { onChange(!on) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = P.soft); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.body, color = P.ink)
            if (words != null) Text(words, style = Type.footnote, color = P.soft)
        }
        Switch(
            checked = on, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Red, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = P.fill, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** Equal-width choices in a sunken track; the chosen one is raised. */
@Composable
fun <T> Segmented(options: List<T>, chosen: T, label: (T) -> String, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val shape = RoundedCornerShape(11.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(Color(0xFF0E0E10)).border(BorderStroke(0.75.dp, P.hairline), shape).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEach { o ->
            val on = o == chosen
            val bg by animateColorAsState(if (on) Color(0xFF3A3A3C) else Color.Transparent, label = "seg")
            Box(
                Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp)).background(bg).clickable(role = Role.Tab) { onPick(o) },
                contentAlignment = Alignment.Center,
            ) { Text(label(o), style = Type.footnote.copy(fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal), color = if (on) P.ink else P.soft) }
        }
    }
}

/** A choice chip: hairline when off, filled when chosen. */
@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.clip(shape).background(if (on) Color(0xFF3A3A3C) else Color.Transparent)
            .border(BorderStroke(if (on) 1.dp else 0.75.dp, if (on) P.ink.copy(alpha = 0.55f) else P.hairline), shape)
            .clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    ) { Text(text, style = Type.mono.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal, fontSize = Type.footnote.fontSize), color = if (on) P.ink else P.soft) }
}
