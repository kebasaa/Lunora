package io.github.kebasaa.lunora.data

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager

/**
 * Settings and the session recovery record live in device-protected storage, so an alarm can be re-armed and can
 * ring after a reboot before the phone is unlocked (01 §7). Nights, clips and notes stay in credential storage.
 */
object DirectBoot {
    fun unlocked(c: Context): Boolean = c.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true

    fun prefs(c: Context, name: String): SharedPreferences {
        val de = c.createDeviceProtectedStorageContext()
        if (unlocked(c)) runCatching { de.moveSharedPreferencesFrom(c, name) }
        return de.getSharedPreferences(name, Context.MODE_PRIVATE)
    }
}
