package io.github.kebasaa.lunora.weather

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.core.weather.Weather
import io.github.kebasaa.lunora.data.Settings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Opt-in weather for a night (06 §7.3). The coarse position is taken while the app is open at bedtime, so no
 * background location access is needed; the single request goes out after the night ends.
 */
object WeatherFetch {
    fun hasPermission(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Remembers the last coarse position (call from the foreground, e.g. when a night starts). */
    @Suppress("MissingPermission")
    fun rememberPosition(c: Context, s: Settings) {
        if (!s.weather || !hasPermission(c)) return
        val lm = c.getSystemService(LocationManager::class.java) ?: return
        val loc = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.time } ?: return
        s.lastLatLon = "%.2f,%.2f".format(Locale.ROOT, Weather.coarse(loc.latitude), Weather.coarse(loc.longitude))
    }

    /** Returns (weatherJson, locationJson) for the night, or null when off, offline or without a position. */
    fun fetch(c: Context, s: Settings, startMs: Long, endMs: Long): Pair<String, String?>? {
        if (!s.weather) return null
        val (lat, lon) = s.lastLatLon?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 } ?: return null
        val body = runCatching {
            val conn = URL(Weather.url(lat, lon)).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000; conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "Lunora (Android)")
            try { if (conn.responseCode == 200) conn.inputStream.bufferedReader().readText() else null } finally { conn.disconnect() }
        }.getOrNull() ?: return null
        val weather = Weather.forNight(body, startMs, endMs) ?: return null
        val place = city(c, lat, lon)
        val location = buildJsonObject {
            put("lat", lat); put("lon", lon)
            place?.let { (city, country) -> put("city", city); country?.let { put("country", it) } }
        }
        return weather.toString() to location.toString()
    }

    /** Locality → sub-locality → sub-admin → admin area (06 §7.3), only if the phone has a geocoder. */
    @Suppress("DEPRECATION")
    private fun city(c: Context, lat: Double, lon: Double): Pair<String, String?>? {
        if (!Geocoder.isPresent()) return null
        val a = runCatching { Geocoder(c).getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull() ?: return null
        val name = a.locality ?: a.subLocality ?: a.subAdminArea ?: a.adminArea ?: return null
        return name to a.countryName
    }
}
