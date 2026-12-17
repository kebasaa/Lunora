package io.github.kebasaa.lunora.core.weather

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/** Opt-in night weather (06 §7.3, Lunora): a keyless public forecast API, the same 9 categories as the reference. */
object Weather {
    enum class Type { CLEAR, FAIR, PARTLY_CLOUDY, CLOUDY, FOG, RAIN_SHOWERS, RAIN, SNOW, THUNDER }

    data class Sample(val timeMs: Long, val type: Type, val temperatureC: Double, val pressureKPa: Double) {
        fun json(): JsonObject = buildJsonObject {
            put("type", type.name.lowercase()); put("temperatureC", temperatureC); put("pressureKPa", pressureKPa); put("timeMs", timeMs)
        }
    }

    /** WMO weather interpretation code (as used by Open-Meteo) → category. */
    fun category(wmo: Int): Type = when (wmo) {
        0 -> Type.CLEAR
        1 -> Type.FAIR
        2 -> Type.PARTLY_CLOUDY
        3 -> Type.CLOUDY
        45, 48 -> Type.FOG
        80, 81, 82 -> Type.RAIN_SHOWERS
        in 51..67 -> Type.RAIN
        in 71..77, 85, 86 -> Type.SNOW
        95, 96, 99 -> Type.THUNDER
        else -> Type.CLOUDY
    }

    /** Coarse position only (~1 km), so the request never carries a precise location. */
    fun coarse(x: Double) = round(x * 100) / 100

    fun url(lat: Double, lon: Double): String = String.format(
        Locale.ROOT,
        "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&hourly=temperature_2m,pressure_msl,weather_code" +
            "&past_days=2&forecast_days=1&timeformat=unixtime&timezone=GMT",
        coarse(lat), coarse(lon),
    )

    /** Parses an hourly response and picks the hour nearest to [atMs]. */
    fun pick(body: String, atMs: Long): Sample? = runCatching {
        val h = Json.parseToJsonElement(body).jsonObject["hourly"]!!.jsonObject
        val times = h["time"]!!.jsonArray.map { it.jsonPrimitive.long * 1000 }
        val i = times.indices.minByOrNull { abs(times[it] - atMs) } ?: return null
        if (abs(times[i] - atMs) > 2 * 3_600_000) return null
        Sample(
            times[i], category(h["weather_code"]!!.jsonArray[i].jsonPrimitive.int),
            h["temperature_2m"]!!.jsonArray[i].jsonPrimitive.double,
            h["pressure_msl"]!!.jsonArray[i].jsonPrimitive.double / 10.0,
        )
    }.getOrNull()

    /** "night" = middle of the night, "morning" = wake-up; stored as the session's weather JSON. */
    fun forNight(body: String, startMs: Long, endMs: Long): JsonObject? {
        val night = pick(body, (startMs + endMs) / 2)
        val morning = pick(body, endMs)
        if (night == null && morning == null) return null
        return buildJsonObject {
            night?.let { put("night", it.json()) }
            morning?.let { put("morning", it.json()) }
            put("source", "open-meteo.com")
        }
    }
}
