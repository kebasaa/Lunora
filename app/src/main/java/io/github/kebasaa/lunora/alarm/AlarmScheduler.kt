package io.github.kebasaa.lunora.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.kebasaa.lunora.MainActivity
import io.github.kebasaa.lunora.core.alarm.BedtimeReminders
import io.github.kebasaa.lunora.data.Settings
import java.time.Instant
import java.time.ZoneId

/** All platform alarms. Each purpose has its own request code so none replaces another (01 §5). */
object AlarmScheduler {
    const val ARM = 100
    const val DEADLINE = 101
    const val NO_SNOOZE = 102
    const val SNOOZE_END = 103
    const val KEEP_ALIVE = 104
    const val REMINDER = 105
    const val WEEKLY = 106
    const val LOCKED_RING = 107

    const val ACTION = "io.github.kebasaa.lunora.ALARM"
    const val EXTRA_PURPOSE = "purpose"
    const val KEEP_ALIVE_MS = 600_000L

    private fun am(c: Context) = c.getSystemService(AlarmManager::class.java)

    fun canScheduleExact(c: Context) = Build.VERSION.SDK_INT < 31 || am(c).canScheduleExactAlarms()

    private fun op(c: Context, purpose: Int, create: Boolean = true): PendingIntent? =
        PendingIntent.getBroadcast(
            c, purpose,
            Intent(c, AlarmReceiver::class.java).setAction(ACTION).putExtra(EXTRA_PURPOSE, purpose),
            PendingIntent.FLAG_IMMUTABLE or if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE,
        )

    /** Alarm-clock alarm: Doze-exempt, shows the alarm icon. */
    fun setClock(c: Context, purpose: Int, atMs: Long) {
        if (!canScheduleExact(c)) return
        val show = PendingIntent.getActivity(
            c, 1, Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "night"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching { am(c).setAlarmClock(AlarmManager.AlarmClockInfo(atMs, show), op(c, purpose)!!) }
    }

    /** Exact, idle-allowed (watchdog and reminders). */
    fun setExact(c: Context, purpose: Int, atMs: Long) {
        if (!canScheduleExact(c)) {
            am(c).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, op(c, purpose)!!)
            return
        }
        runCatching { am(c).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, op(c, purpose)!!) }
    }

    fun cancel(c: Context, purpose: Int) {
        op(c, purpose, create = false)?.let { am(c).cancel(it); it.cancel() }
    }

    fun cancelSessionAlarms(c: Context) {
        listOf(ARM, DEADLINE, NO_SNOOZE, SNOOZE_END, KEEP_ALIVE, LOCKED_RING).forEach { cancel(c, it) }
    }

    fun keepAlive(c: Context, now: Long = System.currentTimeMillis()) = setExact(c, KEEP_ALIVE, now + KEEP_ALIVE_MS)

    /** Re-arm the next bedtime reminder from wall-clock goals (Lunora: exact, one at a time). */
    fun scheduleReminder(c: Context, settings: Settings) {
        cancel(c, REMINDER)
        if (settings.bedtimeReminderMinutes < 0) return
        val goals = settings.goals.map { it.copy(reminderOffsetMinutes = settings.bedtimeReminderMinutes) }
        val next = BedtimeReminders.next(goals, ZoneId.systemDefault(), Instant.now()) ?: return
        setExact(c, REMINDER, next.at.toEpochMilli())
    }
}
