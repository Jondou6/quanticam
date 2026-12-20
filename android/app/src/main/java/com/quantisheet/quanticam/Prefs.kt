package com.quantisheet.quanticam

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Flash(val label: String) { Off("Off"), Auto("Auto"), On("On") }
enum class Quality(val label: String) { HD("720p"), FHD("1080p"), UHD("4K") }
enum class Mode { Photo, Video }

/** Everything QuantiCam remembers between launches. Changes save straight away. */
object Prefs {
    private lateinit var sp: SharedPreferences

    var stamp by mutableStateOf(Stamp()); private set
    var mic by mutableStateOf(true); private set
    var grid by mutableStateOf(false); private set
    var flash by mutableStateOf(Flash.Off); private set
    var quality by mutableStateOf(Quality.FHD); private set
    var front by mutableStateOf(false); private set
    var mode by mutableStateOf(Mode.Photo); private set

    fun init(c: Context) {
        if (::sp.isInitialized) return
        sp = c.getSharedPreferences("quanticam", Context.MODE_PRIVATE)
        val d = Stamp()
        stamp = Stamp(
            on = sp.getBoolean("on", d.on), date = sp.getBoolean("date", d.date), time = sp.getBoolean("time", d.time),
            seconds = sp.getBoolean("seconds", d.seconds), weekday = sp.getBoolean("weekday", d.weekday), clock24 = sp.getBoolean("clock24", d.clock24),
            dateStyle = enumOr(sp.getString("dateStyle", null), d.dateStyle), spot = enumOr(sp.getString("spot", null), d.spot),
            look = enumOr(sp.getString("look", null), d.look), size = enumOr(sp.getString("size", null), d.size), note = sp.getString("note", d.note) ?: "",
            location = sp.getBoolean("location", d.location), address = sp.getBoolean("address", d.address), coords = sp.getBoolean("coords", d.coords),
        )
        mic = sp.getBoolean("mic", true); grid = sp.getBoolean("grid", false); front = sp.getBoolean("front", false)
        flash = enumOr(sp.getString("flash", null), Flash.Off); quality = enumOr(sp.getString("quality", null), Quality.FHD)
        mode = enumOr(sp.getString("mode", null), Mode.Photo)
    }

    fun stamp(s: Stamp) {
        stamp = s
        sp.edit().putBoolean("on", s.on).putBoolean("date", s.date).putBoolean("time", s.time).putBoolean("seconds", s.seconds)
            .putBoolean("weekday", s.weekday).putBoolean("clock24", s.clock24).putString("dateStyle", s.dateStyle.name).putString("spot", s.spot.name)
            .putString("look", s.look.name).putString("size", s.size.name).putString("note", s.note)
            .putBoolean("location", s.location).putBoolean("address", s.address).putBoolean("coords", s.coords).apply()
    }

    fun mic(v: Boolean) { mic = v; sp.edit().putBoolean("mic", v).apply() }
    fun grid(v: Boolean) { grid = v; sp.edit().putBoolean("grid", v).apply() }
    fun flash(v: Flash) { flash = v; sp.edit().putString("flash", v.name).apply() }
    fun quality(v: Quality) { quality = v; sp.edit().putString("quality", v.name).apply() }
    fun front(v: Boolean) { front = v; sp.edit().putBoolean("front", v).apply() }
    fun mode(v: Mode) { mode = v; sp.edit().putString("mode", v.name).apply() }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T = enumValues<T>().firstOrNull { it.name == name } ?: fallback
}
