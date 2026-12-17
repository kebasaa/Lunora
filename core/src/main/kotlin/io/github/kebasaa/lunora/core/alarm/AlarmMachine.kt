package io.github.kebasaa.lunora.core.alarm

import kotlinx.serialization.Serializable

enum class AlarmState { INITIALIZED, TRACKED, FIRED, SNOOZED, STOPPED }

/** The persisted alarm record (05 §2). Serializable so a dead process can rebuild it. */
@Serializable
data class AlarmData(
    val setTime: Long,
    val deadline: Long,
    val windowStart: Long,
    val windowEnd: Long,
    val windowSettingSeconds: Int,
    val snoozeMode: SnoozeMode,
    val regularSnoozeSeconds: Int,
    val state: AlarmState = AlarmState.INITIALIZED,
    val firstFireTime: Long? = null,
    val lastFireTime: Long? = null,
    val snoozeEndTime: Long? = null,
    val snoozeCount: Int = 0,
    val autoSnoozeCount: Int = 0,
    val canSnooze: Boolean = true,
    val fireReason: FireReason? = null,
) {
    val plan get() = WindowPlan(setTime, deadline, windowStart, windowEnd)
    fun strategy() = SnoozeStrategy.of(snoozeMode, regularSnoozeSeconds, plan)

    companion object {
        fun create(
            setTime: Long, now: Long, windowSeconds: Int, snoozeMode: SnoozeMode, regularSnoozeSeconds: Int,
            random01: () -> Double = Math::random,
        ): AlarmData {
            val p = WakeWindow.compute(setTime, now, windowSeconds, snoozeMode, random01)
            return AlarmData(setTime, p.deadline, p.windowStart, p.windowEnd, windowSeconds, snoozeMode, regularSnoozeSeconds)
        }
    }
}

/** Side effects the platform layer must carry out after a transition. */
sealed interface AlarmEffect {
    data class ScheduleArm(val at: Long) : AlarmEffect
    data class ScheduleDeadline(val at: Long) : AlarmEffect
    data class ScheduleNoSnooze(val at: Long) : AlarmEffect
    data class ScheduleSnoozeEnd(val at: Long) : AlarmEffect
    data class StartRinging(val reason: FireReason) : AlarmEffect
    data object StopRinging : AlarmEffect
    data object NotPossibleFeedback : AlarmEffect
    data object CancelAll : AlarmEffect
    data object EndSession : AlarmEffect
}

/** Pure alarm state machine: (state, input) -> (state, effects). */
object AlarmMachine {
    data class Result(val alarm: AlarmData, val effects: List<AlarmEffect>)

    /** Session started: arm at window start, or now if already inside; deadline alarm always. */
    fun start(a: AlarmData, now: Long): Result {
        val eff = mutableListOf<AlarmEffect>()
        if (a.plan.hasWindow && a.windowStart > now) eff += AlarmEffect.ScheduleArm(a.windowStart)
        eff += AlarmEffect.ScheduleDeadline(a.deadline)
        return Result(a.copy(state = AlarmState.INITIALIZED), eff)
    }

    /** Window start reached: the smart rule is armed. */
    fun arm(a: AlarmData): Result =
        if (a.state == AlarmState.INITIALIZED) Result(a.copy(state = AlarmState.TRACKED), emptyList()) else Result(a, emptyList())

    fun fire(a: AlarmData, now: Long, reason: FireReason): Result {
        if (a.state == AlarmState.FIRED || a.state == AlarmState.STOPPED) return Result(a, emptyList())
        val strategy = a.strategy()
        val eff = mutableListOf<AlarmEffect>(AlarmEffect.StartRinging(reason))
        if (strategy is SnoozeStrategy.Intelligent && a.setTime > now) eff += AlarmEffect.ScheduleNoSnooze(a.setTime)
        return Result(
            a.copy(
                state = AlarmState.FIRED, lastFireTime = now, firstFireTime = a.firstFireTime ?: now,
                canSnooze = strategy.canSnooze(now), snoozeEndTime = null, fireReason = a.fireReason ?: reason,
            ),
            eff,
        )
    }

    fun snooze(a: AlarmData, now: Long, auto: Boolean = false): Result {
        if (a.state == AlarmState.SNOOZED) return Result(a, emptyList())
        if (a.state != AlarmState.FIRED) return Result(a, emptyList())
        val strategy = a.strategy()
        if (!auto && !(a.canSnooze && strategy.canSnooze(now))) return Result(a, listOf(AlarmEffect.NotPossibleFeedback))
        val end = if (auto && !strategy.canSnooze(now)) now + 5 * 60_000L else strategy.nextEnd(now)
        return Result(
            a.copy(
                state = AlarmState.SNOOZED, snoozeEndTime = end, snoozeCount = a.snoozeCount + if (auto) 0 else 1,
                autoSnoozeCount = a.autoSnoozeCount + if (auto) 1 else 0,
            ),
            listOf(AlarmEffect.StopRinging, AlarmEffect.ScheduleSnoozeEnd(end)),
        )
    }

    /** The "cannot snooze any more" moment (setTime) for intelligent snooze. */
    fun noSnooze(a: AlarmData): Result = Result(a.copy(canSnooze = false), emptyList())

    fun stop(a: AlarmData): Result =
        Result(a.copy(state = AlarmState.STOPPED), listOf(AlarmEffect.StopRinging, AlarmEffect.CancelAll, AlarmEffect.EndSession))

    /** Alarm failed: session ended > 300 s after the deadline without the alarm ever firing (05 §7). */
    fun failed(a: AlarmData, sessionEnd: Long): Boolean = a.firstFireTime == null && sessionEnd - a.deadline > 300_000
}
