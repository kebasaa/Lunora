package io.github.kebasaa.lunora.core.alarm

/** A movement event as seen by the smart-wake rule (05 §4.A). */
data class MovementEvent(
    val time: Long,
    val intensity: Double,
    val isNew: Boolean,
    val inProgress: Boolean = false,
    val isDelayed: Boolean = false,
    /** How much it counts, 0..1: less if it probably came from someone else in bed. */
    val weight: Double = 1.0,
)

enum class FireReason { DEADLINE, VERY_SENSITIVE, TWO_MOVEMENTS, EXTENDED_MOVEMENT, SNOOZE_END, MANUAL }

/** (normal threshold, delayed threshold) applied to event intensities. */
data class MovementFilter(val normal: Double = 0.0, val delayed: Double = 0.0) {
    fun passes(e: MovementEvent): Boolean = e.intensity >= if (e.isDelayed) delayed else normal
}

data class Sensitivity(val hSens: Double, val hMax: Double)

/**
 * The movement-count smart-wake rule. Pure state: feed it every movement of the night via [record];
 * call [arm] at window start and [onMovement] for each movement while armed.
 */
class SmartWakeRule(
    private val sessionStart: Long,
    private val plan: WindowPlan,
    /** The window length the user chose (the sensitivity table is keyed by it), minutes. */
    private val windowSettingMinutes: Double = plan.windowMinutes,
) {
    enum class Phase { SLEEPY, ARMED, DONE }

    var phase = Phase.SLEEPY
        private set
    var verySensitive = false
        private set
    var filter = MovementFilter()
        private set

    private val events = ArrayList<MovementEvent>()
    private var lastNewStart: Long? = null
    /** New movements of the last two minutes. */
    private val recentNew = ArrayList<MovementEvent>()

    fun record(e: MovementEvent) {
        events.add(e)
    }

    /** Sets how much each movement so far counts. */
    fun weigh(weightOf: (MovementEvent) -> Double) {
        for (list in listOf(events, recentNew)) for (i in list.indices) list[i] = list[i].copy(weight = weightOf(list[i]))
    }

    private fun startedNew(e: MovementEvent) {
        lastNewStart = e.time
        recentNew.removeAll { e.time - it.time >= TWO_MOVEMENT_MS }
        recentNew += e
    }

    fun arm(now: Long) {
        if (phase != Phase.SLEEPY) return
        phase = Phase.ARMED
        val s = sensitivityFor(windowSettingMinutes)
        val mph = movementsPerHour(now, MovementFilter())
        verySensitive = mph < s.hSens
        filter = MovementFilter()
        if (mph > s.hMax && now - sessionStart >= 2 * HOUR) {
            var lo = 0.0
            var hi = 2.0
            repeat(40) {
                val mid = (lo + hi) / 2
                if (movementsPerHour(now, filterFor(mid)) > s.hMax) lo = mid else hi = mid
            }
            filter = filterFor((lo + hi) / 2)
        }
    }

    /** Returns a fire reason when this movement should wake the user. */
    fun onMovement(e: MovementEvent): FireReason? {
        record(e)
        if (phase != Phase.ARMED) {
            if (e.isNew) startedNew(e)
            return null
        }
        if (!filter.passes(e)) return null
        val reason = when {
            e.time > plan.deadline -> FireReason.DEADLINE
            verySensitive && !e.isNew && e.inProgress -> FireReason.VERY_SENSITIVE
            e.isNew && e.weight + recentNew.filter { e.time - it.time < TWO_MOVEMENT_MS }.sumOf { it.weight } >= TWO_MOVEMENTS_WEIGHT -> FireReason.TWO_MOVEMENTS
            e.inProgress && !e.isDelayed && lastNewStart?.let { e.time - it > EXTENDED_MS } == true ->
                FireReason.EXTENDED_MOVEMENT
            else -> null
        }
        if (e.isNew) startedNew(e)
        if (reason != null) phase = Phase.DONE
        return reason
    }

    /** Deadline tick without a movement (the platform deadline alarm). */
    fun onDeadline(): FireReason? {
        if (phase == Phase.DONE) return null
        phase = Phase.DONE
        return FireReason.DEADLINE
    }

    fun movementsPerHour(now: Long, f: MovementFilter = filter): Double {
        var start = sessionStart + 2 * HOUR
        if (now - start < 3 * HOUR) start = now - 3 * HOUR
        start = maxOf(start, sessionStart)
        if (now - start < HOUR) return 9.5
        val n = events.filter { it.time in start..now && f.passes(it) }.sumOf { it.weight }
        return n / ((now - start).toDouble() / HOUR)
    }

    companion object {
        const val HOUR = 3_600_000L
        const val TWO_MOVEMENT_MS = 120_000L
        private const val TWO_MOVEMENTS_WEIGHT = 1.5
        const val EXTENDED_MS = 10_000L

        fun filterFor(d: Double) = if (d < 1) MovementFilter(0.0, d) else MovementFilter(d - 1, 1.0)

        fun sensitivityFor(windowMinutes: Double): Sensitivity = when {
            windowMinutes <= 10 -> Sensitivity(8.5, 11.0)
            windowMinutes <= 15 -> Sensitivity(8.0, 10.5)
            windowMinutes <= 20 -> Sensitivity(7.5, 10.0)
            windowMinutes <= 30 -> Sensitivity(7.0, 9.5)
            windowMinutes <= 45 -> Sensitivity(6.0, 8.5)
            windowMinutes <= 60 -> Sensitivity(5.5, 7.0)
            windowMinutes <= 90 -> Sensitivity(5.0, 6.5)
            else -> Sensitivity(7.0, 9.5)
        }
    }
}
