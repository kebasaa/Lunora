package io.github.kebasaa.lunora.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Cleans a sound clip before it is saved (03 §4.4): cuts rumble below about 80 Hz and lowers steady background noise.
 *
 * What counts as noise is learned from the quietest quarter of the clip itself, for each frequency. So hiss, hum and
 * whistling of any phone, charger or room are reduced, without knowing them beforehand. The reduction is at most 12 dB,
 * which keeps voices natural.
 */
object ClipFilter {
    /** The loudest moments must be this much above the quiet ones for a clip to be worth keeping. */
    const val MIN_CONTRAST_DB = 6.0

    private const val N = 2048
    private const val HOP = 512
    private const val BINS = N / 2 + 1
    private const val SAMPLE_RATE = 44_100
    private const val RUMBLE_HZ = 80.0
    /** Takes off a little more than the average noise, because noise varies. */
    private const val OVERSHOOT = 1.5
    private const val MIN_GAIN = 0.25
    /** Gains follow the mean over this many neighbours on each side, in time and frequency; without it noise would tinkle. */
    private const val SMOOTH = 2

    private val fft = ThreadLocal.withInitial { Fft(N) }
    private val window = DoubleArray(N) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N)) }
    private val highPass = DoubleArray(BINS) { val f = (hz(it) / RUMBLE_HZ).pow(4); f / sqrt(1 + f * f) }
    private val audible = (0 until BINS).filter { hz(it) in 150.0..8_000.0 }.let { it.first()..it.last() }

    private fun hz(bin: Int) = bin.toDouble() * SAMPLE_RATE / N

    /** Whether the sound in clip [x] is clearly louder than its background. */
    fun standsOut(x: FloatArray): Boolean = contrastDb(x) >= MIN_CONTRAST_DB

    fun contrastDb(x: FloatArray): Double {
        val p = powers(x)
        val levels = inside(x.size).map { level(p[it]) }.chunked(8).filter { it.size == 8 }
            .map { 10 * log10(max(it.average(), 1e-20)) }.sorted()
        if (levels.size < 4) return 0.0
        return levels[((levels.size - 1) * 0.98).toInt()] - levels[(levels.size - 1) / 4]
    }

    /** The clip without rumble and with less background noise; same length and loudness. */
    fun clean(x: FloatArray): FloatArray {
        val whole = inside(x.size)
        if (whole.isEmpty()) return x.copyOf()
        val p = powers(x)
        val quiet = whole.sortedBy { level(p[it]) }.take(max(1, whole.count() / 4))
        val noise = DoubleArray(BINS) { k -> quiet.sumOf { p[it][k].toDouble() } / quiet.size }
        val noiseAround = smooth(noise)
        val out = DoubleArray(x.size)
        val re = DoubleArray(N)
        val im = DoubleArray(N)
        for (i in p.indices) {
            val near = max(0, i - SMOOTH)..min(p.size - 1, i + SMOOTH)
            val here = smooth(DoubleArray(BINS) { k -> near.sumOf { p[it][k].toDouble() } / near.count() })
            load(x, i, re, im)
            fft.get().transform(re, im)
            for (k in 0 until N) {
                val b = if (k < BINS) k else N - k
                val left = 1 - OVERSHOOT * max(noise[b], noiseAround[b]) / max(here[b], 1e-20)
                val g = highPass[b] * max(MIN_GAIN, sqrt(max(0.0, left)))
                re[k] *= g
                im[k] *= -g // conjugated, so that the forward transform goes back
            }
            fft.get().transform(re, im)
            val at = start(i)
            // The squared windows of overlapping frames add up to 2.
            for (j in 0 until N) if (at + j in x.indices) out[at + j] += re[j] * window[j] / (2.0 * N)
        }
        return FloatArray(x.size) { out[it].toFloat() }
    }

    private fun start(frame: Int) = frame * HOP - N

    /** The frames that lie completely in a clip of [size] samples. */
    private fun inside(size: Int): IntRange = N / HOP..size / HOP

    private fun load(x: FloatArray, frame: Int, re: DoubleArray, im: DoubleArray) {
        val at = start(frame)
        for (j in 0 until N) re[j] = if (at + j in x.indices) x[at + j] * window[j] else 0.0
        im.fill(0.0)
    }

    private fun powers(x: FloatArray): Array<FloatArray> {
        val re = DoubleArray(N)
        val im = DoubleArray(N)
        return Array(x.size / HOP + N / HOP + 1) { i ->
            load(x, i, re, im)
            fft.get().transform(re, im)
            FloatArray(BINS) { (re[it] * re[it] + im[it] * im[it]).toFloat() }
        }
    }

    private fun level(power: FloatArray): Double = audible.sumOf { power[it].toDouble() }

    private fun smooth(a: DoubleArray) = DoubleArray(a.size) { k ->
        val r = max(0, k - SMOOTH)..min(a.size - 1, k + SMOOTH)
        r.sumOf { a[it] } / r.count()
    }
}
