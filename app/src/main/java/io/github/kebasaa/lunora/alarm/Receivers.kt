package io.github.kebasaa.lunora.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.Notifications
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.core.alarm.BedtimeReminders
import io.github.kebasaa.lunora.tracking.RecoveryStore
import io.github.kebasaa.lunora.tracking.TrackingService
import java.time.Instant
import java.time.ZoneId

/** Receives every platform alarm and forwards it to the tracking service (which may need restarting). */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val app = c.applicationContext as LunoraApp
        when (val purpose = intent.getIntExtra(AlarmScheduler.EXTRA_PURPOSE, -1)) {
            AlarmScheduler.REMINDER -> {
                AlarmScheduler.scheduleReminder(c, app.settings)
                if (RecoveryStore(c).load() != null) return
                val goal = BedtimeReminders.goalFor(app.settings.goals, ZoneId.systemDefault(), Instant.now()) ?: return
                Notifications.simple(
                    c, Notifications.CH_REMINDER, Notifications.ID_REMINDER,
                    c.getString(R.string.reminder_title),
                    c.getString(R.string.reminder_text, "%02d:%02d".format(goal.wakeMinutes / 60, goal.wakeMinutes % 60)),
                    route = "prestart?from=reminder",
                )
            }
            AlarmScheduler.WEEKLY -> app.repo.onWeeklyReportAlarm()
            -1 -> Unit
            else -> {
                if (RecoveryStore(c).load() == null) return
                TrackingService.send(c, TrackingService.ACTION_ALARM, purpose)
            }
        }
    }
}

/** Boot, app update, time-zone and clock changes: re-arm everything from wall-clock settings (01 §7). */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val app = c.applicationContext as LunoraApp
        AlarmScheduler.scheduleReminder(c, app.settings)
        app.repo.scheduleWeeklyReport()
        val rec = RecoveryStore(c).load() ?: return
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // The session's process is gone: restart the service, which closes the gap and re-arms the alarm.
                TrackingService.send(c, TrackingService.ACTION_RESTORE, if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) 1 else 0)
            }
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> {
                if (rec.alarm != null) TrackingService.send(c, TrackingService.ACTION_TIME_CHANGED, 0)
            }
        }
    }
}
