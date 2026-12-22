package io.github.kebasaa.lunora.core.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Self-generated sounds (no bundled audio): alarm tones and sleep-aid noises are synthesised at run time.
 * They are original to Lunora and covered by its licence.
 */
object Synth {
    const val RATE = 44_100

    /** Lunora's alarm tones. [key] is what the settings store. */
    enum class Tone(val key: String) { FIRST_LIGHT("first_light"), DAYBREAK("daybreak") }

    /**
     * One bar of 16 steps: a bass note, four chord notes and the melody as (step, note) pairs. Notes are MIDI numbers.
     * [level] (0..2) is how full the bar sounds; only Daybreak uses it.
     */
    private class Bar(val bass: Int, val chord: IntArray, vararg val melody: Pair<Int, Int>, val level: Int = 0)

    /** C major, about 67 beats a minute. */
    private val FIRST_LIGHT = listOf(
        Bar(48, intArrayOf(55, 60, 62, 64), 0 to 76, 6 to 79, 10 to 74),
        Bar(47, intArrayOf(55, 59, 62, 67), 0 to 74, 8 to 71, 12 to 74),
        Bar(45, intArrayOf(55, 60, 64, 67), 2 to 72, 6 to 76, 12 to 79),
        Bar(41, intArrayOf(57, 60, 64, 67), 0 to 81, 6 to 79, 10 to 76),
        Bar(40, intArrayOf(55, 60, 64, 67), 4 to 79, 8 to 76, 14 to 72),
        Bar(41, intArrayOf(57, 60, 67, 69), 2 to 72, 6 to 74, 10 to 81),
        Bar(50, intArrayOf(57, 60, 65, 69), 0 to 77, 6 to 76, 10 to 74, 14 to 72),
        Bar(43, intArrayOf(55, 60, 62, 67), 0 to 74, 8 to 79, 12 to 71),
    )

    /** D major, 120 beats a minute. */
    private val DAYBREAK = listOf(
        Bar(50, intArrayOf(57, 62, 64, 66), 0 to 78, 6 to 76, 10 to 74, level = 0),
        Bar(47, intArrayOf(57, 62, 66, 69), 0 to 74, 8 to 73, 12 to 69, level = 0),
        Bar(43, intArrayOf(59, 62, 66, 69), 0 to 71, 4 to 74, 10 to 78, level = 1),
        Bar(45, intArrayOf(57, 61, 64, 69), 0 to 76, 10 to 81, level = 1),
        Bar(42, intArrayOf(57, 62, 66, 69), 0 to 78, 6 to 81, 12 to 78, level = 2),
        Bar(40, intArrayOf(59, 62, 64, 67), 0 to 79, 6 to 78, 10 to 76, 14 to 74, level = 2),
        Bar(43, intArrayOf(59, 62, 67, 69), 0 to 74, 4 to 76, 8 to 78, 12 to 83, level = 2),
        Bar(45, intArrayOf(57, 61, 64, 67), 0 to 76, 8 to 73, level = 1),
    )
    private val RIPPLE = intArrayOf(0, 1, 2, 3, 2, 1, 3, 2) // order of the chord notes in Daybreak

    /** An overtone of a note: multiple of its pitch, level, and how much faster it fades. */
    private class Overtone(val multiple: Int, val level: Double, val faster: Double)
    private val SOFT = listOf(Overtone(1, 1.0, 1.0), Overtone(2, 0.16, 1.6), Overtone(3, 0.03, 2.5), Overtone(4, 0.015, 3.5))
    private val BELL = listOf(Overtone(1, 1.0, 1.0), Overtone(2, 0.35, 1.4), Overtone(3, 0.12, 2.0), Overtone(4, 0.06, 3.0))
    private const val ATTACK = 530 // samples, 12 ms: soft, but still a clear start

    /**
     * Adds one ringing note, which swells for [attack] samples and rings [ring] times as long as usual. What rings past
     * the end is added at the start, so the loop has no seam.
     */
    private fun note(out: FloatArray, at: Int, midi: Int, amp: Double, sound: List<Overtone> = SOFT, attack: Int = ATTACK, ring: Double = 1.0) {
        val freq = 440 * 2.0.pow((midi - 69) / 12.0)
        val fade = 1.6 * sqrt(freq / 262) / ring
        for (o in sound) {
            // A decaying sine by recursion: far cheaper than a sin() per sample, so the alarm isn't held up.
            val w = 2 * PI * freq * o.multiple / RATE
            val r = exp(-fade * o.faster / RATE)
            val c = 2 * r * cos(w)
            val r2 = r * r
            var before = -sin(w) / r
            var y = 0.0
            val n = minOf(out.size, (RATE * (6.9 + ln(o.level)) / (fade * o.faster)).toInt()) // until 60 dB below the note
            var k = at % out.size
            for (i in 0 until n) {
                val swell = if (i < attack) 0.5 - 0.5 * cos(PI * i / attack) else 1.0
                out[k] += (amp * o.level * swell * y).toFloat()
                if (++k == out.size) k = 0
                val next = c * y - r2 * before
                before = y
                y = next
            }
        }
    }

    /** One seamless loop of [tone], about half a minute, peak 0.9. */
    fun alarm(tone: Tone): FloatArray = normalise(when (tone) {
        Tone.FIRST_LIGHT -> firstLight()
        Tone.DAYBREAK -> daybreak()
    }, 0.9f)

    /** A calm melody over slow broken chords. */
    private fun firstLight(): FloatArray {
        val step = 9_800
        val out = FloatArray(FIRST_LIGHT.size * 16 * step)
        FIRST_LIGHT.forEachIndexed { i, bar ->
            val start = i * 16 * step
            note(out, start, bar.bass, 0.4)
            note(out, start + 8 * step, bar.chord[0], 0.26)
            intArrayOf(2, 4, 7, 11).forEachIndexed { j, at -> note(out, start + at * step, bar.chord[j], 0.34) }
            note(out, start + 13 * step, bar.chord[2], 0.26)
            for ((at, midi) in bar.melody) note(out, start + at * step, midi, 0.6)
        }
        return out
    }

    /** Starts with a few soft notes, then a steady ripple, held chords and bells join in. */
    private fun daybreak(): FloatArray {
        val step = RATE / 4
        val out = FloatArray(DAYBREAK.size * 16 * step)
        DAYBREAK.forEachIndexed { i, bar ->
            val start = i * 16 * step
            note(out, start, bar.bass, 0.4)
            note(out, start + 8 * step, bar.chord[0], 0.26)
            val every = when (bar.level) { 0 -> 4; 1 -> 2; else -> 1 }
            for (at in every until 16 step every) {
                val midi = bar.chord[RIPPLE[at / every % RIPPLE.size]]
                if (at % 2 == 0) note(out, start + at * step, midi, 0.3) else note(out, start + at * step, midi + 12, 0.2, BELL)
            }
            if (bar.level > 0) for (midi in bar.chord.drop(1)) note(out, start, midi, 0.13, attack = RATE, ring = 2.5)
            for ((at, midi) in bar.melody) {
                note(out, start + at * step, midi, 0.6)
                if (bar.level == 2) note(out, start + at * step, midi + 12, 0.28, BELL)
            }
        }
        return out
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
