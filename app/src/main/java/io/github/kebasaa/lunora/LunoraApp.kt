package io.github.kebasaa.lunora

import android.app.Application
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.kebasaa.lunora.core.audio.ChunkClassifier
import io.github.kebasaa.lunora.data.LunoraDb
import io.github.kebasaa.lunora.data.Repository
import io.github.kebasaa.lunora.data.Settings
import io.github.kebasaa.lunora.tracking.TrackingState
import io.github.kebasaa.lunora.tracking.YamnetTflite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class LunoraApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { Settings(this) }
    val db by lazy { LunoraDb.create(this) }
    val repo by lazy { Repository(this, db, settings) }
    val tracking = TrackingState()
    /** Set by deep links / shortcuts for the next start. */
    var pendingStartMethod: String = "button"
    var autoStart = false
    /** Bumped on each shortcut / reminder launch so an already-open start screen reacts too. */
    val launchTick = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** The [launchTick] of the last reminder whose goal was filled in. */
    var goalFilledTick = 0
    val pendingNotes = ArrayList<Long>()
    /** Open sound classifier (YAMNet, D23), loaded on first use; null = DSP only (model failed to load). */
    val classifier: ChunkClassifier? by lazy { YamnetTflite.load(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Notifications.createChannels(this)
        publishShortcuts()
        // Before the first unlock after a reboot only device-protected storage exists; the database is not readable.
        if (io.github.kebasaa.lunora.data.DirectBoot.unlocked(this)) appScope.launch {
            // Keep a copy of the alarm sound that can be read before the first unlock after a reboot.
            io.github.kebasaa.lunora.alarm.AlarmSound.prepare(this@LunoraApp, settings.alarmSound)
            repo.seedNotes()
            repo.applyClipRetention()
            if (settings.analysisCheckedFor != BuildConfig.VERSION_CODE) {
                repo.repairOutdated()
                settings.analysisCheckedFor = BuildConfig.VERSION_CODE
            }
        }
    }

    private fun publishShortcuts() = runCatching {
        fun sc(id: String, label: Int, action: String) = ShortcutInfoCompat.Builder(this, id)
            .setShortLabel(getString(label))
            .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(Intent(this, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            .build()
        ShortcutManagerCompat.setDynamicShortcuts(this, listOf(
            sc("alarm", R.string.shortcut_alarm, MainActivity.ACTION_START_ALARM),
            sc("no_alarm", R.string.shortcut_no_alarm, MainActivity.ACTION_START_NO_ALARM),
        ))
    }

    companion object {
        lateinit var instance: LunoraApp
            private set
    }
}
