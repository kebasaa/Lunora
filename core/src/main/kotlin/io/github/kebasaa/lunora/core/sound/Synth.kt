package io.github.kebasaa.lunora.core.sound

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Self-generated sounds (no bundled audio): alarm tones and sleep-aid noises are synthesised at run time.
 * They are original to Lunora and covered by its licence.
 */
object Synth {
    const val RATE = 44_100

    data class Preset(val key: String, val loud: Int)

    /** Built-in alarm sounds, gentle to loud. */
    val ALARMS = listOf(
        Preset("dawn_chime", 1), Preset("soft_bells", 1), Preset("music_box", 2), Preset("marimba", 2),
        Preset("rising_tones", 3), Preset("birdsong", 2), Preset("classic_beep", 4), Preset("klaxon", 5),
    )

    private fun tone(out: FloatArray, at: Double, freq: Double, dur: Double, amp: Double, decay: Double, harmonics: DoubleArray = doubleArrayOf(1.0)) {
        val s = (at * RATE).toInt()
        val n = (dur * RATE).toInt()
        for (i in 0 until n) {
            val idx = s + i
            if (idx >= out.size) break
            val t = i.toDouble() / RATE
            val env = (if (t < 0.005) t / 0.005 else 1.0) * exp(-t * decay)
            var v = 0.0
            for ((h, a) in harmonics.withIndex()) v += a * sin(2 * PI * freq * (h + 1) * t)
            out[idx] += (amp * env * v).toFloat()
        }
    }

    /** Render one loop of an alarm preset (a few seconds), peak-normalised to 0.9. */
    fun alarm(index: Int): FloatArray {
        val key = ALARMS[index.mod(ALARMS.size)].key
        val out: FloatArray
        when (key) {
            "dawn_chime" -> { out = FloatArray(RATE * 4)
                listOf(523.25, 659.25, 783.99, 1046.5).forEachIndexed { i, f -> tone(out, i * 0.45, f, 2.5, 0.3, 1.8, doubleArrayOf(1.0, 0.3, 0.1)) } }
            "soft_bells" -> { out = FloatArray(RATE * 4)
                listOf(880.0, 1318.5, 1174.7).forEachIndexed { i, f -> tone(out, i * 0.8, f, 3.0, 0.35, 1.2, doubleArrayOf(1.0, 0.0, 0.4, 0.0, 0.2)) } }
            "music_box" -> { out = FloatArray(RATE * 4)
                listOf(1046.5, 1318.5, 1568.0, 1318.5, 1174.7, 1568.0, 2093.0, 1568.0).forEachIndexed { i, f -> tone(out, i * 0.4, f, 1.2, 0.3, 4.0, doubleArrayOf(1.0, 0.2)) } }
            "marimba" -> { out = FloatArray(RATE * 3)
                listOf(392.0, 523.25, 659.25, 523.25, 783.99, 659.25).forEachIndexed { i, f -> tone(out, i * 0.3, f, 0.8, 0.5, 7.0, doubleArrayOf(1.0, 0.0, 0.0, 0.25)) } }
            "rising_tones" -> { out = FloatArray(RATE * 3)
                for (i in 0 until 8) tone(out, i * 0.3, 440.0 * Math.pow(2.0, i / 12.0 * 2), 0.22, 0.5, 3.0, doubleArrayOf(1.0, 0.5, 0.25)) }
            "birdsong" -> { out = FloatArray(RATE * 3)
                val r = Random(42)
                for (c in 0 until 9) {
                    val at = 0.15 + c * 0.28 + r.nextDouble(0.0, 0.05)
                    val f0 = 2500 + r.nextDouble(0.0, 1500.0)
                    val s = (at * RATE).toInt(); val n = (0.12 * RATE).toInt()
                    var ph = 0.0
                    for (i in 0 until n) {
                        val t = i.toDouble() / n
                        ph += 2 * PI * (f0 * (1 + 0.4 * sin(PI * t))) / RATE
                        if (s + i < out.size) out[s + i] += (0.4 * sin(PI * t) * sin(ph)).toFloat()
                    }
                } }
            "classic_beep" -> { out = FloatArray(RATE * 2)
                for (i in 0 until 4) tone(out, i * 0.25, 2000.0, 0.12, 0.6, 0.0) }
            else -> { out = FloatArray(RATE * 2)
                for (i in 0 until 2) {
                    val s = (i * 0.9 * RATE).toInt()
                    for (k in 0 until (0.7 * RATE).toInt()) {
                        val t = k.toDouble() / RATE
                        val sq = if (sin(2 * PI * 520 * t) + sin(2 * PI * 780 * t) > 0) 0.5 else -0.5
                        if (s + k < out.size) out[s + k] += sq.toFloat()
                    }
                } }
        }
        return normalise(out, 0.9f)
    }

    fun normalise(x: FloatArray, peak: Float): FloatArray {
        var m = 0f
        for (v in x) m = maxOf(m, kotlin.math.abs(v))
        if (m > 0) for (i in x.indices) x[i] = x[i] / m * peak
        return x
    }

    enum class Noise { WHITE, PINK, BROWN, RAIN, OCEAN, FAN }

    /** Seamless noise loop of [seconds] (cross-faded ends). */
    fun noise(kind: Noise, seconds: Int = 20, seed: Int = 1): FloatArray {
        val r = Random(seed)
        val n = seconds * RATE
        val out = FloatArray(n)
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var brown = 0.0; var lp = 0.0
        for (i in 0 until n) {
            val w = r.nextDouble(-1.0, 1.0)
            b0 = 0.99765 * b0 + w * 0.0990460
            b1 = 0.96300 * b1 + w * 0.2965164
            b2 = 0.57000 * b2 + w * 1.0526913
            val pink = (b0 + b1 + b2 + w * 0.1848) * 0.2
            brown = (brown + 0.02 * w) / 1.02
            val t = i.toDouble() / RATE
            out[i] = when (kind) {
                Noise.WHITE -> w * 0.3
                Noise.PINK -> pink
                Noise.BROWN -> brown * 3.5
                Noise.RAIN -> { lp += 0.35 * (w - lp); (pink * 0.6 + (if (r.nextDouble() < 0.0015) r.nextDouble(-1.0, 1.0) else 0.0) + lp * 0.2) }
                Noise.OCEAN -> brown * 3.5 * (0.35 + 0.65 * (0.5 + 0.5 * sin(2 * PI * t / 10.0)))
                Noise.FAN -> { lp += 0.08 * (w - lp); lp * 2.5 + 0.05 * sin(2 * PI * 120 * t) }
            }.toFloat()
        }
        // Cross-fade the last second into the start for a click-free loop.
        val f = RATE
        for (i in 0 until f) {
            val a = i.toFloat() / f
            out[i] = out[i] * a + out[n - f + i] * (1 - a)
        }
        return normalise(out.copyOf(n - f), 0.5f)
    }
}
