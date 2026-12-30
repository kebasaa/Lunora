package io.github.kebasaa.lunora.core.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class UsualWakeTest {
    private val zone = ZoneId.of("Europe/Zurich")
    private val last = 7 * 60 + 30

    /** Monday 06:00, Tuesday 06:10 and so on to Friday 06:40; Saturday 09:00, Sunday 09:30. */
    private val week = DayOfWeek.entries.associateWith { if (it.value <= 5) 6 * 60 + (it.value - 1) * 10 else 9 * 60 + (it.value - 6) * 30 }
    private val workdays = week.filterKeys { it.value <= 5 }

    /** Local time as "2026-06-07T22:00". 7 June 2026 is a Sunday. */
    private fun at(local: String): Instant = LocalDateTime.parse(local).atZone(zone).toInstant()
    private fun suggest(usual: Map<DayOfWeek, Int>, local: String, last: Int = this.last) = UsualWake.suggest(usual, last, zone, at(local))

    @Test fun withoutUsualTimesTheLastTimeStays() {
        for (t in listOf("2026-06-07T22:00", "2026-06-08T01:00", "2026-06-08T07:30", "2026-06-08T12:00")) assertEquals(last, suggest(emptyMap(), t))
    }

    @Test fun eveningAndNightSuggestTheSameMorning() {
        for (t in listOf("2026-06-07T22:00", "2026-06-07T23:59", "2026-06-08T00:00", "2026-06-08T01:00", "2026-06-08T05:59"))
            assertEquals(t, week[DayOfWeek.MONDAY], suggest(week, t))
    }

    @Test fun fromTodaysTimeOnTomorrowCounts() {
        assertEquals(week[DayOfWeek.MONDAY], suggest(week, "2026-06-08T05:59:59"))
        assertEquals(week[DayOfWeek.TUESDAY], suggest(week, "2026-06-08T06:00"))
        assertEquals(week[DayOfWeek.TUESDAY], suggest(week, "2026-06-08T06:01"))
        assertEquals("a late Sunday", week[DayOfWeek.SUNDAY], suggest(week, "2026-06-07T08:00"))
        assertEquals("over the end of the week", week[DayOfWeek.MONDAY], suggest(week, "2026-06-07T09:30"))
    }

    @Test fun usualTimesJustAfterMidnightAndInTheEvening() {
        val early = mapOf(DayOfWeek.MONDAY to 0, DayOfWeek.TUESDAY to 30, DayOfWeek.WEDNESDAY to 20 * 60)
        assertEquals(0, suggest(early, "2026-06-07T23:00"))
        assertEquals(30, suggest(early, "2026-06-08T00:00"))
        assertEquals(20 * 60, suggest(early, "2026-06-09T01:00"))
        assertEquals(20 * 60, suggest(early, "2026-06-10T19:00"))
    }

    @Test fun aDayWithoutUsualTimeKeepsTheLastTime() {
        assertEquals("Friday evening", last, suggest(workdays, "2026-06-12T22:00"))
        assertEquals("Saturday night", last, suggest(workdays, "2026-06-13T01:00"))
        assertEquals("Saturday evening", last, suggest(workdays, "2026-06-13T22:00"))
        assertEquals("Sunday, before the last time", last, suggest(workdays, "2026-06-14T07:00"))
        assertEquals("Sunday, after it", workdays[DayOfWeek.MONDAY], suggest(workdays, "2026-06-14T08:00"))
        assertEquals("Sunday evening", workdays[DayOfWeek.MONDAY], suggest(workdays, "2026-06-14T22:00"))
    }

    @Test fun anOldEveningTimeDoesNotHideTomorrow() {
        assertEquals(workdays[DayOfWeek.MONDAY], suggest(workdays, "2026-06-14T22:00", last = 23 * 60))
        assertEquals(workdays[DayOfWeek.MONDAY], suggest(workdays, "2026-06-14T12:00", last = 15 * 60))
    }

    @Test fun daylightSaving() {
        // 29 March 2026, a Sunday: 02:00 becomes 03:00, so 02:30 rings at 03:30.
        val night = mapOf(DayOfWeek.SUNDAY to 2 * 60 + 30, DayOfWeek.MONDAY to 6 * 60)
        assertEquals(150, suggest(night, "2026-03-28T23:00"))
        assertEquals(150, suggest(night, "2026-03-29T01:59"))
        assertEquals(150, suggest(night, "2026-03-29T03:29"))
        assertEquals(360, suggest(night, "2026-03-29T03:30"))
        assertEquals(week[DayOfWeek.SUNDAY], suggest(week, "2026-03-29T01:30"))
        // 25 October 2026, a Sunday: 03:00 becomes 02:00, so 02:30 comes twice. The alarm rings the first time.
        val first = at("2026-10-25T02:30")
        assertEquals(150, UsualWake.suggest(night, last, zone, first.minusSeconds(60)))
        assertEquals(360, UsualWake.suggest(night, last, zone, first.plusSeconds(60)))
        assertEquals("the second 02:29", 360, UsualWake.suggest(night, last, zone, first.plusSeconds(3540)))
        assertEquals(week[DayOfWeek.SUNDAY], suggest(week, "2026-10-24T23:00"))
    }

    @Test fun theZoneDecidesTheDay() {
        val now = Instant.parse("2026-06-08T06:30:00Z") // Monday 08:30 in Zurich, Sunday 23:30 in Los Angeles
        assertEquals(week[DayOfWeek.TUESDAY], UsualWake.suggest(week, last, zone, now))
        assertEquals(week[DayOfWeek.MONDAY], UsualWake.suggest(week, last, ZoneId.of("America/Los_Angeles"), now))
    }

    @Test fun aTimeChosenByHandHoldsUntilItHasPassed() {
        fun holds(picked: String, now: String, minutes: Int = 5 * 60) = UsualWake.pickHolds(minutes, at(picked), zone, at(now))
        assertTrue(holds("2026-06-07T21:00", "2026-06-07T21:00"))
        assertTrue(holds("2026-06-07T21:00", "2026-06-08T04:59"))
        assertFalse(holds("2026-06-07T21:00", "2026-06-08T05:00"))
        assertFalse("not the next evening either", holds("2026-06-07T21:00", "2026-06-08T21:00"))
        assertTrue("clock set back a little", holds("2026-06-07T21:00", "2026-06-07T20:00"))
        assertFalse("clock was a year ahead", holds("2027-06-07T21:00", "2026-06-07T21:00"))
        assertTrue("over the change to summer time", holds("2026-03-28T22:00", "2026-03-29T04:59"))
        assertFalse("never chosen", UsualWake.pickHolds(last, Instant.EPOCH, zone, at("2026-06-07T21:00")))
    }

    @Test fun wakeDayIsTheDayItRings() {
        assertEquals(DayOfWeek.MONDAY, UsualWake.wakeDay(360, zone, at("2026-06-07T22:00")))
        assertEquals(DayOfWeek.MONDAY, UsualWake.wakeDay(360, zone, at("2026-06-08T01:00")))
        assertEquals(DayOfWeek.TUESDAY, UsualWake.wakeDay(360, zone, at("2026-06-08T06:00")))
    }
}
