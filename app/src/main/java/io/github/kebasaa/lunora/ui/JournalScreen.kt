package io.github.kebasaa.lunora.ui

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.core.analysis.LegacyTimeline
import io.github.kebasaa.lunora.core.analysis.Movement
import io.github.kebasaa.lunora.core.analysis.Segment
import io.github.kebasaa.lunora.core.analysis.Stage
import io.github.kebasaa.lunora.core.analysis.StageGraph
import io.github.kebasaa.lunora.core.metrics.Metrics
import io.github.kebasaa.lunora.data.ClipEntity
import io.github.kebasaa.lunora.data.SessionEntity
import io.github.kebasaa.lunora.data.SessionNoteEntity
import io.github.kebasaa.lunora.data.localStart
import io.github.kebasaa.lunora.tracking.ClipWriter
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.Moon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun JournalScreen(modifier: Modifier, open: (String) -> Unit) {
    val c = LocalContext.current
    val sessions by remember { LunoraApp.instance.db.sessions().observeStopped() }.collectAsState(null)
    val list = sessions
    LazyColumn(modifier) {
        item {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Journal", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                TextButton(onClick = { open("report") }) { Text("Weekly report") }
            }
        }
        if (list != null && list.isEmpty()) item {
            Section { Text("Your nights will appear here. Start your first night on the Sleep tab.") }
        }
        items(list ?: emptyList(), key = { it.id }) { s ->
            Section(modifier = Modifier.clickable { open("night:${s.id}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.localStart().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)), style = MaterialTheme.typography.titleMedium)
                        Text("${fmtClock(c, s.startMs, s.timeZone)} – ${s.endMs?.let { fmtClock(c, it, s.timeZone) } ?: ""} · asleep ${fmtDuration(s.timeAsleep)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    QualityRing(s.sleepQuality, 56)
                }
            }
        }
    }
}

@Composable
fun QualityRing(q: Float?, sizeDp: Int) {
    Canvas(Modifier.size(sizeDp.dp).semantics { contentDescription = "Sleep quality ${pct(q)}" }) {
        val stroke = size.minDimension * 0.1f
        drawArc(Color(0xFF283149), 0f, 360f, false, style = Stroke(stroke))
        if (q != null) drawArc(Dawn, -90f, 360f * q, false, style = Stroke(stroke))
    }
    Text(pct(q), Modifier.padding(start = 6.dp), fontSize = (sizeDp / 4).sp)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NightDetailScreen(id: String, onBack: () -> Unit, open: (String) -> Unit) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val scope = rememberCoroutineScope()
    val session by remember(id) { app.db.sessions().observe(id) }.collectAsState(null)
    var segments by remember { mutableStateOf<List<Segment>>(emptyList()) }
    var movements by remember { mutableStateOf<List<Movement>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editNotes by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(id, reload) {
        withContext(Dispatchers.IO) {
            segments = app.db.sessions().segments(id).map { Segment(it.startMs, it.endMs, Stage.valueOf(it.stage)) }
            movements = app.db.sessions().events(id, listOf("movement", "movementDelayed")).map { Movement(it.timeMs, (it.value ?: 0f).toDouble(), it.type == "movementDelayed") }
        }
    }
    val s = session ?: return
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TopAppBar(
            title = { Text(s.localStart().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                TextButton(onClick = { menu = true }) { Text("More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Re-analyse") }, onClick = { menu = false; scope.launch(Dispatchers.IO) { app.repo.analyze(id); reload++ } })
                    DropdownMenuItem({ Text("Edit notes") }, onClick = { menu = false; editNotes = true })
                    DropdownMenuItem({ Text("Delete night") }, onClick = { menu = false; confirmDelete = true })
                }
            },
        )
        Section {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QualityRing(s.sleepQuality, 96)
                Column(Modifier.padding(start = 16.dp)) {
                    Text("Sleep quality", style = MaterialTheme.typography.titleMedium)
                    Text(explainQuality(s), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Section(if (segments.any { it.stage in setOf(Stage.REM, Stage.DEEP, Stage.LIGHT) }) "Sleep stages (estimate)" else "Night") {
            NightGraph(s, segments, movements)
        }
        Section("Summary") {
            KeyValue("Went to bed", fmtClock(c, s.startMs, s.timeZone))
            KeyValue("Woke up", s.endMs?.let { fmtClock(c, it, s.timeZone) } ?: "–")
            KeyValue("Time in bed", fmtDuration(s.timeInBed))
            KeyValue("Time asleep", fmtDuration(s.timeAsleep))
            KeyValue("Fell asleep after", fmtDuration(s.latency))
            KeyValue("Efficiency", pct(s.efficiency))
            KeyValue("Awakenings", s.awakenings?.toString() ?: "–")
            KeyValue("Regularity", if (s.consistencyState == "ok") pct(s.consistency) else "needs 2 nights in a row")
            s.mood?.let { KeyValue("Wake-up mood", mapOf("good" to "Rested", "neutral" to "Okay", "bad" to "Groggy")[it] ?: it) }
            MoodEditor(s)
            s.steps?.let { KeyValue("Steps before bed", it.toString()) }
            s.firedReason?.let { KeyValue("Woken by", if (it == "DEADLINE" || it == "SNOOZE_END") "end of window" else "light-sleep movement") }
            if (s.alarmFailed) Text("The alarm did not ring this night.", color = MaterialTheme.colorScheme.error)
        }
        if (s.snoreDetection) Section("Sounds and breathing") {
            KeyValue("Snoring", fmtDuration(s.snoreTime))
            val h = s.timeInBed / 3600.0
            s.snoreEpisodes?.let { e ->
                val rate = if (h > 0) e / h else 0.0
                KeyValue("Snore episodes per hour", "%.1f · %s".format(rate, listOf("low", "elevated", "high", "very high")[Metrics.breathingDisruptionBand(rate)]))
                Text("An indicator from sounds, not a medical diagnosis.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            KeyValue("Coughs per hour", s.coughCount?.let { "%.1f".format(Metrics.coughsPerHour(it, s.timeInBed)) } ?: "–")
            KeyValue("Breathing rate", s.breathingMedianBpm?.let { "%.1f /min".format(it) } ?: "–")
            KeyValue("Bedroom noise", s.noiseMedianDb?.let { "%.0f dB · %s".format(it, listOf("quiet", "moderate", "loud", "very loud").getOrElse(Metrics.noiseBand(it.toDouble())) { "–" }) } ?: "–")
        }
        s.lightMedianLux?.let { Section("Light") { KeyValue("Bedroom light", "%.1f lx".format(it)) } }
        GoalCard(s)
        ClipsSection(s)
        Text(" ", Modifier.height(24.dp))
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this night?") },
        text = { Text("Its data and sound clips will be removed. This can't be undone.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; scope.launch(Dispatchers.IO) { app.repo.deleteSession(id) }; onBack() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
    if (editNotes) {
        val notes by remember { app.db.notes().observeAll() }.collectAsState(emptyList())
        val chosen by remember(id) { app.db.notes().observeNoteIds(id) }.collectAsState(emptyList())
        AlertDialog(
            onDismissRequest = { editNotes = false },
            title = { Text("Notes for this night") },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    notes.filter { !it.hidden || it.id in chosen }.forEach { n ->
                        FilterChip(n.id in chosen, onClick = {
                            scope.launch(Dispatchers.IO) {
                                val cur = app.db.notes().noteIds(id)
                                app.db.notes().unlinkAll(id)
                                app.db.notes().link((if (n.id in cur) cur - n.id else cur + n.id).map { SessionNoteEntity(id, it) })
                            }
                        }, label = { Text(noteName(n.name, n.builtinKey)) })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editNotes = false }) { Text("Done") } },
        )
    }
}

private fun explainQuality(s: SessionEntity): String {
    val q = s.sleepQuality ?: return "Not enough data for a score."
    val mph = s.movementsPerHour ?: return ""
    val mean = s.sqInputs?.let { Regex("\"mean\":([0-9.Ee-]+)").find(it)?.groupValues?.get(1)?.toDoubleOrNull() }
    val calm = when {
        mean == null || mean == 0.0 -> "This is one of your first nights, so the score will settle over time."
        mph < mean * 0.9 -> "You moved less than usual."
        mph > mean * 1.1 -> "You moved more than usual."
        else -> "You moved about as much as usual."
    }
    return if (q < 0.5 && s.timeInBed < 6 * 3600) "$calm The night was short." else calm
}

@Composable
private fun MoodEditor(s: SessionEntity) {
    val app = LunoraApp.instance
    val scope = rememberCoroutineScope()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("good" to "Rested", "neutral" to "Okay", "bad" to "Groggy").forEach { (k, t) ->
            FilterChip(s.mood == k, onClick = { scope.launch(Dispatchers.IO) { app.db.sessions().upsert(s.copy(mood = if (s.mood == k) null else k)) } }, label = { Text(t) })
        }
    }
}

@Composable
private fun GoalCard(s: SessionEntity) {
    if (s.goalStatus == "none") return
    Section("Sleep goal") {
        Text(when (s.goalStatus) {
            "achieved" -> "You kept to your sleep goal."
            "missedBedtime" -> "You went to bed more than 30 minutes off your goal."
            "missedWake" -> "You got up well away from your goal time."
            else -> "Both bedtime and wake time were off your goal."
        })
    }
}

@Composable
fun NightGraph(s: SessionEntity, segments: List<Segment>, movements: List<Movement>) {
    val end = s.endMs ?: return
    val staged = segments.any { it.stage == Stage.REM || it.stage == Stage.DEEP || it.stage == Stage.LIGHT }
    val curve: DoubleArray? = remember(segments, movements) {
        if (staged) StageGraph.curve(segments, movements, s.startMs, end).map { it / 3.0 }.toDoubleArray()
        else LegacyTimeline.wavyCurve(movements, s.startMs, end)?.second
    }
    val summary = segments.groupBy { it.stage }.mapValues { (_, v) -> v.sumOf { it.durationMs } / 60_000 }
    Canvas(Modifier.fillMaxWidth().height(160.dp).semantics {
        contentDescription = summary.entries.joinToString { "${it.key.name.lowercase()} ${it.value} minutes" }
    }) {
        // Asleep/awake band at the bottom.
        val dur = (end - s.startMs).toFloat()
        for (seg in segments) {
            val x0 = (seg.startMs - s.startMs) / dur * size.width
            val x1 = (seg.endMs - s.startMs) / dur * size.width
            val col = when (seg.stage) {
                Stage.AWAKE -> Dawn.copy(alpha = 0.5f); Stage.REM -> Color(0xFF8F7AE6); Stage.DEEP -> Color(0xFF2E4A9E)
                else -> Moon.copy(alpha = 0.6f)
            }
            drawRect(col, Offset(x0, size.height - 10f), androidx.compose.ui.geometry.Size(x1 - x0, 10f))
        }
        val cv = curve ?: return@Canvas
        if (cv.size < 2) return@Canvas
        val p = Path()
        cv.forEachIndexed { i, v ->
            val x = i / (cv.size - 1f) * size.width
            val y = (size.height - 16f) * (1f - v.toFloat().coerceIn(0f, 1f))
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        drawPath(p, Moon, style = Stroke(3f))
    }
    Text(if (staged) "Top: awake · then REM, light and deep sleep (an estimate from sound and movement)." else "Higher means more restless.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (summary.isNotEmpty()) FlowRowSummary(summary)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowSummary(m: Map<Stage, Long>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        m.forEach { (k, v) -> Text("${mapOf(Stage.AWAKE to "Awake", Stage.REM to "REM", Stage.LIGHT to "Light", Stage.DEEP to "Deep", Stage.ASLEEP to "Asleep")[k]} ${v / 60} h ${v % 60} m") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipsSection(s: SessionEntity) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val scope = rememberCoroutineScope()
    val clips by remember(s.id) { app.db.clips().observeForSession(s.id) }.collectAsState(emptyList())
    var filter by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<ClipEntity?>(null) }
    var labelling by remember { mutableStateOf<ClipEntity?>(null) }
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    val boost = remember { mutableStateOf<LoudnessEnhancer?>(null) }
    DisposableEffect(Unit) { onDispose { boost.value?.release(); player.value?.release() } }
    val dir = File(app.repo.clipsDir, s.id)

    fun play(clip: ClipEntity) {
        boost.value?.release(); boost.value = null
        player.value?.release(); player.value = null
        if (playing == clip.id) { playing = null; return }
        val mp = MediaPlayer()
        runCatching {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            mp.setDataSource(File(dir, clip.audioFile).absolutePath); mp.prepare()
            // Apply the stored playback gain so quiet clips are audible.
            runCatching { LoudnessEnhancer(mp.audioSessionId).also { boost.value = it }.apply { setTargetGain((2000 * kotlin.math.log10(clip.playbackGain.toDouble())).toInt().coerceIn(0, 4000)); enabled = true } }
            mp.setOnCompletionListener { playing = null }
            mp.start()
            player.value = mp; playing = clip.id
        }.onFailure { mp.release() }
    }

    Section("Sound clips") {
        when {
            s.movementSource == "accelerometer" -> Text("This night was tracked with motion only, so no sounds were recorded.")
            !s.snoreDetection -> Text("Sound detection was off for this night.")
            clips.isEmpty() -> Text("No clips for this night. Clips are kept for ${app.settings.clipRetention.nights?.let { "the last $it nights" } ?: "ever"} and start ${app.settings.clipDelayMinutes} min after you go to bed.")
            else -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(filter == null, { filter = null }, label = { Text("All") })
                    clips.map { it.cls }.distinct().forEach { k -> FilterChip(filter == k, { filter = k }, label = { Text(CLASS_NAMES[k] ?: k) }) }
                }
                clips.filter { filter == null || it.cls == filter }.forEach { clip ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { play(clip) }) { Icon(if (playing == clip.id) Icons.Filled.Stop else Icons.Filled.PlayArrow, "Play") }
                        Column(Modifier.weight(1f).clickable { labelling = clip }) {
                            Text((clip.userLabel?.let { CLASS_NAMES[it] } ?: CLASS_NAMES[clip.cls] ?: clip.cls) +
                                (clip.snorer?.let { if (it == "me") " · me" else if (it == "notMe") " · someone else" else "" } ?: ""))
                            Text(fmtClock(c, clip.startMs, s.timeZone), style = MaterialTheme.typography.bodySmall)
                            Waveform(ClipWriter.readWave(File(dir, clip.waveFile)))
                        }
                        IconButton(onClick = {
                            val share = File(c.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
                            val f = File(share, "lunora-" + fmtClock(c, clip.startMs, s.timeZone).replace(":", "-").replace(" ", "") + ".m4a")
                            File(dir, clip.audioFile).copyTo(f, overwrite = true)
                            val uri = FileProvider.getUriForFile(c, c.packageName + ".files", f)
                            c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                        }) { Icon(Icons.Filled.Share, "Share") }
                        IconButton(onClick = { if (app.settings.confirmClipDelete) deleting = clip else scope.launch(Dispatchers.IO) { app.repo.deleteClip(clip) } }) {
                            Icon(Icons.Filled.Delete, "Delete")
                        }
                    }
                }
            }
        }
    }
    deleting?.let { clip ->
        var dontAsk by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this clip?") },
            text = { Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(dontAsk, { dontAsk = it }); Text("Don't ask again")
            } },
            confirmButton = { TextButton(onClick = {
                if (dontAsk) app.settings.confirmClipDelete = false
                scope.launch(Dispatchers.IO) { app.repo.deleteClip(clip) }; deleting = null
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    labelling?.let { clip ->
        AlertDialog(
            onDismissRequest = { labelling = null },
            title = { Text("What is this sound?") },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("SNORING", "TALKING", "SLEEP_TALKING", "COUGHING", "BABY", "MOVEMENT", "OTHER").forEach { k ->
                        FilterChip((clip.userLabel ?: clip.cls) == k, {
                            scope.launch(Dispatchers.IO) { app.db.clips().upsert(clip.copy(userLabel = k)) }; labelling = null
                        }, label = { Text(CLASS_NAMES[k]!!) })
                    }
                    if ((clip.userLabel ?: clip.cls) == "SNORING") listOf("me" to "It's me", "notMe" to "Someone else", "unknown" to "Not sure").forEach { (k, t) ->
                        FilterChip(clip.snorer == k, {
                            scope.launch(Dispatchers.IO) { app.db.clips().upsert(clip.copy(snorer = k)) }; labelling = null
                        }, label = { Text(t) })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { labelling = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun Waveform(bytes: ByteArray) {
    Canvas(Modifier.fillMaxWidth().height(20.dp)) {
        if (bytes.isEmpty()) return@Canvas
        val w = size.width / bytes.size
        bytes.forEachIndexed { i, b ->
            val h = (b.toInt() / 127f) * size.height
            drawRect(Moon.copy(alpha = 0.7f), Offset(i * w, (size.height - h) / 2), androidx.compose.ui.geometry.Size(w * 0.7f, h.coerceAtLeast(1f)))
        }
    }
}
