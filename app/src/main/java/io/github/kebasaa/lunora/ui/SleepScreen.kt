package io.github.kebasaa.lunora.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.BedtimeReminders
import io.github.kebasaa.lunora.sleepaid.SleepAid
import io.github.kebasaa.lunora.tracking.NightMode
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepScreen(modifier: Modifier, open: (String) -> Unit) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    val goal = remember { BedtimeReminders.goalFor(s.goals, ZoneId.systemDefault(), Instant.now()) }
    var type by remember { mutableStateOf(s.alarmType) }
    var minutes by remember { mutableStateOf(s.alarmMinutes) }
    var window by remember { mutableStateOf(s.windowSeconds / 60) }
    var picking by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(30_000) } }

    fun save() { s.alarmType = type; s.alarmMinutes = minutes; s.windowSeconds = window * 60; io.github.kebasaa.lunora.widget.WidgetState.refresh(c) }

    val live by app.tracking.live.collectAsState()
    var tracking by remember { mutableStateOf(NightMode.canTrack(c, s)) }
    OnLifecycle(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { tracking = NightMode.canTrack(c, s) }
    val enableTracking = rememberEnableTracking { tracking = it }
    val start = rememberStartNight()

    val launchTick by app.launchTick.collectAsState()
    LaunchedEffect(launchTick) {
        if (app.autoStart) {
            app.autoStart = false
            if (app.pendingStartMethod == "shortcutNoAlarm") type = AlarmType.NONE
            save(); start()
        } else if (app.pendingStartMethod == "reminder") {
            val g = BedtimeReminders.goalFor(s.goals, ZoneId.systemDefault(), Instant.now()) ?: return@LaunchedEffect
            type = g.alarmType; minutes = g.wakeMinutes; window = g.windowSeconds / 60
        }
    }

    val set = live?.takeIf { it.alarmOnly }?.alarm
    if (set != null) {
        Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
            Section("Alarm set") {
                Text(fmtClock(c, set.setTime), fontSize = 56.sp, fontWeight = FontWeight.Light)
                Text("No tracking tonight. You can close Lunora.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { AlarmOnly.cancel(c) }) { Text("Cancel alarm") }
            }
        }
        return
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        Text("Tonight", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.headlineMedium)
        Warnings(c)
        Section("Wake-up") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AlarmType.SMART to "Smart window", AlarmType.REGULAR to "Exact time", AlarmType.NONE to "No alarm").forEach { (t, l) ->
                    FilterChip(type == t, onClick = { type = t; save() }, label = { Text(l) })
                }
            }
            if (type != AlarmType.NONE) {
                TextButton(onClick = { picking = true }) { Text(fmtMinutes(c, minutes), fontSize = 56.sp, fontWeight = FontWeight.Light) }
                val at = nextAlarmMs(minutes)
                val left = (at - now) / 60_000
                Text("Rings in ${left / 60} h ${left % 60} min" + if (goal != null && goal.wakeMinutes == minutes) " · matches your goal" else "",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (type == AlarmType.SMART) {
                    if (!tracking) Text("Without tracking the alarm rings at the exact time.")
                    else Text("Lunora wakes you in a light moment between ${fmtMinutes(c, (minutes - window + 1440) % 1440)} and ${fmtMinutes(c, minutes)}.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WINDOWS_MIN.forEach { w -> FilterChip(window == w, onClick = { window = w; save() }, label = { Text("$w min") }) }
                    }
                }
            } else Text("Lunora will record your night without waking you.")
        }
        if (type != AlarmType.NONE) Section("Alarm sound") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(alarmSoundName(s), Modifier.weight(1f))
                TextButton(onClick = { open("sound") }) { Text("Choose") }
            }
        }
        Section("Sleep tracking") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (tracking) "Sleep phases and night sounds" else if (s.trackingEnabled) "Off: the microphone isn't allowed" else "Off: alarm only", Modifier.weight(1f))
                TextButton(onClick = { if (tracking) { s.trackingEnabled = false; tracking = false } else enableTracking() }) { Text(if (tracking) "Turn off" else "Turn on") }
            }
        }
        Section("Sleep sound") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val sel = s.sleepAidSound?.let { k -> SleepAid.all(c).firstOrNull { it.key == k } }
                Text(sel?.let { it.title ?: c.getString(it.titleRes!!) } ?: "None selected", Modifier.weight(1f))
                TextButton(onClick = { open("sleepaid") }) { Text("Choose") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { save(); start() }, Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp)) {
            Text("Start the night", fontSize = 18.sp)
        }
    }

    if (picking) {
        val st = rememberTimePickerState(minutes / 60, minutes % 60, use24h(c))
        AlertDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = { minutes = st.hour * 60 + st.minute; save(); picking = false }) { Text("Set") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
            text = { TimePicker(st) },
        )
    }

}

@Composable
private fun Warnings(c: Context) {
    val pm = c.getSystemService(PowerManager::class.java)
    val items = buildList<Pair<String, () -> Unit>> {
        val audio = c.getSystemService(android.media.AudioManager::class.java)
        if (LunoraApp.instance.settings.alarmVolume == null && audio.getStreamVolume(android.media.AudioManager.STREAM_ALARM) == 0)
            add("The phone's alarm volume is at zero. Lunora will ring at half volume." to {
                runCatching { audio.adjustStreamVolume(android.media.AudioManager.STREAM_ALARM, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI) }
            })
        if (c.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter == android.app.NotificationManager.INTERRUPTION_FILTER_NONE)
            add("Do Not Disturb is set to total silence, which also silences alarms." to {
                c.startActivity(Intent(AndroidSettings.ACTION_SOUND_SETTINGS))
            })
        if (NightMode.canTrack(c, LunoraApp.instance.settings) && !pm.isIgnoringBatteryOptimizations(c.packageName)) add("Battery optimisation may stop Lunora at night." to {
            c.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")))
        })
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            add("Notifications are off, so reminders and reports can't be shown." to {
                c.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, c.packageName))
            })
        if (Build.VERSION.SDK_INT >= 34 && !c.getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent())
            add("The alarm can't open over the lock screen; it will only show as a notification." to {
                c.startActivity(Intent(AndroidSettings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${c.packageName}")))
            })
    }
    items.forEach { (t, a) ->
        Section {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = a) { Text("Fix") }
            }
        }
    }
}

fun batteryLow(c: Context): Boolean = io.github.kebasaa.lunora.tracking.Power.low(c)
