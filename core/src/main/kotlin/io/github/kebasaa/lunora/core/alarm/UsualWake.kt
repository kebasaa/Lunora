package io.github.kebasaa.lunora.core.alarm

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Which wake-up time to suggest, from the usual times of the weekdays. Times are minutes after midnight.
 * Only a suggestion: nothing here sets an alarm.
 */
object UsualWake {
    /**
     * The time for the next wake-up after [now]: today's usual time while it is still ahead, otherwise tomorrow's.
     * A day without a usual time keeps [last], the last alarm time. On such a day the next wake-up is today's only
     * before noon, so that an old alarm time for the evening can't hide tomorrow's usual time.
     */
    fun suggest(usual: Map<DayOfWeek, Int>, last: Int, zone: ZoneId, now: Instant): Int {
        if (usual.isEmpty()) return last
        val local = now.atZone(zone)
        val today = local.toLocalDate()
        val first = usual[today.dayOfWeek] ?: last.takeIf { local.hour < 12 }
        if (first != null && today.atTime(time(first)).atZone(zone).toInstant().isAfter(now)) return first
        return usual[today.plusDays(1).dayOfWeek] ?: last
    }

    /** Whether a time chosen by hand at [pickedAt] is still meant for the coming wake-up. It is until that time has passed. */
    fun pickHolds(minutes: Int, pickedAt: Instant, zone: ZoneId, now: Instant): Boolean =
        WallClock.nextOccurrence(time(minutes), zone, pickedAt) == WallClock.nextOccurrence(time(minutes), zone, now)

    /** The day on which an alarm at [minutes], set at [now], rings. */
    fun wakeDay(minutes: Int, zone: ZoneId, now: Instant): DayOfWeek =
        WallClock.nextOccurrence(time(minutes), zone, now).atZone(zone).dayOfWeek

    private fun time(minutes: Int): LocalTime = LocalTime.of(minutes / 60, minutes % 60)
}
