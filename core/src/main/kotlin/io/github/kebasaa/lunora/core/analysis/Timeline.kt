package io.github.kebasaa.lunora.core.analysis

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Serializable
enum class Stage(val height: Int) { AWAKE(3), REM(2), LIGHT(1), DEEP(0), ASLEEP(1) }

@Serializable
data class Segment(val startMs: Long, val endMs: Long, val stage: Stage) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Asleep/awake timeline from movement (04 §3), in minutes and with the same fixed criteria every night, so a calm night
 * has no awake time and a restless one doesn't hide it:
 *
 * - Asleep: once movement has died down after going to bed, 5 min after the start at the earliest.
 * - Awake during the night: movement in nearly every minute for several minutes. Single movements are restless sleep.
 * - Up: when the alarm rang, or when the movement before the end of the night began.
 */
object LegacyTimeline {
    const val VERSION = "movement-v2"
    const val MINUTE_MS = 60_000L
    /** Seconds of movement below which a heard movement is too weak to say anything. */
    const val STRONG = 1.0
    private const val FALL_ASLEEP_MIN = 5
    private const val GET_UP_MIN = 3
    private const val QUIET_MIN = 10
    private const val QUIET_ALLOWED = 2

    /** Awake in the night: [active] of [minutes] minutes, each with at least [seconds] s of movement. */
    private class AwakeRule(val minutes: Int, val active: Int, val seconds: Double)
    private val NORMAL = AwakeRule(5, 4, 1.0)
    /** With two people in bed one hears more movement, so it takes more and longer. */
    private val TWO_PEOPLE = AwakeRule(10, 8, 3.0)

    /** What the user said about a part of the night. */
    data class Correction(val startMs: Long, val endMs: Long, val asleep: Boolean)

    /** [awake] has one value per minute since the start of the night. */
    class Result(val awake: BooleanArray, private val start: Long, private val end: Long) {
        val asleep: List<Pair<Long, Long>> = buildList {
            var i = 0
            while (i < awake.size) {
                if (awake[i]) { i++; continue }
                var j = i
                while (j < awake.size && !awake[j]) j++
                add(start + i * MINUTE_MS to min(end, start + j * MINUTE_MS))
                i = j
            }
        }

        fun isAwake(t: Long): Boolean = awake[((t - start) / MINUTE_MS).toInt().coerceIn(0, awake.size - 1)]

        /** With the user's corrections, the last one winning where they overlap. */
        fun corrected(corrections: List<Correction>): Result {
            if (corrections.isEmpty()) return this
            val a = awake.copyOf()
            fun minute(t: Long) = ((t - start).toDouble() / MINUTE_MS).roundToInt().coerceIn(0, a.size)
            for (c in corrections) for (i in minute(c.startMs) until minute(c.endMs)) a[i] = !c.asleep
            return Result(a, start, end)
        }

        /** Segments covering the session: asleep and awake. */
        fun segments(): List<Segment> {
            val out = ArrayList<Segment>()
            var t = start
            for ((a, b) in asleep) {
                if (a > t) out += Segment(t, a, Stage.AWAKE)
                out += Segment(a, b, Stage.ASLEEP)
                t = b
            }
            if (t < end) out += Segment(t, end, Stage.AWAKE)
            return out
        }
    }

    /** Leaves out heard movements that are too short or uncertain; older nights are full of them. */
    fun strong(movements: List<Movement>): List<Movement> = movements.filter { isStrong(it.intensity, it.source) }

    fun isStrong(intensity: Double, source: MovementSource) = source == MovementSource.ACCEL || intensity >= STRONG

    /**
     * [talks] are (time, seconds) of speech. [upAt] is when the alarm rang first: from then on nothing is analysed,
     * and the night is over. [twoPeople]: the movements come from two people, already weighted by [TwoSleepers].
     */
    fun compute(
        movements: List<Movement>, start: Long, end: Long, soundBased: Boolean,
        talks: List<Pair<Long, Double>> = emptyList(), upAt: Long? = null, twoPeople: Boolean = false,
    ): Result {
        val n = max(1, ((end - start + MINUTE_MS - 1) / MINUTE_MS).toInt())
        fun minute(t: Long) = ((t - start) / MINUTE_MS).toInt()
        val active = DoubleArray(n)
        for (m in movements) {
            val i = minute(m.timeMs)
            // The motion sensor stores one movement per minute, and all of them are real.
            if (m.timeMs >= start && i < n) active[i] += if (!soundBased || m.source == MovementSource.ACCEL) FELT_SECONDS else m.intensity
        }
        val talking = DoubleArray(n)
        for ((t, s) in talks) { val i = minute(t); if (t >= start && i < n) talking[i] += s }
        val stirring = BooleanArray(n) { active[it] + talking[it] >= STRONG }
        // Who talks isn't known, so during the night it only counts for one person alone.
        if (!twoPeople) for (i in 0 until n) active[i] += talking[i]
        fun busy(from: Int, to: Int) = (max(0, from)..min(n - 1, to)).count { stirring[it] }

        val awake = BooleanArray(n) { true }
        val stop = if (upAt == null) n else minute(upAt).coerceIn(0, n)
        val onset = (FALL_ASLEEP_MIN until stop).firstOrNull { !stirring[it] && busy(it, it + QUIET_MIN - 1) <= QUIET_ALLOWED }
        if (onset != null) {
            var up = (stop - 1 downTo max(onset, stop - 61) + 1).firstOrNull { !stirring[it] && busy(it - QUIET_MIN + 1, it) <= QUIET_ALLOWED }?.plus(1) ?: stop
            if (upAt == null) up = min(up, n - GET_UP_MIN)
            for (i in onset until up) awake[i] = false
            val rule = if (twoPeople) TWO_PEOPLE else NORMAL
            for (i in onset..up - rule.minutes) {
                val hits = (i until i + rule.minutes).filter { active[it] >= rule.seconds }
                if (hits.size >= rule.active) for (q in hits.first()..hits.last()) awake[q] = true
            }
        }
        return Result(awake, start, end)
    }

    private const val FELT_SECONDS = 3.0

    /** Display "wavy" movement curve (04 §3.7). Returns (timesMs, values) or null. */
    fun wavyCurve(movements: List<Movement>, start: Long, end: Long): Pair<LongArray, DoubleArray>? {
        val dur = end - start
        if (movements.isEmpty() || dur < 600_000) return null
        val n = max(2, (dur / 180_000.0).roundToInt())
        val ts = LongArray(n) { start + dur * it / (n - 1) }
        fun kk(dtS: Double) = exp(-dtS * dtS / 720_000)
        val f = DoubleArray(n) { i -> movements.sumOf { kk((ts[i] - it.timeMs) / 1000.0) } }
        val idx = if (dur <= 3_600_000) (0 until n).toList()
            else (0 until n).filter { ts[it] > start + 3_600_000 && ts[it] < end - 3_600_000 }.ifEmpty { (0 until n).toList() }
        val norm = max(idx.maxOf { f[it] }, 0.001)
        for (i in 0 until n) {
            f[i] = f[i] / norm + kk((ts[i] - start) / 1000.0) + kk((end - ts[i]) / 1000.0)
            f[i] = min(f[i], 1.0) + ((sin((ts[i] - start) / 1000.0) * 8) % 5) * 0.0025
        }
        val fL = ((dur - 3_600_000) / 18_000_000.0).coerceIn(0.0, 1.0)
        val mn = f.min(); val mx = f.max()
        val range = if (mx - mn > 0) mx - mn else 1.0
        for (i in 0 until n) f[i] = (((f[i] - mn) / range) * fL + (1 - fL) * f[i] + 0.05) / 1.05
        return ts to f
    }
}
