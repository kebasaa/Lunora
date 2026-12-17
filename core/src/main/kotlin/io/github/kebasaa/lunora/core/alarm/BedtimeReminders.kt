package io.github.kebasaa.lunora.core.alarm

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

enum class AlarmType { SMART, REGULAR, NONE }

/** Sleep goal for one wake day (05 §8, 06 §8). Times are minutes after midnight. */
@Serializable
data class DayGoal(
    val wakeDay: DayOfWeek,
    val enabled: Boolean = true,
    val bedtimeMinutes: Int = 23 * 60,
    val wakeMinutes: Int = 7 * 60,
    val alarmType: AlarmType = AlarmType.SMART,
    val windowSeconds: Int = 1800,
    /** Minutes before bedtime; negative = no reminder. */
    val reminderOffsetMinutes: Int = -1,
) {
    val bedtime: LocalTime get() = LocalTime.of(bedtimeMinutes / 60, bedtimeMinutes % 60)
    val wakeTime: LocalTime get() = LocalTime.of(wakeMinutes / 60, wakeMinutes % 60)

    /** Bedtime falls on the evening before the wake day when its hour is not before the wake hour. */
    val bedtimeIsPreviousDay: Boolean get() = bedtimeMinutes / 60 >= wakeMinutes / 60

    /** Planned sleep duration in minutes. */
    val sleepMinutes: Int get() = if (bedtimeIsPreviousDay) wakeMinutes + 1440 - bedtimeMinutes else wakeMinutes - bedtimeMinutes
}

object BedtimeReminders {
    data class Next(val at: Instant, val goal: DayGoal)

    /**
     * The next reminder strictly after [now]. The reminder is bedtime minus the offset as a local date-time, so it
     * moves to the previous day correctly when it crosses midnight (Lunora fix, 12 #23).
     */
    fun next(goals: List<DayGoal>, zone: ZoneId, now: Instant): Next? {
        val today = LocalDate.ofInstant(now, zone)
        var best: Next? = null
        for (g in goals) {
            if (!g.enabled || g.reminderOffsetMinutes < 0) continue
            for (d in 0L..8L) {
                val wakeDate = today.plusDays(d)
                if (wakeDate.dayOfWeek != g.wakeDay) continue
                val bedDate = if (g.bedtimeIsPreviousDay) wakeDate.minusDays(1) else wakeDate
                val at = LocalDateTime.of(bedDate, g.bedtime).minusMinutes(g.reminderOffsetMinutes.toLong())
                    .atZone(zone).toInstant()
                if (at.isAfter(now) && (best == null || at.isBefore(best.at))) best = Next(at, g)
            }
        }
        return best
    }

    /** Goal for the night that starts at [now] (the next wake day whose wake time is ahead). */
    fun goalFor(goals: List<DayGoal>, zone: ZoneId, now: Instant): DayGoal? {
        val nowLocal = LocalDateTime.ofInstant(now, zone)
        for (d in 0L..7L) {
            val date = nowLocal.toLocalDate().plusDays(d)
            val g = goals.firstOrNull { it.wakeDay == date.dayOfWeek && it.enabled } ?: continue
            if (LocalDateTime.of(date, g.wakeTime).isAfter(nowLocal)) return g
        }
        return null
    }

    fun defaultGoals(): List<DayGoal> = DayOfWeek.entries.map { DayGoal(it) }
}
