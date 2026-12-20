package com.quantisheet.quanticam

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Where the phone is, for the location stamp. Uses Android's own location service (GPS and network), so no
 * Google Play services are needed, and looks up the street address with Android's Geocoder, which runs outside
 * the app: QuantiCam itself still has no internet access. Runs only while the location stamp is on.
 */
object Where : LocationListener {
    /** Read from the camera's drawing thread too. */
    @Volatile var place: Place? = null
        private set
    var known by mutableStateOf<Place?>(null); private set

    private var lm: LocationManager? = null
    private var ctx: Context? = null
    private var listening = false
    private var looked: Location? = null
    private val lookup = Executors.newSingleThreadExecutor()

    fun allowed(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Starts or stops following the phone to match the stamp setting. */
    @SuppressLint("MissingPermission")
    fun follow(c: Context, on: Boolean) {
        ctx = c.applicationContext
        if (!on || !allowed(c)) { stop(); return }
        if (listening) return
        val m = c.getSystemService(LocationManager::class.java) ?: return
        lm = m
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (m.isProviderEnabled(p)) {
                    m.getLastKnownLocation(p)?.let { onLocationChanged(it) }
                    m.requestLocationUpdates(p, 4000L, 5f, this, Looper.getMainLooper())
                }
            } catch (e: Exception) { Log.w(CameraEngine.TAG, "location $p", e) }
        }
        listening = true
    }

    fun stop() { if (listening) { try { lm?.removeUpdates(this) } catch (_: Exception) {} }; listening = false }

    override fun onLocationChanged(l: Location) {
        val keep = place?.address?.takeIf { looked != null && looked!!.distanceTo(l) < 40f }
        publish(Place(l.latitude, l.longitude, keep))
        if (keep == null && (looked == null || looked!!.distanceTo(l) >= 40f)) {
            looked = l
            val c = ctx ?: return
            lookup.execute {
                val a = try {
                    @Suppress("DEPRECATION")
                    if (Geocoder.isPresent()) Geocoder(c, Locale.getDefault()).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull() else null
                } catch (e: Exception) { Log.i(CameraEngine.TAG, "no address: ${e.message}"); null }
                val line = a?.let { listOfNotNull(listOfNotNull(it.subThoroughfare, it.thoroughfare).joinToString(" ").ifBlank { null }, it.locality ?: it.subAdminArea, it.adminArea).distinct().joinToString(", ") }
                if (!line.isNullOrBlank()) { val now = place; if (now != null) android.os.Handler(Looper.getMainLooper()).post { publish(now.copy(address = line)) } }
            }
        }
    }

    private fun publish(p: Place) { place = p; known = p }

    @Deprecated("Required on older Android") override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
}
