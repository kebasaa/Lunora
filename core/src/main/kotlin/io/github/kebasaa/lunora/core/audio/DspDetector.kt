package io.github.kebasaa.lunora.core.audio

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * DSP movement and snore detector (03 §3.5 B). Consumes mel frames and emits, per 92.70 ms event frame,
 * movement and snore likelihoods plus a breathing-band envelope value.
 */
class DspDetector {
    class Output(val movement: Double, val snore: Double, val breathEnv: Double, val lowBand: Double, val level: Double)

    private val bb = MelFrontEnd.bandsBetween(1_200.0, 22_050.0)
    private val low = MelFrontEnd.bandsBetween(0.0, 500.0)
    private val breath = MelFrontEnd.bandsBetween(150.0, 2_000.0)

    // Ring buffers at event-frame resolution.
    private val energyHist = Ring(WINDOW_60S)
    private val bandHist = Array(MelFrontEnd.MEL_BANDS) { Ring(WINDOW_60S) }
    private val lowEnvHist = Ring(WINDOW_30S)
    private val breathHist = Ring(WINDOW_60S)

    private var floor = 0.0
    private val bandFloor = DoubleArray(MelFrontEnd.MEL_BANDS) { -100.0 }
    private var periodicity = 0.0
    private var sinceUpdate = 0

    private var melCount = 0
    private var maxMove = 0.0
    private var sumPow = DoubleArray(MelFrontEnd.MEL_BANDS)
    private var sumLog = DoubleArray(MelFrontEnd.MEL_BANDS)
    private var closed = 0L
    private var maxSpl = 0.0

    /** Returns an [Output] every 8 mel frames, else null. */
    fun push(f: MelFrame): Output? {
        var total = 0.0
        for (m in 0 until MelFrontEnd.MEL_BANDS) { total += f.melPow[m]; sumPow[m] += f.melPow[m]; sumLog[m] += f.logMel[m] }
        val e = 10 * log10(max(total, 1e-12))
        var above = 0
        for (m in bb) if (f.logMel[m] > bandFloor[m] + 6) above++
        val bbFrac = above.toDouble() / bb.count()
        val move = sigmoid((e - floor - 8) / 2) * bbFrac
        if (move > maxMove) maxMove = move
        if (f.splDb > maxSpl) maxSpl = f.splDb.toDouble()
        melCount++
        if (melCount < MelFrontEnd.MEL_PER_EVENT_FRAME) return null

        // Close an event frame.
        var tot = 0.0; var lowP = 0.0; var brP = 0.0
        for (m in 0 until MelFrontEnd.MEL_BANDS) {
            val p = sumPow[m] / melCount
            tot += p
            if (m in low) lowP += p
            if (m in breath) brP += p
            bandHist[m].add(sumLog[m] / melCount)
        }
        val eFrame = 10 * log10(max(tot, 1e-12))
        energyHist.add(eFrame)
        val lowRatio = if (tot > 0) lowP / tot else 0.0
        lowEnvHist.add(lowP)
        val brDb = 10 * log10(max(brP, 1e-12))
        breathHist.add(brDb)
        val breathFloor = breathHist.percentile(0.1)
        val breathEnv = max(0.0, brDb - breathFloor)

        sinceUpdate++
        closed++
        if (sinceUpdate >= UPDATE_EVERY || closed <= 1L) {
            sinceUpdate = 0
            floor = energyHist.percentile(0.1)
            if (closed % (UPDATE_EVERY * 10) == 0L || closed == 1L) {
                for (m in 0 until MelFrontEnd.MEL_BANDS) bandFloor[m] = bandHist[m].percentile(0.1)
            }
            periodicity = lowEnvHist.periodicity(minLag = (2.5 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt(),
                maxLag = (8.0 / MelFrontEnd.EVENT_FRAME_SECONDS).toInt())
        }
        val snore = sigmoid((lowRatio - 0.6) / 0.1) * periodicity
        val out = Output(maxMove, snore, breathEnv, lowRatio, maxSpl)
        melCount = 0; maxMove = 0.0; maxSpl = 0.0
        sumPow = DoubleArray(MelFrontEnd.MEL_BANDS)
        sumLog = DoubleArray(MelFrontEnd.MEL_BANDS)
        return out
    }

    /** Fixed-size history ring with percentile and autocorrelation helpers. */
    class Ring(private val cap: Int) {
        private val a = DoubleArray(cap)
        private var n = 0
        private var head = 0
        fun add(v: Double) { a[head] = v; head = (head + 1) % cap; if (n < cap) n++ }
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
        fun sigmoid(x: Double) = 1 / (1 + exp(-x))
        @Suppress("unused") fun rms(x: DoubleArray) = sqrt(x.sumOf { it * it } / max(1, x.size))
    }
}
