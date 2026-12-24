package io.github.kebasaa.lunora.core.alarm

/**
 * Fade-in volume curve (05 §5.3). Starts silent and rises in one smooth curve, without steps or flat stretches, to full
 * volume after [DEFAULT_MS]. The cube is a compromise: a straight line in amplitude jumps out of the silence, a
 * straight line in loudness stays inaudible for most of the fade. After 10 s of a minute the amplitude is 0.5 %, after
 * half of it 13 %. In a quiet bedroom that should be heard after 10 to 15 s.
 */
object VolumeRamp {
    const val DEFAULT_MS = 60_000L

    /** Output amplitude, 0..1, after [elapsedMs] of ringing with a fade of [durationMs] (0 = no fade). */
    fun volumeAt(elapsedMs: Long, durationMs: Long = DEFAULT_MS): Double {
        if (durationMs <= 0) return 1.0
        val t = (elapsedMs.toDouble() / durationMs).coerceIn(0.0, 1.0)
        return t * t * t
    }

    /** Fade-out when the alarm is stopped or snoozed. */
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
