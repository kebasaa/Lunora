package io.github.kebasaa.lunora.core.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Per-epoch features for the heuristic stager (04 §5.1). [breathRate] is NaN where breathing wasn't heard. */
class EpochFeatures(val mov: DoubleArray, val breathRate: DoubleArray)

/**
 * Lunora heuristic stager (04 §5): awake/light/REM/deep per 30 s epoch.
 *
 * Every epoch gets a score for deep and for REM sleep; light sleep is 0. The scores come from how still the night is, how
 * long sleep has lasted (deep sleep early, REM late), the 90 min sleep cycle and, where it was heard, how even
 * breathing is. The phases are then the most plausible course through these scores, since each change costs something.
 * Nothing forces a share of a phase onto a night: a restless one has little deep sleep.
 */
object HeuristicStager {
    const val EPOCH_MS = 30_000L
    const val VERSION = "heuristic-stages-v2"

    private const val PER_HOUR = 120
    private const val CYCLE = 180
    /** How much deep and REM sleep need to speak for them. Set with made-up nights, not fitted to a person. */
    private const val DEEP_BASE = -2.5
    private const val REM_BASE = -2.3
    private const val MIN_RUN = 10
    /** After so many awake epochs a new sleep cycle begins. */
    private const val NEW_CYCLE_AFTER = 20
    private const val NEVER = -1e9
    private val STAGES = arrayOf(Stage.LIGHT, Stage.DEEP, Stage.REM)
    /** Cost of changing from one of [STAGES] to another. */
    private val CHANGE = arrayOf(doubleArrayOf(0.0, 4.0, 4.0), doubleArrayOf(4.0, 0.0, 8.0), doubleArrayOf(4.0, 8.0, 0.0))

    fun epochCount(start: Long, end: Long) = max(1, ((end - start + EPOCH_MS - 1) / EPOCH_MS).toInt())

    /** Build features from raw streams. Breathing rates are (timeMs, bpm?) at ~30 s cadence. */
    fun features(start: Long, end: Long, movements: List<Movement>, breathing: List<Pair<Long, Double?>> = emptyList()): EpochFeatures {
        val n = epochCount(start, end)
        fun idx(t: Long) = ((t - start) / EPOCH_MS).toInt().coerceIn(0, n - 1)
        val mov = DoubleArray(n)
        for (m in movements) mov[idx(m.timeMs)] += m.intensity
        val br = DoubleArray(n) { Double.NaN }
        for ((t, bpm) in breathing) if (bpm != null) br[idx(t)] = bpm
        return EpochFeatures(mov, br)
    }

    fun gaussianSmooth(x: DoubleArray, sigma: Double): DoubleArray {
        val r = (3 * sigma).toInt()
        val k = DoubleArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)) }
        return DoubleArray(x.size) { i ->
            var s = 0.0; var ws = 0.0
            for (j in -r..r) { val q = i + j; if (q in x.indices) { s += x[q] * k[j + r]; ws += k[j + r] } }
            if (ws > 0) s / ws else 0.0
        }
    }

    fun percentile(x: DoubleArray, q: Double): Double {
        if (x.isEmpty()) return 0.0
        val s = x.sorted()
        return s[((s.size - 1) * q).toInt()]
    }

    /**
     * [awakeTimeline] says, per epoch, whether the §3 timeline marks it awake. [onsetEpoch] = first asleep epoch.
     */
    fun stage(f: EpochFeatures, awakeTimeline: BooleanArray, onsetEpoch: Int?): Array<Stage> {
        val n = f.mov.size
        val out = Array(n) { Stage.AWAKE }
        if (onsetEpoch == null) return out
        val awake = BooleanArray(n) { awakeTimeline.getOrElse(it) { true } }
        val still = stillMinutes(f.mov, awake)
        val restless = gaussianSmooth(DoubleArray(n) { min(f.mov[it], 5.0) }, 4.0)
        val deep = DoubleArray(n)
        val rem = DoubleArray(n)
        var cycleStart: Int = onsetEpoch
        var awakeFor = 0
        for (e in 0 until n) {
            if (awake[e]) { awakeFor++; continue }
            if (awakeFor >= NEW_CYCLE_AFTER) cycleStart = e
            awakeFor = 0
            val hours = (e - onsetEpoch).toDouble() / PER_HOUR
            val cycle = (e - cycleStart).toDouble() / CYCLE
            val calm = min(0.7, still[e] / (still[e] + 8))
            val rest = 1 - exp(-restless[e] / 0.5)
            val early = ((5 - hours) / 4).coerceIn(0.0, 1.0)
            val late = ((hours - 1) / 5).coerceIn(0.0, 1.0)
            val even = evenBreathing(f.breathRate, e)
            deep[e] = DEEP_BASE + 2 * calm + 1.5 * early + 1.5 * cos(2 * PI * (cycle - 0.4)) - 3 * rest + 1.2 * even
            rem[e] = if (hours < 1) NEVER else
                REM_BASE + 0.8 * calm + 1.8 * late + 1.6 * cos(2 * PI * (cycle - 0.9)) - 1.5 * rest - 1.2 * even
        }
        var i = 0
        while (i < n) {
            if (awake[i]) { i++; continue }
            var j = i
            while (j < n && !awake[j]) j++
            course(deep, rem, i, j, out)
            i = j
        }
        dropShortRuns(out)
        return out
    }

    /** Minutes without movement around each epoch, 0 if it has movement. */
    private fun stillMinutes(mov: DoubleArray, awake: BooleanArray): DoubleArray {
        val out = DoubleArray(mov.size)
        var i = 0
        while (i < mov.size) {
            if (mov[i] > 0 || awake[i]) { i++; continue }
            var j = i
            while (j < mov.size && mov[j] <= 0 && !awake[j]) j++
            for (q in i until j) out[q] = (j - i) / 2.0
            i = j
        }
        return out
    }

    /** 1 = very even breathing in the minutes around [e], as in deep sleep; -1 = uneven, as in REM; 0 = in between or not heard. */
    private fun evenBreathing(rate: DoubleArray, e: Int): Double {
        val w = (max(0, e - 10)..min(rate.size - 1, e + 10)).map { rate[it] }.filter { !it.isNaN() }
        if (w.size < 5) return 0.0
        val m = w.average()
        val variation = sqrt(w.sumOf { (it - m) * (it - m) } / w.size) / m
        return ((0.10 - variation) / 0.05).coerceIn(-1.0, 1.0)
    }

    /** Most plausible course of light, deep and REM sleep from epoch [from] until [to] (Viterbi). Sleep starts light. */
    private fun course(deep: DoubleArray, rem: DoubleArray, from: Int, to: Int, out: Array<Stage>) {
        fun score(e: Int, s: Int) = when (s) { 1 -> deep[e]; 2 -> rem[e]; else -> 0.0 }
        val before = Array(to - from) { IntArray(STAGES.size) }
        var best = DoubleArray(STAGES.size) { score(from, it) - CHANGE[0][it] }
        for (e in from + 1 until to) {
            val last = best
            best = DoubleArray(STAGES.size) { s ->
                val p = STAGES.indices.maxBy { last[it] - CHANGE[it][s] }
                before[e - from][s] = p
                last[p] - CHANGE[p][s] + score(e, s)
            }
        }
        var s = STAGES.indices.maxBy { best[it] }
        for (e in to - 1 downTo from) {
            out[e] = STAGES[s]
            s = before[e - from][s]
        }
    }

    /** Deep and REM sleep of less than 5 min become light. */
    private fun dropShortRuns(s: Array<Stage>) {
        var i = 0
        while (i < s.size) {
            val stage = s[i]
            var j = i
            while (j < s.size && s[j] == stage) j++
            if ((stage == Stage.DEEP || stage == Stage.REM) && j - i < MIN_RUN) for (q in i until j) s[q] = Stage.LIGHT
            i = j
        }
    }

    fun toSegments(stages: Array<Stage>, start: Long, end: Long): List<Segment> {
        val out = ArrayList<Segment>()
        var i = 0
        while (i < stages.size) {
            var j = i
            while (j < stages.size && stages[j] == stages[i]) j++
            out += Segment(start + i * EPOCH_MS, min(end, start + j * EPOCH_MS), stages[i])
            i = j
        }
        return out.filter { it.endMs > it.startMs }
    }
}

/** Summary from segments (04 §4.5, 06 §1.2). */
data class SleepSummary(
    val timeInBedS: Int,
    val timeAsleepS: Int,
    val latencyS: Int?,
    val awakenings: Int,
    val efficiency: Double?,
    val finalAwakeningMs: Long?,
    val stageSeconds: Map<Stage, Int>,
) {
    companion object {
        fun of(segments: List<Segment>, start: Long, end: Long): SleepSummary {
            val sleep = segments.filter { it.stage != Stage.AWAKE }
            val asleepS = (sleep.sumOf { it.durationMs } / 1000).toInt()
            val first = sleep.firstOrNull()
            val onset = sleep.firstOrNull { it.durationMs > 300_000 } ?: first
            val latency = if (onset == null || first!!.startMs <= start) null else ((onset.startMs - start) / 1000).toInt()
            val last = sleep.lastOrNull()
            val awakenings = if (first == null) 0 else segments.count {
                it.stage == Stage.AWAKE && it.startMs >= first.endMs && it.endMs <= last!!.startMs
            }
            val tib = ((end - start) / 1000).toInt()
            return SleepSummary(
                tib, asleepS, latency, awakenings, if (tib > 0) asleepS.toDouble() / tib else null, last?.endMs,
                segments.groupBy { it.stage }.mapValues { (_, v) -> (v.sumOf { it.durationMs } / 1000).toInt() },
            )
        }
    }
}

/** Display curve for sessions with stages (04 §6). */
object StageGraph {
    fun curve(segments: List<Segment>, movements: List<Movement>, start: Long, end: Long): DoubleArray {
        val n = HeuristicStager.epochCount(start, end)
        val st = DoubleArray(n) { e ->
            val c = start + e * HeuristicStager.EPOCH_MS + 15_000
            val a = c - 150_000; val b = c + 150_000
            val overlap = HashMap<Stage, Long>()
            for (s in segments) {
                val o = min(b, s.endMs) - max(a, s.startMs)
                if (o > 0) overlap[s.stage] = (overlap[s.stage] ?: 0) + o
            }
            (overlap.maxByOrNull { it.value }?.key ?: Stage.AWAKE).height.toDouble()
        }
        for (e in max(0, n - 6) until n) st[e] = 3.0
        val sm = padSmooth(st, 21, 5.0, 3.0)
        if (n > 0) sm[n - 1] = 3.0
        val dens = DoubleArray(n)
        for (m in movements) {
            val e = ((m.timeMs - start) / HeuristicStager.EPOCH_MS).toInt()
            if (e in 0 until n) dens[e] += m.intensity / 30_000.0
        }
        val md = padSmooth(dens, 55, 10.0, 0.0)
        val p20 = HeuristicStager.percentile(md, 0.2)
        val p80 = HeuristicStager.percentile(md, 0.8)
        val r = if (p80 - p20 > 0) p80 - p20 else 1.0
        return DoubleArray(n) { (sm[it] + ((md[it] - p20) / r).coerceIn(0.0, 0.7)).coerceIn(0.0, 3.0) }
    }

    private fun padSmooth(x: DoubleArray, taps: Int, sigma: Double, pad: Double): DoubleArray {
        val r = taps / 2
        val k = DoubleArray(taps) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)) }
        val ks = k.sum()
        return DoubleArray(x.size) { i ->
            var s = 0.0
            for (j in -r..r) s += k[j + r] * (x.getOrNull(i + j) ?: pad)
            s / ks
        }
    }
}
