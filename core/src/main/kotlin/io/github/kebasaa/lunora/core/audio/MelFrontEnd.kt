package io.github.kebasaa.lunora.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** One mel frame (03 §2.1). */
class MelFrame(val index: Long, val logMel: FloatArray, val melPow: FloatArray, val splDb: Float)

/**
 * Streaming mel front-end: 44.1 kHz input, 2048-point symmetric Hamming window, hop 511, 64 Slaney mel bands,
 * centred frames with reflect padding at the stream start.
 */
class MelFrontEnd(levelOffsetDb: Double = DEFAULT_LEVEL_OFFSET_DB) {
    private val fft = Fft(N_FFT)
    private val window = DoubleArray(N_FFT) { 0.54 - 0.46 * cos(2 * PI * it / (N_FFT - 1)) }
    private val re = DoubleArray(N_FFT)
    private val im = DoubleArray(N_FFT)
    private val mag = DoubleArray(BINS)
    private val buf = FloatArray(N_FFT * 4)
    private var bufLen = 0
    private var started = false
    private var frameIndex = 0L
    private val offset = levelOffsetDb

    /** Feed samples; [onFrame] is called for every completed mel frame. */
    fun process(samples: FloatArray, count: Int = samples.size, onFrame: (MelFrame) -> Unit) {
        var pos = 0
        while (pos < count) {
            if (!started) {
                // Collect the first half window + 1, then prepend the reflection.
                val need = N_FFT / 2 + 1
                val take = minOf(need - bufLen, count - pos)
                System.arraycopy(samples, pos, buf, bufLen, take)
                bufLen += take; pos += take
                if (bufLen < need) return
                val first = buf.copyOf(bufLen)
                for (i in 0 until N_FFT / 2) buf[i] = first[N_FFT / 2 - i]
                System.arraycopy(first, 0, buf, N_FFT / 2, bufLen)
                bufLen += N_FFT / 2
                started = true
                continue
            }
            val take = minOf(buf.size - bufLen, count - pos)
            System.arraycopy(samples, pos, buf, bufLen, take)
            bufLen += take; pos += take
            var start = 0
            while (bufLen - start >= N_FFT) {
                onFrame(computeFrame(start))
                start += HOP
            }
            if (start > 0) {
                System.arraycopy(buf, start, buf, 0, bufLen - start)
                bufLen -= start
            }
        }
    }

    private fun computeFrame(start: Int): MelFrame {
        for (i in 0 until N_FFT) { re[i] = buf[start + i] * window[i]; im[i] = 0.0 }
        fft.transform(re, im)
        for (k in 0 until BINS) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k])
        val logMel = FloatArray(MEL_BANDS)
        val melPow = FloatArray(MEL_BANDS)
        var aSum = 0.0
        for (m in 0 until MEL_BANDS) {
            var s = 0.0; var p = 0.0
            val w = FILTERS[m]
            for (k in w.first until w.first + w.weights.size) {
                val f = w.weights[k - w.first]
                s += f * mag[k]; p += f * mag[k] * mag[k]
            }
            logMel[m] = if (s < 1e-5) -100f else (20 * log10(s)).toFloat()
            melPow[m] = p.toFloat()
            aSum += A_WEIGHT[m] * p
        }
        val spl = max(0.0, 10 * log10(max(aSum, 1e-10)) + SPL_CONSTANT_DB + offset)
        return MelFrame(frameIndex++, logMel, melPow, spl.toFloat())
    }

    class Filter(val first: Int, val weights: DoubleArray)

    companion object {
        const val SAMPLE_RATE = 44_100
        const val N_FFT = 2048
        const val HOP = 511
        const val BINS = N_FFT / 2 + 1
        const val MEL_BANDS = 64
        const val SPL_CONSTANT_DB = 37.13
        const val DEFAULT_LEVEL_OFFSET_DB = 7.19
        const val FRAME_SECONDS = HOP.toDouble() / SAMPLE_RATE
        /** Event frames pool 8 mel frames (92.70 ms). */
        const val MEL_PER_EVENT_FRAME = 8
        const val EVENT_FRAME_SECONDS = FRAME_SECONDS * MEL_PER_EVENT_FRAME
        const val CHUNK_MEL_FRAMES = 864
        const val CHUNK_SECONDS = CHUNK_MEL_FRAMES * FRAME_SECONDS
        const val EVENT_FRAMES_PER_CHUNK = CHUNK_MEL_FRAMES / MEL_PER_EVENT_FRAME

        fun hzToMel(f: Double): Double {
            val fSp = 200.0 / 3
            val minLogHz = 1000.0
            val minLogMel = minLogHz / fSp
            val logStep = ln(6.4) / 27.0
            return if (f < minLogHz) f / fSp else minLogMel + ln(f / minLogHz) / logStep
        }

        fun melToHz(m: Double): Double {
            val fSp = 200.0 / 3
            val minLogHz = 1000.0
            val minLogMel = minLogHz / fSp
            val logStep = ln(6.4) / 27.0
            return if (m < minLogMel) m * fSp else minLogHz * exp(logStep * (m - minLogMel))
        }

        fun binHz(k: Int) = k.toDouble() * SAMPLE_RATE / N_FFT

        /** Triangular Slaney mel filters over 0..22 050 Hz, without area normalisation. */
        val FILTERS: Array<Filter> = run {
            val maxMel = hzToMel(SAMPLE_RATE / 2.0)
            val pts = DoubleArray(MEL_BANDS + 2) { melToHz(maxMel * it / (MEL_BANDS + 1)) }
            Array(MEL_BANDS) { m ->
                val lo = pts[m]; val c = pts[m + 1]; val hi = pts[m + 2]
                val ws = DoubleArray(BINS) { k ->
                    val f = binHz(k)
                    max(0.0, minOf((f - lo) / (c - lo), (hi - f) / (hi - c)))
                }
                var first = ws.indexOfFirst { it > 0 }
                if (first < 0) first = 0
                val last = ws.indexOfLast { it > 0 }.coerceAtLeast(first)
                Filter(first, ws.copyOfRange(first, last + 1))
            }
        }

        fun aWeight(f: Double): Double {
            val f2 = f * f
            val num = 12194.0.pow(2) * f2 * f2
            val den = (f2 + 20.6.pow(2)) * sqrt((f2 + 107.7.pow(2)) * (f2 + 737.9.pow(2))) * (f2 + 12194.0.pow(2))
            return num / den / 0.79434
        }

        /** Per-band A-weighting power factor. */
        val A_WEIGHT: DoubleArray = DoubleArray(MEL_BANDS) { m ->
            val w = FILTERS[m]
            var s = 0.0; var a = 0.0
            for (i in w.weights.indices) {
                val fk = ((w.first + i + 0.5) / BINS) * (SAMPLE_RATE / 2.0)
                s += w.weights[i]; a += w.weights[i] * aWeight(fk)
            }
            if (s == 0.0) 0.0 else (a / s).pow(2)
        }

        /** Mel band index ranges used by detectors. */
        fun bandsBetween(loHz: Double, hiHz: Double): IntRange {
            val maxMel = hzToMel(SAMPLE_RATE / 2.0)
            val centres = DoubleArray(MEL_BANDS) { melToHz(maxMel * (it + 1) / (MEL_BANDS + 1)) }
            val a = centres.indexOfFirst { it >= loHz }.coerceAtLeast(0)
            val b = centres.indexOfLast { it <= hiHz }.coerceAtLeast(a)
            return a..b
        }

        fun blockRmsDbfs(x: FloatArray, n: Int = x.size): Double {
            if (n == 0) return -120.0
            var s = 0.0
            for (i in 0 until n) s += x[i] * x[i]
            return 20 * log10(max(sqrt(s / n), 1e-6))
        }
    }
}
