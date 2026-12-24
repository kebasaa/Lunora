package io.github.kebasaa.lunora.core.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Breathing rate from the loudness of the breathing band (03 §6.3), at event-frame resolution.
 *
 * Breathing is a rhythm: the sound is alike one and two breaths later, and differs half a breath and one and a half
 * breaths later. A period only counts as far as both hold, so noise, slow drifts and single sounds give next to nothing.
 */
object BreathingRate {
    /** [confidence] 0..1. Random noise stays well below [MIN_CONFIDENCE]. */
    data class Estimate(val bpm: Double?, val confidence: Double)

    const val MIN_CONFIDENCE = 0.3
    /** Share of the night in which breathing must be heard before the sleep phases use it. */
    const val ENOUGH_TRACKED = 0.2

    private const val SHORTEST_S = 1.5
    private const val LONGEST_S = 10.0
    private const val NEIGHBOUR_MS = 150_000L
    private const val NEIGHBOURS = 3
    private const val AGREE = 0.12

    /**
     * [env] is the level of the breathing band in dB for the last 60 s (one value per frame of [frameS] seconds),
     * [movementFraction] the share of frames with movement.
     */
    fun estimate(env: DoubleArray, frameS: Double = MelFrontEnd.EVENT_FRAME_SECONDS, movementFraction: Double = 0.0): Estimate {
        val none = Estimate(null, 0.0)
        val minLag = (SHORTEST_S / frameS).toInt()
        val maxLag = (LONGEST_S / frameS).toInt()
        val n = env.size
        // Two breaths of the longest period must fit in twice.
        if (movementFraction > 0.3 || minLag < 4 || n < 3 * maxLag) return none
        val x = prepare(env)
        var r0 = 0.0
        for (v in x) r0 += v * v
        if (r0 <= 1e-9 * n) return none
        val r = DoubleArray(2 * maxLag + 3) { lag ->
            var s = 0.0
            for (i in 0 until n - lag) s += x[i] * x[i + lag]
            s / r0 * n / (n - lag)
        }
        fun at(lag: Double): Double { val i = lag.toInt(); val f = lag - i; return r[i] * (1 - f) + r[i + 1] * f }
        val score = DoubleArray(maxLag + 2) { lag ->
            if (lag < minLag - 1) 0.0
            else min(r[lag] - at(lag / 2.0), at(min(2.0 * lag, 2.0 * maxLag + 1)) - at(1.5 * lag)) / 2
        }
        var top = minLag
        for (lag in minLag..maxLag) if (score[lag] > score[top]) top = lag
        if (score[top] <= 0) return none
        // The first peak that is about as good as the best one: three breaths are not one long breath.
        val best = (minLag..top).firstOrNull { score[it] >= 0.85 * score[top] && score[it] >= score[it - 1] && score[it] >= score[it + 1] } ?: top
        val a = score[best - 1]; val b = score[best]; val c = score[best + 1]
        val den = a - 2 * b + c
        val shift = if (den < 0) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
        return Estimate(60 / ((best + shift) * frameS), (b * 1.2).coerceIn(0.0, 1.0))
    }

    /** Without its trend, without single loud sounds, and lightly smoothed. */
    private fun prepare(env: DoubleArray): DoubleArray {
        val n = env.size
        val mean = env.average()
        val mid = (n - 1) / 2.0
        var st = 0.0; var tt = 0.0
        for (i in 0 until n) { st += (i - mid) * (env[i] - mean); tt += (i - mid) * (i - mid) }
        val x = DoubleArray(n) { env[it] - mean - (it - mid) * st / tt }
        val typical = x.sorted()[n / 2]
        val limit = 3 * 1.4826 * x.map { abs(it - typical) }.sorted()[n / 2]
        for (i in 0 until n) x[i] = (x[i] - typical).coerceIn(-limit, limit)
        val y = DoubleArray(n) { (x[max(0, it - 1)] + x[it] + x[min(n - 1, it + 1)]) / 3 }
        val m = y.average()
        for (i in 0 until n) y[i] -= m
        return y
    }

    /** The rates to believe, null elsewhere: clear by themselves, and several estimates within minutes agree. */
    fun accept(estimates: List<Pair<Long, Estimate>>): List<Pair<Long, Double?>> {
        val clear = estimates.map { (t, e) -> t to e.bpm?.takeIf { e.confidence >= MIN_CONFIDENCE } }
        return clear.mapIndexed { i, (t, bpm) ->
            fun agrees(k: Int): Boolean { val o = clear[k].second; return o != null && bpm != null && abs(o / bpm - 1) <= AGREE }
            var found = 0
            var k = i - 1
            while (k >= 0 && t - clear[k].first <= NEIGHBOUR_MS) { if (agrees(k)) found++; k-- }
            k = i + 1
            while (k < clear.size && clear[k].first - t <= NEIGHBOUR_MS) { if (agrees(k)) found++; k++ }
            t to bpm?.takeIf { found >= NEIGHBOURS }
        }
    }

    data class Summary(val medianBpm: Double, val trackedRatio: Double)

    /** Of a night's [accepted] rates. */
    fun summary(accepted: List<Pair<Long, Double?>>): Summary? {
        val ok = accepted.mapNotNull { it.second }
        val m = median(ok) ?: return null
        return Summary(m, ok.size.toDouble() / accepted.size)
    }
}

/**
 * Hourly clip selection (03 §4.2): at most 3 clips per category per block plus one random snore clip.
 * Works on candidate events; the audio is handled by the caller.
 */
class ClipSelector(private val random01: () -> Double = Math::random) {
    data class Pick(val event: SoundEvent, val rule: String, val replaces: SoundEvent?)

    private val stored = HashMap<SoundClass, MutableList<SoundEvent>>()
    private var snoreCandidate: SoundEvent? = null
    private var snoreSeen = 0

    /** The block's current random snore candidate (changes as reservoir sampling replaces it). */
    val currentSnore: SoundEvent? get() = snoreCandidate

    /** Feed one 10 s batch's events. Returns the clip to store for this batch, if any. */
    fun batch(events: List<SoundEvent>): Pick? {
        val snore = events.filter { it.cls == SoundClass.SNORING && it.score > 0.6 }.maxByOrNull { it.score }
        if (snore != null) {
            snoreSeen++
            if (random01() < 1.0 / snoreSeen) snoreCandidate = snore
            return null
        }
        var best: Pick? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for ((cls, evs) in events.filter { it.score >= it.cls.clipThreshold }.groupBy { it.cls }) {
            val e = evs.maxBy { it.score }
            val list = stored[cls].orEmpty()
            val (score, replaces) = if (list.size >= 3) {
                val low = list.minBy { it.score }
                (e.score - low.score) to low
            } else e.score to null
            if (list.size >= 3 && score <= 0) continue
            if (score > bestScore) { bestScore = score; best = Pick(e, "threshold", replaces) }
        }
        best?.let { p ->
            val list = stored.getOrPut(p.event.cls) { mutableListOf() }
            p.replaces?.let { list.remove(it) }
            list += p.event
        }
        return best
    }

    /** End of the 1 h block (or session stop): returns the random snore clip, and resets. */
    fun endBlock(): Pick? {
        val s = snoreCandidate?.let { Pick(it, "random", null) }
        stored.clear(); snoreCandidate = null; snoreSeen = 0
        return s
    }
}
