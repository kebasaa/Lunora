package io.github.kebasaa.lunora.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AutoGraph
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.core.alarm.SnoozeMode
import io.github.kebasaa.lunora.data.ClipRetention
import io.github.kebasaa.lunora.data.FadeIn
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.ui.GroupLabel
import io.github.kebasaa.lunora.ui.Section
import io.github.kebasaa.lunora.ui.SettingRow
import io.github.kebasaa.lunora.ui.Stat
import io.github.kebasaa.lunora.ui.StatGrid
import io.github.kebasaa.lunora.ui.TabTitle
import io.github.kebasaa.lunora.ui.alarmSoundName
import io.github.kebasaa.lunora.ui.fmtDuration
import io.github.kebasaa.lunora.ui.fmtMinutes
import io.github.kebasaa.lunora.ui.pct
import io.github.kebasaa.lunora.ui.sleepSoundName
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.Mint
import io.github.kebasaa.lunora.ui.theme.Moon
import io.github.kebasaa.lunora.ui.usualWakeText

private fun onOff(on: Boolean) = if (on) "On" else "Off"

/** Totals, and one row per group of settings that shows its current value. */
@Composable
fun ProfileScreen(modifier: Modifier, open: (String) -> Unit) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    val nights by remember { app.db.sessions().observeStopped() }.collectAsState(emptyList())
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        TabTitle("Profile")
        if (nights.isNotEmpty()) StatGrid(listOf(
            Stat(Icons.Filled.Bedtime, "Nights", nights.size.toString()),
            Stat(Icons.Filled.Star, "Quality", pct(nights.mapNotNull { it.sleepQuality }.takeIf { it.isNotEmpty() }?.average()), Dawn),
            Stat(Icons.Filled.Hotel, "In bed", fmtDuration(nights.map { it.timeInBed }.average().toInt())),
        ), columns = 3)
        GroupLabel("Waking up")
        Section {
            SettingRow(Icons.Filled.DateRange, "Usual wake-up times", usualWakeText(c, s.usualWake), Dawn) { open("settings:usual") }
            SettingRow(Icons.Filled.MusicNote, "Alarm sound", alarmSoundName(s), Dawn) { open("sound") }
            SettingRow(Icons.Filled.Alarm, "Volume, fade-in, vibration", when (s.fadeIn) {
                FadeIn.OFF -> "No fade-in"
                FadeIn.SHORT -> "30 s fade-in"
                FadeIn.STANDARD -> "1 min fade-in"
                FadeIn.SLOW -> "3 min fade-in"
            }, Dawn) { open("settings:alarm") }
            SettingRow(Icons.Filled.Snooze, "Snooze", when (s.snoozeMode) {
                SnoozeMode.INTELLIGENT -> "Smart"
                SnoozeMode.REGULAR -> "${s.regularSnoozeSeconds / 60} min"
                SnoozeMode.OFF -> "Off"
            }, Dawn) { open("settings:snooze") }
        }
        GroupLabel("Sleeping")
        Section {
            val g = s.goals.firstOrNull { it.enabled }
            SettingRow(Icons.Filled.Flag, "Sleep goal", g?.let { "${fmtMinutes(c, it.bedtimeMinutes)} – ${fmtMinutes(c, it.wakeMinutes)}" } ?: "Off") { open("settings:goal") }
            SettingRow(Icons.Filled.AutoGraph, "Sleep tracking", onOff(NightMode.canTrack(c, s))) { open("settings:tracking") }
            SettingRow(Icons.Filled.Mic, "Night sounds", if (!s.soundDetection) "Off" else if (s.clipRetention == ClipRetention.NEVER) "No clips" else "On") { open("settings:sounds") }
            SettingRow(Icons.Filled.Spa, "Sleep sounds and programmes", sleepSoundName(c, s.sleepAidSound)) { open("sleepaid") }
        }
        GroupLabel("Journal")
        Section {
            SettingRow(Icons.Filled.EditNote, "Notes, mood, weekly report", tint = Mint) { open("settings:journal") }
            SettingRow(Icons.Filled.CloudQueue, "Weather", onOff(s.weather), tint = Mint) { open("settings:weather") }
        }
        GroupLabel("Lunora")
        Section {
            SettingRow(Icons.Filled.Save, "Your data", "Export, import, erase", tint = Moon) { open("settings:data") }
            SettingRow(Icons.Filled.Lock, "Privacy", tint = Moon) { open("privacy") }
            SettingRow(Icons.Filled.Info, "About and clock format", tint = Moon) { open("settings:about") }
            SettingRow(Icons.Filled.Favorite, "Support this app", tint = Moon) { open("settings:support") }
        }
    }
}
