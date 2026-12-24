package io.github.kebasaa.lunora.core.audio

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** 5-minute level statistics (03 §2.2). */
class LevelStats(private val framesPerBlock: Int = 30 * MelFrontEnd.CHUNK_MEL_FRAMES) {
    data class Block(val endMs: Long, val median: Double, val loud: Double)

    private val values = FloatArray(framesPerBlock)
    private var n = 0
    val blocks = ArrayList<Block>()

    fun push(splDb: Float, tMs: Long): Block? {
        values[n++] = splDb
        if (n < framesPerBlock) return null
        return close(tMs)
    }

    fun close(tMs: Long): Block? {
        if (n == 0) return null
        val v = values.copyOf(n).also { it.sort() }
        val b = Block(tMs, max(0.0, v[n / 2].toDouble()), max(0.0, v[floor(n * 31.0 / 32).toInt().coerceAtMost(n - 1)].toDouble()))
        blocks += b
        n = 0
        return b
    }

    companion object {
        /** Bedroom noise = median of the 5-minute medians. */
        fun bedroomNoise(medians: List<Double>): Double? = median(medians)
    }
}

fun median(xs: List<Double>): Double? {
    if (xs.isEmpty()) return null
    val s = xs.sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

/** Microphone health (03 §1.1). */
class AudioHealth {
    enum class State { HEALTHY, FLAT_LINE, MISSING_INPUT }

    var state = State.HEALTHY
        private set
    var flatSeconds = 0.0
        private set
    var missingSeconds = 0.0
        private set
    var transitions = 0
        private set
    var clippedThisMinute = 0
        private set
    /** Since when the current unhealthy state lasts (ms), or null. */
    var unhealthySinceMs: Long? = null
        private set

    private var lastSample = Float.NaN
    private var sameCount = 0
    private var lastFrameEndMs: Long? = null
    private var begunMs: Long? = null

    /** Recording was started: from now on frames are expected. */
    fun begin(nowMs: Long) { begunMs = nowMs }

    /** Process one 100 ms frame. Returns the new state when it changed. */
    fun frame(x: FloatArray, n: Int, startMs: Long, endMs: Long): State? {
        var newState: State? = null
        lastFrameEndMs?.let { if (startMs - it > 10_000) { missingSeconds += (startMs - it) / 1000.0; newState = set(State.MISSING_INPUT, it) } }
        var i = 0
        while (i < n) {
            val s = x[i]
            if (s == lastSample) sameCount += 10 else sameCount = 0
            lastSample = s
            i += 10
        }
        for (k in 0 until n) if (abs(x[k]) >= 0.999f) clippedThisMinute++
        val dur = (endMs - startMs) / 1000.0
        if (sameCount >= SAMPLE_RATE) {
            flatSeconds += dur
            set(State.FLAT_LINE, startMs)?.let { newState = it }
        } else {
            set(State.HEALTHY, startMs)?.let { newState = it }
        }
        lastFrameEndMs = endMs
        return newState
    }

    /** Called by a 30 s watchdog when no frame arrived at all. */
    fun noFrames(nowMs: Long): State? {
        val last = lastFrameEndMs ?: begunMs ?: return null
        return if (nowMs - last > 30_000) set(State.MISSING_INPUT, last) else null
    }

    fun resetClipCount(): Int = clippedThisMinute.also { clippedThisMinute = 0 }

    private fun set(s: State, at: Long): State? {
        if (s == state) return null
        state = s
        transitions++
        unhealthySinceMs = if (s == State.HEALTHY) null else at
        return s
    }

    companion object { const val SAMPLE_RATE = 44_100 }
}

/**
 * Tells snoring from single sounds (03 §5.1): only a series of at least three snores in the rhythm of breathing counts.
 * Feed it snores in order of time.
 */
class SnoreGate {
    private val run = ArrayList<SoundEvent>()
    private var passedUntil = Long.MIN_VALUE

    /** Returns the snores that this one confirms: none, the first three of a series together, then each further one. */
    fun push(e: SoundEvent): List<SoundEvent> {
        if (confidence(e) < MIN_CONFIDENCE) return emptyList()
        run.lastOrNull()?.let { last ->
            val step = e.startMs - last.startMs
            val before = if (run.size > 1) last.startMs - run[run.size - 2].startMs else step
            if (step !in STEP_MS) run.clear()
            else if (step.toDouble() / before !in STEP_CHANGE) { run.clear(); run += last }
        }
        run += e
        if (run.size < MIN_SNORES) return emptyList()
        val new = run.filter { it.startMs > passedUntil }
        passedUntil = e.startMs
        return new
    }

    companion object {
        const val MIN_SNORES = 3
        const val MIN_CONFIDENCE = 0.6
        private val STEP_MS = 2_000L..8_000L
        private val STEP_CHANGE = 0.67..1.5

        /** Snoring scores of version 0.1 were raised by half. */
        fun confidence(e: SoundEvent): Double = if (e.detector == "yamnet+dsp") e.meanConf / 1.5 else e.meanConf
    }
}

/** Snore episodes (03 §5.1). Lunora counts the final episode too. */
object SnoreEpisodes {
    data class Episode(val startMs: Long, val endMs: Long, val count: Int) {
        val durationS: Int get() = ((endMs - startMs) / 1000).toInt()
    }

    data class Summary(val episodes: List<Episode>, val snoreSeconds: Int)

    fun compute(snores: List<SoundEvent>): Summary {
        val gate = SnoreGate()
        val s = snores.sortedBy { it.startMs }.flatMap { gate.push(it) }
        val eps = ArrayList<Episode>()
        var i = 0
        while (i < s.size) {
            val first = s[i]
            var end = first.endMs
            var c = 1
            var j = i + 1
            while (j < s.size && s[j].startMs - end < 10_000) { end = max(end, s[j].endMs); c++; j++ }
            eps += Episode(first.startMs, end, c)
            i = j
        }
        return Summary(eps, eps.sumOf { it.durationS })
    }
}

/** Clip helpers (03 §4.3–4.4). */
object ClipAudio {
    const val MAX_SAMPLES = 441_000
    const val PRE_ROLL_MS = 1_000L
    /** More would mostly amplify noise. */
    const val MAX_GAIN = 10f

    fun playbackGain(x: FloatArray): Float {
        var peak = 0f
        for (v in x) peak = max(peak, abs(v))
        if (peak <= 0f) return MAX_GAIN
        return (1f / peak).coerceIn(1f, MAX_GAIN)
    }

    /** Waveform thumbnail: one byte (0..127) per 100 ms. */
    fun waveform(x: FloatArray, sampleRate: Int = 44_100): ByteArray {
        val chunk = sampleRate / 10
        val k = (x.size + chunk - 1) / chunk
        val m = DoubleArray(k) { c ->
            var s = 0.0
            val end = min(x.size, (c + 1) * chunk)
            for (i in c * chunk until end) s += abs(x[i])
            s / (end - c * chunk)
        }
        val mx = m.maxOrNull() ?: 0.0
        return ByteArray(k) { if (mx <= 0) 0 else min(floor(m[it] / mx * 127).toInt(), 127).toByte() }
    }

    /** Index of the first sample of a 10 s clip with 1 s pre-roll before [onsetSample]. */
    fun cropStart(onsetSample: Int, available: Int, sampleRate: Int = 44_100): Int {
        val start = max(0, onsetSample - sampleRate * PRE_ROLL_MS.toInt() / 1000)
        return min(start, max(0, available - MAX_SAMPLES))
    }

    fun toPcm16(x: FloatArray): ShortArray =
        ShortArray(x.size) { Math.round(x[it].coerceIn(-1f, 1f) * 32767f).toShort() }
}
