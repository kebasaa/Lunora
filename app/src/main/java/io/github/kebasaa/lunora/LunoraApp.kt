package io.github.kebasaa.lunora

import android.app.Application
import io.github.kebasaa.lunora.data.LunoraDb
import io.github.kebasaa.lunora.data.Repository
import io.github.kebasaa.lunora.data.Settings
import io.github.kebasaa.lunora.tracking.TrackingState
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
    /** Optional open sound classifier; null = DSP only. */
    var classifier: io.github.kebasaa.lunora.core.audio.ChunkClassifier? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        Notifications.createChannels(this)
        appScope.launch {
            repo.seedNotes()
            repo.applyClipRetention()
        }
    }

    companion object {
        lateinit var instance: LunoraApp
            private set
    }
}
