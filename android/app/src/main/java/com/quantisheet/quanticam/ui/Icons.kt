package com.quantisheet.quanticam.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** QuantiCam's line icons, drawn like QuantiClip's: a 24 grid, 1.75 stroke, round ends. No emoji or stock icons. */
object Glyph {
    private fun icon(name: String, stroke: String, fill: String = "", width: Float = 1.75f) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        if (stroke.isNotEmpty()) addPath(addPathNodes(stroke), stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        if (fill.isNotEmpty()) addPath(addPathNodes(fill), fill = SolidColor(Color.Black))
    }.build()

    private const val BOLT = "M13.2 3.5L6 13.2h5.2l-1 7.3 7.3-9.8h-5.3z"
    val Flash = icon("flash on", BOLT)
    val FlashOff = icon("flash off", "$BOLT M4 4l16 16")
    val FlashAuto = icon("flash auto", "M11.2 3.5L4.5 12.6h4.8l-.9 6.9 6.8-9.2H10.3z", "M17.3 13.2h1.4l2.3 6.3h-1.4l-.5-1.4h-2.5l-.5 1.4h-1.4zM18 15l-.85 2.1h1.7z")
    val Flip = icon("switch camera", "M4 8.5A2.5 2.5 0 0 1 6.5 6h1.8l1.4-2h4.6l1.4 2h1.8A2.5 2.5 0 0 1 20 8.5V17a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17zM9 12.5a3 3 0 0 1 5.4-1.8M15 13.5a3 3 0 0 1-5.4 1.8M14.6 9v1.9h-1.9M9.4 17v-1.9h1.9")
    val Gear = icon("settings", "M12 9.25a2.75 2.75 0 1 0 0 5.5a2.75 2.75 0 1 0 0-5.5zM10.4 3.6h3.2l.5 2.3 1.6.9 2.2-.8 1.6 2.8-1.7 1.6v1.8l1.7 1.6-1.6 2.8-2.2-.8-1.6.9-.5 2.3h-3.2l-.5-2.3-1.6-.9-2.2.8-1.6-2.8 1.7-1.6v-1.8L4.5 8.8l1.6-2.8 2.2.8 1.6-.9z")
    val Clock = icon("stamp", "M12 3.75a8.25 8.25 0 1 0 0 16.5a8.25 8.25 0 1 0 0-16.5zM12 7.5V12l3 2")
    val Grid = icon("grid", "M9 4v16M15 4v16M4 9h16M4 15h16")
    val Mic = icon("microphone", "M12 3.5a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0v-5a3 3 0 0 0-3-3zM6.5 11a5.5 5.5 0 0 0 11 0M12 16.5v4M9 20.5h6")
    val MicOff = icon("microphone off", "M15 10V6.5a3 3 0 0 0-5.6-1.5M9 9v2.5a3 3 0 0 0 4.9 2.3M6.5 11a5.5 5.5 0 0 0 9 4.2M17.5 11c0 .6-.1 1.2-.3 1.7M12 16.5v4M9 20.5h6M4 4l16 16")
    val Close = icon("close", "M6.5 6.5l11 11M17.5 6.5l-11 11")
    val Camera = icon("camera", "M4 8.5A2.5 2.5 0 0 1 6.5 6h1.8l1.4-2h4.6l1.4 2h1.8A2.5 2.5 0 0 1 20 8.5V17a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17zM12 9.25a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7z")
    val Note = icon("note", "M5.5 7h13M5.5 12h13M5.5 17h8")
    val Pin = icon("location", "M12 20.5s-6-5.6-6-10.5a6 6 0 0 1 12 0c0 4.9-6 10.5-6 10.5zM12 7.75a2.25 2.25 0 1 0 0 4.5a2.25 2.25 0 1 0 0-4.5z")
    val Check = icon("check", "M5 12.5L10 17.5L19.5 7")
    val CloudUp = icon("upload", "M8 18.5H7a4 4 0 0 1-.6-7.95A5.75 5.75 0 0 1 17.5 9.8a4.4 4.4 0 0 1-.5 8.7h-1M12 20v-7.5M9.25 15L12 12.25 14.75 15")
    val Link = icon("link", "M10 14a4 4 0 0 0 5.7 0l3.1-3.1a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3.1 3.1a4 4 0 0 0 5.7 5.7l1-1")
    val Folder = icon("folder", "M3.75 8A2.25 2.25 0 0 1 6 5.75h3.2l2 2.25H18A2.25 2.25 0 0 1 20.25 10.25V16A2.25 2.25 0 0 1 18 18.25H6A2.25 2.25 0 0 1 3.75 16z")
    val Photos = icon("photos", "M8 4.75h9.25a2.5 2.5 0 0 1 2.5 2.5V16M6.25 7.75h7.5a2.25 2.25 0 0 1 2.25 2.25v7a2.25 2.25 0 0 1-2.25 2.25h-7.5A2.25 2.25 0 0 1 4 17v-7a2.25 2.25 0 0 1 2.25-2.25zM4.3 16.6l3.1-3.1 5.4 5.4M11.9 11.2v.01")
    val Wifi = icon("wifi", "M4 9.8a11.5 11.5 0 0 1 16 0M6.8 12.9a7.5 7.5 0 0 1 10.4 0M9.6 16a3.5 3.5 0 0 1 4.8 0M12 18.9v.01")
    val Next = icon("next", "M9.5 6l6 6-6 6")
    val Back = icon("back", "M14.5 6l-6 6 6 6")
    val Plus = icon("new", "M12 5.5v13M5.5 12h13")
    val Play = icon("play", "", "M9 7.2v9.6a.8.8 0 0 0 1.2.7l7.7-4.8a.8.8 0 0 0 0-1.4l-7.7-4.8A.8.8 0 0 0 9 7.2z")
}
