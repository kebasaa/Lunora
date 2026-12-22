package io.github.kebasaa.lunora.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.BedtimeReminders
import io.github.kebasaa.lunora.core.alarm.WallClock
import io.github.kebasaa.lunora.sleepaid.SleepAid
import io.github.kebasaa.lunora.tracking.TrackingService
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

val WINDOWS_MIN = listOf(10, 15, 20, 30, 45, 60, 90)

fun nextAlarmMs(minutes: Int): Long =
    WallClock.nextOccurrence(LocalTime.of(minutes / 60, minutes % 60), ZoneId.systemDefault(), Instant.now()).toEpochMilli()

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepScreen(modifier: Modifier, open: (String) -> Unit) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    val scope = rememberCoroutineScope()
    val goal = remember { BedtimeReminders.goalFor(s.goals, ZoneId.systemDefault(), Instant.now()) }
    var type by remember { mutableStateOf(s.alarmType) }
    var minutes by remember { mutableStateOf(s.alarmMinutes) }
    var window by remember { mutableStateOf(s.windowSeconds / 60) }
    var picking by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(30_000) } }

    fun save() { s.alarmType = type; s.alarmMinutes = minutes; s.windowSeconds = window * 60; io.github.kebasaa.lunora.widget.WidgetState.refresh(c) }

    fun doStart() {
        save()
        io.github.kebasaa.lunora.weather.WeatherFetch.rememberPosition(c, s)
        val alarm = if (type == AlarmType.NONE) null else nextAlarmMs(minutes)
        val notes = app.pendingNotes.toLongArray()
        TrackingService.start(c, alarm, app.pendingStartMethod, notes)
        app.pendingStartMethod = "button"
        app.pendingNotes.clear()
        AlarmScheduler.scheduleReminder(c, s)
    }

    var askedPermissions by remember { mutableStateOf(false) }
    lateinit var continueStart: () -> Unit
    val permissions = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { continueStart() }

    fun preChecks() {
        if (type != AlarmType.NONE && !AlarmScheduler.canScheduleExact(c)) { dialog = "exact"; return }
        // 02 §3.2 step 2: ask once more for the microphone (microphone mode) and, on API 33+, notifications.
        val missing = buildList {
            if (s.movementSource != io.github.kebasaa.lunora.data.MovementSourceSetting.ACCELEROMETER &&
                ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty() && !askedPermissions) { askedPermissions = true; permissions.launch(missing.toTypedArray()); return }
        if (Build.VERSION.SDK_INT >= 28 && c.getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted) { dialog = "restricted"; return }
        if (type != AlarmType.NONE && !use24h(c) && minutes >= 12 * 60 && !s.pmWarningDismissed) { dialog = "pm"; return }
        if (s.soundDetection && !s.storageWarningDismissed && StatFs(c.filesDir.absolutePath).availableBytes < 500L * 1024 * 1024) { dialog = "storage"; return }
        if (s.notesPrompt || s.placementTips) { sheet = true; return }
        doStart()
    }
    continueStart = { preChecks() }

    val launchTick by app.launchTick.collectAsState()
    LaunchedEffect(launchTick) {
        if (app.autoStart) {
            app.autoStart = false
            if (app.pendingStartMethod == "shortcutNoAlarm") type = AlarmType.NONE
            preChecks()
        } else if (app.pendingStartMethod == "reminder") {
            val g = BedtimeReminders.goalFor(s.goals, ZoneId.systemDefault(), Instant.now()) ?: return@LaunchedEffect
            type = g.alarmType; minutes = g.wakeMinutes; window = g.windowSeconds / 60
        }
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
                    Text("Lunora wakes you in a light moment between ${fmtMinutes(c, (minutes - window + 1440) % 1440)} and ${fmtMinutes(c, minutes)}.")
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
        Section("Sleep sound") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val sel = s.sleepAidSound?.let { k -> SleepAid.all(c).firstOrNull { it.key == k } }
                Text(sel?.let { it.title ?: c.getString(it.titleRes!!) } ?: "None selected", Modifier.weight(1f))
                TextButton(onClick = { open("sleepaid") }) { Text("Choose") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { preChecks() }, Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(56.dp)) {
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

    dialog?.let { d ->
        val (title, text, action) = when (d) {
            "exact" -> Triple("Allow alarms", "Android needs your permission before Lunora can ring at an exact time. Without it the night won't start with an alarm.", "Open settings")
            "restricted" -> Triple("Background use is restricted", "Android limits Lunora in the background, so it may be stopped during the night. Remove the restriction in the app's battery settings.", "Open settings")
            "pm" -> Triple("Alarm in the afternoon?", "The alarm is set for ${fmtMinutes(c, minutes)}. Is that what you meant?", "Yes, start")
            else -> Triple("Storage is almost full", "Less than 500 MB are free, so sound clips may not be saved.", "Start anyway")
        }
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(title) }, text = { Text(text) },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    when (d) {
                        "exact" -> if (Build.VERSION.SDK_INT >= 31) c.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${c.packageName}")))
                        "restricted" -> c.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
                        "pm" -> { s.pmWarningDismissed = true; preChecks() }
                        else -> { s.storageWarningDismissed = true; preChecks() }
                    }
                }) { Text(action) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }

    if (sheet) {
        val notes by remember { app.db.notes().observeAll().map { l -> l.filter { !it.hidden } } }.collectAsState(emptyList())
        val chosen = remember { mutableStateListOf<Long>().apply { addAll(app.pendingNotes) } }
        LaunchedEffect(Unit) {
            if (s.carryOverNotes && chosen.isEmpty()) app.db.sessions().allStopped().firstOrNull()?.let { chosen.addAll(app.db.notes().noteIds(it.id)) }
        }
        ModalBottomSheet(onDismissRequest = { sheet = false }) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (s.notesPrompt) {
                    Text("Anything special today?", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        notes.forEach { n ->
                            FilterChip(n.id in chosen, onClick = { if (n.id in chosen) chosen.remove(n.id) else chosen.add(n.id) },
                                label = { Text(noteName(n.name, n.builtinKey)) })
                        }
                    }
                }
                if (s.placementTips) {
                    Text(
                        if (s.movementSource == io.github.kebasaa.lunora.data.MovementSourceSetting.ACCELEROMETER)
                            "Tip: lay the phone face down on the mattress, near your pillow."
                        else "Tip: put the phone face up on the bedside table, within about a metre of you, and plug it in.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!s.gestureHintSeen) Text("When the alarm rings you can snooze by picking the phone up or tapping it twice.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = {
                    s.gestureHintSeen = true
                    app.pendingNotes.clear(); app.pendingNotes.addAll(chosen); sheet = false; scope.launch { doStart() }
                }, Modifier.fillMaxWidth()) { Text("Good night") }
            }
        }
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
        if (!pm.isIgnoringBatteryOptimizations(c.packageName)) add("Battery optimisation may stop Lunora at night." to {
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
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            add("Without the microphone Lunora can only use motion, and won't detect snoring." to {
                c.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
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

fun batteryLow(c: Context): Boolean {
    val bm = c.getSystemService(BatteryManager::class.java)
    return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < 20 && !bm.isCharging
}
