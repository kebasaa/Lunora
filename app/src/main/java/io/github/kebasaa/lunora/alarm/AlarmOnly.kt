package io.github.kebasaa.lunora.alarm

import android.content.Context
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.Notifications
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.core.alarm.AlarmData
import io.github.kebasaa.lunora.core.alarm.AlarmState
import io.github.kebasaa.lunora.core.alarm.WallClock
import io.github.kebasaa.lunora.data.Settings
import io.github.kebasaa.lunora.tracking.Recovery
import io.github.kebasaa.lunora.tracking.RecoveryStore
import io.github.kebasaa.lunora.tracking.TrackingService
import io.github.kebasaa.lunora.tracking.TrackingState
import io.github.kebasaa.lunora.widget.WidgetState
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * Nights without tracking: a plain alarm. Nothing runs overnight, there is only the record in [RecoveryStore] and
 * Android's alarm clock. When it is due, [TrackingService] starts and rings as for any night, but without the
 * microphone, the sensors or an entry in the journal.
 */
object AlarmOnly {
    /** [Recovery.source] of a night without tracking. */
    const val SOURCE = "none"
    /** An alarm missed by more than this (phone off) no longer rings. */
    private const val RING_LATE_MS = 30 * 60_000L

    /** The alarm-only record, or null if there is none or the night is tracked. */
    fun pending(c: Context): Recovery? = RecoveryStore(c).load()?.takeIf { it.source == SOURCE }

    /** Sets the alarm for [atMs]. False when a night is already running. */
    fun start(c: Context, atMs: Long): Boolean {
        if (RecoveryStore(c).load() != null) return false
        arm(c, atMs)
        return true
    }

    /** Writes the record and sets the alarm, replacing whatever was there. */
    fun arm(c: Context, atMs: Long) {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val s = Settings(c)
        // No sleep phases, so no wake window: it rings at the chosen time.
        val a = AlarmData.create(atMs, now, 0, s.snoozeMode, s.regularSnoozeSeconds)
        RecoveryStore(c).save(
            Recovery(UUID.randomUUID().toString(), now, zone.id, SOURCE, a,
                LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), zone).toString(), lastAliveMs = now),
        )
        AlarmScheduler.setClock(c, AlarmScheduler.DEADLINE, a.deadline)
        publish(c)
    }

    fun change(c: Context, atMs: Long) {
        if (pending(c) != null) arm(c, atMs)
    }

    /** Removes the alarm, or stops it if it is ringing. */
    fun cancel(c: Context) {
        if (pending(c) == null) return
        if (TrackingService.running) { TrackingService.send(c, TrackingService.ACTION_STOP); return }
        clear(c)
    }

    private fun clear(c: Context) {
        AlarmScheduler.cancelSessionAlarms(c)
        RecoveryStore(c).clear()
        (c.applicationContext as? LunoraApp)?.tracking?.set(null)
        WidgetState.refresh(c)
    }

    /** Shows the pending alarm in the app, the widget and the tile. */
    fun publish(c: Context) {
        val r = pending(c) ?: return
        (c.applicationContext as? LunoraApp)?.tracking?.set(TrackingState.Live(r.sessionId, r.startMs, r.alarm, SOURCE))
        WidgetState.refresh(c)
    }

    /**
     * Sets the alarm again after a reboot, an update or a permission change, and when the app is opened.
     * [ringLate]: an alarm that came due while the phone was off rings now, if it isn't long past.
     */
    fun restore(c: Context, ringLate: Boolean, now: Long = System.currentTimeMillis()) {
        val r = pending(c) ?: return
        if (TrackingService.running) return
        val a = r.alarm
        if (a == null || a.state == AlarmState.STOPPED || r.endRequestedMs != null) {
            LockedAlarmService.handOver(c)
            clear(c)
            return
        }
        if (a.state == AlarmState.FIRED || a.state == AlarmState.SNOOZED) {
            // Interrupted while ringing or snoozing: the service carries on from the record.
            TrackingService.send(c, TrackingService.ACTION_RESTORE)
            return
        }
        val late = now - a.deadline
        when {
            late <= 0 -> AlarmScheduler.setClock(c, AlarmScheduler.DEADLINE, a.deadline)
            late > RING_LATE_MS -> {
                clear(c)
                Notifications.simple(c, Notifications.CH_WARNING, Notifications.ID_ALARM_FAILED,
                    c.getString(R.string.alarm_missed_title), c.getString(R.string.alarm_missed_text))
                return
            }
            ringLate -> AlarmScheduler.setClock(c, AlarmScheduler.DEADLINE, now + 1_000)
        }
        AlarmScheduler.cancel(c, AlarmScheduler.LOCKED_RING)
        publish(c)
    }

    /** The clock or the time zone changed: the alarm keeps its wall-clock time. */
    fun timeChanged(c: Context) {
        val r = pending(c) ?: return
        if (TrackingService.running || r.alarm?.state != AlarmState.INITIALIZED) return
        val local = r.alarmLocal?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return
        arm(c, WallClock.reanchor(local.toLocalDate(), local.toLocalTime(), ZoneId.systemDefault()).toEpochMilli())
    }
}
