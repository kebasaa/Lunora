package io.github.kebasaa.lunora

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.alarm.LockedAlarm
import io.github.kebasaa.lunora.core.alarm.AlarmState
import io.github.kebasaa.lunora.data.MovementSourceSetting
import io.github.kebasaa.lunora.data.Settings
import io.github.kebasaa.lunora.data.UnpluggedStart
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.tracking.RecoveryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AlarmOnlyTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val c: Context get() = app
    private val alarms get() = c.getSystemService(AlarmManager::class.java)
    private fun inHours(h: Int) = System.currentTimeMillis() + h * 3_600_000L

    @Before fun exactAlarmsAllowed() = ShadowAlarmManager.setCanScheduleExactAlarms(true)

    @Test fun defaults() {
        val s = Settings(c)
        assertTrue(s.trackingEnabled)
        assertFalse(s.notesPrompt)
        assertEquals(UnpluggedStart.ASK, s.unpluggedStart)
        assertTrue("no reminders before a goal is set", s.goals.none { it.enabled })
    }

    @Test fun trackingNeedsTheMicrophoneOrTheMotionSensorChosenOnPurpose() {
        val s = Settings(c)
        assertFalse(NightMode.canTrack(c, s))
        s.movementSource = MovementSourceSetting.ACCELEROMETER
        assertTrue(NightMode.canTrack(c, s))
        s.movementSource = MovementSourceSetting.MICROPHONE
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        assertTrue(NightMode.canTrack(c, s))
        s.trackingEnabled = false
        assertFalse(NightMode.canTrack(c, s))
    }

    @Test fun nothingIsRecordedBeforeTheNoticeIsAgreedTo() {
        val s = Settings(c)
        assertTrue(NightMode.needsNoticeAtStart(c, s))
        NightMode.declineMic(c, s)
        assertFalse("asked once", NightMode.needsNoticeAtStart(c, s))
        assertTrue("again before the permission", NightMode.needsNotice(c, s))

        // Already allowed, for example before the update to 0.3: the notice still comes first.
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        assertTrue(NightMode.needsNoticeAtStart(c, s))
        NightMode.declineMic(c, s)
        assertFalse(NightMode.canTrack(c, s))
        assertFalse(NightMode.needsNoticeAtStart(c, s))

        s.trackingEnabled = true
        s.micAgreed = true
        assertFalse(NightMode.needsNotice(c, s))
        assertFalse(NightMode.needsNoticeAtStart(c, s))
        assertTrue(NightMode.canTrack(c, s))
    }

    @Test fun startSetsTheAlarmClockAndRunsNoService() {
        val at = inHours(8)
        assertTrue(AlarmOnly.start(c, at))
        assertEquals(at, alarms.nextAlarmClock!!.triggerTime)
        assertNull(shadowOf(app).nextStartedService)
        val r = RecoveryStore(c).load()!!
        assertEquals(AlarmOnly.SOURCE, r.source)
        assertEquals(at, r.alarm!!.deadline)
        assertFalse(r.alarm!!.plan.hasWindow)
        assertFalse("one night at a time", AlarmOnly.start(c, at))
    }

    @Test fun changeMovesTheAlarmAndCancelClearsIt() {
        AlarmOnly.start(c, inHours(8))
        val later = inHours(9)
        AlarmOnly.change(c, later)
        assertEquals(later, alarms.nextAlarmClock!!.triggerTime)
        AlarmOnly.cancel(c)
        assertNull(alarms.nextAlarmClock)
        assertNull(RecoveryStore(c).load())
    }

    @Test fun rebootSetsTheAlarmAgain() {
        val at = inHours(8)
        AlarmOnly.start(c, at)
        shadowOf(alarms).scheduledAlarms.clear()
        assertTrue(LockedAlarm.rearm(c))
        assertEquals(at, alarms.nextAlarmClock!!.triggerTime)
        AlarmOnly.restore(c, ringLate = true)
        assertEquals(at, alarms.nextAlarmClock!!.triggerTime)
        assertEquals("only one alarm is left", 1, shadowOf(alarms).scheduledAlarms.size)
        assertEquals(AlarmState.INITIALIZED, RecoveryStore(c).load()!!.alarm!!.state)
    }

    @Test fun anAlarmMissedLongAgoDoesNotRing() {
        AlarmOnly.start(c, inHours(1))
        AlarmOnly.restore(c, ringLate = true, now = inHours(3))
        assertNull(AlarmOnly.pending(c))
        assertNull(alarms.nextAlarmClock)
    }

    @Test fun anAlarmStoppedOnTheLockScreenIsOver() {
        AlarmOnly.start(c, inHours(1))
        val store = RecoveryStore(c)
        store.save(store.load()!!.copy(endRequestedMs = System.currentTimeMillis()))
        assertNotNull(AlarmOnly.pending(c))
        AlarmOnly.restore(c, ringLate = true)
        assertNull(store.load())
    }
}
