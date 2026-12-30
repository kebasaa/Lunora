package io.github.kebasaa.lunora

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.kebasaa.lunora.alarm.AlarmPlayer
import io.github.kebasaa.lunora.alarm.AlarmRingActivity
import io.github.kebasaa.lunora.tracking.TrackingService

object Notifications {
    const val CH_TRACKING = "tracking"
    const val CH_ALARM = "alarm"
    const val CH_REMINDER = "reminder"
    const val CH_REPORT = "report"
    const val CH_SLEEP_AID = "sleep_aid"
    const val CH_WARNING = "warning"
    const val CH_BACKUP_ALARM = "backup_alarm"

    const val ID_TRACKING = 1
    const val ID_REMINDER = 2
    const val ID_REPORT = 3
    const val ID_SLEEP_AID = 4
    const val ID_INTERRUPTED = 5
    const val ID_ALARM_FAILED = 6
    const val ID_MIC = 7
    const val ID_BACKUP_ALARM = 8

    /** The types that Lunora's services use. Android knows the last two since version 14; before, no type is needed. */
    val TYPE_MICROPHONE = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
    val TYPE_MOTION = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
    val TYPE_ALARM = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        fun ch(id: String, name: Int, importance: Int, silent: Boolean = true) =
            NotificationChannel(id, c.getString(name), importance).apply {
                if (silent) setSound(null, null)
                enableVibration(false)
            }
        nm.createNotificationChannels(
            listOf(
                ch(CH_TRACKING, R.string.channel_tracking, NotificationManager.IMPORTANCE_LOW),
                ch(CH_ALARM, R.string.channel_alarm, NotificationManager.IMPORTANCE_HIGH).apply {
                    setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
                ch(CH_REMINDER, R.string.channel_reminder, NotificationManager.IMPORTANCE_DEFAULT, silent = false),
                ch(CH_REPORT, R.string.channel_report, NotificationManager.IMPORTANCE_DEFAULT, silent = false),
                ch(CH_SLEEP_AID, R.string.channel_sleep_aid, NotificationManager.IMPORTANCE_LOW),
                ch(CH_WARNING, R.string.channel_warning, NotificationManager.IMPORTANCE_HIGH, silent = false),
                ch(CH_BACKUP_ALARM, R.string.channel_backup_alarm, NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI, AlarmPlayer.ATTRIBUTES)
                    enableVibration(true)
                    setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            ),
        )
    }

    fun openApp(c: Context, route: String? = null): PendingIntent =
        PendingIntent.getActivity(
            c, route.hashCode(),
            Intent(c, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                route?.let { putExtra(MainActivity.EXTRA_ROUTE, it) }
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Notification buttons go through a receiver, which hands the command to the running service (no extra FGS start). */
    fun serviceAction(c: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            c, code, Intent(c, io.github.kebasaa.lunora.alarm.CommandReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun tracking(c: Context, text: String): Notification =
        NotificationCompat.Builder(c, CH_TRACKING)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setContentTitle(c.getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp(c, "night"))
            .addAction(0, c.getString(R.string.action_stop_tracking), serviceAction(c, TrackingService.ACTION_STOP, 10))
            .build()

    fun ringing(c: Context, canSnooze: Boolean, snoozedUntil: String?): Notification {
        val full = PendingIntent.getActivity(
            c, 20, Intent(c, AlarmRingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(c, CH_ALARM)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setContentTitle(c.getString(if (snoozedUntil == null) R.string.alarm_ringing else R.string.alarm_snoozed))
            .setContentText(snoozedUntil?.let { c.getString(R.string.alarm_snoozed_until, it) } ?: c.getString(R.string.alarm_ringing_text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(full)
            .apply { if (snoozedUntil == null) setFullScreenIntent(full, true) }
            .apply { if (canSnooze && snoozedUntil == null) addAction(0, c.getString(R.string.action_snooze), serviceAction(c, TrackingService.ACTION_SNOOZE, 11)) }
            .addAction(0, c.getString(R.string.action_stop_alarm), serviceAction(c, TrackingService.ACTION_STOP, 12))
            .build()
    }

    /**
     * The last resort if Android refuses to start the service that rings: a notification that plays the phone's alarm
     * sound over and over, without any service, until it is swiped away or Lunora is opened.
     */
    fun backupAlarm(c: Context) {
        val n = NotificationCompat.Builder(c, CH_BACKUP_ALARM)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setContentTitle(c.getString(R.string.alarm_ringing))
            .setContentText(c.getString(R.string.backup_alarm_text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openApp(c, MainActivity.ROUTE_RING))
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        post(c, ID_BACKUP_ALARM, n)
    }

    fun backupAlarmShown(c: Context) =
        c.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == ID_BACKUP_ALARM }

    fun simple(c: Context, channel: String, id: Int, title: String, text: String, route: String? = null, autoCancel: Boolean = true) {
        if (Build.VERSION.SDK_INT >= 33 && !NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(c, channel)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(autoCancel)
            .setContentIntent(openApp(c, route))
            .build()
        post(c, id, n)
    }

    /** Posts if notifications are allowed; a no-op otherwise. */
    fun post(c: Context, id: Int, n: android.app.Notification) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33) return
        try { NotificationManagerCompat.from(c).notify(id, n) } catch (_: SecurityException) {}
    }

    fun cancel(c: Context, id: Int) = NotificationManagerCompat.from(c).cancel(id)
}
