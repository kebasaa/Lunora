package io.github.kebasaa.lunora.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.core.metrics.Metrics
import io.github.kebasaa.lunora.core.metrics.NightRecord
import io.github.kebasaa.lunora.core.metrics.Stats
import io.github.kebasaa.lunora.data.toRecord
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.Moon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.WeekFields
import java.util.Locale

class Chart(val title: String, val value: (NightRecord) -> Double?, val format: (Double) -> String)

private fun hm(s: Double): String { val m = (s / 60).toInt(); return "${m / 60}:${"%02d".format(m % 60)}" }

val CHARTS = listOf(
    Chart("Sleep quality", { it.sleepQuality }) { "${Math.round(it * 100)} %" },
    Chart("Went to bed", { val t = it.localStart.toLocalTime().toSecondOfDay().toDouble(); if (t < 12 * 3600) t + 86_400 else t }) { hm(it % 86_400) },
    Chart("Woke up", { it.localEnd.toLocalTime().toSecondOfDay().toDouble() }) { hm(it) },
    Chart("Time in bed", { it.timeInBedS.toDouble() }) { fmtDuration(it.toInt()) },
    Chart("Time asleep", { it.timeAsleepS.takeIf { s -> s > 0 }?.toDouble() }) { fmtDuration(it.toInt()) },
    Chart("Time to fall asleep", { it.latencyS?.toDouble() }) { fmtDuration(it.toInt()) },
    Chart("Efficiency", { it.efficiency ?: if (it.timeInBedS > 0) it.timeAsleepS.toDouble() / it.timeInBedS else null }) { "${Math.round(it * 100)} %" },
    Chart("Regularity", { it.consistency }) { "${Math.round(it * 100)} %" },
    Chart("Snoring", { it.snoreS?.toDouble() }) { fmtDuration(it.toInt()) },
    Chart("Snore episodes per hour", { r -> r.snoreEpisodes?.let { it / (r.timeInBedS / 3600.0).coerceAtLeast(0.1) } }) { "%.1f".format(it) },
    Chart("Coughs per hour", { r -> r.coughs?.let { Metrics.coughsPerHour(it, r.timeInBedS) } }) { "%.1f".format(it) },
    Chart("Breathing rate", { it.breathingBpm }) { "%.1f /min".format(it) },
    Chart("Bedroom noise", { it.noiseDb?.takeIf { d -> d >= 0 } }) { "%.0f dB".format(it) },
    Chart("Bedroom light", { it.lightLux?.takeIf { l -> l >= 0 } }) { "%.1f lx".format(it) },
    Chart("Steps", { it.steps?.takeIf { s -> s >= 0 }?.toDouble() }) { "%.0f".format(it) },
)

suspend fun loadRecords(): Pair<List<NightRecord>, Map<String, Set<String>>> = withContext(Dispatchers.IO) {
    val db = LunoraApp.instance.db
    val sessions = db.sessions().allStopped()
    val notes = db.notes().all().associateBy { it.id }
    val links = db.notes().allLinks().groupBy({ it.sessionId }, { it.noteId })
    sessions.map { s ->
        s.toRecord().copy(snoreEpisodes = s.snoreEpisodes, efficiency = s.efficiency?.toDouble())
    } to links.mapValues { (_, ids) -> ids.mapNotNull { notes[it] }.map { noteName(it.name, it.builtinKey) }.toSet() }
}

@Composable
fun StatsScreen(modifier: Modifier, open: (String) -> Unit) {
    var data by remember { mutableStateOf<Pair<List<NightRecord>, Map<String, Set<String>>>?>(null) }
    var period by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { data = loadRecords(); period = Stats.initialPeriod(data!!.first) }
    val (nights, notes) = data ?: return
    val p = period ?: 7
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        Row(Modifier.padding(horizontal = 20.dp)) {
            Text("Trends", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = { open("report") }) { Text("Weekly report") }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(7 to "Week", 28 to "Month", 180 to "6 months", 360 to "Year").forEach { (d, l) -> FilterChip(p == d, { period = d }, label = { Text(l) }) }
        }
        if (nights.none { it.valid }) Section { Text("Trends appear after your first nights.") }
        val today = LocalDate.now()
        CHARTS.forEach { ch ->
            val raw = Stats.series(nights, p, today, ch.value)
            if (raw.none { it.second != null }) return@forEach
            val sigma = Stats.sigmaFor(p)
            val vals = if (sigma != null) Stats.smooth(raw.map { it.second }, sigma) else raw.map { it.second }
            Section(ch.title) {
                val known = raw.mapNotNull { it.second }
                Text("Average ${ch.format(known.average())} over ${known.size} nights", color = MaterialTheme.colorScheme.onSurfaceVariant)
                LineChart(vals, bars = p <= 28)
            }
        }
        val moods = nights.filter { it.mood != null && it.nightDate >= today.minusDays(p.toLong()) }.groupingBy { it.mood!! }.eachCount()
        if (moods.isNotEmpty()) Section("Wake-up mood") {
            moods.forEach { (k, v) -> KeyValue(mapOf("good" to "Rested", "neutral" to "Okay", "bad" to "Groggy")[k] ?: k, v.toString()) }
        }
        ImpactSection("What goes with better sleep", nights, notes) { it.sleepQuality }
        ImpactSection("What goes with more snoring", nights, notes) { it.snoreS?.toDouble() }
    }
}

@Composable
private fun ImpactSection(title: String, nights: List<NightRecord>, notes: Map<String, Set<String>>, metric: (NightRecord) -> Double?) {
    // 06 §11.5: notes, weather and place.
    val (up, down) = Stats.impact(nights, { n ->
        (notes[n.id] ?: emptySet()) + setOfNotNull(n.weatherType?.let { "Weather: " + it.replace('_', ' ') }, n.city?.let { "In $it" })
    }, metric)
    if (up.isEmpty() && down.isEmpty()) return
    Section(title) {
        Text("Associations from your own nights, not causes. Each needs at least 3 nights with and without the note.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val isPct = title.contains("better")
        fun d(x: Double) = if (isPct) "%+d %%".format(Math.round(x * 100)) else "%+d min".format(Math.round(x / 60))
        up.forEach { KeyValue("${it.group} (n=${it.n})", d(it.delta)) }
        down.forEach { KeyValue("${it.group} (n=${it.n})", d(it.delta)) }
    }
}

@Composable
fun LineChart(values: List<Double?>, bars: Boolean) {
    val known = values.filterNotNull()
    if (known.isEmpty()) return
    val lo = known.min(); val hi = known.max()
    val range = if (hi - lo > 0) hi - lo else 1.0
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Chart from ${"%.1f".format(lo)} to ${"%.1f".format(hi)}" }) {
        val n = values.size
        val step = size.width / n.coerceAtLeast(1)
        fun y(v: Double) = (size.height * (1 - ((v - lo) / range * 0.85 + 0.075))).toFloat()
        if (bars) values.forEachIndexed { i, v ->
            if (v != null) drawRect(Dawn, Offset(i * step + step * 0.2f, y(v)), androidx.compose.ui.geometry.Size(step * 0.6f, size.height - y(v)))
        } else {
            val p = Path(); var started = false
            values.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                val x = i * step + step / 2
                if (!started) { p.moveTo(x, y(v)); started = true } else p.lineTo(x, y(v))
            }
            drawPath(p, Moon, style = Stroke(3f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    var data by remember { mutableStateOf<List<NightRecord>?>(null) }
    val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    var start by remember { mutableStateOf(Stats.weekStart(LocalDate.now(), first).minusWeeks(1)) }
    LaunchedEffect(Unit) { data = loadRecords().first }
    val nights = data
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TopAppBar(title = { Text("Weekly report") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        Row(Modifier.padding(horizontal = 16.dp)) {
            TextButton(onClick = { start = start.minusWeeks(1) }) { Text("‹ Earlier") }
            Text("${start.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))} – ${start.plusDays(6).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}",
                Modifier.weight(1f).padding(top = 12.dp))
            TextButton(onClick = { start = start.plusWeeks(1) }, enabled = start.plusWeeks(1) <= LocalDate.now()) { Text("Later ›") }
        }
        if (nights == null) return
        val w = Stats.week(nights, start)
        val prev = Stats.week(nights, start.minusWeeks(1))
        if (w.count == 0) { Section { Text("No nights recorded this week.") }; return }
        if (!Stats.reportAvailable(w, LocalDateTime.now())) Section { Text("The full report is ready once the week is over and at least 4 nights were recorded. So far: ${w.count}.") }
        fun cmp(a: Int?, b: Int?, f: (Int) -> String) = a?.let { f(it) + (b?.let { pb -> " (previous week ${f(pb)})" } ?: "") } ?: "–"
        Section("Averages") {
            KeyValue("Time in bed", cmp(w.avgTimeInBedS, prev.avgTimeInBedS) { fmtDuration(it) })
            KeyValue("Time asleep", cmp(w.avgTimeAsleepS, prev.avgTimeAsleepS) { fmtDuration(it) })
            KeyValue("Bedtime", w.avgBedtimeS?.let { fmtMinutes(c, it / 60) } ?: "–")
            KeyValue("Wake time", w.avgWakeS?.let { fmtMinutes(c, it / 60) } ?: "–")
            KeyValue("Regularity", cmp(w.consistencyPct, prev.consistencyPct) { "$it %" })
            KeyValue("Efficiency", cmp(w.efficiencyPct, prev.efficiencyPct) { "$it %" })
            w.avgSnoreS?.let { KeyValue("Snoring", fmtDuration(it)) }
            w.avgNoiseDb?.let { KeyValue("Bedroom noise", "%.0f dB".format(it)) }
            if (w.moods.isNotEmpty()) KeyValue("Mood", w.moods.entries.joinToString { "${mapOf("good" to "rested", "neutral" to "okay", "bad" to "groggy")[it.key]} ${it.value}" })
        }
        Section("Day by day") {
            w.nights.forEachIndexed { i, n ->
                val day = start.plusDays(i.toLong())
                KeyValue(day.format(DateTimeFormatter.ofPattern("EEE d")),
                    n?.let { "${pct(it.sleepQuality)} · ${fmtClock(c, it.startMs, it.zone)}–${fmtClock(c, it.endMs, it.zone)}" } ?: "–")
            }
        }
    }
}
