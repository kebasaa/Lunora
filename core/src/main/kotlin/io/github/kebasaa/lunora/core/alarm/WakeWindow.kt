package io.github.kebasaa.lunora.core.alarm

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.floor

enum class SnoozeMode { INTELLIGENT, REGULAR, OFF }

/** All times are epoch milliseconds. */
data class WindowPlan(
    val setTime: Long,
    val deadline: Long,
    val windowStart: Long,
    val windowEnd: Long,
) {
    val hasWindow: Boolean get() = windowStart < windowEnd
    val windowMinutes: Double get() = (windowEnd - windowStart) / 60_000.0
}

object WakeWindow {
    const val MIN_LEAD_MS = 10 * 60_000L
    const val REFERENCE_WINDOW_S = 1800.0
    /** Window lengths Lunora offers, seconds (0 = regular alarm). */
    val WINDOW_OPTIONS_S = listOf(0, 600, 900, 1200, 1800, 2700, 3600, 5400)

    /**
     * Computes the wake window once, when the alarm is created.
     * [random01] returns a value in [0, 1); it is injected so tests are deterministic.
     */
    fun compute(
        setTime: Long,
        now: Long,
        windowSeconds: Int,
        snoozeMode: SnoozeMode,
        random01: () -> Double = Math::random,
    ): WindowPlan {
        var w = windowSeconds.toDouble()
        var deadline = setTime
        if (windowSeconds > 0 && setTime - now > MIN_LEAD_MS) {
            val f = windowSeconds / REFERENCE_WINDOW_S
            val jitter = floor(random01() * 300) * f
            val reserve = if (snoozeMode == SnoozeMode.INTELLIGENT) 180 * f else 0.0
            w = w - jitter - reserve
            deadline = setTime - (reserve * 1000).toLong()
        }
        val start = deadline - (w * 1000).toLong()
        return WindowPlan(setTime, deadline, start, deadline)
    }
}

/** Wall-clock helpers: triggers are always derived from local date + time, never by adding 24 h to an instant. */
object WallClock {
    /** Next occurrence of [time] in [zone] strictly after [now]. */
    fun nextOccurrence(time: LocalTime, zone: ZoneId, now: Instant): Instant {
        val today = LocalDate.ofInstant(now, zone)
        var candidate = ZonedDateTime.of(today, time, zone).toInstant()
        if (!candidate.isAfter(now)) candidate = ZonedDateTime.of(today.plusDays(1), time, zone).toInstant()
        return candidate
    }

    /** Re-anchor a previously computed alarm on the same local date to a new zone (time-zone change). */
    fun reanchor(date: LocalDate, time: LocalTime, newZone: ZoneId): Instant =
        ZonedDateTime.of(date, time, newZone).toInstant()
}
