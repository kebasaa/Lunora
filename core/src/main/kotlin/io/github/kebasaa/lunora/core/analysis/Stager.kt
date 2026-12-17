package io.github.kebasaa.lunora.core.analysis

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Per-epoch features for the heuristic stager (04 §5.1). */
class EpochFeatures(
    val mov: DoubleArray,
    val breathRate: DoubleArray,
    val snore: DoubleArray,
    val talk: BooleanArray,
    val level: DoubleArray,
)

/** Lunora heuristic stager (04 §5). Produces awake/light/REM/deep per 30 s epoch. */
object HeuristicStager {
    const val EPOCH_MS = 30_000L
    const val VERSION = "heuristic-stages-v1"

    fun epochCount(start: Long, end: Long) = max(1, ((end - start + EPOCH_MS - 1) / EPOCH_MS).toInt())

    /** Build features from raw streams. Breathing estimates are (timeMs, bpm?) at ~30 s cadence. */
    fun features(
        start: Long, end: Long,
        movements: List<Movement>,
        breathing: List<Pair<Long, Double?>> = emptyList(),
        snores: List<Pair<Long, Long>> = emptyList(),
        talks: List<Pair<Long, Long>> = emptyList(),
        levels: List<Pair<Long, Double>> = emptyList(),
    ): EpochFeatures {
        val n = epochCount(start, end)
        fun idx(t: Long) = ((t - start) / EPOCH_MS).toInt().coerceIn(0, n - 1)
        val mov = DoubleArray(n)
        for (m in movements) mov[idx(m.timeMs)] += m.intensity
        val br = DoubleArray(n) { Double.NaN }
        if (breathing.isNotEmpty()) for (i in 0 until n) {
            val tc = start + i * EPOCH_MS + EPOCH_MS / 2
            val near = breathing.minBy { kotlin.math.abs(it.first - tc) }
            if (kotlin.math.abs(near.first - tc) <= 60_000) br[i] = near.second ?: Double.NaN
        }
        val snore = DoubleArray(n)
        for ((a, b) in snores) {
            var t = a
            while (t < b) {
                val i = idx(t)
                val eEnd = start + (i + 1) * EPOCH_MS
                val seg = min(b, eEnd) - t
                snore[i] += seg.toDouble() / EPOCH_MS
                t = max(eEnd, t + 1)
            }
        }
        val talk = BooleanArray(n)
        for ((a, b) in talks) for (i in idx(a)..idx(b)) talk[i] = true
        val level = DoubleArray(n) { Double.NaN }
        levels.groupBy { idx(it.first) }.forEach { (i, l) -> level[i] = l.map { it.second }.sorted()[l.size / 2] }
        return EpochFeatures(mov, br, snore.map { min(it, 1.0) }.toDoubleArray(), talk, level)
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
        val density = gaussianSmooth(f.mov, 2.0)
        val p90 = percentile(density, 0.9)
        val p40 = percentile(f.mov, 0.4)
        val tNightH = DoubleArray(n) { if (onsetEpoch == null) -1.0 else (it - onsetEpoch) * EPOCH_MS / 3_600_000.0 }
        val breathVar = DoubleArray(n) { i ->
            val w = (max(0, i - 10)..min(n - 1, i + 10)).map { f.breathRate[it] }.filter { !it.isNaN() }
            if (w.size < 3) Double.NaN else {
                val m = w.average(); sqrt(w.sumOf { (it - m) * (it - m) } / w.size) / m
            }
        }
        // Length of the zero-movement run each epoch belongs to.
        val stillRun = IntArray(n)
        var i = 0
        while (i < n) {
            if (f.mov[i] != 0.0) { i++; continue }
            var j = i
            while (j < n && f.mov[j] == 0.0) j++
            for (q in i until j) stillRun[q] = j - i
            i = j
        }
        val out = Array(n) { Stage.LIGHT }
        var lastRemStart = Int.MIN_VALUE / 2
        val epochsPerHour = (3_600_000 / EPOCH_MS).toInt()
        for (e in 0 until n) {
            val awake = awakeTimeline.getOrElse(e) { true } || (p90 > 0 && density[e] > p90) || (f.talk[e] && f.mov[e] > 0)
            out[e] = when {
                awake -> Stage.AWAKE
                stillRun[e] >= 6 && !breathVar[e].isNaN() && breathVar[e] < 0.06 && tNightH[e] in 0.0..4.5 -> Stage.DEEP
                f.mov[e] <= p40 && !breathVar[e].isNaN() && breathVar[e] >= 0.10 && f.snore[e] == 0.0 &&
                    tNightH[e] >= 1.0 && (e - lastRemStart >= epochsPerHour || (e > 0 && out[e - 1] == Stage.REM)) -> {
                    if (e == 0 || out[e - 1] != Stage.REM) lastRemStart = e
                    Stage.REM
                }
                else -> Stage.LIGHT
            }
        }
        return constrain(majority(out), onsetEpoch)
    }

    private fun majority(s: Array<Stage>): Array<Stage> = Array(s.size) { i ->
        val w = (max(0, i - 2)..min(s.size - 1, i + 2)).map { s[it] }
        val best = w.groupingBy { it }.eachCount().maxBy { it.value }
        if (best.value >= 3) best.key else s[i]
    }

    private fun constrain(s: Array<Stage>, onset: Int?): Array<Stage> {
        val n = s.size
        if (onset != null) for (q in 0 until min(n, onset + 120)) if (s[q] == Stage.REM) s[q] = Stage.LIGHT
        for (q in max(0, n - 180) until n) if (s[q] == Stage.DEEP) s[q] = Stage.LIGHT
        for (q in max(0, n - 6) until n) s[q] = Stage.AWAKE
        // Minimum durations: deep and REM runs shorter than 5 min become light.
        var i = 0
        while (i < n) {
            var j = i
            while (j < n && s[j] == s[i]) j++
            if ((s[i] == Stage.DEEP || s[i] == Stage.REM) && j - i < 10) for (q in i until j) s[q] = Stage.LIGHT
            i = j
        }
        return s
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
