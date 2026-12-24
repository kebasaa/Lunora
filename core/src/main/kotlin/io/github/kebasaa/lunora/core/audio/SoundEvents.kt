package io.github.kebasaa.lunora.core.audio

import kotlinx.serialization.Serializable

/** App-facing sound categories (03 §3.1/§3.5). */
@Serializable
enum class SoundClass(val listThreshold: Double, val clipThreshold: Double) {
    MOVEMENT(100.0, 100.0),
    SNORING(0.6, 0.59),
    COUGHING(0.1, 0.1),
    TALKING(1.0, 0.99),
    SLEEP_TALKING(0.5, 0.99),
    BABY(9.99, 9.99),
    BREATHING(100.0, 100.0),
    SNEEZING(100.0, 100.0),
    THROAT_CLEARING(100.0, 100.0),
    ELECTRIC(100.0, 100.0),
    MUSIC(100.0, 100.0),
    ANIMALS(100.0, 100.0),
    TRAFFIC(100.0, 100.0),
    WATER_WIND(100.0, 100.0),
    DIGESTIVE(100.0, 100.0),
    OTHER(100.0, 100.0);

    /** Classes for which the clip-level ("weak") gate applies. */
    val clipGated: Boolean get() = this == SNORING || this == COUGHING
}

/** A detected sound event. Score h = meanConf × duration (s). */
@Serializable
data class SoundEvent(
    val cls: SoundClass,
    val startMs: Long,
    val endMs: Long,
    val meanConf: Double,
    val detector: String = "dsp",
    /** How far the sound rises above the background, in dB (movements and snores). */
    val rise: Double? = null,
    /** Share of its energy above 4 kHz (movements): sounds from further away are duller. */
    val highShare: Double? = null,
) {
    val durationS: Double get() = (endMs - startMs) / 1000.0
    val score: Double get() = meanConf * durationS
}

/**
 * Streaming start/end tracker for one class (03 §3.2 b). Starts after 2 consecutive frames > 0.5,
 * ends after 2 consecutive frames < 0.5; open events older than 60 s are dropped.
 */
class EventTracker(private val cls: SoundClass, private val detector: String = "dsp") {
    private var prev = 0.0
    private var active = false
    private var startMs = 0L
    private var sum = 0.0
    private var n = 0

    /** [p] is this frame's probability, [tMs] its start time. Returns a finished event, if any. */
    fun push(p: Double, tMs: Long): SoundEvent? {
        var out: SoundEvent? = null
        if (!active) {
            if (p > 0.5 && prev > 0.5) {
                active = true; startMs = tMs; sum = prev + p; n = 2
            }
        } else {
            if (p >= 0.5 || prev >= 0.5) {
                sum += p; n++
                if (tMs - startMs > MAX_OPEN_MS) active = false
            } else {
                out = SoundEvent(cls, startMs, tMs, sum / n, detector)
                active = false
            }
        }
        prev = p
        return out
    }

    /** Close an open event at session end. */
    fun flush(tMs: Long): SoundEvent? =
        if (active) SoundEvent(cls, startMs, tMs, sum / n, detector).also { active = false } else null

    companion object {
        const val MAX_OPEN_MS = 60_000L
    }
}

/** Chunk-wise events with a 3-frame majority filter (03 §3.2 a). */
object ChunkEvents {
    fun extract(
        cls: SoundClass, p: DoubleArray, chunkStartMs: Long, frameMs: Double, weak: Double? = null,
    ): List<SoundEvent> {
        if (cls.clipGated && weak != null && weak < 0.5) return emptyList()
        val n = p.size
        val b = BooleanArray(n) { p[it] >= 0.5 }
        val z = BooleanArray(n) { i ->
            val lo = maxOf(0, i - 1); val hi = minOf(n - 1, i + 1)
            var c = 0
            for (k in lo..hi) if (b[k]) c++
            c * 2 > (hi - lo + 1)
        }
        val out = ArrayList<SoundEvent>()
        var i = 0
        while (i < n) {
            if (!z[i]) { i++; continue }
            var j = i
            var s = 0.0
            while (j < n && z[j]) { s += p[j]; j++ }
            out += SoundEvent(cls, chunkStartMs + (i * frameMs).toLong(), chunkStartMs + (j * frameMs).toLong(), s / (j - i))
            i = j
        }
        return out
    }
}

/** Event routing rules (03 §3.4). */
class EventRouter {
    private var lastMovementEnd = Long.MIN_VALUE
    private val lastEnd = HashMap<SoundClass, Long>()
    val counts = HashMap<SoundClass, Int>()
    val durations = HashMap<SoundClass, Double>()

    /** Returns true when the event should be forwarded / stored. */
    fun route(e: SoundEvent): Boolean {
        val ok = when (e.cls) {
            SoundClass.MOVEMENT -> (lastMovementEnd == Long.MIN_VALUE || e.endMs - lastMovementEnd > 1_000)
                .also { if (it) lastMovementEnd = e.endMs }
            else -> {
                val le = lastEnd[e.cls]
                (le == null || e.endMs > le).also { if (it) lastEnd[e.cls] = e.endMs }
            }
        }
        if (ok) {
            counts[e.cls] = (counts[e.cls] ?: 0) + 1
            durations[e.cls] = (durations[e.cls] ?: 0.0) + e.durationS
        }
        return ok
    }
}
