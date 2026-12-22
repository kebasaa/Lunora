package io.github.kebasaa.lunora.tracking

import android.content.Context
import io.github.kebasaa.lunora.core.alarm.AlarmData
import io.github.kebasaa.lunora.core.alarm.AlarmState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Live state of the running night, observed by the UI. */
class TrackingState {
    data class Live(
        val sessionId: String,
        val startMs: Long,
        val alarm: AlarmData?,
        val source: String,
        val micOk: Boolean = true,
        val movements: Int = 0,
        val snores: Int = 0,
        val lastEndedValid: Boolean? = null,
    ) {
        val ringing get() = alarm?.state == AlarmState.FIRED
        val snoozed get() = alarm?.state == AlarmState.SNOOZED
        /** An alarm without tracking. */
        val alarmOnly get() = source == io.github.kebasaa.lunora.alarm.AlarmOnly.SOURCE
    }

    private val _live = MutableStateFlow<Live?>(null)
    val live: StateFlow<Live?> = _live
    /** Session id of the last night that ended (valid ones only), for the morning prompts. */
    val ended = MutableStateFlow<String?>(null)

    /** Sound levels (dB) of the last few seconds, oldest first: what the microphone hears right now. */
    val sound = MutableStateFlow(FloatArray(0))

    fun heard(db: Float) {
        val old = sound.value
        val keep = minOf(old.size, SOUND_TRAIL - 1)
        sound.value = FloatArray(keep + 1) { if (it < keep) old[old.size - keep + it] else db }
    }

    fun set(l: Live?) { _live.value = l; if (l == null) sound.value = FloatArray(0) }
    fun update(f: (Live) -> Live) { _live.value?.let { _live.value = f(it) } }

    companion object { const val SOUND_TRAIL = 54 } // about 5 s
}

/** Recovery record (02 §4.2, §6): enough to rebuild the session after process death. */
@Serializable
data class Recovery(
    val sessionId: String,
    val startMs: Long,
    val zone: String,
    /** "microphone", "accelerometer", "hybrid", or "none" for an alarm without tracking. */
    val source: String,
    val alarm: AlarmData? = null,
    /** Local wall-clock alarm (ISO date-time) for time-zone changes. */
    val alarmLocal: String? = null,
    val lastAliveMs: Long = 0,
    val crashMs: Long? = null,
    val crashed: Boolean = false,
    val notes: List<Long> = emptyList(),
    /** Set when the alarm was stopped on the lock screen before the first unlock after a reboot. */
    val endRequestedMs: Long? = null,
)

class RecoveryStore(c: Context) {
    private val prefs = io.github.kebasaa.lunora.data.DirectBoot.prefs(c, "recovery")
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): Recovery? = prefs.getString("rec", null)?.let { runCatching { json.decodeFromString<Recovery>(it) }.getOrNull() }
    fun save(r: Recovery) = prefs.edit().putString("rec", json.encodeToString(r)).commit()
    fun clear() = prefs.edit().remove("rec").commit()
}
