package io.github.kebasaa.lunora.alarm

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.Notifications
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.core.alarm.AlarmMachine
import io.github.kebasaa.lunora.core.alarm.AlarmState
import io.github.kebasaa.lunora.data.Settings
import io.github.kebasaa.lunora.tracking.RecoveryStore
import java.text.DateFormat
import java.util.Date

/**
 * Alarm after a reboot, before the first unlock (01 §7). Only device-protected storage is readable then, so tracking
 * can't resume; the alarm still rings at its deadline (or snooze end). Once the phone is unlocked, BOOT_COMPLETED
 * restores the night in [io.github.kebasaa.lunora.tracking.TrackingService], which takes over from here.
 */
object LockedAlarm {
    /** Re-arms the pending alarm of an interrupted night. Returns true if one was set. */
    fun rearm(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val a = RecoveryStore(c).load()?.alarm ?: return false
        val at = when (a.state) {
            AlarmState.STOPPED -> return false
            AlarmState.FIRED -> now + 1_000
            AlarmState.SNOOZED -> a.snoozeEndTime ?: a.deadline
            else -> a.deadline
        }
        AlarmScheduler.setClock(c, AlarmScheduler.LOCKED_RING, maxOf(at, now + 1_000))
        return true
    }
}

/** Rings on the lock screen with Stop and Snooze buttons; no tracking, no database. */
class LockedAlarmService : Service() {
    private lateinit var ringer: AlarmRinger
    private val handler = Handler(Looper.getMainLooper())
    private var ringing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        ringer = AlarmRinger(this, Settings(this)) { snooze() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopAlarm()
            ACTION_SNOOZE -> snooze()
            ACTION_HAND_OVER -> finish()
            else -> ring()
        }
        return START_NOT_STICKY
    }

    private fun notification(snoozedUntil: String?) = NotificationCompat.Builder(this, Notifications.CH_ALARM)
        .setSmallIcon(R.drawable.ic_stat_moon)
        .setContentTitle(getString(if (snoozedUntil == null) R.string.alarm_ringing else R.string.alarm_snoozed))
        .setContentText(snoozedUntil?.let { getString(R.string.alarm_snoozed_until, it) } ?: getString(R.string.alarm_ringing_text))
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setPriority(NotificationCompat.PRIORITY_MAX)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setOngoing(true)
        .setSilent(true)
        .apply { if (snoozedUntil == null) addAction(0, getString(R.string.action_snooze), action(ACTION_SNOOZE, 31)) }
        .addAction(0, getString(R.string.action_stop_alarm), action(ACTION_STOP, 32))
        .build()

    private fun action(a: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, LockedAlarmService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ring() {
        try {
            ServiceCompat.startForeground(this, Notifications.ID_TRACKING, notification(null), Notifications.TYPE_ALARM)
        } catch (e: Exception) {
            Notifications.backupAlarm(this)
            stopSelf()
            return
        }
        if (ringing) return
        ringing = true
        ringer.start()
        val autoStop = Settings(this).autoSnoozeMinutes * 60_000L
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ snooze() }, autoStop)
    }

    private fun snooze() {
        if (!ringing) return
        ringing = false
        handler.removeCallbacksAndMessages(null)
        ringer.stop()
        val s = Settings(this)
        val at = System.currentTimeMillis() + maxOf(60, s.regularSnoozeSeconds) * 1000L
        val store = RecoveryStore(this)
        store.load()?.let { r -> r.alarm?.let { a -> store.save(r.copy(alarm = a.copy(state = AlarmState.SNOOZED, snoozeEndTime = at))) } }
        AlarmScheduler.setClock(this, AlarmScheduler.LOCKED_RING, at)
        val until = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
        Notifications.post(this, Notifications.ID_TRACKING, notification(until))
    }

    private fun stopAlarm() {
        handler.removeCallbacksAndMessages(null)
        ringer.stopNow()
        AlarmScheduler.cancel(this, AlarmScheduler.LOCKED_RING)
        val store = RecoveryStore(this)
        store.load()?.let { r ->
            store.save(r.copy(alarm = r.alarm?.let { AlarmMachine.stop(it).alarm }, endRequestedMs = System.currentTimeMillis()))
        }
        finish()
    }

    private fun finish() {
        ringing = false
        handler.removeCallbacksAndMessages(null)
        ringer.stopNow()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        NotificationManagerCompat.from(this).cancel(Notifications.ID_TRACKING)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        ringer.stopNow()
        super.onDestroy()
    }

    companion object {
        const val ACTION_RING = "ring"
        const val ACTION_STOP = "stop"
        const val ACTION_SNOOZE = "snooze"
        const val ACTION_HAND_OVER = "hand_over"
        @Volatile var running = false

        fun ring(c: Context) {
            runCatching { ContextCompat.startForegroundService(c, Intent(c, LockedAlarmService::class.java).setAction(ACTION_RING)) }
                .onFailure { Notifications.backupAlarm(c) }
        }

        /** The phone was unlocked and the night is restored: the tracking service rings from now on. */
        fun handOver(c: Context) {
            if (running) runCatching { c.startService(Intent(c, LockedAlarmService::class.java).setAction(ACTION_HAND_OVER)) }
        }
    }
}
