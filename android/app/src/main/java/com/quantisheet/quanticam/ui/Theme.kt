package com.quantisheet.quanticam.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.quantisheet.quanticam.R

/** Quanti red, kept for recording, the main action and switches that are on. */
val Red = Color(0xFFD6302A)
val RedTop = Color(0xFFE8463E)
val RedBottom = Color(0xFFB81F1E)

/** A camera is dark in light and dark mode alike, as in QuantiClip's dark palette. */
object P {
    val page = Color.Black
    val card = Color(0xFF161618)
    val raised = Color(0xFF222225)
    val ink = Color(0xFFF5F5F7)
    val soft = Color(0xFF98989D)
    val faint = Color(0xFF636366)
    val hairline = Color(0x1FFFFFFF)
    val fill = Color(0x1AFFFFFF)
    val glass = Color(0x59000000)
    val amber = Color(0xFFFFB13B)
}

val Inter = FontFamily(Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_semibold, FontWeight.Bold))

/** The same tight scale as QuantiClip: 22 / 17 / 15 / 13 / 11. */
object Type {
    private val trim = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    val title = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.017).em, lineHeightStyle = trim)
    val headline = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.01).em, lineHeightStyle = trim)
    val body = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 24.sp, letterSpacing = (-0.01).em, lineHeightStyle = trim)
    val callout = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = (-0.005).em, lineHeightStyle = trim)
    val footnote = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, lineHeightStyle = trim)
    val caption = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 13.sp, letterSpacing = 0.06.em, lineHeightStyle = trim)
    val mono = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum", lineHeightStyle = trim)
}

@Composable
fun QuantiTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Red, onPrimary = Color.White, background = P.page, surface = P.card, onSurface = P.ink, onBackground = P.ink,
        surfaceVariant = P.raised, onSurfaceVariant = P.soft, outline = P.hairline, surfaceContainer = P.card, surfaceContainerHigh = P.card, surfaceContainerLow = P.card,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
