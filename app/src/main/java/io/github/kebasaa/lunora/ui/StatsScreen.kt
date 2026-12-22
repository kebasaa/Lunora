package io.github.kebasaa.lunora.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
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
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.core.metrics.Metrics
import io.github.kebasaa.lunora.core.metrics.NightRecord
import io.github.kebasaa.lunora.core.metrics.Stats
import io.github.kebasaa.lunora.data.toRecord
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.Mint
import io.github.kebasaa.lunora.ui.theme.Rose
import io.github.kebasaa.lunora.ui.theme.StageLight
import io.github.kebasaa.lunora.ui.theme.StageRem
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a measure needs from its chart: amounts are bars from zero, readings (times of day, rates, levels) are points. */
enum class Kind { SHARE, DURATION, COUNT, CLOCK, READING }

class Chart(val title: String, val kind: Kind, val value: (NightRecord) -> Double?, val format: (Double) -> String) {
    /** Warm for how good a night was, blue for times, green for what was heard and measured. */
    val colors: Pair<Color, Color> get() = when (kind) {
        Kind.SHARE -> Dawn to Rose
        Kind.DURATION, Kind.CLOCK -> if (title == "Snoring") Mint to MintDeep else StageRem to StageLight
        else -> Mint to MintDeep
    }
}

private val MintDeep = Color(0xFF3FA99A)

private val clock: (Double) -> String = { fmtMinutes(LunoraApp.instance, ((it / 60).toInt() % 1440 + 1440) % 1440) }
private val share: (Double) -> String = { "${Math.round(it * 100)} %" }
private val duration: (Double) -> String = { fmtDuration(it.toInt()) }

val CHARTS = listOf(
    Chart("Sleep quality", Kind.SHARE, { it.sleepQuality }, share),
    // Times after midnight belong to the evening before, so they count on from 24:00.
    Chart("Went to bed", Kind.CLOCK, { val t = it.localStart.toLocalTime().toSecondOfDay().toDouble(); if (t < 12 * 3600) t + 86_400 else t }, clock),
    Chart("Woke up", Kind.CLOCK, { it.localEnd.toLocalTime().toSecondOfDay().toDouble() }, clock),
    Chart("Time in bed", Kind.DURATION, { it.timeInBedS.toDouble() }, duration),
    Chart("Time asleep", Kind.DURATION, { it.timeAsleepS.takeIf { s -> s > 0 }?.toDouble() }, duration),
    Chart("Time to fall asleep", Kind.DURATION, { it.latencyS?.toDouble() }, duration),
    Chart("Efficiency", Kind.SHARE, { it.efficiency ?: if (it.timeInBedS > 0) it.timeAsleepS.toDouble() / it.timeInBedS else null }, share),
    Chart("Regularity", Kind.SHARE, { it.consistency }, share),
    Chart("Snoring", Kind.DURATION, { it.snoreS?.toDouble() }, duration),
    Chart("Snore episodes per hour", Kind.COUNT, { r -> r.snoreEpisodes?.let { it / (r.timeInBedS / 3600.0).coerceAtLeast(0.1) } }) { "%.1f".format(it) },
    Chart("Coughs per hour", Kind.COUNT, { r -> r.coughs?.let { Metrics.coughsPerHour(it, r.timeInBedS) } }) { "%.1f".format(it) },
    Chart("Breathing rate", Kind.READING, { it.breathingBpm }) { "%.1f /min".format(it) },
    Chart("Bedroom noise", Kind.READING, { it.noiseDb?.takeIf { d -> d >= 0 } }) { "%.0f dB".format(it) },
    Chart("Bedroom light", Kind.COUNT, { it.lightLux?.takeIf { l -> l >= 0 } }) { "%.1f lx".format(it) },
    Chart("Steps", Kind.COUNT, { it.steps?.takeIf { s -> s >= 0 }?.toDouble() }) { "%.0f".format(it) },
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
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var data by remember { mutableStateOf<Pair<List<NightRecord>, Map<String, Set<String>>>?>(null) }
    var period by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { val d = loadRecords(); data = d; if (period == null) period = Stats.initialPeriod(d.first) }
    val (nights, notes) = data ?: return
    val p = period ?: 7
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        TabTitle("Trends") { IconButton(onClick = { open("report") }) { Icon(Icons.Filled.Summarize, "Weekly report") } }
        if (nights.none { it.valid }) {
            var tracking by remember { mutableStateOf(NightMode.canTrack(c, s)) }
            val enable = rememberEnableTracking { tracking = it }
            Section {
                Text(if (tracking) "Trends appear after your first tracked nights." else "Trends need sleep tracking, which is off now.")
                if (!tracking) TextButton(onClick = enable) { Text("Turn on tracking") }
            }
            return@Column
        }
        Segments(listOf(7 to "Week", 28 to "Month", 180 to "6 months", 360 to "Year"), p, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { period = it }
        val today = LocalDate.now()
        var any = false
        CHARTS.forEach { ch ->
            val raw = Stats.series(nights, p, today, ch.value)
            if (raw.none { it.second != null }) return@forEach
            any = true
            val sigma = Stats.sigmaFor(p)
            val vals = if (sigma != null) Stats.smooth(raw.map { it.second }, sigma) else raw.map { it.second }
            Section(ch.title) { TrendChart(ch, raw, vals, smoothed = sigma != null) }
        }
        if (!any) Section { Text("No nights in this period.") }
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

/** Round tick values covering [lo]..[hi], about four of them. */
internal fun ticks(lo: Double, hi: Double, kind: Kind): List<Double> {
    val range = (hi - lo).coerceAtLeast(1e-6)
    val step = when (kind) {
        Kind.DURATION, Kind.CLOCK -> listOf(60, 300, 600, 900, 1800, 3600, 7200, 10_800, 14_400, 21_600).map { it.toDouble() }.firstOrNull { range / it <= 4 } ?: 43_200.0
        else -> {
            val ten = 10.0.pow(floor(log10(range / 4)))
            listOf(1.0, 2.0, 5.0, 10.0).map { it * ten }.first { range / it <= 4.0001 }
        }
    }
    val from = floor(lo / step).toLong()
    val to = ceil(hi / step - 1e-9).toLong().coerceAtLeast(from + 1)
    return (from..to).map { it * step }
}

/** One measure over the period, with a dashed average. A tap shows the value of that day. */
@Composable
private fun TrendChart(ch: Chart, raw: List<Pair<LocalDate, Double?>>, vals: List<Double?>, smoothed: Boolean) {
    val known = raw.mapNotNull { it.second }
    val average = known.average()
    var picked by remember(raw.size) { mutableStateOf<Int?>(null) }
    val day = picked?.let { raw.getOrNull(it) }
    Row(verticalAlignment = Alignment.Bottom) {
        Text(if (day != null) day.second?.let(ch.format) ?: "–" else ch.format(average), Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        Text(if (day != null) day.first.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) else "average of ${known.size} ${if (known.size == 1) "night" else "nights"}",
            Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val zero = ch.kind != Kind.CLOCK && ch.kind != Kind.READING
    val (light, deep) = ch.colors
    val marks = when (ch.kind) {
        Kind.SHARE -> ticks(0.0, 1.0, ch.kind)
        Kind.DURATION -> ticks(0.0, known.max().coerceAtLeast(600.0), ch.kind)
        Kind.COUNT -> ticks(0.0, known.max().coerceAtLeast(1.0), ch.kind)
        // Some air above and below, also when every night has the same value.
        Kind.CLOCK -> ticks(known.min() - 900, known.max() + 900, ch.kind)
        Kind.READING -> ticks(known.min() - 1, known.max() + 1, ch.kind)
    }
    val lo = marks.first()
    val hi = marks.last()
    val paint = rememberLabelPaint()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surface
    val names = marks.map(ch.format)
    val left = names.maxOf { paint.measureText(it) } + 20f
    val locale = Locale.getDefault()
    Canvas(Modifier.fillMaxWidth().height(150.dp).semantics {
        contentDescription = "${ch.title}: from ${ch.format(known.min())} to ${ch.format(known.max())}, average ${ch.format(average)}"
    }.pointerInput(raw.size, left) {
        detectTapGestures { o -> picked = ((o.x - left) / (size.width - left) * raw.size).toInt().coerceIn(0, raw.size - 1).takeIf { it != picked } }
    }) {
        val bottom = size.height - 20.dp.toPx()
        val top = 8.dp.toPx()
        val slot = (size.width - left) / vals.size
        fun x(i: Int) = left + slot * (i + 0.5f)
        fun y(v: Double) = (bottom - (bottom - top) * ((v - lo) / (hi - lo))).toFloat()
        marks.forEachIndexed { i, m ->
            drawLine(grid, Offset(left, y(m)), Offset(size.width, y(m)), 1f)
            label(names[i], left - 12f, y(m) + paint.textSize / 3, paint, android.graphics.Paint.Align.RIGHT)
        }
        raw.forEachIndexed { i, (d, _) ->
            val text = when {
                raw.size <= 7 -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                raw.size <= 28 -> if (i % 7 == 3) "${d.dayOfMonth}/${d.monthValue}" else null
                d.dayOfMonth == 1 && (raw.size <= 180 || d.monthValue % 2 == 1) -> d.month.getDisplayName(TextStyle.SHORT, locale)
                else -> null
            }
            if (text != null) label(text, x(i), size.height - 2f, paint, android.graphics.Paint.Align.CENTER)
        }
        if (zero && !smoothed) {
            val w = (slot * 0.6f).coerceAtMost(24.dp.toPx())
            val r = CornerRadius(7.dp.toPx().coerceAtMost(w / 2))
            vals.forEachIndexed { i, v ->
                if (v == null || v <= 0) return@forEachIndexed
                val bar = Path().apply { addRoundRect(RoundRect(Rect(x(i) - w / 2, y(v), x(i) + w / 2, bottom), topLeft = r, topRight = r)) }
                drawPath(bar, Brush.verticalGradient(listOf(light, deep.copy(alpha = 0.35f)), y(v), bottom), alpha = if (picked == null || picked == i) 1f else 0.4f)
            }
        }
        drawLine(soft, Offset(left, y(average)), Offset(size.width, y(average)), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        if (!zero || smoothed) {
            val p = Path()
            var open = false
            vals.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                if (open) p.lineTo(x(i), y(v)) else { p.moveTo(x(i), y(v)); open = true }
            }
            drawPath(p, light, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (!smoothed) vals.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                drawCircle(surface, 6.dp.toPx(), Offset(x(i), y(v)))
                drawCircle(light, (if (picked == i) 5 else 4).dp.toPx(), Offset(x(i), y(v)))
            }
        }
        picked?.let { if (smoothed) drawLine(soft, Offset(x(it), top), Offset(x(it), bottom), 1.dp.toPx()) }
    }
    if (smoothed) Text("Smoothed line. A tap shows the real value of that night.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun ReportScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    var data by remember { mutableStateOf<List<NightRecord>?>(null) }
    val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    var start by remember { mutableStateOf(Stats.weekStart(LocalDate.now(), first).minusWeeks(1)) }
    LaunchedEffect(Unit) { data = loadRecords().first }
    val nights = data
    Page("Weekly report", onBack) {
        Row(Modifier.padding(horizontal = 16.dp)) {
            TextButton(onClick = { start = start.minusWeeks(1) }) { Text("‹ Earlier") }
            Text("${start.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))} – ${start.plusDays(6).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}",
                Modifier.weight(1f).padding(top = 12.dp))
            TextButton(onClick = { start = start.plusWeeks(1) }, enabled = start.plusWeeks(1) <= LocalDate.now()) { Text("Later ›") }
        }
        if (nights == null) return@Page
        val w = Stats.week(nights, start)
        val prev = Stats.week(nights, start.minusWeeks(1))
        if (w.count == 0) { Section { Text("No nights recorded this week.") }; return@Page }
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
