package io.github.kebasaa.lunora.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.WallClock
import io.github.kebasaa.lunora.data.UnpluggedStart
import io.github.kebasaa.lunora.sleepaid.SleepAid
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.tracking.Power
import io.github.kebasaa.lunora.tracking.TrackingService
import io.github.kebasaa.lunora.weather.WeatherFetch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

val WINDOWS_MIN = listOf(10, 15, 20, 30, 45, 60, 90)

fun nextAlarmMs(minutes: Int): Long =
    WallClock.nextOccurrence(LocalTime.of(minutes / 60, minutes % 60), ZoneId.systemDefault(), Instant.now()).toEpochMilli()

fun openAppSettings(c: Context) =
    c.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))

private enum class Ask { MICROPHONE, EXACT, RESTRICTED, AFTERNOON, STORAGE, NEEDS_TRACKING, CHARGE, NOTES }

/**
 * Everything between "Start" and the night: permissions, warnings, the charging prompt, and then either a tracked night
 * or only the alarm. Reads the alarm from the settings, so save it first. Returns the function to call.
 */
@Composable
fun rememberStartNight(): () -> Unit {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    var ask by remember { mutableStateOf<Ask?>(null) }
    var askedNotifications by remember { mutableStateOf(false) }
    /** The answer to the charging prompt, for this start. */
    var track by remember { mutableStateOf<Boolean?>(null) }

    fun launchNight(tracked: Boolean) {
        ask = null
        val alarm = if (s.alarmType == AlarmType.NONE) null else nextAlarmMs(s.alarmMinutes)
        val method = app.pendingStartMethod
        app.pendingStartMethod = "button"
        if (tracked) {
            WeatherFetch.rememberPosition(c, s)
            TrackingService.start(c, alarm, method, app.pendingNotes.toLongArray())
        } else if (alarm != null && AlarmOnly.start(c, alarm)) {
            s.sleepAidSound?.let { if (s.sleepAidWithSession) SleepAid.start(c, it, s.sleepAidTimer) }
        }
        app.pendingNotes.clear()
        AlarmScheduler.scheduleReminder(c, s)
    }

    lateinit var next: () -> Unit
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { next() }

    fun proceed() {
        ask = null
        if (app.tracking.live.value != null) return // a shortcut, while a night or an alarm is already set
        val none = s.alarmType == AlarmType.NONE
        if (!none && !AlarmScheduler.canScheduleExact(c)) { ask = Ask.EXACT; return }
        if (NightMode.needsNoticeAtStart(c, s)) { ask = Ask.MICROPHONE; return }
        val missing = buildList {
            // Asked once. After a refusal nights are alarm only, and the alarm screen offers the permission.
            if (s.trackingEnabled && NightMode.needsMic(c, s) && !s.micAsked) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && !askedNotifications &&
                ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            if (Manifest.permission.RECORD_AUDIO in missing) s.micAsked = true
            askedNotifications = true
            permissions.launch(missing.toTypedArray())
            return
        }
        val canTrack = NightMode.canTrack(c, s)
        if (none && !canTrack) { ask = Ask.NEEDS_TRACKING; return }
        if (c.getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted) { ask = Ask.RESTRICTED; return }
        if (!none && !use24h(c) && s.alarmMinutes >= 12 * 60 && !s.pmWarningDismissed) { ask = Ask.AFTERNOON; return }
        if (canTrack && s.soundDetection && !s.storageWarningDismissed && StatFs(c.filesDir.absolutePath).availableBytes < 500L * 1024 * 1024) { ask = Ask.STORAGE; return }
        val tracked = track ?: when {
            !canTrack -> false
            Power.plugged(c) || s.unpluggedStart == UnpluggedStart.TRACK -> true
            s.unpluggedStart == UnpluggedStart.ALARM_ONLY && !none -> false
            else -> { ask = Ask.CHARGE; return }
        }
        track = tracked
        if (tracked && s.notesPrompt) { ask = Ask.NOTES; return }
        launchNight(tracked)
    }
    next = { proceed() }

    when (ask) {
        null -> Unit
        Ask.MICROPHONE -> MicNotice(
            onDismiss = { ask = null },
            onDecline = { NightMode.declineMic(c, s); proceed() },
            onAgree = { s.micAgreed = true; proceed() },
        )
        Ask.NOTES -> NotesSheet(onDismiss = { ask = null }) { launchNight(true) }
        Ask.CHARGE -> {
            // Plugging in is the answer: the night starts by itself.
            LaunchedEffect(Unit) {
                while (!Power.plugged(c)) delay(500)
                track = true; proceed()
            }
            val noAlarm = s.alarmType == AlarmType.NONE
            AlertDialog(
                onDismissRequest = { ask = null },
                title = { Text("Plug in to track your sleep") },
                text = {
                    Text("Listening all night uses a lot of battery, and an empty phone can't wake you. Connect the charger and the night starts." +
                        if (noAlarm) "" else "\n\nOr keep just the alarm. It rings at ${fmtMinutes(c, s.alarmMinutes)}, whatever your sleep phase.")
                },
                confirmButton = {
                    if (!noAlarm) Button(onClick = { track = false; proceed() }) { Text("Alarm only") }
                    else TextButton(onClick = { ask = null }) { Text("Cancel") }
                },
                dismissButton = {
                    // Below 20 % tracking would be stopped again within minutes.
                    if (!Power.low(c)) TextButton(onClick = { track = true; proceed() }) { Text("Track anyway") }
                },
            )
        }
        else -> {
            val a = ask!!
            val (title, text, action) = when (a) {
                Ask.EXACT -> Triple("Allow alarms", "Android needs your permission before Lunora can ring at an exact time.", "Open settings")
                Ask.RESTRICTED -> Triple("Background use is restricted", "Android limits Lunora in the background, so it may be stopped during the night. Remove the restriction in the app's battery settings.", "Open settings")
                Ask.AFTERNOON -> Triple("Alarm in the afternoon?", "The alarm is set for ${fmtMinutes(c, s.alarmMinutes)}. Is that what you meant?", "Yes, start")
                Ask.NEEDS_TRACKING -> Triple("Nothing to start", "Without an alarm and without sleep tracking there is nothing for Lunora to do. Set an alarm, or turn on tracking.",
                    if (NightMode.needsMic(c, s)) "Allow microphone" else "Turn on tracking")
                else -> Triple("Storage is almost full", "Less than 500 MB are free, so sound clips may not be saved.", "Start anyway")
            }
            val enable = rememberEnableTracking { if (it) proceed() }
            AlertDialog(
                onDismissRequest = { ask = null },
                title = { Text(title) }, text = { Text(text) },
                confirmButton = {
                    TextButton(onClick = {
                        when (a) {
                            Ask.EXACT -> { ask = null; if (Build.VERSION.SDK_INT >= 31) c.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${c.packageName}"))) }
                            Ask.RESTRICTED -> { ask = null; openAppSettings(c) }
                            Ask.AFTERNOON -> { s.pmWarningDismissed = true; proceed() }
                            Ask.NEEDS_TRACKING -> enable()
                            else -> { s.storageWarningDismissed = true; proceed() }
                        }
                    }) { Text(action) }
                },
                dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancel") } },
            )
        }
    }
    return { track = null; proceed() }
}

/** Switches tracking on, after the notice and Android's question if the microphone is needed. [onDone] gets whether tracking can run now. */
@Composable
fun rememberEnableTracking(onDone: (Boolean) -> Unit): () -> Unit {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Android no longer shows its question after two refusals; then only its settings page helps.
        if (!ok && (c as? android.app.Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false) openAppSettings(c)
        onDone(NightMode.canTrack(c, s))
    }
    var notice by remember { mutableStateOf(false) }
    if (notice) MicNotice(
        onDismiss = { notice = false },
        onDecline = { notice = false; NightMode.declineMic(c, s); onDone(NightMode.canTrack(c, s)) },
        onAgree = {
            notice = false
            s.micAgreed = true
            s.trackingEnabled = true
            if (NightMode.needsMic(c, s)) { s.micAsked = true; launcher.launch(Manifest.permission.RECORD_AUDIO) } else onDone(true)
        },
    )
    return {
        if (NightMode.needsNotice(c, s)) { notice = true } else { s.trackingEnabled = true; onDone(true) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NotesSheet(onDismiss: () -> Unit, onStart: () -> Unit) {
    val app = LunoraApp.instance
    val notes by remember { app.db.notes().observeAll().map { l -> l.filter { !it.hidden } } }.collectAsState(emptyList())
    val chosen = remember { mutableStateListOf<Long>().apply { addAll(app.pendingNotes) } }
    LaunchedEffect(Unit) {
        if (app.settings.carryOverNotes && chosen.isEmpty()) app.db.sessions().allStopped().firstOrNull()?.let { chosen.addAll(app.db.notes().noteIds(it.id)) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Anything special today?", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                notes.forEach { n ->
                    FilterChip(n.id in chosen, onClick = { if (n.id in chosen) chosen.remove(n.id) else chosen.add(n.id) },
                        label = { Text(noteName(n.name, n.builtinKey)) })
                }
            }
            Button(onClick = { app.pendingNotes.clear(); app.pendingNotes.addAll(chosen); onStart() }, Modifier.fillMaxWidth()) { Text("Good night") }
        }
    }
}
