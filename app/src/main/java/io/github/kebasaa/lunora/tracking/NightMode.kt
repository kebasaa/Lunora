package io.github.kebasaa.lunora.tracking

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.data.MovementSourceSetting
import io.github.kebasaa.lunora.data.Settings

/** Decides whether a night is tracked or only has an alarm. */
object NightMode {
    fun hasMic(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Sleep phases can be tracked: it is switched on and its source may be used. Without the microphone permission a
     * night is alarm only, unless the motion sensor was chosen on purpose.
     */
    fun canTrack(c: Context, s: Settings) = s.trackingEnabled && !needsMic(c, s)

    /** Tracking is on, but waits for the microphone permission. */
    fun needsMic(c: Context, s: Settings) = s.movementSource != MovementSourceSetting.ACCELEROMETER && !hasMic(c)
}

/** Battery and charger, for the charging prompt and the low-battery rule. */
object Power {
    const val LOW = 20

    private fun status(c: Context): Intent? = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    /** Connected to a charger, whether or not the battery is taking charge right now. */
    fun plugged(c: Context) = (status(c)?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    /** Battery level in percent, or null if the phone doesn't say. */
    fun level(c: Context): Int? =
        c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }

    /** Current into (or out of) the battery as the phone reports it, normally in µA, or null. */
    fun current(c: Context): Int? =
        c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).takeIf { it != Int.MIN_VALUE }

    /** Not enough left for a night of tracking, and nothing charging it. */
    fun low(c: Context) = level(c)?.let { it < LOW } == true && !plugged(c)
}
