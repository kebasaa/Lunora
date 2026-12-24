package io.github.kebasaa.lunora.ui

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sick
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.core.analysis.LegacyTimeline
import io.github.kebasaa.lunora.core.analysis.Movement
import io.github.kebasaa.lunora.core.analysis.Segment
import io.github.kebasaa.lunora.core.analysis.Stage
import io.github.kebasaa.lunora.core.analysis.StageGraph
import io.github.kebasaa.lunora.core.audio.BreathingRate
import io.github.kebasaa.lunora.core.audio.ClipAudio
import io.github.kebasaa.lunora.core.metrics.Metrics
import io.github.kebasaa.lunora.data.ClipEntity
import io.github.kebasaa.lunora.data.SessionEntity
import io.github.kebasaa.lunora.data.SessionNoteEntity
import io.github.kebasaa.lunora.data.toRecord
import io.github.kebasaa.lunora.tracking.ClipWriter
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.DawnColors
import io.github.kebasaa.lunora.ui.theme.Moon
import io.github.kebasaa.lunora.ui.theme.StageAwake
import io.github.kebasaa.lunora.ui.theme.StageDeep
import io.github.kebasaa.lunora.ui.theme.StageLight
import io.github.kebasaa.lunora.ui.theme.StageRem
import io.github.kebasaa.lunora.ui.theme.Track
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun nightDate(s: SessionEntity) = s.toRecord().nightDate

private fun dayTitle(d: LocalDate): String = when (d) {
    LocalDate.now().minusDays(1) -> "Last night"
    else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
}

/** The journal: a strip of nights, and below it the chosen one ([night], or the latest if null). */
@Composable
fun JournalScreen(modifier: Modifier, night: String?, onNight: (String?) -> Unit, open: (String) -> Unit) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    val sessions by remember { LunoraApp.instance.db.sessions().observeStopped() }.collectAsState(null)
    val list = sessions ?: return
    val shown = list.firstOrNull { it.id == night } ?: list.firstOrNull()
    if (shown == null) {
        var tracking by remember { mutableStateOf(NightMode.canTrack(c, s)) }
        val enable = rememberEnableTracking { tracking = it }
        Column(modifier) {
            TabTitle("Journal")
            Section {
                Text(if (tracking) "Your nights appear here once you have tracked one. Press Start on the Alarm tab when you go to bed." else
                    "Your nights appear here when sleep tracking is on. It is off now, so nights only have the alarm.")
                if (!tracking) TextButton(onClick = enable) { Text("Turn on tracking") }
            }
        }
        return
    }
    Column(modifier) {
        val date = nightDate(shown)
        TabTitle(dayTitle(date), date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))) {
            IconButton(onClick = { open("report") }) { Icon(Icons.Filled.Summarize, "Weekly report") }
            IconButton(onClick = { open("nights") }) { Icon(Icons.Filled.CalendarMonth, "All nights") }
        }
        // Newest on the right, where it starts.
        LazyRow(Modifier.fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(list, key = { it.id }) { n ->
                val on = n.id == shown.id
                val d = nightDate(n)
                Column(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) Color(0x24FFFFFF) else Color.Transparent)
                        .clickable { onNight(n.id) }.padding(horizontal = 5.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    QualityRing(n.sleepQuality, 38) { Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), fontSize = 13.sp) }
                    Text(d.dayOfMonth.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        key(shown.id) { NightDetails(shown, onDeleted = { onNight(null) }) }
    }
}

/** All nights as a list. */
@Composable
fun NightsScreen(onBack: () -> Unit, onPick: (String) -> Unit) {
    val c = LocalContext.current
    val sessions by remember { LunoraApp.instance.db.sessions().observeStopped() }.collectAsState(emptyList())
    Page("All nights", onBack, scroll = false) {
        LazyColumn {
            items(sessions, key = { it.id }) { s ->
                Row(Modifier.fillMaxWidth().clickable { onPick(s.id) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(nightDate(s).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)))
                        Text("${fmtClock(c, s.startMs, s.timeZone)} – ${s.endMs?.let { fmtClock(c, it, s.timeZone) } ?: ""} · asleep ${fmtDuration(s.timeAsleep)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    QualityRing(s.sleepQuality, 48) { Text(s.sleepQuality?.let { "${Math.round(it * 100)}" } ?: "–", fontSize = 14.sp) }
                }
            }
        }
    }
}

@Composable
fun QualityRing(q: Float?, sizeDp: Int, inside: @Composable () -> Unit) {
    // Fills up when it appears.
    val fill = remember { Animatable(0f) }
    LaunchedEffect(q) { fill.animateTo(q ?: 0f, tween(900, easing = FastOutSlowInEasing)) }
    val swept = fill.value
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(sizeDp.dp).semantics { contentDescription = "Sleep quality ${pct(q)}" }) {
            val w = size.minDimension * 0.09f
            val o = Offset(w / 2, w / 2)
            val arc = Size(size.width - w, size.height - w)
            drawArc(Track, 0f, 360f, false, o, arc, style = Stroke(w))
            if (q != null) drawArc(Brush.linearGradient(DawnColors), -90f, 360f * swept, false, o, arc, style = Stroke(w, cap = StrokeCap.Round))
        }
        inside()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NightDetails(s: SessionEntity, onDeleted: () -> Unit) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val scope = rememberCoroutineScope()
    val id = s.id
    var segments by remember { mutableStateOf<List<Segment>>(emptyList()) }
    var movements by remember { mutableStateOf<List<Movement>>(emptyList()) }
    var corrections by remember { mutableStateOf<List<LegacyTimeline.Correction>>(emptyList()) }
    var twoHeard by remember { mutableStateOf(false) }
    /** The part of the night being corrected, 0..1. */
    var range by remember { mutableStateOf<ClosedFloatingPointRange<Float>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editNotes by remember { mutableStateOf(false) }
    val clips by remember { app.db.clips().observeForSession(id) }.collectAsState(emptyList())
    val notes by remember { app.db.notes().observeAll() }.collectAsState(emptyList())
    val chosen by remember { app.db.notes().observeNoteIds(id) }.collectAsState(emptyList())
    // The night is analysed in the background, after it ended and after "Re-analyse".
    LaunchedEffect(s.updatedMs, s.timeAsleep, s.sleepQuality) {
        withContext(Dispatchers.IO) {
            segments = app.db.sessions().segments(id).map { Segment(it.startMs, it.endMs, Stage.valueOf(it.stage)) }
            movements = app.repo.movements(id)
            corrections = app.repo.corrections(id)
            twoHeard = app.repo.twoHeard(id)
        }
    }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        if (reload > 0) withContext(Dispatchers.IO) {
            app.repo.analyze(id)
            segments = app.db.sessions().segments(id).map { Segment(it.startMs, it.endMs, Stage.valueOf(it.stage)) }
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 24.dp)) {
        Section {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QualityRing(s.sleepQuality, 128) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(s.sleepQuality?.let { "${Math.round(it * 100)}" } ?: "–", fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
                        Text("Quality", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f).padding(start = 20.dp)) {
                    Text(fmtDuration(s.timeInBed), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("In bed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(fmtDuration(s.timeAsleep), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Asleep", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.align(Alignment.Top)) {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Re-analyse") }, onClick = { menu = false; reload++ })
                        DropdownMenuItem({ Text("Edit notes") }, onClick = { menu = false; editNotes = true })
                        DropdownMenuItem({ Text("Delete night") }, onClick = { menu = false; confirmDelete = true })
                    }
                }
            }
            Text(explainQuality(s), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.alarmFailed) Text("The alarm did not ring this night.", color = MaterialTheme.colorScheme.error)
        }
        val staged = segments.any { it.stage in setOf(Stage.REM, Stage.DEEP, Stage.LIGHT) }
        if (segments.isNotEmpty() || movements.isNotEmpty()) Section(if (staged) "Sleep stages (estimate)" else "Night") {
            NightGraph(s, segments, movements, clips, range)
            if (staged && (s.breathingTrackedRatio ?: 0f) < BreathingRate.ENOUGH_TRACKED)
                Text("Estimated from movement only, because your breathing couldn't be heard for long enough.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (twoHeard) Text("Two people were heard in bed, so the quieter movements count less.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.analysisVersion != "imported" && segments.isNotEmpty()) CorrectNight(s, segments, staged, corrections, range) { range = it }
        }
        StatGrid(listOfNotNull(
            Stat(Icons.Filled.Bedtime, "Went to bed", fmtClock(c, s.startMs, s.timeZone)),
            Stat(Icons.Filled.Alarm, "Woke up", s.endMs?.let { fmtClock(c, it, s.timeZone) } ?: "–"),
            Stat(Icons.Filled.HourglassEmpty, "Asleep after", fmtDuration(s.latency)),
            Stat(Icons.Filled.Hotel, "Efficiency", pct(s.efficiency)),
            Stat(Icons.Filled.BarChart, "Regularity", if (s.consistencyState == "ok") pct(s.consistency) else "Needs 2 nights"),
            Stat(Icons.Filled.Visibility, "Awakenings", s.awakenings?.toString() ?: "–"),
            if (s.snoreDetection) Stat(Icons.Filled.GraphicEq, "Snoring", fmtDuration(s.snoreTime)) else null,
            if (s.snoreDetection) Stat(Icons.Filled.Sick, "Coughs per hour", s.coughCount?.let { "%.1f".format(Metrics.coughsPerHour(it, s.timeInBed)) } ?: "–") else null,
            s.steps?.let { Stat(Icons.AutoMirrored.Filled.DirectionsWalk, "Steps before bed", it.toString()) },
            s.firedReason?.let { Stat(Icons.Filled.NotificationsActive, "Woken by", if (it == "DEADLINE" || it == "SNOOZE_END") "Set time" else "Light sleep") },
        ))
        Section("How you woke up") { MoodEditor(s) }
        Section("Notes") {
            if (chosen.isNotEmpty()) Text(notes.filter { it.id in chosen }.joinToString { noteName(it.name, it.builtinKey) })
            TextButton(onClick = { editNotes = true }) { Text(if (chosen.isEmpty()) "Add notes" else "Edit notes") }
        }
        ClipsSection(s, clips)
        if (s.snoreDetection && (s.snoreEpisodes != null || s.breathingMedianBpm != null)) Section("Breathing") {
            KeyValue("Breathing rate", s.breathingMedianBpm?.let { "%.1f /min".format(it) } ?: "–")
            s.snoreEpisodes?.let { e ->
                val h = s.timeInBed / 3600.0
                val rate = if (h > 0) e / h else 0.0
                KeyValue("Snore episodes per hour", "%.1f · %s".format(rate, listOf("low", "elevated", "high", "very high")[Metrics.breathingDisruptionBand(rate)]))
                Text("An indicator from sounds, not a medical diagnosis.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val noise = s.noiseMedianDb?.takeIf { s.snoreDetection }
        if (noise != null || s.lightMedianLux != null) Section("Your bedroom") {
            noise?.let { KeyValue("Noise", "%.0f dB · %s".format(it, listOf("quiet", "moderate", "loud", "very loud").getOrElse(Metrics.noiseBand(it.toDouble())) { "–" })) }
            s.lightMedianLux?.let { KeyValue("Light", "%.1f lx".format(it)) }
        }
        GoalCard(s)
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this night?") },
        text = { Text("Its data and sound clips will be removed. This can't be undone.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; app.appScope.launch(Dispatchers.IO) { app.repo.deleteSession(id) }; onDeleted() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
    if (editNotes) {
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

private val STAGES = listOf(Stage.AWAKE to "Awake", Stage.REM to "REM", Stage.LIGHT to "Light", Stage.DEEP to "Deep", Stage.ASLEEP to "Asleep")

private fun stageColor(s: Stage) = when (s) {
    Stage.AWAKE -> StageAwake
    Stage.REM -> StageRem
    Stage.DEEP -> StageDeep
    else -> StageLight
}

/** Lets the user say when they slept or were awake. The night is calculated again, and the last correction can be undone. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CorrectNight(
    s: SessionEntity, segments: List<Segment>, staged: Boolean, corrections: List<LegacyTimeline.Correction>,
    range: ClosedFloatingPointRange<Float>?, onRange: (ClosedFloatingPointRange<Float>?) -> Unit,
) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val end = s.endMs ?: return
    val dur = (end - s.startMs).toFloat()
    if (dur <= 0) return
    // Steps of 5 minutes on the clock; the ends of the night stay as they are.
    fun time(f: Float): Long = (Math.round((s.startMs + (f * dur).toDouble()) / 300_000) * 300_000).coerceIn(s.startMs, end)
    fun span(from: Long, to: Long) = "${fmtClock(c, from, s.timeZone)} – ${fmtClock(c, to, s.timeZone)}"
    corrections.forEach { Text("Corrected by you: ${if (it.asleep) "asleep" else "awake"} ${span(it.startMs, it.endMs)}", style = MaterialTheme.typography.bodySmall) }
    if (range == null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = {
                // Starts at the first time awake during the night, which is what mostly needs correcting.
                val awake = segments.drop(1).dropLast(1).firstOrNull { it.stage == Stage.AWAKE }
                onRange(if (awake != null) (awake.startMs - s.startMs) / dur..(awake.endMs - s.startMs) / dur else 0.4f..0.6f)
            }) { Text("Correct times") }
            if (corrections.isNotEmpty()) TextButton(onClick = { app.appScope.launch(Dispatchers.IO) { app.repo.undoCorrection(s.id) } }) { Text("Undo last correction") }
        }
        return
    }
    val from = time(range.start)
    val to = time(range.endInclusive)
    Text(span(from, to), fontWeight = FontWeight.SemiBold)
    RangeSlider(range, onRange, Modifier.padding(start = if (staged) 48.dp else 0.dp))
    fun save(asleep: Boolean) {
        onRange(null)
        if (to > from) app.appScope.launch(Dispatchers.IO) { app.repo.correct(s.id, from, to, asleep) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = { save(asleep = true) }) { Text("I was asleep") }
        TextButton(onClick = { save(asleep = false) }) { Text("I was awake") }
        TextButton(onClick = { onRange(null) }) { Text("Cancel") }
    }
}

/** The night as a curve with an hour scale. Dots are sound clips; a tap shows the time and the stage there. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NightGraph(s: SessionEntity, segments: List<Segment>, movements: List<Movement>, clips: List<ClipEntity>, marked: ClosedFloatingPointRange<Float>? = null) {
    val c = LocalContext.current
    val end = s.endMs ?: return
    val dur = (end - s.startMs).toFloat()
    if (dur <= 0) return
    val staged = segments.any { it.stage == Stage.REM || it.stage == Stage.DEEP || it.stage == Stage.LIGHT }
    val curve: DoubleArray? = remember(segments, movements) {
        if (staged) StageGraph.curve(segments, movements, s.startMs, end).map { it / 3.0 }.toDoubleArray()
        else LegacyTimeline.wavyCurve(movements, s.startMs, end)?.second
    }
    val summary = segments.groupBy { it.stage }.mapValues { (_, v) -> v.sumOf { it.durationMs } / 60_000 }
    val paint = rememberLabelPaint()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surface
    var picked by remember { mutableStateOf<Float?>(null) }
    val hours = remember(s.startMs, end) {
        // Full hours, thinned out so that the labels never touch.
        val zone = ZoneId.of(s.timeZone)
        var t = Instant.ofEpochMilli(s.startMs).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
        val all = buildList { while (t.toInstant().toEpochMilli() < end && size < 48) { add(t.toInstant().toEpochMilli() to t.hour); t = t.plusHours(1) } }
        val every = (all.size + 6) / 7
        all.filterIndexed { i, _ -> i % every.coerceAtLeast(1) == 0 }
    }
    val h24 = use24h(c)
    Text(
        picked?.let { p ->
            val at = s.startMs + (p * dur).toLong()
            val stage = segments.firstOrNull { at >= it.startMs && at < it.endMs }?.stage
            fmtClock(c, at, s.timeZone) + (stage?.let { st -> " · " + STAGES.first { it.first == st }.second } ?: "")
        } ?: "Tap the curve for a time", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Canvas(Modifier.fillMaxWidth().height(190.dp).semantics {
        contentDescription = summary.entries.joinToString { "${it.key.name.lowercase()} ${it.value} minutes" }
    }.pointerInput(s.id, staged) {
        detectTapGestures { o ->
            val left = if (staged) 48.dp.toPx() else 0f
            picked = ((o.x - left) / (size.width - left)).coerceIn(0f, 0.9999f)
        }
    }) {
        val left = if (staged) 48.dp.toPx() else 0f
        val top = 8.dp.toPx()
        val bottom = size.height - 38.dp.toPx()
        val w = size.width - left
        fun x(ms: Long) = left + (ms - s.startMs) / dur * w
        fun y(v: Double) = bottom - (bottom - top) * v.toFloat().coerceIn(0f, 1f)
        if (staged) listOf("Awake" to 1.0, "REM" to 2 / 3.0, "Light" to 1 / 3.0, "Deep" to 0.0).forEach { (t, v) ->
            drawLine(grid, Offset(left, y(v)), Offset(size.width, y(v)), 1f)
            label(t, 0f, y(v) + paint.textSize / 3, paint)
        } else drawLine(grid, Offset(left, bottom), Offset(size.width, bottom), 1f)
        for ((ms, hour) in hours) label(if (h24) "%02d".format(hour) else "${(hour + 11) % 12 + 1}${if (hour < 12) "a" else "p"}", x(ms), size.height - 2f, paint, android.graphics.Paint.Align.CENTER)
        marked?.let { drawRect(Dawn.copy(alpha = 0.18f), Offset(left + it.start * w, top), Size((it.endInclusive - it.start) * w, bottom - top)) }
        // What the curve says, as a band: colour plus the names in the summary below.
        val bandY = bottom + 8.dp.toPx()
        val bandH = 8.dp.toPx()
        for (seg in segments) {
            val x0 = x(seg.startMs)
            drawRect(stageColor(seg.stage), Offset(x0, bandY), Size((x(seg.endMs) - x0).coerceAtLeast(1f), bandH))
        }
        val cv = curve
        if (cv != null && cv.size > 1) {
            val p = Path()
            cv.forEachIndexed { i, v ->
                val px = left + i / (cv.size - 1f) * w
                if (i == 0) p.moveTo(px, y(v)) else p.lineTo(px, y(v))
            }
            val area = Path().apply { addPath(p); lineTo(left + w, bottom); lineTo(left, bottom); close() }
            drawPath(area, Brush.verticalGradient(listOf(StageAwake.copy(alpha = 0.45f), StageRem.copy(alpha = 0.28f), StageDeep.copy(alpha = 0.04f)), top, bottom))
            drawPath(p, Brush.verticalGradient(listOf(StageAwake, StageRem, StageLight), top, bottom), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            for (clip in clips) {
                val f = (clip.startMs - s.startMs) / dur
                if (f !in 0f..1f) continue
                val at = Offset(left + f * w, y(cv[(f * (cv.size - 1)).toInt()]))
                drawCircle(surface, 6.dp.toPx(), at)
                drawCircle(Dawn, 4.dp.toPx(), at)
            }
        }
        picked?.let { drawLine(Color.White.copy(alpha = 0.6f), Offset(left + it * w, top), Offset(left + it * w, bandY + bandH), 1.dp.toPx()) }
    }
    if (!staged) Text("Higher means more restless.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        STAGES.forEach { (st, name) ->
            val min = summary[st] ?: return@forEach
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(end = 6.dp).size(10.dp).clip(RoundedCornerShape(3.dp)).background(stageColor(st)))
                Text("$name ${fmtDuration((min * 60).toInt())}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (clips.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(Dawn))
            Text("Sound clip", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipsSection(s: SessionEntity, clips: List<ClipEntity>) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val scope = rememberCoroutineScope()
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
            // Quiet clips are amplified, but not as much as version 0.1 stored: that was mostly noise.
            runCatching { LoudnessEnhancer(mp.audioSessionId).also { boost.value = it }.apply { setTargetGain((2000 * kotlin.math.log10(clip.playbackGain.coerceIn(1f, ClipAudio.MAX_GAIN).toDouble())).toInt()); enabled = true } }
            mp.setOnCompletionListener { playing = null }
            mp.start()
            player.value = mp; playing = clip.id
        }.onFailure { mp.release() }
    }

    Section("Sounds") {
        when {
            s.movementSource == "accelerometer" -> Text("This night was tracked with motion only, so no sounds were recorded.")
            !s.snoreDetection -> Text("Sound detection was off for this night.")
            clips.isEmpty() -> Text("No clips for this night. Clips are kept for ${app.settings.clipRetention.nights?.let { "the last $it nights" } ?: "ever"} and start ${app.settings.clipDelayMinutes} min after you go to bed.")
            else -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(filter == null, { filter = null }, label = { Text("All") })
                    clips.groupingBy { it.cls }.eachCount().forEach { (k, n) -> FilterChip(filter == k, { filter = k }, label = { Text("${CLASS_NAMES[k] ?: k} $n") }) }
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
            drawRect(Moon.copy(alpha = 0.7f), Offset(i * w, (size.height - h) / 2), Size(w * 0.7f, h.coerceAtLeast(1f)))
        }
    }
}
