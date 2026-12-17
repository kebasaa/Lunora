package io.github.kebasaa.lunora.core.alarm

/** Snooze strategies (05 §6.1). */
sealed interface SnoozeStrategy {
    fun canSnooze(now: Long): Boolean
    fun nextEnd(now: Long): Long

    /** Each snooze is 40 % of the time left to the chosen time, 60..480 s; impossible in the last 30 s. */
    class Intelligent(private val setTime: Long) : SnoozeStrategy {
        override fun canSnooze(now: Long) = (setTime - now) / 1000.0 > 30
        override fun nextEnd(now: Long): Long {
            val s = ((setTime - now) / 1000.0 / 2.5).coerceIn(60.0, 480.0)
            return now + (s * 1000).toLong()
        }
    }

    class Regular(durationSeconds: Int) : SnoozeStrategy {
        val seconds = if (durationSeconds < 0) 180 else durationSeconds
        override fun canSnooze(now: Long) = seconds > 0
        override fun nextEnd(now: Long) = now + seconds * 1000L
    }

    data object Off : SnoozeStrategy {
        override fun canSnooze(now: Long) = false
        override fun nextEnd(now: Long) = now
    }

    companion object {
        val REGULAR_OPTIONS_S = listOf(60, 120, 180, 300, 420, 540, 600, 900, 1200)

        fun of(mode: SnoozeMode, regularSeconds: Int, plan: WindowPlan): SnoozeStrategy = when (mode) {
            SnoozeMode.OFF -> Off
            SnoozeMode.REGULAR -> Regular(regularSeconds)
            // Intelligent snooze needs a window; without one it behaves as a 180 s regular snooze.
            SnoozeMode.INTELLIGENT -> if (plan.hasWindow) Intelligent(plan.setTime) else Regular(180)
        }
    }
}
