package io.github.kebasaa.lunora.core.audio

import kotlin.math.max

/** DSP breathing-rate estimator (03 §6.3), at event-frame resolution. */
object BreathingRate {
    data class Estimate(val bpm: Double?, val confidence: Double)

    const val MIN_CONFIDENCE = 0.3

    /**
     * [env] is the breath-band envelope for the last 60 s (one value per frame of [frameS] seconds),
     * [movementFraction] the share of frames with movement.
     */
    fun estimate(env: DoubleArray, frameS: Double = MelFrontEnd.EVENT_FRAME_SECONDS, movementFraction: Double = 0.0): Estimate {
        if (movementFraction > 0.3 || env.size < 10) return Estimate(null, 0.0)
        val win = max(1, (5.0 / frameS).toInt())
        // Detrend: subtract a centred 5 s moving average.
        val x = DoubleArray(env.size) { i ->
            val lo = max(0, i - win / 2); val hi = minOf(env.size - 1, i + win / 2)
            var s = 0.0
            for (k in lo..hi) s += env[k]
            env[i] - s / (hi - lo + 1)
        }
        val minLag = (1.5 / frameS).toInt().coerceAtLeast(1)
        val maxLag = (10.0 / frameS).toInt().coerceAtMost(x.size - 2)
        if (maxLag <= minLag + 1) return Estimate(null, 0.0)
        var r0 = 0.0
        for (v in x) r0 += v * v
        if (r0 <= 1e-12) return Estimate(null, 0.0)
        val r = DoubleArray(maxLag + 2)
        for (lag in minLag - 1..maxLag + 1) {
            if (lag < 1 || lag >= x.size) continue
            var s = 0.0
            for (i in 0 until x.size - lag) s += x[i] * x[i + lag]
            r[lag] = s / r0 * x.size / (x.size - lag)
        }
        // Take the first local maximum close to the global one, so multiples of the period don't win.
        var top = minLag
        for (lag in minLag..maxLag) if (r[lag] > r[top]) top = lag
        var best = top
        for (lag in minLag..maxLag) {
            if (r[lag] >= 0.9 * r[top] && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1]) { best = lag; break }
        }
        // Parabolic interpolation around the peak.
        val a = r[best - 1]; val b = r[best]; val c = r[best + 1]
        val den = a - 2 * b + c
        val shift = if (den != 0.0) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
        val tau = (best + shift) * frameS
        val bpm = 60.0 / tau
        val conf = b.coerceIn(0.0, 1.0)
        if (bpm < 6 || bpm > 40) return Estimate(null, conf)
        return Estimate(bpm, conf)
    }

    data class Summary(val medianBpm: Double, val trackedRatio: Double)

    fun summary(estimates: List<Estimate>): Summary? {
        if (estimates.isEmpty()) return null
        val ok = estimates.filter { it.bpm != null && it.confidence >= MIN_CONFIDENCE }.map { it.bpm!! }
        val m = median(ok) ?: return null
        return Summary(m, ok.size.toDouble() / estimates.size)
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
