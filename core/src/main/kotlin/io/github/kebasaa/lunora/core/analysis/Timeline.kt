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

/** Legacy asleep/awake timeline from movement only (04 §3). */
object LegacyTimeline {
    const val POINTS = 300
    const val SIGMA_MS = 672_000.0
    const val VERSION = "movement-v1"

    private fun k(dt: Double) = exp(-dt * dt / (2 * SIGMA_MS * SIGMA_MS))
    private val cutoff = SIGMA_MS * kotlin.math.sqrt(2 * kotlin.math.ln(1e8))

    class Result(val asleep: List<Pair<Long, Long>>, val curve: DoubleArray, val decisions: BooleanArray) {
        /** Segments covering the session: asleep and awake. */
        fun segments(start: Long, end: Long): List<Segment> {
            val out = ArrayList<Segment>()
            var t = start
            for ((a, b) in asleep) {
                if (a > t) out += Segment(t, a, Stage.AWAKE)
                out += Segment(max(a, t), b, Stage.ASLEEP)
                t = b
            }
            if (t < end) out += Segment(t, end, Stage.AWAKE)
            return out.filter { it.endMs > it.startMs }
        }
    }

    fun compute(movements: List<Movement>, start: Long, end: Long, soundBased: Boolean): Result {
        val n = POINTS
        val dur = (end - start).toDouble()
        val t = DoubleArray(n) { start + dur * it / (n - 1) }
        var w = movements.map { it.intensity * if (it.delayed) 5 else 1 }
        val meanTrunc = if (w.isEmpty()) 0.0 else w.map { it.toLong().toDouble() }.average()
        if (meanTrunc > 0) w = w.map { min(it / meanTrunc, 2.0) }

        val raw = DoubleArray(n)
        var runningMax = 0.0
        for (i in 0 until n) {
            var v = 0.0
            for ((j, m) in movements.withIndex()) {
                val dt = t[i] - m.timeMs
                if (kotlin.math.abs(dt) <= cutoff) v += k(dt) * if (soundBased) w[j] else 0.05
            }
            val dtEnd = (end - t[i]) + if (soundBased) 360_000 else -60_000
            if (kotlin.math.abs(dtEnd) <= cutoff) {
                if (soundBased) v += k(dtEnd) * max(runningMax, v)
                else if (v < 0.8 * runningMax) v += k(dtEnd) * 0.05
            }
            raw[i] = v
            runningMax = max(runningMax, v)
        }

        // Normalise over (start + 1 h, end - 1 h).
        val mid = (0 until n).filter { t[it] > start + 3_600_000 && t[it] < end - 3_600_000 }.ifEmpty { (0 until n).toList() }
        val lo = mid.minOf { raw[it] }
        var hi = mid.maxOf { raw[it] }
        if (hi < 0.1) hi = 0.5
        val v = DoubleArray(n) { i ->
            when {
                soundBased && hi - lo > 0 -> max(0.0, (raw[i] - lo) / (hi - lo))
                !soundBased && hi > 0 -> raw[i] / hi
                else -> raw[i]
            }
        }
        for (i in 0 until min(4, n)) v[i] = 1.0

        val tailMean = ((max(0, n - 295) until n).sumOf { min(v[it], 1.0) } + 5) / 300
        val rawMean = raw.average()
        val thrTail = 1.75 * tailMean
        val thrBase = max(1.5 * rawMean, 0.4)

        // Valleys and peaks.
        val valley = BooleanArray(n) { i ->
            i in 1 until n - 1 && ((v[i - 1] > v[i] && v[i] < v[i + 1]) || (v[i] == 0.0 && v[i - 1] > 0.0))
        }
        val peak = BooleanArray(n) { i -> i in 1 until n - 1 && v[i - 1] < v[i] && v[i] > v[i + 1] }
        val valleyIdx = (0 until n).filter { valley[it] }
        val lastValley = valleyIdx.lastOrNull() ?: -1
        val lastPeak = (0 until n).lastOrNull { peak[it] } ?: -1

        val decisions = BooleanArray(n)
        var c = 3
        var run = 0
        val transitions = ArrayList<Pair<Int, Boolean>>() // (point, isOnset)
        for (i in 0 until n) {
            val x = min(v[i], 1.0039)
            val near = c >= 0 && run { 
                val p = valleyIdx.lastOrNull { it <= i }
                val next = valleyIdx.firstOrNull { it > i } ?: n
                val inHead = p != null && i - p < min(next - p, 32)
                val laterPeakNoValley = lastPeak > i && lastValley <= i
                inHead || laterPeakNoValley
            }
            val asleep = when {
                x <= 0.75 -> true
                near -> false
                x <= thrTail && x <= 1.0 -> true
                x > 1.0 -> false
                raw[i] > 0.15 * (run / 300.0) * (run / 300.0) + thrBase -> false
                else -> true
            }
            decisions[i] = asleep
            if (asleep) {
                run++
                if (c > -5) { c--; if (c == 0) { transitions += i to true; c = -5 } }
            } else {
                run = 0
                if (c < 3) { c++; if (c == 0) { transitions += max(0, i - 5) to false; c = 3 } }
            }
        }

        // Pair transitions into asleep intervals, dropping pairs that are too close.
        val times = transitions.map { (i, onset) -> t[i].toLong() to onset }.toMutableList()
        val minGap = min(dur / 30, 600_000.0)
        var changed = true
        while (changed) {
            changed = false
            for (q in 0 until times.size - 1) {
                if (times[q + 1].first - times[q].first < minGap) {
                    times.removeAt(q + 1); times.removeAt(q); changed = true; break
                }
            }
        }
        val asleep = ArrayList<Pair<Long, Long>>()
        var open: Long? = null
        for ((tm, onset) in times) {
            if (onset && open == null) open = tm
            else if (!onset && open != null) { asleep += open to tm; open = null }
        }
        open?.let { asleep += it to end }
        return Result(asleep, v, decisions)
    }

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
