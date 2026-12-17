package io.github.kebasaa.lunora.core.alarm

import kotlin.math.min

/** Fade-in volume curve (05 §5.3). Gain g ramps in steps; output volume = min(g, cap)². */
object VolumeRamp {
    data class Segment(val from: Double, val to: Double, val stepMs: Long, val holdMs: Long = 0)

    private const val STEP = 0.005
    val DEFAULT = listOf(
        Segment(0.005, 0.25, 400),
        Segment(0.25, 0.25, 0, holdMs = 30_000),
        Segment(0.25, 0.50, 400),
        Segment(0.50, 0.50, 0, holdMs = 20_000),
        Segment(0.50, 1.00, 150),
    )

    private fun steps(seg: Segment) = Math.round((seg.to - seg.from) / STEP).toInt()
    private fun duration(seg: Segment) = if (seg.holdMs > 0) seg.holdMs else steps(seg) * seg.stepMs

    fun totalMs(curve: List<Segment> = DEFAULT): Long = curve.sumOf { duration(it) }

    /** Linear gain after [elapsedMs] of ringing. */
    fun gainAt(elapsedMs: Long, curve: List<Segment> = DEFAULT): Double {
        var t = elapsedMs
        for (seg in curve) {
            val d = duration(seg)
            if (t < d) {
                if (seg.holdMs > 0) return seg.from
                return seg.from + (t / seg.stepMs) * STEP
            }
            t -= d
        }
        return curve.last().to
    }

    fun volumeAt(elapsedMs: Long, cap: Double = 1.0, curve: List<Segment> = DEFAULT): Double {
        val g = min(gainAt(elapsedMs, curve), cap)
        return g * g
    }

    /** Stop fade: gain falls in 1/100 steps every 10 ms. */
    const val STOP_FADE_MS = 1_000L
}

enum class VibrationMode { AS_BACKUP, NEVER, ONLY }

/** When sound and vibration start, relative to the fire time (05 §5.4, Lunora "never" = never). */
data class RingPlan(val soundDelayMs: Long?, val vibrationDelayMs: Long?)

object Vibration {
    /** Off/on alternating, starting with off; repeats from the start. */
    val PATTERN = longArrayOf(1000, 1000, 4000, 1000, 4000, 1000, 4000, 1000, 2000, 1000, 2000, 1000, 2000, 1000, 4000, 1000)
    const val NOT_POSSIBLE_MS = 400L

    fun plan(mode: VibrationMode, safetyVibration: Boolean = false): RingPlan = when (mode) {
        VibrationMode.AS_BACKUP -> RingPlan(0, 88_400)
        VibrationMode.ONLY -> RingPlan(631_750, 0)
        VibrationMode.NEVER -> RingPlan(0, if (safetyVibration) 360_000 else null)
    }
}

/** Lunora safety auto-stop (05 §5.5): auto-snooze after [ringLimitMs], stop after [maxAutoSnoozes]. */
data class AutoStopPolicy(val ringLimitMs: Long = 20 * 60_000L, val maxAutoSnoozes: Int = 3) {
    enum class Action { NONE, AUTO_SNOOZE, STOP }

    fun check(ringingSinceMs: Long, now: Long, autoSnoozes: Int): Action = when {
        now - ringingSinceMs < ringLimitMs -> Action.NONE
        autoSnoozes >= maxAutoSnoozes -> Action.STOP
        else -> Action.AUTO_SNOOZE
    }
}
