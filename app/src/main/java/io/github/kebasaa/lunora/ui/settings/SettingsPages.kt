package io.github.kebasaa.lunora.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import io.github.kebasaa.lunora.BuildConfig
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.core.alarm.SnoozeMode
import io.github.kebasaa.lunora.core.alarm.VibrationMode
import io.github.kebasaa.lunora.data.ClipRetention
import io.github.kebasaa.lunora.data.FadeIn
import io.github.kebasaa.lunora.data.MovementSourceSetting
import io.github.kebasaa.lunora.data.NoteEntity
import io.github.kebasaa.lunora.data.UnpluggedStart
import io.github.kebasaa.lunora.health.HealthSync
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.ui.Choice
import io.github.kebasaa.lunora.ui.Confirm
import io.github.kebasaa.lunora.ui.ConfirmDialog
import io.github.kebasaa.lunora.ui.MessageDialog
import io.github.kebasaa.lunora.ui.Page
import io.github.kebasaa.lunora.ui.Section
import io.github.kebasaa.lunora.ui.SettingRow
import io.github.kebasaa.lunora.ui.SwitchRow
import io.github.kebasaa.lunora.ui.Toggle
import io.github.kebasaa.lunora.ui.fmtMinutes
import io.github.kebasaa.lunora.ui.noteName
import io.github.kebasaa.lunora.ui.rememberEnableTracking
import io.github.kebasaa.lunora.weather.WeatherFetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

// The same addresses are in README.md and .github/FUNDING.yml.
private const val SPONSORS_URL = "https://github.com/sponsors/kebasaa"
private const val COFFEE_URL = "https://buymeacoffee.com/kebasaa"
private const val PAYPAL_URL = "https://paypal.me/kebasaa"

/** The pages behind the rows of the profile tab. */
@Composable
fun SettingsPage(name: String, onBack: () -> Unit) {
    when (name) {
        "goal" -> GoalPage(onBack)
        "alarm" -> AlarmPage(onBack)
        "snooze" -> SnoozePage(onBack)
        "tracking" -> TrackingPage(onBack)
        "sounds" -> SoundsPage(onBack)
        "journal" -> JournalPage(onBack)
        "weather" -> WeatherPage(onBack)
        "health" -> HealthPage(onBack)
        "data" -> DataPage(onBack)
        "support" -> SupportPage(onBack)
        else -> AboutPage(onBack)
    }
}

@Composable
private fun GoalPage(onBack: () -> Unit) = Page("Sleep goal", onBack) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    Section {
        val g = s.goals
        var bed by remember { mutableIntStateOf(g.first().bedtimeMinutes) }
        var wake by remember { mutableIntStateOf(g.first().wakeMinutes) }
        var days by remember { mutableStateOf(g.filter { it.enabled }.map { it.wakeDay }.toSet()) }
        fun save() { s.goals = g.map { it.copy(bedtimeMinutes = bed, wakeMinutes = wake, enabled = it.wakeDay in days) }; AlarmScheduler.scheduleReminder(c, s) }
        GoalEditor(bed, wake, days, { bed = it; save() }, { wake = it; save() }, { days = it; save() })
    }
    Section("Reminder") {
        Choice("Bedtime reminder", listOf(-1 to "Off") + listOf(0, 15, 30, 45, 60, 90, 120).map { it to if (it == 0) "At bedtime" else "$it min before" },
            s.bedtimeReminderMinutes) { s.bedtimeReminderMinutes = it; AlarmScheduler.scheduleReminder(c, s) }
        Text("Reminders come on the evenings before the days chosen above.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoalEditor(bed: Int, wake: Int, days: Set<DayOfWeek>, onBed: (Int) -> Unit, onWake: (Int) -> Unit, onDays: (Set<DayOfWeek>) -> Unit) {
    if (days.isEmpty()) Text("Choose the mornings the goal is for. Until then it is off.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    TimeRow("Bedtime", bed, onBed)
    TimeRow("Wake up", wake, onWake)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DayOfWeek.entries.forEach { d ->
            FilterChip(d in days, { onDays(if (d in days) days - d else days + d) }, label = { Text(d.getDisplayName(TextStyle.SHORT, Locale.getDefault())) })
        }
    }
    Text("Days are the mornings you wake up.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TimeRow(title: String, minutes: Int, onChange: (Int) -> Unit) {
    val c = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        TextButton(onClick = { onChange((minutes - 15 + 1440) % 1440) }) { Text("−") }
        Text(fmtMinutes(c, minutes))
        TextButton(onClick = { onChange((minutes + 15) % 1440) }) { Text("+") }
    }
}

@Composable
private fun AlarmPage(onBack: () -> Unit) = Page("Alarm", onBack) {
    val s = LunoraApp.instance.settings
    Section("Sound") {
        Choice("Volume", listOf<Pair<Int?, String>>(null to "System", 30 to "30 %", 50 to "50 %", 70 to "70 %", 100 to "100 %"), s.alarmVolume) { s.alarmVolume = it }
        Choice("Fade in", listOf(FadeIn.OFF to "Off", FadeIn.SHORT to "30 s", FadeIn.STANDARD to "1 min", FadeIn.SLOW to "3 min"), s.fadeIn) { s.fadeIn = it }
    }
    Section("Vibration") {
        Choice("Vibration", listOf(VibrationMode.AS_BACKUP to "As backup", VibrationMode.NEVER to "Never", VibrationMode.ONLY to "Vibrate only"), s.vibration) { s.vibration = it }
        SwitchRow("Safety vibration after 6 min", s.safetyVibration, "Only when vibration is set to never") { s.safetyVibration = it }
    }
    Section {
        Choice("Stop ringing on its own after", listOf(10 to "10 min", 20 to "20 min", 30 to "30 min"), s.autoSnoozeMinutes) { s.autoSnoozeMinutes = it }
    }
}

@Composable
private fun SnoozePage(onBack: () -> Unit) = Page("Snooze", onBack) {
    val s = LunoraApp.instance.settings
    Section {
        Choice("Snooze", listOf(SnoozeMode.INTELLIGENT to "Smart", SnoozeMode.REGULAR to "Fixed", SnoozeMode.OFF to "Off"), s.snoozeMode) { s.snoozeMode = it }
        Choice("Fixed snooze length", listOf(60, 120, 180, 300, 420, 540, 600, 900, 1200).map { it to "${it / 60} min" }, s.regularSnoozeSeconds) { s.regularSnoozeSeconds = it }
    }
    Section("Gestures") {
        SwitchRow("Snooze by picking the phone up", s.gesturePickup) { s.gesturePickup = it }
        SwitchRow("Snooze by tapping the phone twice", s.gestureDoubleTap) { s.gestureDoubleTap = it }
    }
}

@Composable
private fun TrackingPage(onBack: () -> Unit) = Page("Sleep tracking", onBack) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var message by remember { mutableStateOf<String?>(null) }
    var on by remember { mutableStateOf(NightMode.canTrack(c, s)) }
    val enable = rememberEnableTracking { on = it }
    Section {
        Toggle("Track sleep phases and sounds", on, "Off, a night only has its alarm") { v -> if (v) enable() else { s.trackingEnabled = false; on = false } }
        Choice("When the phone isn't plugged in", listOf(UnpluggedStart.ASK to "Ask", UnpluggedStart.ALARM_ONLY to "Alarm only", UnpluggedStart.TRACK to "Track anyway"), s.unpluggedStart) { s.unpluggedStart = it }
        Choice("Notice movement with", listOf(MovementSourceSetting.MICROPHONE to "Microphone", MovementSourceSetting.ACCELEROMETER to "Motion sensor",
            MovementSourceSetting.HYBRID to "Both"), s.movementSource) { s.movementSource = it; on = NightMode.canTrack(c, s) }
        Text("Two in bed: put the phone on your side. If Lunora hears two people, the quieter movements count less. A big movement next to you can still count as yours; you can correct a night in the journal.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow("Show sleep stages (estimate)", s.sleepStages) { s.sleepStages = it }
        SwitchRow("Keep nights shorter than 15 min", s.keepShortSessions) { s.keepShortSessions = it }
        SwitchRow("Warn when the battery is low", s.lowBatteryWarning) { s.lowBatteryWarning = it }
        SwitchRow("Placement tips", s.placementTips) { s.placementTips = it }
        var gain by remember { mutableFloatStateOf(s.micGainDb) }
        Text("Microphone level correction: ${"%+.0f".format(gain)} dB")
        Slider(gain, { gain = it }, valueRange = -20f..20f, steps = 39, onValueChangeFinished = { s.micGainDb = gain })
        TextButton(onClick = { s.accelCalibration = null; message = "Motion sensitivity reset." }) { Text("Reset motion sensitivity") }
    }
    MessageDialog(message) { message = null }
}

@Composable
private fun SoundsPage(onBack: () -> Unit) = Page("Night sounds", onBack) {
    val app = LunoraApp.instance
    val s = app.settings
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    Section {
        SwitchRow("Detect sounds", s.soundDetection) { s.soundDetection = it }
        Choice("Keep clips", listOf(ClipRetention.NEVER to "Don't record", ClipRetention.ONE to "Last night", ClipRetention.TWENTY to "20 nights",
            ClipRetention.HUNDRED to "100 nights", ClipRetention.FOREVER to "Forever"), s.clipRetention) { mode ->
            app.appScope.launch(Dispatchers.IO) {
                val n = app.repo.applyClipRetention(mode, dryRun = true)
                withContext(Dispatchers.Main) {
                    val apply: () -> Unit = { s.clipRetention = mode; if (mode != ClipRetention.NEVER) s.soundDetection = true; app.appScope.launch(Dispatchers.IO) { app.repo.applyClipRetention() }; Unit }
                    if (n > 0) confirm = Confirm("This deletes $n clips from older nights.", apply) else apply()
                }
            }
        }
        Choice("Start recording clips after", listOf(0, 15, 30, 60, 90).map { it to "$it min" }, s.clipDelayMinutes) { s.clipDelayMinutes = it }
        SwitchRow("Who is snoring (label clips me / not me)", s.whoIsSnoring) { s.whoIsSnoring = it }
        Text("Clips use ${app.repo.clipStorageBytes() / 1_048_576} MB. They are not included in Android backups.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { confirm = Confirm("Delete all sound clips? This can't be undone.") { app.appScope.launch(Dispatchers.IO) { app.repo.deleteAllAudio() } } }) { Text("Delete all audio") }
    }
    ConfirmDialog(confirm) { confirm = null }
}

@Composable
private fun JournalPage(onBack: () -> Unit) = Page("Journal and report", onBack) {
    val app = LunoraApp.instance
    val s = app.settings
    Section {
        SwitchRow("Ask for notes before sleep", s.notesPrompt) { s.notesPrompt = it }
        SwitchRow("Carry over last night's notes", s.carryOverNotes) { s.carryOverNotes = it }
        SwitchRow("Ask how I woke up", s.moodPrompt) { s.moodPrompt = it }
        SwitchRow("Weekly report", s.weeklyReport) { s.weeklyReport = it; app.repo.scheduleWeeklyReport() }
        SwitchRow("Weekly report notification", s.weeklyReportNotification) { s.weeklyReportNotification = it; app.repo.scheduleWeeklyReport() }
    }
    Section("Notes") { NotesEditor() }
}

@Composable
private fun WeatherPage(onBack: () -> Unit) = Page("Weather", onBack) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var message by remember { mutableStateOf<String?>(null) }
    var on by remember { mutableStateOf(s.weather) }
    Section {
        val locPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            s.weather = ok; on = ok
            message = if (ok) "Weather is on. Lunora notes your rough position (about 1 km) when a night starts, and asks open-meteo.com for that night's weather after it ends."
            else "Weather needs the approximate location permission."
        }
        Toggle("Add the night's weather", on, "Uses the internet once per night (open-meteo.com) and your approximate location") { v ->
            if (v && !WeatherFetch.hasPermission(c)) locPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            else { s.weather = v; on = v }
        }
    }
    MessageDialog(message) { message = null }
}

@Composable
private fun HealthPage(onBack: () -> Unit) = Page("Health Connect", onBack) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    var message by remember { mutableStateOf<String?>(null) }
    var on by remember { mutableStateOf(s.healthConnect) }
    Section {
        if (!HealthSync.available(c)) Text("Health Connect isn't available on this phone.")
        else {
            val permission = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
                on = granted.containsAll(HealthSync.PERMISSIONS)
                s.healthConnect = on
                message = if (on) "Health Connect is on." else "Health Connect permissions were not granted."
            }
            Toggle("Save nights and read steps", on) { v -> if (v) permission.launch(HealthSync.PERMISSIONS) else { on = false; s.healthConnect = false } }
            TextButton(onClick = { app.appScope.launch(Dispatchers.IO) { HealthSync(c).backfill() }; message = "Writing all nights to Health Connect." }, enabled = on) { Text("Write all past nights") }
        }
    }
    MessageDialog(message) { message = null }
}

/** Links for donations. They must never unlock anything in the app. */
@Composable
private fun SupportPage(onBack: () -> Unit) = Page("Support this app", onBack) {
    val uriHandler = LocalUriHandler.current
    var message by remember { mutableStateOf<String?>(null) }
    fun openLink(url: String) {
        // Fails if the phone has no app that opens web links.
        runCatching { uriHandler.openUri(url) }.onFailure { message = "The link couldn't be opened. The address is $url" }
    }
    Section {
        Text("Lunora is free, and every feature stays free. If you like it, you can support its development. This unlocks nothing extra. The links open in your browser.")
    }
    Section {
        SettingRow(Icons.Filled.Favorite, "GitHub Sponsors") { openLink(SPONSORS_URL) }
        SettingRow(Icons.Filled.LocalCafe, "Buy Me a Coffee") { openLink(COFFEE_URL) }
        SettingRow(Icons.Filled.CreditCard, "PayPal") { openLink(PAYPAL_URL) }
    }
    MessageDialog(message) { message = null }
}

@Composable
private fun AboutPage(onBack: () -> Unit) = Page("About Lunora", onBack) {
    val app = LunoraApp.instance
    val s = app.settings
    var message by remember { mutableStateOf<String?>(null) }
    var devTaps by remember { mutableIntStateOf(0) }
    var dev by remember { mutableStateOf(s.developer) }
    // "0.2.0 beta", or "0.2.0 beta (debug)" in a debug build, where the version name ends in "-debug".
    val version = BuildConfig.VERSION_NAME.removeSuffix("-debug") + " beta" + if (BuildConfig.DEBUG) " (debug)" else ""
    Section {
        Text("Lunora $version · free software under the GPL-3.0", Modifier.clickable {
            devTaps++; if (devTaps >= 7) { dev = true; s.developer = true }
        })
        Text("No accounts, no ads, no analytics. Your nights never leave the phone unless you export or share them.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Section { Choice("Clock", listOf("system" to "System", "12" to "12 h", "24" to "24 h"), s.timeFormat) { s.timeFormat = it } }
    if (dev) Section("Developer options") {
        Text("Killed sessions so far: ${s.killedSessions}")
        Text("Motion calibration: ${s.accelCalibration ?: "default"}")
        TextButton(onClick = { app.appScope.launch(Dispatchers.IO) { app.repo.reanalyseAll() }; message = "Re-analysing all nights." }) {
            Text("Re-analyse all nights")
        }
    }
    MessageDialog(message) { message = null }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesEditor() {
    val app = LunoraApp.instance
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<String?>(null) }
    val notes = remember { mutableStateOf<List<NoteEntity>>(emptyList()) }
    LaunchedEffect(Unit) { app.db.notes().observeAll().collect { notes.value = it } }
    Text("Tap a note to hide or show it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        notes.value.forEach { n ->
            FilterChip(!n.hidden, {
                scope.launch(Dispatchers.IO) { if (n.builtinKey == null && !n.hidden) app.db.notes().upsert(n.copy(hidden = true)) else app.db.notes().upsert(n.copy(hidden = !n.hidden)) }
            }, label = { Text(noteName(n.name, n.builtinKey)) })
        }
    }
    TextButton(onClick = { adding = "" }) { Text("Add a note") }
    adding?.let { text ->
        var t by remember { mutableStateOf(text) }
        AlertDialog(
            onDismissRequest = { adding = null },
            text = { OutlinedTextField(t, { t = it }, label = { Text("Note") }) },
            confirmButton = { TextButton(onClick = {
                if (t.isNotBlank()) scope.launch(Dispatchers.IO) { app.db.notes().insert(NoteEntity(name = t.trim(), sortOrder = 100)) }
                adding = null
            }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { adding = null }) { Text("Cancel") } },
        )
    }
}
