package io.github.kebasaa.lunora.data

import android.content.Context
import android.content.SharedPreferences
import io.github.kebasaa.lunora.alarm.AlarmSound
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.BedtimeReminders
import io.github.kebasaa.lunora.core.alarm.DayGoal
import io.github.kebasaa.lunora.core.alarm.SnoozeMode
import io.github.kebasaa.lunora.core.alarm.UsualWake
import io.github.kebasaa.lunora.core.alarm.VibrationMode
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

enum class MovementSourceSetting { MICROPHONE, ACCELEROMETER, HYBRID }
enum class ClipRetention(val nights: Int?) { NEVER(0), ONE(1), TWENTY(20), HUNDRED(100), FOREVER(null) }
/** Fade-in lengths. Stored by name, so the names stay as they are. */
enum class FadeIn(val ms: Long) { OFF(0), SHORT(30_000), STANDARD(60_000), SLOW(180_000) }
/** What Start does when the phone isn't plugged in. */
enum class UnpluggedStart { ASK, ALARM_ONLY, TRACK }
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** All user settings (09 §2), stored in SharedPreferences so receivers and services can read them synchronously. */
class Settings(context: Context) {
    val prefs: SharedPreferences = DirectBoot.prefs(context, "settings")
    private val json = Json { ignoreUnknownKeys = true }

    private fun str(k: String, d: String) = prefs.getString(k, d) ?: d
    private fun put(block: SharedPreferences.Editor.() -> Unit) = prefs.edit().apply(block).apply()

    fun changes(): Flow<String?> = callbackFlow {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, k -> trySend(k) }
        prefs.registerOnSharedPreferenceChangeListener(l)
        trySend(null)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(l) }
    }

    // Alarm
    var alarmType: AlarmType
        get() = AlarmType.valueOf(str("alarmType", AlarmType.SMART.name))
        set(v) = put { putString("alarmType", v.name) }
    /** The last alarm time. What to offer for the next night is [nextWakeMinutes]. */
    var alarmMinutes: Int
        get() = prefs.getInt("alarmMinutes", 7 * 60 + 30)
        set(v) = put { putInt("alarmMinutes", v) }
    /** Usual wake-up times, minutes after midnight. A day that isn't in the map has none; empty until one is set. */
    val usualWake: Map<DayOfWeek, Int>
        get() {
            val saved = prefs.getString("usualWake", null)?.let { runCatching { json.decodeFromString<Map<String, Int>>(it) }.getOrNull() } ?: return emptyMap()
            return DayOfWeek.entries.mapNotNull { d -> saved[d.name]?.takeIf { it in 0 until 1440 }?.let { d to it } }.toMap()
        }

    /**
     * Saves the usual wake-up times. Never touches an alarm that is set. A time chosen by hand for the coming wake-up
     * stays, unless the usual time of that same day was changed.
     */
    fun saveUsualWake(v: Map<DayOfWeek, Int>, zone: ZoneId = ZoneId.systemDefault(), now: Instant = Instant.now()) {
        val day = UsualWake.wakeDay(alarmMinutes, zone, now)
        val changed = v[day] != usualWake[day]
        put {
            putString("usualWake", json.encodeToString(v.mapKeys { it.key.name }))
            if (changed) remove("alarmPickedAt")
        }
    }

    /** The user chose this alarm time by hand. It counts until it has passed, then the usual times do again. */
    fun pickAlarm(minutes: Int, now: Instant = Instant.now()) =
        put { putInt("alarmMinutes", minutes); putLong("alarmPickedAt", now.toEpochMilli()) }

    /** The wake-up time to offer for the next night: the one chosen by hand, else the usual one, else the last one. */
    fun nextWakeMinutes(zone: ZoneId = ZoneId.systemDefault(), now: Instant = Instant.now()): Int {
        val last = alarmMinutes
        val pickedAt = Instant.ofEpochMilli(prefs.getLong("alarmPickedAt", 0))
        return if (UsualWake.pickHolds(last, pickedAt, zone, now)) last else UsualWake.suggest(usualWake, last, zone, now)
    }
    var windowSeconds: Int
        get() = prefs.getInt("windowSeconds", 1800)
        set(v) = put { putInt("windowSeconds", v) }
    /** Key of the alarm sound, see [AlarmSound]. */
    var alarmSound: String
        get() = str("alarmSound", AlarmSound.PHONE_DEFAULT).takeIf(AlarmSound::known) ?: AlarmSound.PHONE_DEFAULT
        set(v) = put { putString("alarmSound", v) }
    /** Title of a phone sound or an own file; null for the phone default and Lunora's tones. */
    var alarmSoundTitle: String?
        get() = prefs.getString("alarmSoundTitle", null)
        set(v) = put { putString("alarmSoundTitle", v) }
    /** null = follow system alarm volume, else 10..100 %. */
    var alarmVolume: Int?
        get() = prefs.getInt("alarmVolume", -1).takeIf { it > 0 }
        set(v) = put { putInt("alarmVolume", v ?: -1) }
    var fadeIn: FadeIn
        get() = FadeIn.valueOf(str("fadeIn", FadeIn.STANDARD.name))
        set(v) = put { putString("fadeIn", v.name) }
    var vibration: VibrationMode
        get() = VibrationMode.valueOf(str("vibration", VibrationMode.AS_BACKUP.name))
        set(v) = put { putString("vibration", v.name) }
    var safetyVibration: Boolean
        get() = prefs.getBoolean("safetyVibration", false)
        set(v) = put { putBoolean("safetyVibration", v) }
    var snoozeMode: SnoozeMode
        get() = SnoozeMode.valueOf(str("snoozeMode", SnoozeMode.INTELLIGENT.name))
        set(v) = put { putString("snoozeMode", v.name) }
    var regularSnoozeSeconds: Int
        get() = prefs.getInt("regularSnoozeSeconds", 300)
        set(v) = put { putInt("regularSnoozeSeconds", v) }
    var gesturePickup: Boolean
        get() = prefs.getBoolean("gesturePickup", true)
        set(v) = put { putBoolean("gesturePickup", v) }
    var gestureDoubleTap: Boolean
        get() = prefs.getBoolean("gestureDoubleTap", true)
        set(v) = put { putBoolean("gestureDoubleTap", v) }
    var autoSnoozeMinutes: Int
        get() = prefs.getInt("autoSnoozeMinutes", 10)
        set(v) = put { putInt("autoSnoozeMinutes", v) }
    var gestureHintSeen: Boolean
        get() = prefs.getBoolean("gestureHintSeen", false)
        set(v) = put { putBoolean("gestureHintSeen", v) }

    // Tracking
    /** Sleep phases and night sounds. Off, or without the microphone permission, a night only has its alarm. */
    var trackingEnabled: Boolean
        get() = prefs.getBoolean("trackingEnabled", true)
        set(v) = put { putBoolean("trackingEnabled", v) }
    var unpluggedStart: UnpluggedStart
        get() = UnpluggedStart.valueOf(str("unpluggedStart", UnpluggedStart.ASK.name))
        set(v) = put { putString("unpluggedStart", v.name) }
    /** The microphone was asked for once; after a refusal Start doesn't ask again. */
    var micAsked: Boolean
        get() = prefs.getBoolean("micAsked", false)
        set(v) = put { putBoolean("micAsked", v) }
    /** The user agreed to the notice about recording at night. Nothing is recorded before that. */
    var micAgreed: Boolean
        get() = prefs.getBoolean("micAgreed", false)
        set(v) = put { putBoolean("micAgreed", v) }
    var movementSource: MovementSourceSetting
        get() = MovementSourceSetting.valueOf(str("movementSource", MovementSourceSetting.MICROPHONE.name))
        set(v) = put { putString("movementSource", v.name) }
    var keepShortSessions: Boolean
        get() = prefs.getBoolean("keepShortSessions", false)
        set(v) = put { putBoolean("keepShortSessions", v) }
    var lowBatteryWarning: Boolean
        get() = prefs.getBoolean("lowBatteryWarning", true)
        set(v) = put { putBoolean("lowBatteryWarning", v) }
    var placementTips: Boolean
        get() = prefs.getBoolean("placementTips", true)
        set(v) = put { putBoolean("placementTips", v) }
    var micGainDb: Float
        get() = prefs.getFloat("micGainDb", 0f)
        set(v) = put { putFloat("micGainDb", v.coerceIn(-20f, 20f)) }
    var accelCalibration: Float?
        get() = prefs.getFloat("accelCalibration", -1f).takeIf { it > 0 }
        set(v) = put { putFloat("accelCalibration", v ?: -1f) }
    var sleepStages: Boolean
        get() = prefs.getBoolean("sleepStages", true)
        set(v) = put { putBoolean("sleepStages", v) }

    // Sounds
    var soundDetection: Boolean
        get() = prefs.getBoolean("soundDetection", true)
        set(v) = put { putBoolean("soundDetection", v) }
    var clipRetention: ClipRetention
        get() = ClipRetention.valueOf(str("clipRetention", ClipRetention.TWENTY.name))
        set(v) = put { putString("clipRetention", v.name) }
    var clipDelayMinutes: Int
        get() = prefs.getInt("clipDelayMinutes", 60)
        set(v) = put { putInt("clipDelayMinutes", v) }
    var clipClasses: Set<String>
        get() = prefs.getStringSet("clipClasses", setOf("SNORING", "TALKING", "SLEEP_TALKING", "COUGHING", "OTHER"))!!
        set(v) = put { putStringSet("clipClasses", v) }
    var whoIsSnoring: Boolean
        get() = prefs.getBoolean("whoIsSnoring", false)
        set(v) = put { putBoolean("whoIsSnoring", v) }
    var confirmClipDelete: Boolean
        get() = prefs.getBoolean("confirmClipDelete", true)
        set(v) = put { putBoolean("confirmClipDelete", v) }

    // Sleep aid
    var sleepAidWithSession: Boolean
        get() = prefs.getBoolean("sleepAidWithSession", false)
        set(v) = put { putBoolean("sleepAidWithSession", v) }
    /** Minutes; 0 = intelligent, -1 = all night. */
    var sleepAidTimer: Int
        get() = prefs.getInt("sleepAidTimer", 30)
        set(v) = put { putInt("sleepAidTimer", v) }
    var sleepAidSound: String?
        get() = prefs.getString("sleepAidSound", null)
        set(v) = put { putString("sleepAidSound", v) }

    // Journal
    var notesPrompt: Boolean
        get() = prefs.getBoolean("notesPrompt", false)
        set(v) = put { putBoolean("notesPrompt", v) }
    var carryOverNotes: Boolean
        get() = prefs.getBoolean("carryOverNotes", false)
        set(v) = put { putBoolean("carryOverNotes", v) }
    var moodPrompt: Boolean
        get() = prefs.getBoolean("moodPrompt", true)
        set(v) = put { putBoolean("moodPrompt", v) }
    var weeklyReport: Boolean
        get() = prefs.getBoolean("weeklyReport", true)
        set(v) = put { putBoolean("weeklyReport", v) }
    var weeklyReportNotification: Boolean
        get() = prefs.getBoolean("weeklyReportNotification", true)
        set(v) = put { putBoolean("weeklyReportNotification", v) }
    var weather: Boolean
        get() = prefs.getBoolean("weather", false)
        set(v) = put { putBoolean("weather", v) }
    /** "auto", "C" or "F". */
    /** Last coarse position for the weather lookup, "lat,lon" with 2 decimals. */
    var lastLatLon: String?
        get() = prefs.getString("lastLatLon", null)
        set(v) = put { putString("lastLatLon", v) }

    var temperatureUnit: String
        get() = str("temperatureUnit", "auto")
        set(v) = put { putString("temperatureUnit", v) }
    /** Until a goal is saved, every day is off: no reminders, and nights aren't judged against a goal nobody set. */
    var goals: List<DayGoal>
        get() = prefs.getString("goals", null)?.let { runCatching { json.decodeFromString<List<DayGoal>>(it) }.getOrNull() }
            ?: defaultGoals().map { it.copy(enabled = false) }
        set(v) = put { putString("goals", json.encodeToString(v)) }
    var bedtimeReminderMinutes: Int
        get() = prefs.getInt("bedtimeReminderMinutes", 45)
        set(v) = put { putInt("bedtimeReminderMinutes", v) }

    // Appearance and other
    var theme: ThemeMode
        get() = ThemeMode.valueOf(str("theme", ThemeMode.SYSTEM.name))
        set(v) = put { putString("theme", v.name) }
    /** "system", "12" or "24". */
    var timeFormat: String
        get() = str("timeFormat", "system")
        set(v) = put { putString("timeFormat", v) }
    var onboardingDone: Boolean
        get() = prefs.getBoolean("onboardingDone", false)
        set(v) = put { putBoolean("onboardingDone", v) }
    var developer: Boolean
        get() = prefs.getBoolean("developer", false)
        set(v) = put { putBoolean("developer", v) }
    var batteryWarningDismissed: Boolean
        get() = prefs.getBoolean("batteryWarningDismissed", false)
        set(v) = put { putBoolean("batteryWarningDismissed", v) }
    var pmWarningDismissed: Boolean
        get() = prefs.getBoolean("pmWarningDismissed", false)
        set(v) = put { putBoolean("pmWarningDismissed", v) }
    var storageWarningDismissed: Boolean
        get() = prefs.getBoolean("storageWarningDismissed", false)
        set(v) = put { putBoolean("storageWarningDismissed", v) }
    var analysisCheckedFor: Int
        get() = prefs.getInt("analysisCheckedFor", 0)
        set(v) = put { putInt("analysisCheckedFor", v) }

    var killedSessions: Int
        get() = prefs.getInt("killedSessions", 0)
        set(v) = put { putInt("killedSessions", v) }
    val deviceId: String
        get() = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also { id -> put { putString("deviceId", id) } }

    companion object {
        /** Reference default goal: 22:00 → 06:00, Mon–Fri, smart, 30 min window, 45 min reminder. */
        fun defaultGoals(): List<DayGoal> = BedtimeReminders.defaultGoals().map {
            it.copy(
                enabled = it.wakeDay !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
                bedtimeMinutes = 22 * 60, wakeMinutes = 6 * 60, reminderOffsetMinutes = 45,
            )
        }
    }
}
