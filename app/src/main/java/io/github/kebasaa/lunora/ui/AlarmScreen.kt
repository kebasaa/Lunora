package io.github.kebasaa.lunora.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.alarm.AlarmRingActivity
import io.github.kebasaa.lunora.core.alarm.AlarmData
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.BedtimeReminders
import io.github.kebasaa.lunora.sleepaid.SleepAid
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.tracking.Power
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.Mint
import io.github.kebasaa.lunora.widget.WidgetState
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay

/** The first screen: set the alarm and start the night. Shows the alarm while one without tracking is set. */
@Composable
fun AlarmScreen(modifier: Modifier, open: (String) -> Unit) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    val goal = remember { BedtimeReminders.goalFor(s.goals, ZoneId.systemDefault(), Instant.now()) }
    var type by remember { mutableStateOf(s.alarmType) }
    var minutes by remember { mutableIntStateOf(s.nextWakeMinutes()) }
    val usual = remember { s.usualWake }
    var window by remember { mutableIntStateOf(s.windowSeconds / 60) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(10_000) } }

    fun save() { s.alarmType = type; s.alarmMinutes = minutes; s.windowSeconds = window * 60; WidgetState.refresh(c) }
    /** Lunora may have been open since another day. */
    fun suggest() { if (usual.isNotEmpty()) minutes = s.nextWakeMinutes() }

    val live by app.tracking.live.collectAsState()
    val set = live?.takeIf { it.alarmOnly }?.alarm
    LaunchedEffect(set == null) { if (set == null) suggest() }
    var tracking by remember { mutableStateOf(NightMode.canTrack(c, s)) }
    /** Counts returns to the app, so that the warnings are looked at again. */
    var resumed by remember { mutableIntStateOf(0) }
    OnLifecycle(Lifecycle.Event.ON_RESUME) { tracking = NightMode.canTrack(c, s); suggest(); resumed++ }
    val enableTracking = rememberEnableTracking { tracking = it }
    val start = rememberStartNight()

    val launchTick by app.launchTick.collectAsState()
    LaunchedEffect(launchTick) {
        if (app.autoStart) {
            app.autoStart = false
            if (app.pendingStartMethod == "shortcutNoAlarm") type = AlarmType.NONE
            suggest()
            save(); start()
        } else if (app.pendingStartMethod == "reminder") {
            val g = BedtimeReminders.goalFor(s.goals, ZoneId.systemDefault(), Instant.now()) ?: return@LaunchedEffect
            type = g.alarmType; window = g.windowSeconds / 60
            if (usual.isEmpty()) minutes = g.wakeMinutes
            else {
                // Counts like a time chosen by hand, once per reminder, so that a later change is kept.
                if (app.goalFilledTick != launchTick) { app.goalFilledTick = launchTick; s.pickAlarm(g.wakeMinutes) }
                suggest()
            }
        }
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(top = 28.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (set != null) {
            AlarmSet(set, now)
        } else {
            if (type == AlarmType.NONE) Box(Modifier.height(198.dp), contentAlignment = Alignment.Center) {
                Text("No alarm", fontSize = 44.sp, fontWeight = FontWeight.Light)
            } else TimeWheel(minutes) { minutes = it; s.pickAlarm(it); save() }

            val at = nextAlarmMs(minutes)
            val left = (at - now) / 60_000
            val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).dayOfWeek
            Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp).heightIn(min = 50.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when {
                        !tracking && type == AlarmType.NONE -> "Recording a night needs sleep tracking"
                        type == AlarmType.NONE -> "Your night is recorded, nothing wakes you"
                        !tracking || type == AlarmType.REGULAR -> "Rings at ${fmtMinutes(c, minutes)}"
                        else -> "Wakes you in light sleep, ${fmtMinutes(c, (minutes - window + 1440) % 1440)} – ${fmtMinutes(c, minutes)}"
                    }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                )
                if (type != AlarmType.NONE) Text("in ${left / 60} h ${left % 60} min" + when {
                    usual[day] == minutes -> " · usual for ${day.getDisplayName(TextStyle.FULL, Locale.getDefault())}"
                    goal != null && goal.wakeMinutes == minutes -> " · matches your goal"
                    else -> ""
                }, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            MainButton(if (tracking || type == AlarmType.NONE) "Start the night" else "Set alarm", Modifier.padding(horizontal = 36.dp)) { save(); start() }

            Spacer(Modifier.height(22.dp))
            Segments(listOf(AlarmType.SMART to "Wake window", AlarmType.REGULAR to "Exact time", AlarmType.NONE to "No alarm"), type,
                Modifier.padding(horizontal = 16.dp)) { type = it; save() }
            if (type != AlarmType.REGULAR && !tracking) {
                Text(if (type == AlarmType.SMART) "A wake window needs sleep tracking. Without it, the alarm rings at the exact time." else "Without tracking and without an alarm there is nothing to start.",
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                TextButton(onClick = enableTracking) { Text(if (s.trackingEnabled) "Allow microphone" else "Turn on tracking") }
            } else if (type == AlarmType.SMART) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WINDOWS_MIN.forEach { w -> FilterChip(window == w, onClick = { window = w; save() }, label = { Text("$w min") }) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        key(resumed) { Warnings(c) }
        Section {
            SettingRow(Icons.Filled.DateRange, "Usual wake-up times", usualWakeText(c, usual), Dawn) { open("settings:usual") }
            SettingRow(Icons.Filled.MusicNote, "Alarm sound", alarmSoundName(s), Dawn) { open("sound") }
            SettingRow(Icons.Filled.Spa, "Sleep sound", sleepSoundName(c, s.sleepAidSound), Mint) { open("sleepaid") }
            if (set == null) Toggle("Track sleep phases", tracking, when {
                tracking -> "Listens for movement and night sounds"
                s.trackingEnabled -> "The microphone isn't allowed, so nights are alarm only"
                else -> "Off: nights only have the alarm"
            }, Icons.Filled.GraphicEq) { on -> if (on) enableTracking() else { s.trackingEnabled = false; tracking = false } }
        }
    }
}

/** The usual wake-up times in a few words, for the row that opens their page. */
fun usualWakeText(c: Context, usual: Map<DayOfWeek, Int>): String = when {
    usual.isEmpty() -> "Off"
    usual.values.distinct().size == 1 -> fmtMinutes(c, usual.values.first())
    else -> "${usual.size} days"
}

fun sleepSoundName(c: Context, key: String?): String =
    key?.let { k -> SleepAid.all(c).firstOrNull { it.key == k } }?.let { it.title ?: c.getString(it.titleRes!!) } ?: "None"

@Composable
private fun AlarmSet(a: AlarmData, now: Long) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var change by remember { mutableStateOf(false) }
    val live by LunoraApp.instance.tracking.live.collectAsState()
    val awake = live?.ringing == true || live?.snoozed == true
    Text("Alarm set", color = MaterialTheme.colorScheme.onSurfaceVariant)
    BigClock(fmtClock(c, a.setTime))
    if (awake) {
        Text(if (live?.snoozed == true) "Snoozing" else "Ringing")
        Spacer(Modifier.height(16.dp))
        MainButton("Show alarm", Modifier.padding(horizontal = 36.dp)) { c.startActivity(Intent(c, AlarmRingActivity::class.java)) }
        return
    }
    val left = ((a.setTime - now) / 60_000).coerceAtLeast(0)
    Text("in ${left / 60} h ${left % 60} min")
    Text("You can close Lunora. Nothing is recorded tonight.", Modifier.padding(top = 6.dp, bottom = 18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassButton("Change") { change = true }
        GlassButton("Cancel alarm") { AlarmOnly.cancel(c) }
    }
    if (change) TimeDialog(s.alarmMinutes, { change = false }) {
        change = false
        s.pickAlarm(it)
        AlarmOnly.change(c, nextAlarmMs(it))
    }
}

@Composable
private fun Warnings(c: Context) {
    val pm = c.getSystemService(PowerManager::class.java)
    var batteryHelp by remember { mutableStateOf(false) }
    val items = buildList<Pair<String, () -> Unit>> {
        val audio = c.getSystemService(android.media.AudioManager::class.java)
        if (LunoraApp.instance.settings.alarmVolume == null && audio.getStreamVolume(android.media.AudioManager.STREAM_ALARM) == 0)
            add("The phone's alarm volume is at zero. Lunora will ring at half volume." to {
                runCatching { audio.adjustStreamVolume(android.media.AudioManager.STREAM_ALARM, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI) }
                Unit
            })
        if (c.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter == android.app.NotificationManager.INTERRUPTION_FILTER_NONE)
            add("Do Not Disturb is set to total silence, which also silences alarms." to {
                c.startActivity(Intent(AndroidSettings.ACTION_SOUND_SETTINGS))
            })
        if (NightMode.canTrack(c, LunoraApp.instance.settings) && !pm.isIgnoringBatteryOptimizations(c.packageName)) add("Battery optimisation may stop Lunora at night." to {
            batteryHelp = true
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
    if (batteryHelp) AlertDialog(
        onDismissRequest = { batteryHelp = false },
        title = { Text("Let Lunora run at night") }, text = { Text(BATTERY_HELP) },
        confirmButton = { TextButton(onClick = { batteryHelp = false; openBatterySettings(c) }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = { batteryHelp = false }) { Text("Cancel") } },
    )
    if (items.isEmpty()) return
    Section {
        items.forEach { (t, a) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WarningAmber, null, Modifier.padding(end = 12.dp), tint = MaterialTheme.colorScheme.primary)
                Text(t, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = a) { Text("Fix") }
            }
        }
    }
}

fun batteryLow(c: Context): Boolean = Power.low(c)
