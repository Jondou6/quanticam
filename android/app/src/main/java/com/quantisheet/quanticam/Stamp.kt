package com.quantisheet.quanticam

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Where a photo or video was taken. [address] is filled in when the phone can look it up. */
data class Place(val lat: Double, val lon: Double, val address: String? = null) {
    /** 37.42200° N, 122.08400° W */
    fun coordinates(locale: Locale = Locale.getDefault()): String =
        String.format(locale, "%.5f° %s, %.5f° %s", kotlin.math.abs(lat), if (lat >= 0) "N" else "S", kotlin.math.abs(lon), if (lon >= 0) "E" else "W")
}

/** How the date reads. The sample is what the settings show. */
enum class DateStyle(val sample: String, val pattern: String) {
    Written("Dec 20, 2026", "MMM d, yyyy"),
    US("12/20/2026", "MM/dd/yyyy"),
    Europe("20/12/2026", "dd/MM/yyyy"),
    ISO("2026-12-20", "yyyy-MM-dd"),
    Long("20 Dec 2026", "d MMM yyyy"),
}

enum class Spot(val label: String, val top: Boolean, val align: Int) {
    TopLeft("Top left", true, -1), TopCenter("Top", true, 0), TopRight("Top right", true, 1),
    BottomLeft("Bottom left", false, -1), BottomCenter("Bottom", false, 0), BottomRight("Bottom right", false, 1),
}

/** Film: the amber of a film camera's date back. Clean: white with a soft shadow. Plate: white on a dark rounded plate. */
enum class Look(val label: String) { Film("Film"), Clean("Clean"), Plate("Plate") }

enum class Size(val label: String, val share: Float) { Small("S", 0.026f), Medium("M", 0.034f), Large("L", 0.044f) }

data class Stamp(
    val on: Boolean = true,
    val date: Boolean = true,
    val time: Boolean = true,
    val seconds: Boolean = true,
    val weekday: Boolean = false,
    val clock24: Boolean = false,
    val dateStyle: DateStyle = DateStyle.Written,
    val spot: Spot = Spot.BottomRight,
    val look: Look = Look.Film,
    val size: Size = Size.Medium,
    val note: String = "",
    val location: Boolean = false,
    val address: Boolean = true,
    val coords: Boolean = true,
) {
    /** The words on the picture, top line first. Empty when the stamp is off or says nothing. */
    fun lines(at: Date, place: Place? = null, locale: Locale = Locale.getDefault()): List<String> {
        if (!on) return emptyList()
        val parts = ArrayList<String>(2)
        if (date) parts += (if (weekday) SimpleDateFormat("EEE", locale).format(at) + ", " else "") + SimpleDateFormat(dateStyle.pattern, locale).format(at)
        if (time) {
            val p = when { clock24 && seconds -> "HH:mm:ss"; clock24 -> "HH:mm"; seconds -> "h:mm:ss a"; else -> "h:mm a" }
            parts += SimpleDateFormat(p, locale).format(at)
        }
        val out = ArrayList<String>(2)
        if (note.isNotBlank()) out += note.trim()
        if (location && place != null) {
            if (address && !place.address.isNullOrBlank()) out += place.address
            if (coords || place.address.isNullOrBlank() || !address) out += place.coordinates(locale)
        }
        if (parts.isNotEmpty()) out += parts.joinToString("   ")
        return out
    }
}

/** Draws a stamp the same way on photos, on every video frame and in the viewfinder. */
object StampPainter {
    var typeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    /** [w] x [h] is the upright picture; [scale] enlarges the text for small previews. */
    @Synchronized
    fun draw(c: Canvas, w: Float, h: Float, lines: List<String>, s: Stamp, scale: Float = 1f) {
        if (lines.isEmpty()) return
        val short = minOf(w, h)
        var fs = short * s.size.share * scale
        val margin = short * 0.045f
        text.typeface = typeface; text.textSize = fs; text.fontFeatureSettings = "tnum"; text.letterSpacing = if (s.look == Look.Film) 0.06f else 0.01f
        text.clearShadowLayer()
        when (s.look) {
            Look.Film -> { text.color = 0xFFFFB13B.toInt(); text.setShadowLayer(fs * 0.28f, 0f, 0f, 0xB3FF6A00.toInt()) }
            Look.Clean -> { text.color = 0xFFFFFFFF.toInt(); text.setShadowLayer(fs * 0.22f, 0f, fs * 0.06f, 0x99000000.toInt()) }
            Look.Plate -> text.color = 0xFFFFFFFF.toInt()
        }
        // A long line (a street address) shrinks the whole stamp so it fits inside the margins.
        val padGuess = if (s.look == Look.Plate) fs * 0.55f else 0f
        val room = w - 2 * margin - 2 * padGuess
        val widest = lines.maxOf { text.measureText(it) }
        if (widest > room && widest > 0f) { fs *= room / widest; text.textSize = fs }
        val lineH = fs * 1.3f
        val fm = text.fontMetrics
        val widths = lines.map { text.measureText(it) }
        val blockW = widths.max()
        val blockH = lineH * lines.size
        val pad = if (s.look == Look.Plate) fs * 0.55f else 0f
        val top = if (s.spot.top) margin + pad else h - margin - pad - blockH
        val left = when (s.spot.align) { -1 -> margin + pad; 0 -> (w - blockW) / 2f; else -> w - margin - pad - blockW }
        if (s.look == Look.Plate) {
            plate.color = 0x8C000000.toInt()
            box.set(left - pad, top - pad * 0.7f, left + blockW + pad, top + blockH + pad * 0.7f)
            c.drawRoundRect(box, fs * 0.45f, fs * 0.45f, plate)
        }
        lines.forEachIndexed { i, line ->
            val x = when (s.spot.align) { -1 -> left; 0 -> left + (blockW - widths[i]) / 2f; else -> left + blockW - widths[i] }
            val baseline = top + i * lineH + (lineH - (fm.descent - fm.ascent)) / 2f - fm.ascent
            c.drawText(line, x, baseline, text)
        }
    }
}
