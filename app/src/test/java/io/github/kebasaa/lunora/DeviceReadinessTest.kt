package io.github.kebasaa.lunora

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.alarm.LockedAlarm
import io.github.kebasaa.lunora.core.alarm.AlarmData
import io.github.kebasaa.lunora.core.alarm.AlarmMachine
import io.github.kebasaa.lunora.core.alarm.SnoozeMode
import io.github.kebasaa.lunora.data.Settings
import io.github.kebasaa.lunora.tracking.Recovery
import io.github.kebasaa.lunora.tracking.RecoveryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceReadinessTest {
    private val c: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun manifestDeclaresWhatTheNightNeeds() {
        val pm = c.packageManager
        val info = pm.getPackageInfo(c.packageName, PackageManager.GET_PERMISSIONS)
        // Exactly these: a new one, also from a library, needs its own answer on Google Play (docs/play-store/forms.md).
        // SCHEDULE_EXACT_ALARM counts only up to Android 12. The filter leaves out the marker that androidx adds for itself.
        val perms = info.requestedPermissions!!.filter { it.startsWith("android.permission.") }.toSet() - "android.permission.SCHEDULE_EXACT_ALARM"
        assertEquals(
            setOf(
                "RECORD_AUDIO", "POST_NOTIFICATIONS", "USE_EXACT_ALARM", "USE_FULL_SCREEN_INTENT", "FOREGROUND_SERVICE",
                "FOREGROUND_SERVICE_MICROPHONE", "FOREGROUND_SERVICE_HEALTH", "FOREGROUND_SERVICE_SYSTEM_EXEMPTED",
                "FOREGROUND_SERVICE_MEDIA_PLAYBACK", "WAKE_LOCK", "VIBRATE", "RECEIVE_BOOT_COMPLETED", "HIGH_SAMPLING_RATE_SENSORS",
                "INTERNET", "ACCESS_COARSE_LOCATION",
            ).map { "android.permission.$it" }.toSortedSet(),
            perms.toSortedSet(),
        )

        fun types(service: String) = pm.getServiceInfo(ComponentName(c, "io.github.kebasaa.lunora.$service"), 0).foregroundServiceType
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
            types("tracking.TrackingService"),
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED, types("alarm.LockedAlarmService"))
        assertEquals("only for sleep sounds", ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, types("sleepaid.SleepAidService"))
        val locked = pm.getServiceInfo(ComponentName(c, "io.github.kebasaa.lunora.alarm.LockedAlarmService"), 0)
        assertTrue(locked.directBootAware)
        assertTrue(pm.getReceiverInfo(ComponentName(c, "io.github.kebasaa.lunora.alarm.SystemEventsReceiver"), 0).directBootAware)
        assertTrue(pm.getReceiverInfo(ComponentName(c, "io.github.kebasaa.lunora.alarm.AlarmReceiver"), 0).directBootAware)
    }

    @Test fun channelsHaveTheRightImportance() {
        Notifications.createChannels(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        assertEquals(NotificationManager.IMPORTANCE_LOW, nm.getNotificationChannel(Notifications.CH_TRACKING).importance)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(Notifications.CH_ALARM).importance)
        assertNull(nm.getNotificationChannel(Notifications.CH_TRACKING).sound)
    }

    @Test fun backupAlarmRepeatsThePhonesAlarmSound() {
        shadowOf(c as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Notifications.createChannels(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        assertNotNull(nm.getNotificationChannel(Notifications.CH_BACKUP_ALARM).sound)
        Notifications.backupAlarm(c)
        assertTrue(Notifications.backupAlarmShown(c))
        val n = shadowOf(nm).getNotification(Notifications.ID_BACKUP_ALARM)
        assertTrue(n.flags and Notification.FLAG_INSISTENT != 0)
        Notifications.cancel(c, Notifications.ID_BACKUP_ALARM)
        assertFalse(Notifications.backupAlarmShown(c))
    }

    @Test fun recoveryRecordIsInDeviceProtectedStorage() {
        val store = RecoveryStore(c)
        store.save(Recovery("s1", 1_000, "Europe/Zurich", "microphone"))
        val de = c.createDeviceProtectedStorageContext().getSharedPreferences("recovery", Context.MODE_PRIVATE)
        assertNotNull(de.getString("rec", null))
        assertEquals("s1", RecoveryStore(c).load()!!.sessionId)
        store.clear()
        assertNull(store.load())
    }

    @Test fun settingsMoveToDeviceProtectedStorage() {
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("killedSessions", 3).commit()
        assertEquals(3, Settings(c).killedSessions)
    }

    @Test fun lockedBootReArmsTheDeadline() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val now = System.currentTimeMillis()
        val a = AlarmMachine.start(AlarmData.create(now + 3_600_000, now, 1800, SnoozeMode.REGULAR, 540), now).alarm
        RecoveryStore(c).save(Recovery("s2", now - 3_600_000, "UTC", "microphone", alarm = a))
        assertTrue(LockedAlarm.rearm(c, now))
        assertEquals(a.deadline, c.getSystemService(AlarmManager::class.java).nextAlarmClock!!.triggerTime)
        RecoveryStore(c).clear()
        assertFalse(LockedAlarm.rearm(c, now))
        assertEquals(107, AlarmScheduler.LOCKED_RING)
    }
}
