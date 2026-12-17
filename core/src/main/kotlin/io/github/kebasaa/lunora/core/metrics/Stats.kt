package io.github.kebasaa.lunora.core.metrics

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters
import kotlin.math.exp
import kotlin.math.roundToInt

/** Statistics over periods, impact lists and the weekly report (06 §11–12). */
object Stats {
    val PERIODS = listOf(7, 28, 180, 360)

    /** Initial period: gap between the last two sessions ≤ 7 days → 7, ≤ 28 → 28, else 180. */
    fun initialPeriod(nights: List<NightRecord>): Int {
        val s = nights.sortedByDescending { it.startMs }
        if (s.size < 2) return 7
        val gap = ChronoUnit.DAYS.between(s[1].nightDate, s[0].nightDate)
        return if (gap <= 7) 7 else if (gap <= 28) 28 else 180
    }

    /** Daily series for a metric over [days] ending [today]; null for days without a value. */
    fun series(nights: List<NightRecord>, days: Int, today: LocalDate, value: (NightRecord) -> Double?): List<Pair<LocalDate, Double?>> {
        val by = Metrics.onePerNight(nights).associateBy { it.nightDate }
        return (days - 1 downTo 0).map { d -> val date = today.minusDays(d.toLong()); date to by[date]?.let(value) }
    }

    /** Interpolate gaps then Gaussian-smooth (σ in points) for long periods (06 §11.2). */
    fun smooth(values: List<Double?>, sigma: Double): List<Double?> {
        val idx = values.indices.filter { values[it] != null }
        if (idx.size < 2) return values
        val filled = values.indices.map { i ->
            values[i] ?: run {
                val a = idx.lastOrNull { it < i }; val b = idx.firstOrNull { it > i }
                when {
                    a == null -> values[b!!]!!
                    b == null -> values[a]!!
                    else -> values[a]!! + (values[b]!! - values[a]!!) * (i - a).toDouble() / (b - a)
                }
            }
        }
        var r = 0
        while (exp(-(r + 1.0) * (r + 1.0) / (2 * sigma * sigma)) > 0.01) r++
        return filled.indices.map { i ->
            if (i < idx.first() || i > idx.last()) null else {
                var s = 0.0; var w = 0.0
                for (k in -r..r) { val j = i + k; if (j in filled.indices) { val kw = exp(-k * k / (2 * sigma * sigma)); s += kw * filled[j]; w += kw } }
                s / w
            }
        }
    }

    fun sigmaFor(days: Int): Double? = when {
        days >= 360 -> 12.0 + ((days - 365) / 365.0 * 12).roundToInt()
        days >= 180 -> 6.0
        else -> null
    }

    data class Impact(val group: String, val delta: Double, val n: Int, val nOther: Int)

    /**
     * Impact list (06 §11.5, Lunora): compare nights with the group against nights without it;
     * require ≥ 3 nights on each side. Returns (increases, decreases), largest |delta| first.
     */
    fun impact(nights: List<NightRecord>, groupsOf: (NightRecord) -> Set<String>, metric: (NightRecord) -> Double?, minDelta: Double = 0.01): Pair<List<Impact>, List<Impact>> {
        val valid = nights.filter { it.valid && metric(it) != null }
        val groups = valid.flatMap(groupsOf).toSet()
        val out = groups.mapNotNull { g ->
            val inG = valid.filter { g in groupsOf(it) }
            val outG = valid.filter { g !in groupsOf(it) }
            if (inG.size < 3 || outG.size < 3) null
            else Impact(g, inG.mapNotNull(metric).average() - outG.mapNotNull(metric).average(), inG.size, outG.size)
        }
        return out.filter { it.delta >= minDelta }.sortedByDescending { it.delta } to
            out.filter { it.delta <= -minDelta }.sortedBy { it.delta }
    }

    data class WeekSummary(
        val weekStart: LocalDate,
        val code: Int,
        val nights: List<NightRecord?>,
        val avgTimeInBedS: Int?,
        val avgTimeAsleepS: Int?,
        val avgBedtimeS: Int?,
        val avgWakeS: Int?,
        val consistencyPct: Int?,
        val efficiencyPct: Int?,
        val avgSnoreS: Int?,
        val avgNoiseDb: Double?,
        val moods: Map<String, Int>,
    ) {
        val count get() = nights.count { it != null }
    }

    fun weekStart(date: LocalDate, firstDay: DayOfWeek): LocalDate = date.with(TemporalAdjusters.previousOrSame(firstDay))

    fun week(all: List<NightRecord>, start: LocalDate): WeekSummary {
        val per = Metrics.onePerNight(all).associateBy { it.nightDate }
        val slots = (0 until 7).map { per[start.plusDays(it.toLong())] }
        val ns = slots.filterNotNull()
        fun avgInt(f: (NightRecord) -> Number?) = ns.mapNotNull(f).map { it.toDouble() }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        val bed = ns.map {
            val s = it.localStart.toLocalTime().toSecondOfDay()
            if (it.localStart.toLocalDate() == it.localEnd.toLocalDate()) s + 86_400 else s
        }
        return WeekSummary(
            start, start.get(IsoFields.WEEK_BASED_YEAR) * 100 + start.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR), slots,
            avgInt { it.timeInBedS }, avgInt { it.timeAsleepS },
            bed.takeIf { it.isNotEmpty() }?.average()?.roundToInt()?.rem(86_400),
            avgInt { it.localEnd.toLocalTime().toSecondOfDay() },
            ns.mapNotNull { it.consistency }.takeIf { it.isNotEmpty() }?.average()?.let { (it * 100).roundToInt() },
            ns.mapNotNull { it.efficiency ?: if (it.timeInBedS > 0) it.timeAsleepS.toDouble() / it.timeInBedS else null }
                .takeIf { it.isNotEmpty() }?.average()?.let { (it * 100).roundToInt() },
            avgInt { it.snoreS }, ns.mapNotNull { it.noiseDb }.takeIf { it.isNotEmpty() }?.average(),
            ns.mapNotNull { it.mood }.groupingBy { it }.eachCount(),
        )
    }

    /** A report is available once the week is over, has ≥ 4 nights and it is past 10:00 on the next week's first day. */
    fun reportAvailable(w: WeekSummary, now: java.time.LocalDateTime): Boolean =
        w.count >= 4 && !now.isBefore(w.weekStart.plusDays(7).atTime(10, 0))
}
