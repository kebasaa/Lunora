package io.github.kebasaa.lunora

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UsualWakeSettingsTest {
    private val c: Context get() = ApplicationProvider.getApplicationContext()
    private val alarms get() = c.getSystemService(AlarmManager::class.java)
    private val zone = ZoneId.of("Europe/Zurich")
    private val usual = mapOf(DayOfWeek.MONDAY to 360, DayOfWeek.TUESDAY to 390)

    /** 7 June 2026 is a Sunday. */
    private fun at(local: String): Instant = LocalDateTime.parse(local).atZone(zone).toInstant()
    private fun Settings.next(local: String) = nextWakeMinutes(zone, at(local))

    @Test fun nothingChangesUntilATimeIsSet() {
        val s = Settings(c)
        assertTrue(s.usualWake.isEmpty())
        assertEquals(450, s.next("2026-06-07T22:00"))
        s.alarmMinutes = 400 // as saved by 0.3.0
        assertEquals(400, s.next("2026-06-07T22:00"))
        s.pickAlarm(410, at("2026-06-07T22:00"))
        assertEquals(410, s.next("2026-06-12T22:00"))
    }

    @Test fun timesAreKept() {
        Settings(c).saveUsualWake(usual)
        assertEquals(usual, Settings(c).usualWake)
        Settings(c).saveUsualWake(emptyMap())
        assertTrue(Settings(c).usualWake.isEmpty())
    }

    @Test fun damagedTimesAreIgnored() {
        val s = Settings(c)
        s.prefs.edit().putString("usualWake", """{"MONDAY":360,"TUESDAY":1440,"SOMEDAY":10}""").commit()
        assertEquals(mapOf(DayOfWeek.MONDAY to 360), s.usualWake)
        s.prefs.edit().putString("usualWake", "nonsense").commit()
        assertTrue(s.usualWake.isEmpty())
    }

    @Test fun aTimeChosenForTonightLeavesTheUsualTimesAlone() {
        val s = Settings(c)
        s.saveUsualWake(usual, zone, at("2026-06-07T12:00"))
        assertEquals(360, s.next("2026-06-07T22:00"))
        s.pickAlarm(300, at("2026-06-07T22:00"))
        assertEquals(300, s.next("2026-06-08T01:00"))
        assertEquals(usual, s.usualWake)
        assertEquals("the next night", 390, s.next("2026-06-08T22:00"))
    }

    @Test fun onlyChangingTheSameDayReplacesTheChosenTime() {
        val s = Settings(c)
        val evening = at("2026-06-07T22:00")
        s.pickAlarm(300, evening)
        s.saveUsualWake(mapOf(DayOfWeek.TUESDAY to 390), zone, evening)
        assertEquals(300, s.nextWakeMinutes(zone, evening))
        s.saveUsualWake(usual, zone, evening)
        assertEquals(360, s.nextWakeMinutes(zone, evening))
    }

    @Test fun usualTimesNeverSetOrMoveAnAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val s = Settings(c)
        s.saveUsualWake(usual)
        assertNull(alarms.nextAlarmClock)
        val at = System.currentTimeMillis() + 8 * 3_600_000L
        AlarmOnly.start(c, at)
        s.saveUsualWake(DayOfWeek.entries.associateWith { 200 })
        assertEquals(at, alarms.nextAlarmClock!!.triggerTime)
        s.saveUsualWake(emptyMap())
        assertEquals(at, alarms.nextAlarmClock!!.triggerTime)
    }
}
