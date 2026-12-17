package io.github.kebasaa.lunora.core.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Rational-ratio windowed-sinc resampler (Blackman window), used to bring 44.1 kHz capture audio
 * down to YAMNet's 16 kHz (03 §3.5 A). The polyphase table is built once per rate pair.
 */
class Resampler(val fromRate: Int, val toRate: Int, zeroCrossings: Int = 8, cutoff: Double = 0.45) {
    private val up: Int
    private val down: Int
    private val half: Int
    private val taps: Int
    private val table: Array<FloatArray>

    init {
        require(fromRate > 0 && toRate > 0)
        val g = gcd(fromRate, toRate)
        up = toRate / g
        down = fromRate / g
        // Cutoff as a fraction of the input sample rate: [cutoff] of the lower of the two rates.
        val fc = cutoff * minOf(fromRate, toRate) / fromRate
        half = ceil(zeroCrossings / (2 * fc)).toInt()
        taps = 2 * half
        // table[p][k] weights input sample (base - half + 1 + k) for output phase p (fractional offset p/up).
        table = Array(up) { p ->
            val frac = p.toDouble() / up
            val row = FloatArray(taps) { k ->
                val d = (k - half + 1) - frac
                val w = blackman(d / half)
                (2 * fc * sinc(2 * fc * d) * w).toFloat()
            }
            val s = row.sum()
            if (s != 0f) for (k in row.indices) row[k] /= s // unity DC gain per phase
            row
        }
    }

    /** Number of output samples for [n] input samples. */
    fun outputLength(n: Int): Int = ((n.toLong() * up) / down).toInt()

    /** Resample the first [n] samples of [x]. Samples outside the input are treated as 0. */
    fun process(x: FloatArray, n: Int = x.size): FloatArray {
        val out = FloatArray(outputLength(n))
        for (j in out.indices) {
            val pos = j.toLong() * down
            val base = (pos / up).toInt()
            val row = table[(pos % up).toInt()]
            val first = base - half + 1
            var acc = 0f
            if (first >= 0 && first + taps <= n) {
                for (k in 0 until taps) acc += x[first + k] * row[k]
            } else {
                for (k in 0 until taps) {
                    val i = first + k
                    if (i in 0 until n) acc += x[i] * row[k]
                }
            }
            out[j] = acc
        }
        return out
    }

    private companion object {
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        fun sinc(x: Double) = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
        /** Blackman window over u in [-1, 1]. */
        fun blackman(u: Double): Double {
            if (u <= -1.0 || u >= 1.0) return 0.0
            val t = (u + 1) / 2
            return 0.42 - 0.5 * cos(2 * PI * t) + 0.08 * cos(4 * PI * t)
        }
    }
}
