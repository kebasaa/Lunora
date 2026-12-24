package io.github.kebasaa.lunora.core.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * DSP movement and snore detector (03 §3.5 B). Consumes mel frames and emits, per 92.70 ms event frame,
 * movement and snore likelihoods plus the breathing-band envelope.
 *
 * Every mel band is compared with its own typical level (the median of the last minute) and its usual variation, so
 * steady noise, also with fixed tones, counts as silence whatever its level. When the background jumps and stays there,
 * the detector takes over the new level within seconds and says so in [Output.jumpFrames].
 */
class DspDetector {
    /**
     * [rise]: dB above the typical level between 1.2 and 16 kHz, where rustling shows. [voiceRise]: the same for
     * 0.1 to 2 kHz, where snoring and voices are. [breathEnv]: mean level (dB) from 150 Hz to 2 kHz, every band with the same weight.
     * [excess] and [excessHigh]: energy above the background from 0.5 to 16 kHz, and the part of it above 4 kHz.
     * [highLevel]: mean level (dB) from 4 to 16 kHz, where electrical noise shows.
     * [jumpFrames]: normally 0; otherwise the background has changed for good, and this many frames belong to the change.
     */
    class Output(
        val movement: Double, val snore: Double, val breathEnv: Double, val lowBand: Double, val level: Double,
        val rise: Double, val voiceRise: Double, val excess: Double, val excessHigh: Double, val highLevel: Double, val jumpFrames: Int,
    )

    private val wide = MelFrontEnd.bandsBetween(1_200.0, 16_000.0)
    private val high = MelFrontEnd.bandsBetween(4_000.0, 16_000.0)
    private val heard = MelFrontEnd.bandsBetween(500.0, 16_000.0)
    private val voice = MelFrontEnd.bandsBetween(100.0, 2_000.0)
    private val low = MelFrontEnd.bandsBetween(100.0, 500.0)
    private val breath = MelFrontEnd.bandsBetween(150.0, 2_000.0)

    // Ring buffers at event-frame resolution.
    private val bandHist = Array(MelFrontEnd.MEL_BANDS) { Ring(WINDOW_60S) }
    private val riseHist = Ring(WINDOW_60S)
    private val recentRise = Ring(JUMP_FRAMES)
    private val lowEnvHist = Ring(WINDOW_30S)

    private val typical = DoubleArray(MelFrontEnd.MEL_BANDS)
    private val db = DoubleArray(MelFrontEnd.MEL_BANDS)
    private var threshold = MIN_RISE_DB
    private var spread = MIN_SPREAD_DB
    private var periodicity = 0.0

    private var melCount = 0
    private val sumPow = DoubleArray(MelFrontEnd.MEL_BANDS)
    private var closed = 0L
    private var maxSpl = 0.0

    /** Returns an [Output] every 8 mel frames, else null. */
    fun push(f: MelFrame): Output? {
        for (m in 0 until MelFrontEnd.MEL_BANDS) sumPow[m] += f.melPow[m].toDouble()
        if (f.splDb > maxSpl) maxSpl = f.splDb.toDouble()
        melCount++
        if (melCount < MelFrontEnd.MEL_PER_EVENT_FRAME) return null

        // Close an event frame.
        var tot = 0.0; var lowP = 0.0
        for (m in 0 until MelFrontEnd.MEL_BANDS) {
            val p = sumPow[m] / melCount
            db[m] = 10 * log10(max(p, 1e-12))
            bandHist[m].add(db[m])
            if (m >= low.first) tot += p
            if (m in low) lowP += p
        }
        val lowRatio = if (tot > 0) lowP / tot else 0.0
        lowEnvHist.add(lowP)
        closed++
        // Often in the first seconds, then about every 2 s.
        if (if (closed < WARM_UP) closed % 4 == 1L else closed % (2 * UPDATE_EVERY) == 0L) updateTypical()
        if (closed % UPDATE_EVERY == 0L) {
            periodicity = lowEnvHist.periodicity(minLag = (2.5 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt(),
                maxLag = (8.0 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt())
        }

        val rise = riseIn(wide)
        riseHist.add(rise)
        recentRise.add(rise)
        var movement = 0.0
        if (closed >= WARM_UP) {
            val share = wide.count { db[it] - typical[it] > threshold / 2 }.toDouble() / wide.count()
            movement = sigmoid(rise - threshold) * min(1.0, share / BROAD_SHARE)
        }
        var ex = 0.0; var exHigh = 0.0
        for (m in heard) {
            val e = max(0.0, sumPow[m] / melCount - 10.0.pow(typical[m] / 10))
            ex += e
            if (m in high) exHigh += e
        }
        val out = Output(
            movement, sigmoid((lowRatio - 0.6) / 0.1) * periodicity, breath.sumOf { db[it] } / breath.count(), lowRatio, maxSpl,
            rise, riseIn(voice), ex, exHigh, high.sumOf { db[it] } / high.count(), if (closed % JUMP_CHECK_EVERY == 0L && jumped()) JUMP_FRAMES + JUMP_CHECK_EVERY else 0,
        )
        if (out.jumpFrames > 0) adoptNewBackground()
        melCount = 0; maxSpl = 0.0
        sumPow.fill(0.0)
        return out
    }

    private fun riseIn(bands: IntRange): Double = bands.sumOf { db[it] - typical[it] } / bands.count()

    private fun updateTypical() {
        for (m in 0 until MelFrontEnd.MEL_BANDS) typical[m] = bandHist[m].percentile(0.5)
        val mid = riseHist.percentile(0.5)
        val dev = riseHist.toArray()
        for (i in dev.indices) dev[i] = abs(dev[i] - mid)
        dev.sort()
        spread = (if (dev.isEmpty()) 0.0 else 1.4826 * dev[dev.size / 2]).coerceIn(MIN_SPREAD_DB, MAX_SPREAD_DB)
        threshold = max(MIN_RISE_DB, 5 * spread)
    }

    /** The last seconds were all clearly above (or below) the typical level, and steady: a new background, not a movement. */
    private fun jumped(): Boolean {
        if (closed < WARM_UP + JUMP_FRAMES || recentRise.size < JUMP_FRAMES) return false
        val lo = recentRise.percentile(0.1)
        val hi = recentRise.percentile(0.9)
        return hi - lo <= max(STEADY_DB, 4 * spread) && (recentRise.percentile(0.02) > JUMP_DB || recentRise.percentile(0.98) < -JUMP_DB)
    }

    private fun adoptNewBackground() {
        for (h in bandHist) h.keepLast(JUMP_FRAMES)
        riseHist.clear()
        recentRise.clear()
        updateTypical()
    }

    /** Fixed-size history ring with percentile and autocorrelation helpers. */
    class Ring(private val cap: Int) {
        private val a = DoubleArray(cap)
        private var n = 0
        private var head = 0
        fun add(v: Double) { a[head] = v; head = (head + 1) % cap; if (n < cap) n++ }
        fun clear() { n = 0; head = 0 }
        /** Forgets all but the newest [k] values. */
        fun keepLast(k: Int) { if (n > k) n = k }
        val size get() = n
        fun toArray(): DoubleArray = DoubleArray(n) { a[(head - n + it + cap) % cap] }
        fun percentile(q: Double): Double {
            if (n == 0) return 0.0
            val s = toArray().also { it.sort() }
            return s[((s.size - 1) * q).toInt()]
        }

        /** Max normalised autocorrelation of the mean-removed series over the lag range, clamped to 0..1. */
        fun periodicity(minLag: Int, maxLag: Int): Double {
            val x = toArray()
            if (x.size < maxLag * 2) return 0.0
            val mean = x.average()
            for (i in x.indices) x[i] -= mean
            var r0 = 0.0
            for (v in x) r0 += v * v
            if (r0 <= 0) return 0.0
            var best = 0.0
            for (lag in minLag..maxLag) {
                var s = 0.0
                for (i in 0 until x.size - lag) s += x[i] * x[i + lag]
                best = max(best, s / r0 * x.size / (x.size - lag))
            }
            return best.coerceIn(0.0, 1.0)
        }
    }

    companion object {
        val WINDOW_60S = (60 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt()
        val WINDOW_30S = (30 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt()
        val UPDATE_EVERY = (1.0 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt()
        /** Frames before anything is reported: the first typical level needs a few seconds. */
        const val WARM_UP = 32
        /** A rise below this is never a movement, however quiet the room is. */
        const val MIN_RISE_DB = 4.0
        private const val MIN_SPREAD_DB = 0.3
        private const val MAX_SPREAD_DB = 2.0
        /** Share of the bands from 1.2 to 16 kHz that must rise: bedding is broadband, a beep is not. */
        private const val BROAD_SHARE = 0.4
        /** About 6 s of steady sound at a new level is a new background. */
        const val JUMP_FRAMES = 65
        private const val JUMP_CHECK_EVERY = 5
        private const val JUMP_DB = 2.5
        const val STEADY_DB = 2.0
        fun sigmoid(x: Double) = 1 / (1 + exp(-x))
        @Suppress("unused") fun rms(x: DoubleArray) = sqrt(x.sumOf { it * it } / max(1, x.size))
    }
}
