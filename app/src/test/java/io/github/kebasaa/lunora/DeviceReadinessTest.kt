package io.github.kebasaa.lunora

import android.app.AlarmManager
import android.app.Application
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceReadinessTest {
    private val c: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun manifestDeclaresWhatTheNightNeeds() {
        val pm = c.packageManager
        val info = pm.getPackageInfo(c.packageName, PackageManager.GET_PERMISSIONS)
        val perms = info.requestedPermissions!!.toSet()
        listOf(
            "android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS", "android.permission.USE_EXACT_ALARM",
            "android.permission.USE_FULL_SCREEN_INTENT", "android.permission.FOREGROUND_SERVICE_MICROPHONE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
            "android.permission.WAKE_LOCK", "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.health.WRITE_SLEEP",
        ).forEach { assertTrue(it, it in perms) }
        assertFalse("no precise location", "android.permission.ACCESS_FINE_LOCATION" in perms)
        assertFalse("no background location", "android.permission.ACCESS_BACKGROUND_LOCATION" in perms)

        val tracking = pm.getServiceInfo(ComponentName(c, "io.github.kebasaa.lunora.tracking.TrackingService"), 0)
        assertTrue(tracking.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE != 0)
        assertTrue(tracking.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE != 0)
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
