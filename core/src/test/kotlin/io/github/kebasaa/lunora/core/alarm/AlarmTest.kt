package io.github.kebasaa.lunora.core.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class WakeWindowTest {
    private val min = 60_000L
    private val set = 10 * 3_600_000L

    @Test fun thirtyMinuteIntelligentNoJitter() {
        val p = WakeWindow.compute(set, set - 8 * 60 * min, 1800, SnoozeMode.INTELLIGENT) { 0.0 }
        assertEquals(set - 3 * min, p.deadline)
        assertEquals(p.deadline, p.windowEnd)
        assertEquals(set - 30 * min, p.windowStart) // W = 1800 - 0 - 180, start = deadline - 1620 s
    }

    @Test fun thirtyMinuteMaxJitter() {
        val p = WakeWindow.compute(set, 0, 1800, SnoozeMode.INTELLIGENT) { 0.999 }
        // jitter 299 s -> window = 1800 - 299 - 180 = 1321 s, ends 3 min early
        assertEquals(1321_000L, p.windowEnd - p.windowStart)
        assertEquals(set - 180_000, p.deadline)
    }

    @Test fun jitterAndReserveScaleWithWindow() {
        val p = WakeWindow.compute(set, 0, 900, SnoozeMode.INTELLIGENT) { 0.5 }
        // f = 0.5: jitter = 150*0.5 = 75 s, reserve = 90 s
        assertEquals(set - 90_000, p.deadline)
        assertEquals((900 - 75 - 90) * 1000L, p.windowEnd - p.windowStart)
    }

    @Test fun regularSnoozeHasNoReserve() {
        val p = WakeWindow.compute(set, 0, 1800, SnoozeMode.REGULAR) { 0.0 }
        assertEquals(set, p.deadline)
        assertEquals(1800_000L, p.windowEnd - p.windowStart)
    }

    @Test fun lessThanTenMinutesLeftAppliesNothing() {
        val p = WakeWindow.compute(set, set - 9 * min, 1800, SnoozeMode.INTELLIGENT) { 0.9 }
        assertEquals(set, p.deadline)
        assertEquals(set - 30 * min, p.windowStart)
    }

    @Test fun regularAlarmHasNoWindow() {
        val p = WakeWindow.compute(set, 0, 0, SnoozeMode.INTELLIGENT) { 0.5 }
        assertFalse(p.hasWindow)
        assertEquals(set, p.deadline)
    }

    @Test fun dstSpringForwardKeepsWallClock() {
        val zone = ZoneId.of("Europe/Zurich")
        val now = ZonedDateTime.of(2026, 3, 28, 23, 0, 0, 0, zone).toInstant()
        val next = WallClock.nextOccurrence(LocalTime.of(7, 30), zone, now)
        assertEquals(ZonedDateTime.of(2026, 3, 29, 7, 30, 0, 0, zone).toInstant(), next)
        assertEquals(7.5 * 3600 * 1000 /* 8.5 h wall, 7.5 h real */, (next.toEpochMilli() - now.toEpochMilli()).toDouble(), 0.0)
    }
}

class SmartWakeRuleTest {
    private val h = 3_600_000L
    private val sessionStart = 0L
    private fun plan(windowMin: Int, deadline: Long = 8 * h) =
        WindowPlan(deadline, deadline, deadline - windowMin * 60_000L, deadline)

    @Test fun sensitivityTable() {
        assertEquals(Sensitivity(8.5, 11.0), SmartWakeRule.sensitivityFor(10.0))
        assertEquals(Sensitivity(7.0, 9.5), SmartWakeRule.sensitivityFor(30.0))
        assertEquals(Sensitivity(5.0, 6.5), SmartWakeRule.sensitivityFor(90.0))
        assertEquals(Sensitivity(7.0, 9.5), SmartWakeRule.sensitivityFor(120.0))
    }

    @Test fun mphIsNinePointFiveInFirstHour() {
        val r = SmartWakeRule(sessionStart, plan(30))
        assertEquals(9.5, r.movementsPerHour(30 * 60_000L), 0.0)
    }

    @Test fun mphCountsFromTwoHoursOrLastThree() {
        val r = SmartWakeRule(sessionStart, plan(30))
        // Counting starts 2 h after session start: 12 events in [2 h, 7 h] -> 2.4/h; the first three are ignored
        repeat(3) { r.record(MovementEvent(it * 10 * 60_000L, 1.0, true)) }
        for (i in 0 until 12) r.record(MovementEvent(4 * h + i * 15 * 60_000L, 1.0, true))
        assertEquals(2.4, r.movementsPerHour(7 * h), 1e-9)
    }

    @Test fun twoMovementsWithin120sFire() {
        val r = SmartWakeRule(sessionStart, plan(30))
        r.arm(7 * h + 40 * 60_000L)
        assertNull(r.onMovement(MovementEvent(7 * h + 45 * 60_000L, 1.0, true)))
        assertEquals(FireReason.TWO_MOVEMENTS, r.onMovement(MovementEvent(7 * h + 46 * 60_000L, 1.0, true)))
    }

    @Test fun movementsOfTheOtherPersonCountLess() {
        val r = SmartWakeRule(sessionStart, plan(30))
        r.record(MovementEvent(4 * h, 1.0, true))
        r.weigh { 0.2 }
        assertEquals(0.2 / 5, r.movementsPerHour(7 * h), 1e-9)
        r.arm(7 * h + 31 * 60_000L)
        val t = 7 * h + 40 * 60_000L
        assertNull(r.onMovement(MovementEvent(t, 1.0, true, weight = 0.2)))
        assertNull(r.onMovement(MovementEvent(t + 30_000, 1.0, true, weight = 0.2)))
        assertNull(r.onMovement(MovementEvent(t + 60_000, 1.0, true))) // 1.4 in total
        assertEquals(FireReason.TWO_MOVEMENTS, r.onMovement(MovementEvent(t + 90_000, 1.0, true)))
    }

    @Test fun movementsFarApartDoNotFire() {
        val r = SmartWakeRule(sessionStart, plan(30))
        r.arm(7 * h + 31 * 60_000L)
        assertNull(r.onMovement(MovementEvent(7 * h + 40 * 60_000L, 1.0, true)))
        assertNull(r.onMovement(MovementEvent(7 * h + 43 * 60_000L, 1.0, true)))
    }

    @Test fun extendedMovementFires() {
        val r = SmartWakeRule(7 * h, plan(30)) /* 9.5 mph: not very sensitive */
        r.arm(7 * h + 31 * 60_000L)
        val t = 7 * h + 40 * 60_000L
        assertNull(r.onMovement(MovementEvent(t, 1.0, true, inProgress = true)))
        assertEquals(FireReason.EXTENDED_MOVEMENT, r.onMovement(MovementEvent(t + 11_000, 1.0, false, inProgress = true)))
    }

    @Test fun delayedMovementIsNotExtended() {
        val r = SmartWakeRule(7 * h, plan(30)) /* 9.5 mph: not very sensitive */
        r.arm(7 * h + 31 * 60_000L)
        val t = 7 * h + 40 * 60_000L
        r.onMovement(MovementEvent(t, 1.0, true))
        assertNull(r.onMovement(MovementEvent(t + 20_000, 1.0, false, inProgress = true, isDelayed = true)))
    }

    @Test fun verySensitiveFiresOnContinuingMovement() {
        val r = SmartWakeRule(sessionStart, plan(30))
        r.arm(7 * h + 31 * 60_000L) // no movements -> mph 0 < 7
        assertTrue(r.verySensitive)
        assertEquals(FireReason.VERY_SENSITIVE, r.onMovement(MovementEvent(7 * h + 40 * 60_000L, 0.3, false, inProgress = true)))
    }

    @Test fun sessionStartedInsideWindowIsNeverVerySensitive() {
        val r = SmartWakeRule(7 * h + 35 * 60_000L, plan(30))
        r.arm(7 * h + 35 * 60_000L)
        assertFalse(r.verySensitive)
    }

    @Test fun restlessNightRaisesFilterToHMax() {
        val r = SmartWakeRule(sessionStart, plan(30))
        // 30 movements/hour over the last 3 h with intensities spread over 0..2
        var t = 4 * h
        var i = 0
        while (t < 7 * h) {
            r.record(MovementEvent(t, (i % 20) / 10.0, true)); t += 2 * 60_000L; i++
        }
        r.arm(7 * h)
        assertTrue(r.movementsPerHour(7 * h) <= 9.5 + 1.0)
        assertTrue(r.filter.normal > 0 || r.filter.delayed > 0)
    }

    @Test fun eventAfterDeadlineFires() {
        val r = SmartWakeRule(sessionStart, plan(30))
        r.arm(7 * h + 31 * 60_000L)
        assertEquals(FireReason.DEADLINE, r.onMovement(MovementEvent(8 * h + 1, 1.0, true)))
    }

    @Test fun deadlineWithoutData() {
        val r = SmartWakeRule(sessionStart, plan(30))
        assertEquals(FireReason.DEADLINE, r.onDeadline())
        assertNull(r.onDeadline())
    }
}

class SnoozeAndRingingTest {
    private val set = 1_000_000_000L

    @Test fun intelligentSnoozeIsFortyPercentClamped() {
        val s = SnoozeStrategy.Intelligent(set)
        assertEquals(480_000L, s.nextEnd(set - 30 * 60_000L) - (set - 30 * 60_000L))
        assertEquals(240_000L, s.nextEnd(set - 600_000L) - (set - 600_000L))
        assertEquals(60_000L, s.nextEnd(set - 100_000L) - (set - 100_000L))
        assertTrue(s.canSnooze(set - 31_000))
        assertFalse(s.canSnooze(set - 30_000))
    }

    @Test fun regularAndOff() {
        assertEquals(180, SnoozeStrategy.Regular(-1).seconds)
        assertFalse(SnoozeStrategy.Regular(0).canSnooze(0))
        assertFalse(SnoozeStrategy.Off.canSnooze(0))
        val noWindow = WindowPlan(set, set, set, set)
        assertEquals(180, (SnoozeStrategy.of(SnoozeMode.INTELLIGENT, 300, noWindow) as SnoozeStrategy.Regular).seconds)
    }

    @Test fun rampStartsSilentAndRisesSmoothlyToFullVolume() {
        assertEquals(0.0, VolumeRamp.volumeAt(0), 0.0)
        assertEquals(1.0, VolumeRamp.volumeAt(60_000), 1e-9)
        assertEquals(1.0, VolumeRamp.volumeAt(600_000), 1e-9)
        // Barely there after ten seconds, still soft after thirty, and never a sudden step.
        assertEquals(0.0046, VolumeRamp.volumeAt(10_000), 1e-4)
        assertEquals(0.125, VolumeRamp.volumeAt(30_000), 1e-9)
        val v = (0..600).map { VolumeRamp.volumeAt(it * 100L) }
        v.zipWithNext().forEach { (a, b) -> assertTrue(b > a); assertTrue(b - a <= 0.005) }
    }

    @Test fun rampFollowsTheChosenLength() {
        assertEquals(1.0, VolumeRamp.volumeAt(0, durationMs = 0), 0.0)
        assertEquals(1.0, VolumeRamp.volumeAt(30_000, durationMs = 30_000), 1e-9)
        assertEquals(VolumeRamp.volumeAt(20_000), VolumeRamp.volumeAt(60_000, durationMs = 180_000), 1e-9)
    }

    @Test fun vibrationTiming() {
        assertEquals(RingPlan(0, 88_400), Vibration.plan(VibrationMode.AS_BACKUP))
        assertEquals(RingPlan(631_750, 0), Vibration.plan(VibrationMode.ONLY))
        assertEquals(RingPlan(0, null), Vibration.plan(VibrationMode.NEVER))
        assertEquals(RingPlan(0, 360_000), Vibration.plan(VibrationMode.NEVER, safetyVibration = true))
        assertEquals(16, Vibration.PATTERN.size)
    }

    @Test fun autoStop() {
        val p = AutoStopPolicy()
        assertEquals(AutoStopPolicy.Action.NONE, p.check(0, 19 * 60_000L, 0))
        assertEquals(AutoStopPolicy.Action.AUTO_SNOOZE, p.check(0, 20 * 60_000L, 2))
        assertEquals(AutoStopPolicy.Action.STOP, p.check(0, 20 * 60_000L, 3))
    }
}

class AlarmMachineTest {
    private val set = 8 * 3_600_000L

    @Test fun fullCycle() {
        var a = AlarmData.create(set, 0, 1800, SnoozeMode.INTELLIGENT, 300) { 0.0 }
        val started = AlarmMachine.start(a, 0)
        assertTrue(started.effects.contains(AlarmEffect.ScheduleArm(a.windowStart)))
        assertTrue(started.effects.contains(AlarmEffect.ScheduleDeadline(a.deadline)))
        a = AlarmMachine.arm(started.alarm).alarm
        assertEquals(AlarmState.TRACKED, a.state)
        val fired = AlarmMachine.fire(a, set - 20 * 60_000L, FireReason.TWO_MOVEMENTS)
        assertTrue(fired.effects.contains(AlarmEffect.ScheduleNoSnooze(set)))
        a = fired.alarm
        assertEquals(AlarmState.FIRED, a.state)
        assertTrue(AlarmMachine.fire(a, set, FireReason.DEADLINE).effects.isEmpty())
        val snoozed = AlarmMachine.snooze(a, set - 20 * 60_000L)
        assertEquals(1, snoozed.alarm.snoozeCount)
        assertEquals(set - 12 * 60_000L, snoozed.alarm.snoozeEndTime)
        a = AlarmMachine.noSnooze(AlarmMachine.fire(snoozed.alarm, set - 12 * 60_000L, FireReason.SNOOZE_END).alarm).alarm
        assertEquals(listOf(AlarmEffect.NotPossibleFeedback), AlarmMachine.snooze(a, set).effects)
        assertEquals(AlarmState.STOPPED, AlarmMachine.stop(a).alarm.state)
    }

    @Test fun startInsideWindowArmsImmediately() {
        val a = AlarmData.create(set, set - 5 * 60_000L, 1800, SnoozeMode.INTELLIGENT, 300)
        assertFalse(AlarmMachine.start(a, set - 5 * 60_000L).effects.any { it is AlarmEffect.ScheduleArm })
    }

    @Test fun failedAlarm() {
        val a = AlarmData.create(set, 0, 0, SnoozeMode.OFF, 300)
        assertTrue(AlarmMachine.failed(a, set + 301_000))
        assertFalse(AlarmMachine.failed(a, set + 299_000))
    }
}

class BedtimeRemindersTest {
    private val zone = ZoneId.of("Europe/Zurich")

    @Test fun reminderOnPreviousEveningAcrossMidnight() {
        // Wake Tuesday 07:00, bedtime 00:15 (on Tuesday itself), reminder 30 min before -> Monday 23:45
        val g = DayGoal(DayOfWeek.TUESDAY, bedtimeMinutes = 15, wakeMinutes = 420, reminderOffsetMinutes = 30)
        val now = ZonedDateTime.of(2026, 12, 14, 12, 0, 0, 0, zone).toInstant() // Monday
        val next = BedtimeReminders.next(listOf(g), zone, now)!!
        assertEquals(ZonedDateTime.of(2026, 12, 14, 23, 45, 0, 0, zone).toInstant(), next.at)
    }

    @Test fun eveningBedtimeIsPreviousWeekday() {
        val g = DayGoal(DayOfWeek.TUESDAY, bedtimeMinutes = 23 * 60, wakeMinutes = 420, reminderOffsetMinutes = 15)
        assertTrue(g.bedtimeIsPreviousDay)
        assertEquals(480, g.sleepMinutes)
        val now = ZonedDateTime.of(2026, 12, 14, 12, 0, 0, 0, zone).toInstant()
        assertEquals(ZonedDateTime.of(2026, 12, 14, 22, 45, 0, 0, zone).toInstant(), BedtimeReminders.next(listOf(g), zone, now)!!.at)
    }

    @Test fun disabledOrNegativeOffsetHasNoReminder() {
        val now = Instant.parse("2026-12-14T12:00:00Z")
        assertNull(BedtimeReminders.next(listOf(DayGoal(DayOfWeek.MONDAY, reminderOffsetMinutes = -1)), zone, now))
        assertNull(BedtimeReminders.next(listOf(DayGoal(DayOfWeek.MONDAY, enabled = false, reminderOffsetMinutes = 5)), zone, now))
    }
}
