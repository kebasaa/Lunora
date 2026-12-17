package io.github.kebasaa.lunora.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import io.github.kebasaa.lunora.BuildConfig
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.core.alarm.AlarmType
import io.github.kebasaa.lunora.core.alarm.SnoozeMode
import io.github.kebasaa.lunora.core.alarm.VibrationMode
import io.github.kebasaa.lunora.core.sound.Synth
import io.github.kebasaa.lunora.data.ClipRetention
import io.github.kebasaa.lunora.data.Exporter
import io.github.kebasaa.lunora.data.FadeIn
import io.github.kebasaa.lunora.data.MovementSourceSetting
import io.github.kebasaa.lunora.data.NoteEntity
import io.github.kebasaa.lunora.health.HealthSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun SwitchRow(title: String, value: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    var v by remember { mutableStateOf(value) }
    Row(Modifier.clickable { v = !v; onChange(v) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(v, { v = it; onChange(it) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choice(title: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit) {
    var v by remember { mutableStateOf(value) }
    Text(title)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (k, l) -> FilterChip(v == k, { v = k; onChange(k) }, label = { Text(l) }) }
    }
}

@Composable
fun SettingsScreen(modifier: Modifier) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var devTaps by remember { mutableIntStateOf(0) }
    var dev by remember { mutableStateOf(s.developer) }
    val exporter = remember { Exporter(c, app.db, s) }
    var includeAudio by remember { mutableStateOf(true) }
    var csvOnly by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val r = runCatching {
                c.contentResolver.openOutputStream(uri)!!.use { out ->
                    if (csvOnly) out.write(exporter.csv().toByteArray()) else exporter.exportArchive(out, includeAudio)
                }
            }
            withContext(Dispatchers.Main) { message = if (r.isSuccess) "Export saved." else "Export failed: ${r.exceptionOrNull()?.message}" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val r = runCatching { c.contentResolver.openInputStream(uri)!!.use { exporter.importArchive(it, replace = false) } }
            withContext(Dispatchers.Main) {
                message = r.fold({ "Imported ${it.imported} nights, skipped ${it.skipped} that already existed." }, { "Import failed: ${it.message}" })
            }
        }
    }
    var csvTable by remember { mutableStateOf<io.github.kebasaa.lunora.core.io.GenericCsv.Table?>(null) }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val t = runCatching { c.contentResolver.openInputStream(uri)!!.use { io.github.kebasaa.lunora.core.io.GenericCsv.parse(it.readBytes().toString(Charsets.UTF_8)) } }.getOrNull()
            withContext(Dispatchers.Main) { if (t == null || t.header.isEmpty()) message = "That file couldn't be read as CSV." else csvTable = t }
        }
    }
    val alarmFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "alarm"
        val dir = File(c.filesDir, "alarm").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, name.replace('/', '_'))
        c.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }
        s.alarmSound = "file:${f.absolutePath}"; s.alarmSoundTitle = name.substringBeforeLast('.')
        message = "Alarm sound set to ${s.alarmSoundTitle}."
    }
    val hcPermission = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        s.healthConnect = granted.containsAll(HealthSync.PERMISSIONS)
        message = if (s.healthConnect) "Health Connect is on." else "Health Connect permissions were not granted."
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        Text("Settings", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.headlineMedium)
        Section("Alarm") {
            Choice("Default alarm", listOf(AlarmType.SMART to "Smart", AlarmType.REGULAR to "Exact", AlarmType.NONE to "None"), s.alarmType) { s.alarmType = it }
            Choice("Wake window", WINDOWS_MIN.map { it * 60 to "$it min" }, s.windowSeconds) { s.windowSeconds = it }
            Choice("Sound", Synth.ALARMS.mapIndexed { i, p -> "builtin:$i" to p.key.replace('_', ' ').replaceFirstChar { it.uppercase() } } + ("random" to "Surprise me"),
                s.alarmSound) { s.alarmSound = it }
            TextButton(onClick = { alarmFile.launch(arrayOf("audio/*")) }) { Text(s.alarmSoundTitle?.let { "Own sound: $it" } ?: "Use my own sound") }
            Choice("Volume", listOf<Pair<Int?, String>>(null to "System", 30 to "30 %", 50 to "50 %", 70 to "70 %", 100 to "100 %"), s.alarmVolume) { s.alarmVolume = it }
            Choice("Fade in", listOf(FadeIn.OFF to "Off", FadeIn.STANDARD to "About 2 min", FadeIn.SLOW to "About 5 min"), s.fadeIn) { s.fadeIn = it }
            Choice("Vibration", listOf(VibrationMode.AS_BACKUP to "As backup", VibrationMode.NEVER to "Never", VibrationMode.ONLY to "Vibrate only"), s.vibration) { s.vibration = it }
            SwitchRow("Safety vibration after 6 min", s.safetyVibration, "Only when vibration is set to never") { s.safetyVibration = it }
            Choice("Snooze", listOf(SnoozeMode.INTELLIGENT to "Smart", SnoozeMode.REGULAR to "Fixed", SnoozeMode.OFF to "Off"), s.snoozeMode) { s.snoozeMode = it }
            Choice("Fixed snooze length", listOf(60, 120, 180, 300, 420, 540, 600, 900, 1200).map { it to "${it / 60} min" }, s.regularSnoozeSeconds) { s.regularSnoozeSeconds = it }
            SwitchRow("Snooze by picking the phone up", s.gesturePickup) { s.gesturePickup = it }
            SwitchRow("Snooze by tapping the phone twice", s.gestureDoubleTap) { s.gestureDoubleTap = it }
            Choice("Stop ringing on its own after", listOf(10 to "10 min", 20 to "20 min", 30 to "30 min"), s.autoSnoozeMinutes) { s.autoSnoozeMinutes = it }
            Choice("Bedtime reminder", listOf(-1 to "Off") + listOf(0, 15, 30, 45, 60, 90, 120).map { it to if (it == 0) "At bedtime" else "$it min before" },
                s.bedtimeReminderMinutes) { s.bedtimeReminderMinutes = it; AlarmScheduler.scheduleReminder(c, s) }
        }
        Section("Sleep goal") {
            val g = s.goals
            var bed by remember { mutableIntStateOf(g.first().bedtimeMinutes) }
            var wake by remember { mutableIntStateOf(g.first().wakeMinutes) }
            var days by remember { mutableStateOf(g.filter { it.enabled }.map { it.wakeDay }.toSet()) }
            fun save() { s.goals = g.map { it.copy(bedtimeMinutes = bed, wakeMinutes = wake, enabled = it.wakeDay in days) }; AlarmScheduler.scheduleReminder(c, s) }
            GoalEditor(bed, wake, days, { bed = it; save() }, { wake = it; save() }, { days = it; save() })
        }
        Section("Tracking") {
            Choice("Notice movement with", listOf(MovementSourceSetting.MICROPHONE to "Microphone", MovementSourceSetting.ACCELEROMETER to "Motion sensor",
                MovementSourceSetting.HYBRID to "Both"), s.movementSource) { s.movementSource = it }
            SwitchRow("Show sleep stages (estimate)", s.sleepStages) { s.sleepStages = it }
            SwitchRow("Keep nights shorter than 15 min", s.keepShortSessions) { s.keepShortSessions = it }
            SwitchRow("Warn when the battery is low", s.lowBatteryWarning) { s.lowBatteryWarning = it }
            SwitchRow("Placement tips", s.placementTips) { s.placementTips = it }
            var gain by remember { mutableStateOf(s.micGainDb) }
            Text("Microphone level correction: ${"%+.0f".format(gain)} dB")
            Slider(gain, { gain = it }, valueRange = -20f..20f, steps = 39, onValueChangeFinished = { s.micGainDb = gain })
            TextButton(onClick = { s.accelCalibration = null; message = "Motion sensitivity reset." }) { Text("Reset motion sensitivity") }
        }
        Section("Sounds and snoring") {
            SwitchRow("Detect sounds", s.soundDetection) { s.soundDetection = it }
            Choice("Keep clips", listOf(ClipRetention.NEVER to "Don't record", ClipRetention.ONE to "Last night", ClipRetention.TWENTY to "20 nights",
                ClipRetention.HUNDRED to "100 nights", ClipRetention.FOREVER to "Forever"), s.clipRetention) { mode ->
                scope.launch(Dispatchers.IO) {
                    val n = app.repo.applyClipRetention(mode, dryRun = true)
                    withContext(Dispatchers.Main) {
                        val apply = { s.clipRetention = mode; if (mode != ClipRetention.NEVER) s.soundDetection = true; scope.launch(Dispatchers.IO) { app.repo.applyClipRetention() }; Unit }
                        if (n > 0) confirm = "This deletes $n clips from older nights." to apply else apply()
                    }
                }
            }
            Choice("Start recording clips after", listOf(0, 15, 30, 60, 90).map { it to "$it min" }, s.clipDelayMinutes) { s.clipDelayMinutes = it }
            SwitchRow("Who is snoring (label clips me / not me)", s.whoIsSnoring) { s.whoIsSnoring = it }
            Text("Clips use ${app.repo.clipStorageBytes() / 1_048_576} MB. They are not included in Android backups.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { confirm = "Delete all sound clips? This can't be undone." to { scope.launch(Dispatchers.IO) { app.repo.deleteAllAudio() }; Unit } }) { Text("Delete all audio") }
        }
        Section("Journal") {
            SwitchRow("Ask for notes before sleep", s.notesPrompt) { s.notesPrompt = it }
            SwitchRow("Carry over last night's notes", s.carryOverNotes) { s.carryOverNotes = it }
            SwitchRow("Ask how I woke up", s.moodPrompt) { s.moodPrompt = it }
            SwitchRow("Weekly report", s.weeklyReport) { s.weeklyReport = it; app.repo.scheduleWeeklyReport() }
            SwitchRow("Weekly report notification", s.weeklyReportNotification) { s.weeklyReportNotification = it; app.repo.scheduleWeeklyReport() }
            NotesEditor()
        }
        Section("Weather") {
            val locPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                s.weather = ok
                message = if (ok) "Weather is on. Lunora notes your rough position (about 1 km) when a night starts, and asks open-meteo.com for that night's weather after it ends."
                else "Weather needs the approximate location permission."
            }
            SwitchRow("Add the night's weather", s.weather, "Uses the internet once per night (open-meteo.com) and your approximate location") { on ->
                if (on && !io.github.kebasaa.lunora.weather.WeatherFetch.hasPermission(c)) locPermission.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                else s.weather = on
            }
        }
        Section("Health Connect") {
            if (!HealthSync.available(c)) Text("Health Connect isn't available on this phone.")
            else {
                SwitchRow("Save nights and read steps", s.healthConnect) { on ->
                    if (on) { s.healthConnect = true; hcPermission.launch(HealthSync.PERMISSIONS) } else s.healthConnect = false
                }
                TextButton(onClick = { scope.launch(Dispatchers.IO) { HealthSync(c).backfill() }; message = "Writing all nights to Health Connect." }) { Text("Write all past nights") }
            }
        }
        Section("Your data") {
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(csvOnly, { csvOnly = it }); Text("Spreadsheet (CSV) only") }
            if (!csvOnly) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(includeAudio, { includeAudio = it }); Text("Include sound clips") }
            TextButton(onClick = {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
                exportLauncher.launch(if (csvOnly) "lunora-$stamp.csv" else "lunora-export-$stamp.zip")
            }) { Text("Export data") }
            TextButton(onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Import a Lunora archive") }
            TextButton(onClick = { csvLauncher.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) }) { Text("Import from another sleep app (CSV)") }
            var alsoSettings by remember { mutableStateOf(false) }
            var alsoHealth by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(alsoSettings, { alsoSettings = it }); Text("Also reset settings and goals") }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(alsoHealth, { alsoHealth = it }); Text("Also remove Lunora's Health Connect entries") }
            TextButton(onClick = { confirm = "Erase all nights and clips? This can't be undone." to { scope.launch(Dispatchers.IO) { app.repo.eraseAll(alsoSettings, alsoHealth) }; Unit } }) {
                Text("Erase all data", color = MaterialTheme.colorScheme.error)
            }
        }
        Section("Appearance") {
            Choice("Clock", listOf("system" to "System", "12" to "12 h", "24" to "24 h"), s.timeFormat) { s.timeFormat = it }
        }
        Section("About") {
            Text("Lunora ${BuildConfig.VERSION_NAME} · free software under the GPL-3.0", Modifier.clickable {
                devTaps++; if (devTaps >= 7) { dev = true; s.developer = true }
            })
            Text("No accounts, no ads, no analytics. Your nights never leave the phone unless you export or share them.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (dev) Section("Developer options") {
            Text("Killed sessions so far: ${s.killedSessions}")
            Text("Motion calibration: ${s.accelCalibration ?: "default"}")
            TextButton(onClick = { scope.launch(Dispatchers.IO) { app.db.sessions().allStopped().forEach { app.repo.analyze(it.id) } }; message = "Re-analysing all nights." }) {
                Text("Re-analyse all nights")
            }
        }
    }
    csvTable?.let { t ->
        CsvMappingDialog(t, onDismiss = { csvTable = null }) { m ->
            csvTable = null
            scope.launch(Dispatchers.IO) {
                val read = io.github.kebasaa.lunora.core.io.GenericCsv.read(t, m, java.time.ZoneId.systemDefault())
                val r = exporter.importGeneric(read.nights)
                withContext(Dispatchers.Main) {
                    message = "Imported ${r.imported} nights. Skipped ${r.skipped} already in Lunora and ${read.skipped} rows that couldn't be read."
                }
            }
        }
    }
    message?.let { AlertDialog(onDismissRequest = { message = null }, text = { Text(it) }, confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } }) }
    confirm?.let { (t, a) ->
        AlertDialog(onDismissRequest = { confirm = null }, text = { Text(t) },
            confirmButton = { TextButton(onClick = { confirm = null; a() }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesEditor() {
    val app = LunoraApp.instance
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<String?>(null) }
    val notes = remember { mutableStateOf<List<NoteEntity>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(Unit) { app.db.notes().observeAll().collect { notes.value = it } }
    Text("Notes (tap to hide or show, custom ones can be removed)")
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
            text = { androidx.compose.material3.OutlinedTextField(t, { t = it }, label = { Text("Note") }) },
            confirmButton = { TextButton(onClick = {
                if (t.isNotBlank()) scope.launch(Dispatchers.IO) { app.db.notes().insert(NoteEntity(name = t.trim(), sortOrder = 100)) }
                adding = null
            }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { adding = null }) { Text("Cancel") } },
        )
    }
}

/** Column mapping for a CSV from another app: start, end, and optionally quality (07 §5.4). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CsvMappingDialog(t: io.github.kebasaa.lunora.core.io.GenericCsv.Table, onDismiss: () -> Unit, onImport: (io.github.kebasaa.lunora.core.io.GenericCsv.Mapping) -> Unit) {
    val guess = remember { io.github.kebasaa.lunora.core.io.GenericCsv.guess(t.header) }
    var start by remember { mutableIntStateOf(guess?.start ?: 0) }
    var end by remember { mutableIntStateOf(guess?.end ?: minOf(1, t.header.lastIndex)) }
    var quality by remember { mutableStateOf(guess?.quality) }
    val cols = t.header.mapIndexed { i, h -> i to h.ifBlank { "Column ${i + 1}" } }
    val preview = remember(start, end, quality) {
        io.github.kebasaa.lunora.core.io.GenericCsv.read(t, io.github.kebasaa.lunora.core.io.GenericCsv.Mapping(start, end, quality), java.time.ZoneId.systemDefault())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Which columns?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Went to bed", cols, start) { start = it }
                Choice("Got up", cols, end) { end = it }
                Choice("Sleep quality (optional)", listOf<Pair<Int?, String>>(null to "None") + cols.map { it.first to it.second }, quality) { quality = it }
                Text("${preview.nights.size} nights can be read" + if (preview.skipped > 0) ", ${preview.skipped} rows can't." else ".",
                    style = MaterialTheme.typography.bodySmall)
                preview.nights.firstOrNull()?.let { n ->
                    val f = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                    Text("First: ${f.format(java.util.Date(n.startMs))} – ${f.format(java.util.Date(n.endMs))}" + (n.quality?.let { " · ${Math.round(it * 100)} %" } ?: ""),
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Imported nights only have these summary values; they have no graph or sounds.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = preview.nights.isNotEmpty(), onClick = { onImport(io.github.kebasaa.lunora.core.io.GenericCsv.Mapping(start, end, quality)) }) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
