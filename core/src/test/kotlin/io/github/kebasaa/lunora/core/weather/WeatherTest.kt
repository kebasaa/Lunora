package io.github.kebasaa.lunora.core.weather

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherTest {
    private val body = """
        {"hourly":{"time":[1700000000,1700003600,1700007200,1700010800],
         "temperature_2m":[5.0,4.5,4.0,3.5],"pressure_msl":[1013.2,1012.8,1012.0,1011.5],"weather_code":[0,3,61,95]}}
    """.trimIndent()

    @Test fun categories() {
        assertEquals(Weather.Type.CLEAR, Weather.category(0))
        assertEquals(Weather.Type.FOG, Weather.category(48))
        assertEquals(Weather.Type.RAIN, Weather.category(63))
        assertEquals(Weather.Type.RAIN_SHOWERS, Weather.category(81))
        assertEquals(Weather.Type.SNOW, Weather.category(75))
        assertEquals(Weather.Type.THUNDER, Weather.category(95))
    }

    @Test fun picksNearestHourAndConvertsPressure() {
        val s = Weather.pick(body, 1_700_003_900_000)!!
        assertEquals(Weather.Type.CLOUDY, s.type)
        assertEquals(4.5, s.temperatureC, 1e-9)
        assertEquals(101.28, s.pressureKPa, 1e-9)
        assertNull(Weather.pick(body, 1_700_000_000_000 + 10 * 3_600_000))
        assertNull(Weather.pick("not json", 0))
    }

    @Test fun nightJson() {
        val j = Weather.forNight(body, 1_700_000_000_000, 1_700_012_000_000)!!
        assertEquals("rain", j["night"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("thunder", j["morning"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun requestIsCoarse() {
        val u = Weather.url(47.376887, 8.541694)
        assertTrue(u, "latitude=47.38&longitude=8.54" in u)
    }
}
