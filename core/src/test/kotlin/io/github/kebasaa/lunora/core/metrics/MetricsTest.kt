package io.github.kebasaa.lunora.core.metrics

import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.DayGoal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class MetricsTest {
    private val zone = ZoneId.of("Europe/Zurich")
    private fun ms(d: LocalDateTime) = d.atZone(zone).toInstant().toEpochMilli()
    private fun night(id: String, start: LocalDateTime, end: LocalDateTime, sq: Double? = 0.7, mood: String? = null) =
        NightRecord(id, ms(start), ms(end), zone.id, sleepQuality = sq, mood = mood)

    @Test fun welfordMatchesDirect() {
        val xs = listOf(2.0, 4.0, 4.0, 4.0, 5.0, 5.0, 7.0, 9.0)
        val b = xs.fold(Metrics.Baseline(0, 0.0, 0.0)) { acc, x -> acc.add(x) }
        assertEquals(5.0, b.mean, 1e-9)
        assertEquals(2.0, b.std, 1e-9)
        val merged = xs.take(3).fold(Metrics.Baseline(0, 0.0, 0.0)) { a, x -> a.add(x) }
            .merge(xs.drop(3).fold(Metrics.Baseline(0, 0.0, 0.0)) { a, x -> a.add(x) })
        assertEquals(b.mean, merged.mean, 1e-9); assertEquals(b.std, merged.std, 1e-9)
    }

    @Test fun sleepQualityAtBaselineMean() {
        val b = Metrics.Baseline(20, 10.0, 20 * 4.0)
        assertEquals(0.82, Metrics.sleepQuality(10.0, b, 8 * 3600), 0.005)
        // Calmer than usual scores higher, restless lower, and duration is capped at 9 h.
        assertTrue(Metrics.sleepQuality(5.0, b, 8 * 3600) > Metrics.sleepQuality(15.0, b, 8 * 3600))
        assertEquals(Metrics.sleepQuality(10.0, b, 9 * 3600), Metrics.sleepQuality(10.0, b, 11 * 3600), 1e-9)
    }

    @Test fun movementsPerHourTrimsEdges() {
        val start = 0L; val end = 8 * 3_600_000L
        val ev = listOf(10 * 60_000L to 1.0, 2 * 3_600_000L to 1.0, 4 * 3_600_000L to 2.0, end - 10 * 60_000L to 1.0)
        assertEquals(3.0 / 6.5, Metrics.movementsPerHour(ev, start, end, false), 1e-9)
        assertEquals(300.0 / 6.5, Metrics.movementsPerHour(ev, start, end, true), 1e-9)
    }

    @Test fun nightDateRule() {
        val n = night("a", LocalDateTime.of(2026, 3, 10, 1, 0), LocalDateTime.of(2026, 3, 10, 8, 0))
        assertEquals(LocalDate.of(2026, 3, 9), n.nightDate)
        val m = night("b", LocalDateTime.of(2026, 3, 9, 23, 0), LocalDateTime.of(2026, 3, 10, 7, 0))
        assertEquals(LocalDate.of(2026, 3, 9), m.nightDate)
    }

    @Test fun onePerNightKeepsBest() {
        val a = night("a", LocalDateTime.of(2026, 3, 9, 23, 0), LocalDateTime.of(2026, 3, 10, 1, 0), sq = 0.4)
        val b = night("b", LocalDateTime.of(2026, 3, 10, 2, 0), LocalDateTime.of(2026, 3, 10, 6, 0), sq = 0.6)
        assertEquals(listOf("b"), Metrics.onePerNight(listOf(a, b)).map { it.id })
    }

    @Test fun consistencyOneHourShift() {
        val a = night("a", LocalDateTime.of(2026, 3, 9, 23, 0), LocalDateTime.of(2026, 3, 10, 7, 0))
        val b = night("b", LocalDateTime.of(2026, 3, 11, 0, 0), LocalDateTime.of(2026, 3, 11, 8, 0))
        assertEquals(0.833, Metrics.consistency(b, listOf(a))!!, 0.001)
        assertEquals(1.0, Metrics.consistency(night("c", LocalDateTime.of(2026, 3, 10, 23, 0), LocalDateTime.of(2026, 3, 11, 7, 0)), listOf(a))!!, 1e-9)
        assertNull(Metrics.consistency(a, emptyList()))
    }

    @Test fun goalStatus() {
        val goals = DayOfWeek.entries.map { DayGoal(it, bedtimeMinutes = 23 * 60, wakeMinutes = 7 * 60, alarmType = AlarmType.REGULAR) }
        // 2026-03-10 is a Tuesday.
        val ok = night("a", LocalDateTime.of(2026, 3, 9, 23, 20), LocalDateTime.of(2026, 3, 10, 7, 25))
        assertEquals("achieved", Metrics.goalStatus(ok, goals))
        val lateBed = night("b", LocalDateTime.of(2026, 3, 10, 0, 10), LocalDateTime.of(2026, 3, 10, 7, 0))
        assertEquals("missedBedtime", Metrics.goalStatus(lateBed, goals))
        val both = night("c", LocalDateTime.of(2026, 3, 10, 1, 0), LocalDateTime.of(2026, 3, 10, 9, 0))
        assertEquals("missedBoth", Metrics.goalStatus(both, goals))
        assertEquals("none", Metrics.goalStatus(ok, goals.map { it.copy(enabled = false) }))
        assertEquals(30, Metrics.clockDiff(LocalTime.of(23, 50), LocalTime.of(0, 20)))
    }

    @Test fun impactNeedsThreeEachSide() {
        val base = LocalDateTime.of(2026, 3, 1, 23, 0)
        val nights = (0 until 8).map { i ->
            night("n$i", base.plusDays(i.toLong()), base.plusDays(i.toLong()).plusHours(8), sq = if (i < 4) 0.8 else 0.6, mood = if (i < 4) "coffee" else null)
        }
        val (up, down) = Stats.impact(nights, { setOfNotNull(it.mood) }, { it.sleepQuality })
        assertEquals(listOf("coffee"), up.map { it.group }); assertEquals(0.2, up[0].delta, 1e-9); assertTrue(down.isEmpty())
        val (up2, _) = Stats.impact(nights.take(5), { setOfNotNull(it.mood) }, { it.sleepQuality })
        assertTrue(up2.isEmpty())
    }

    @Test fun smoothingKeepsGaps() {
        val s = Stats.smooth(listOf(1.0, null, 1.0, 1.0), 1.0)
        assertEquals(4, s.size)
        s.filterNotNull().forEach { assertEquals(1.0, it, 1e-9) }
    }
}
