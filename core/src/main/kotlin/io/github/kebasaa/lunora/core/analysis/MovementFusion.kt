package io.github.kebasaa.lunora.core.analysis

import kotlin.math.abs

/**
 * Hybrid movement source (04 §1, Lunora): sound analysis runs as in microphone mode, and accelerometer movements
 * are merged into the same stream. Each merged event keeps its source.
 *
 * - Scale: accelerometer intensities are rescaled so their median matches the sound movements' median, so the
 *   timeline's per-night normalisation treats both alike. With no sound movements the factor is 1.
 * - Duplicates: one body movement is often both heard and felt. An accelerometer movement within [windowMs] of a
 *   sound movement is folded into it (the stronger intensity wins, the event stays MIC); the rest are kept as ACCEL.
 */
object MovementFusion {
    const val WINDOW_MS = 10_000L

    fun scale(mic: List<Movement>, accel: List<Movement>): Double {
        val m = median(mic.map { it.intensity }.filter { it > 0 }) ?: return 1.0
        val a = median(accel.map { it.intensity }.filter { it > 0 }) ?: return 1.0
        return m / a
    }

    fun merge(mic: List<Movement>, accel: List<Movement>, windowMs: Long = WINDOW_MS): List<Movement> {
        if (accel.isEmpty()) return mic.sortedBy { it.timeMs }
        val f = scale(mic, accel)
        val out = mic.sortedBy { it.timeMs }.toMutableList()
        val times = out.map { it.timeMs }
        for (a in accel) {
            val scaled = a.copy(intensity = a.intensity * f, source = MovementSource.ACCEL)
            val i = nearest(times, a.timeMs)
            if (i != null && abs(times[i] - a.timeMs) <= windowMs) {
                if (scaled.intensity > out[i].intensity) out[i] = out[i].copy(intensity = scaled.intensity, delayed = out[i].delayed || a.delayed)
            } else out += scaled
        }
        return out.sortedBy { it.timeMs }
    }

    /** Splits stored movements by source and merges them; a no-op for single-source nights. */
    fun fuse(all: List<Movement>): List<Movement> {
        val (accel, mic) = all.partition { it.source == MovementSource.ACCEL }
        return if (accel.isEmpty() || mic.isEmpty()) all.sortedBy { it.timeMs } else merge(mic, accel)
    }

    private fun nearest(sorted: List<Long>, t: Long): Int? {
        if (sorted.isEmpty()) return null
        var lo = 0; var hi = sorted.size - 1
        while (lo < hi) { val mid = (lo + hi) / 2; if (sorted[mid] < t) lo = mid + 1 else hi = mid }
        return if (lo > 0 && abs(sorted[lo - 1] - t) <= abs(sorted[lo] - t)) lo - 1 else lo
    }

    private fun median(x: List<Double>): Double? {
        if (x.isEmpty()) return null
        val s = x.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
}

/**
 * Live de-duplication for the smart-wake rule in hybrid mode: a movement from the other source within the window of
 * the last accepted one is the same movement and is not counted twice.
 */
class LiveMovementMerger(private val windowMs: Long = MovementFusion.WINDOW_MS) {
    private var lastMs = Long.MIN_VALUE / 2
    private var lastSource: MovementSource? = null

    fun accept(timeMs: Long, source: MovementSource): Boolean {
        val dup = lastSource != null && lastSource != source && abs(timeMs - lastMs) <= windowMs
        if (dup) return false
        lastMs = timeMs; lastSource = source
        return true
    }
}
