package io.github.kebasaa.lunora.core.metrics

import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.DayGoal
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The fields of a night that metrics need (a projection of the stored session). */
@Serializable
data class NightRecord(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val zone: String,
    val timeAsleepS: Int = 0,
    val latencyS: Int? = null,
    val sleepQuality: Double? = null,
    val movementsPerHour: Double? = null,
    val snoreS: Int? = null,
    val coughs: Int? = null,
    val noiseDb: Double? = null,
    val lightLux: Double? = null,
    val breathingBpm: Double? = null,
    val steps: Int? = null,
    val mood: String? = null,
    val goalStatus: String = "none",
    val consistency: Double? = null,
    val fellAsleepMs: Long = startMs,
    val deviceId: String = "",
    val source: String = "microphone",
    val snoreEpisodes: Int? = null,
    val efficiency: Double? = null,
    val weatherType: String? = null,
    val city: String? = null,
    /** Time the user marked as awake although Lunora took it for sleep. */
    val correctedAwakeS: Int = 0,
) {
    val timeInBedS: Int get() = ((endMs - startMs) / 1000).toInt()
    val valid: Boolean get() = timeInBedS >= 900
    val zoneId: ZoneId get() = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault())
    val localStart: LocalDateTime get() = LocalDateTime.ofInstant(Instant.ofEpochMilli(startMs), zoneId)
    val localEnd: LocalDateTime get() = LocalDateTime.ofInstant(Instant.ofEpochMilli(endMs), zoneId)

    /** Night date (06 §1.1): a session starting before 07:00 and ending the same date belongs to the previous date. */
    val nightDate: LocalDate get() {
        val s = localStart
        return if (s.toLocalTime() < LocalTime.of(7, 0) && localEnd.toLocalDate() == s.toLocalDate()) s.toLocalDate().minusDays(1) else s.toLocalDate()
    }
    val nightKey: Int get() = nightDate.year * 1000 + nightDate.dayOfYear
}

object Metrics {
    data class Baseline(val n: Int, val mean: Double, val m2: Double) {
        val std: Double get() = if (n > 0) sqrt(m2 / n) else 0.0
        fun add(x: Double): Baseline {
            val n1 = n + 1
            val d = x - mean
            val mean1 = mean + d / n1
            return Baseline(n1, mean1, m2 + d * (x - mean1))
        }
        fun merge(o: Baseline): Baseline {
            val nn = n + o.n
            if (nn == 0) return this
            val delta = o.mean - mean
            return Baseline(nn, mean + delta * o.n / nn, m2 + o.m2 + delta * delta * n * o.n / nn)
        }
    }

    data class Result(
        val movementsPerHour: Double?,
        val sleepQuality: Double?,
        val sqInputs: String,
        val newBaseline: Baseline,
        val consistency: Double?,
        val consistencyState: String,
        val goalStatus: String,
    )

    /** Movements per hour (06 §2): core night only, accelerometer scaled ×100. */
    fun movementsPerHour(intensities: List<Pair<Long, Double>>, start: Long, end: Long, accelerometer: Boolean): Double {
        val trimmed = intensities.filter { (t, _) -> t > start + 45 * 60_000 && t < end - 45 * 60_000 }
        val hoursCore = (end - start) / 3_600_000.0 - 1.5
        var mph = if (hoursCore > 0) trimmed.sumOf { it.second } / hoursCore else 1.0
        if (accelerometer) mph *= 100
        return mph
    }

    /** Sleep quality 0..1 (06 §3.2). */
    fun sleepQuality(mph: Double, b: Baseline, timeInBedS: Int): Double {
        val std = b.std
        val lo = b.mean - 1.2 * std
        val hi = b.mean + 1.2 * std
        val half = (hi - lo) / 2
        val z = if (mph > 0 && half > 0) (mph - b.mean) * 0.34 / half else 0.0
        val calm = ((0.5 - z) * 0.5 + 0.45).coerceIn(0.0, 1.0)
        val durF = min(540, timeInBedS / 60) / 700.0
        return (durF * (calm + 0.5)).coerceIn(0.0, 1.0)
    }

    /** New-user blend (06 §3.3). */
    fun blend(sq: Double, keyN: Int, history: List<NightRecord>, timeInBedS: Int): Double {
        val valid = history.filter { it.valid && (it.sleepQuality ?: 0.0) != 0.0 }
        if (keyN >= 10 || valid.size - keyN < 5) return sq
        val last50 = valid.sortedByDescending { it.startMs }.take(50)
        val near = last50.filter { abs(it.timeInBedS - timeInBedS) <= 1800 }.ifEmpty { last50 }
        val hist = near.mapNotNull { it.sleepQuality }.average()
        if (hist.isNaN() || hist <= 0) return sq
        val w = keyN / 10.0
        return (sq * w + hist * (1 - w)).coerceIn(0.0, 1.0)
    }

    /** One session per night: the highest sleep quality wins (06 §1.1). */
    fun onePerNight(nights: List<NightRecord>): List<NightRecord> =
        nights.filter { it.valid }.groupBy { it.nightKey }.values.map { g -> g.maxBy { it.sleepQuality ?: -1.0 } }.sortedBy { it.startMs }

    /** Consistency (06 §4), with offsets in each session's own zone (Lunora). Null when not computable. */
    fun consistency(target: NightRecord, history: List<NightRecord>): Double? {
        val nights = onePerNight(history + target).filter { it.nightKey <= target.nightKey }
            .filter { val d = ChronoUnit.DAYS.between(it.nightDate, target.nightDate); d in 0..3 }
            .sortedByDescending { it.startMs }
        if (nights.size < 2) return null
        fun offset(t: Long, n: NightRecord): Long {
            val midnight = n.nightDate.atStartOfDay(n.zoneId).toInstant().toEpochMilli()
            return t - midnight
        }
        val day = 86_400_000.0
        var s = 0.0
        for ((a, b) in nights.zipWithNext()) {
            s += day - (abs(offset(a.endMs, a) - offset(b.endMs, b)) + abs(offset(a.startMs, a) - offset(b.startMs, b)))
        }
        return 2 * s / (day * (nights.size - 1)) - 1
    }

    /** Minutes between two clock times, the short way round midnight. */
    fun clockDiff(a: LocalTime, b: LocalTime): Int {
        val d = abs(a.toSecondOfDay() - b.toSecondOfDay()) / 60
        return min(d, 1440 - d)
    }

    /** Sleep goal status (06 §8). */
    fun goalStatus(n: NightRecord, goals: List<DayGoal>): String {
        val g = goals.firstOrNull { it.wakeDay == n.localEnd.dayOfWeek && it.enabled } ?: return "none"
        val bedOk = clockDiff(g.bedtime, n.localStart.toLocalTime()) <= 30
        var signed = (n.localEnd.toLocalTime().toSecondOfDay() - g.wakeTime.toSecondOfDay()) / 60
        while (signed <= -720) signed += 1440
        while (signed > 720) signed -= 1440
        val windowMin = if (g.alarmType == AlarmType.SMART) g.windowSeconds / 60 else 0
        val allow = if (windowMin <= 30 || signed >= 0) 30 else 45
        val wakeOk = abs(signed) <= allow
        return if (bedOk && wakeOk) "achieved" else if (!bedOk && !wakeOk) "missedBoth" else if (!bedOk) "missedBedtime" else "missedWake"
    }

    fun compute(n: NightRecord, history: List<NightRecord>, movementCount: Int, baseline: Baseline, goals: List<DayGoal>, alreadyCounted: Boolean = false): Result {
        val mph = n.movementsPerHour
        var b = baseline
        var sq: Double? = null
        if (mph != null && n.valid) {
            sq = blend(sleepQuality(mph, b, n.timeInBedS - n.correctedAwakeS), b.n, history, n.timeInBedS)
            if (!alreadyCounted) b = b.add(mph)
        }
        val inputs = "{\"mph\":${mph ?: "null"},\"n\":${baseline.n},\"mean\":${baseline.mean},\"std\":${baseline.std},\"movements\":$movementCount}"
        val c = if (n.valid) consistency(n, history) else null
        return Result(
            mph, sq, inputs, b, c,
            if (!n.valid) "notComputed" else if (c == null) "notComputable" else "ok",
            goalStatus(n, goals),
        )
    }

    fun breathingDisruptionBand(perHour: Double) = when {
        perHour <= 11 -> 0
        perHour <= 16.1 -> 1
        perHour <= 27 -> 2
        else -> 3
    }

    fun noiseBand(db: Double) = when {
        db < 0 -> -1
        db <= 25 -> 0
        db <= 35 -> 1
        db <= 50 -> 2
        else -> 3
    }

    fun coughsPerHour(count: Int, timeInBedS: Int) = count / max(1.0, timeInBedS / 3600.0)
}
