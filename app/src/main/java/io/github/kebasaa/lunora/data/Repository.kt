package io.github.kebasaa.lunora.data

import android.content.Context
import io.github.kebasaa.lunora.Notifications
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.core.analysis.HeuristicStager
import io.github.kebasaa.lunora.core.analysis.LegacyTimeline
import io.github.kebasaa.lunora.core.analysis.Movement
import io.github.kebasaa.lunora.core.analysis.MovementSource
import io.github.kebasaa.lunora.core.analysis.MovementFusion
import io.github.kebasaa.lunora.core.analysis.Segment
import io.github.kebasaa.lunora.core.analysis.SleepSummary
import io.github.kebasaa.lunora.core.analysis.Stage
import io.github.kebasaa.lunora.core.analysis.TwoSleepers
import io.github.kebasaa.lunora.core.audio.BreathingRate
import io.github.kebasaa.lunora.core.audio.SnoreEpisodes
import io.github.kebasaa.lunora.core.audio.SoundClass
import io.github.kebasaa.lunora.core.audio.SoundEvent
import io.github.kebasaa.lunora.core.audio.median
import io.github.kebasaa.lunora.core.metrics.Metrics
import io.github.kebasaa.lunora.core.metrics.NightRecord
import io.github.kebasaa.lunora.health.HealthSync
import io.github.kebasaa.lunora.weather.WeatherFetch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

class Repository(private val c: Context, val db: LunoraDb, private val settings: Settings) {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val clipsDir get() = File(c.filesDir, "clips")

    // ------------------------------------------------------------ notes

    suspend fun seedNotes() {
        if (db.notes().count() > 0) return
        BUILTIN_NOTES.forEachIndexed { i, key -> db.notes().insert(NoteEntity(name = key, builtinKey = key, sortOrder = i)) }
    }

    // ------------------------------------------------------------ session end and analysis

    suspend fun finishSession(id: String, keep: Boolean) {
        if (!keep) { deleteSession(id); return }
        // 02 §5.2 step 1: weather for the night, if enabled (one request, after the night).
        if (settings.weather) db.sessions().get(id)?.let { s ->
            WeatherFetch.fetch(c, settings, s.startMs, s.endMs ?: return@let)?.let { (w, l) ->
                db.sessions().upsert(s.copy(weatherJson = w, locationJson = l ?: s.locationJson))
            }
        }
        analyze(id)
        applyClipRetention()
        io.launch { runCatching { HealthSync(c).writeSession(id) } }
    }

    /** 02 §6.3: if nights were stored by an older analysis version, analyse all of them again (runs once per upgrade). */
    suspend fun repairOutdated() {
        val current = setOf(LegacyTimeline.VERSION, HeuristicStager.VERSION)
        if (analysable().any { it.analysisVersion !in current }) reanalyseAll()
    }

    private suspend fun analysable() = db.sessions().allStopped().filter { it.endMs != null && it.analysisVersion != "imported" }

    /** Analyses every night again, oldest first. What is "usual" is learned anew, because old numbers don't compare with new ones. */
    suspend fun reanalyseAll() {
        db.baselines().deleteAll()
        analysable().sortedBy { it.startMs }.forEach { runCatching { analyze(it.id, countAgain = true) } }
    }

    /** The night's movements as the analysis sees them: noise left out, and one stream if two sensors were used (04 §1). */
    suspend fun movements(id: String): List<Movement> {
        val s = db.sessions().get(id) ?: return emptyList()
        val stored = storedMovements(id)
        return movements(stored, s.movementSource != "accelerometer", TwoSleepers.find(stored))
    }

    /** Whether two people were heard in bed. */
    suspend fun twoHeard(id: String): Boolean = TwoSleepers.find(storedMovements(id)) != null

    /** As recorded, without the noise. */
    suspend fun storedMovements(id: String): List<Movement> {
        val s = db.sessions().get(id) ?: return emptyList()
        return stored(db.sessions().events(id, listOf("movement", "movementDelayed")), s.movementSource != "accelerometer")
    }

    private fun stored(events: List<EventEntity>, soundBased: Boolean): List<Movement> =
        LegacyTimeline.strong(events.filter { it.type == "movement" || it.type == "movementDelayed" }.map {
            val heard = it.meta?.takeIf { m -> m.startsWith("{") }?.let { m -> runCatching { Json.parseToJsonElement(m).jsonObject }.getOrNull() }
            Movement(it.timeMs, (it.value ?: 0f).toDouble(), it.type == "movementDelayed",
                if (!soundBased || it.meta?.contains("accel") == true) MovementSource.ACCEL else MovementSource.MIC,
                rise = heard?.get("rise")?.jsonPrimitive?.doubleOrNull, highShare = heard?.get("high")?.jsonPrimitive?.doubleOrNull)
        })

    private fun movements(stored: List<Movement>, soundBased: Boolean, two: TwoSleepers.Groups?): List<Movement> {
        val weighed = if (two == null) stored else TwoSleepers.weigh(stored, two)
        return if (soundBased) MovementFusion.fuse(weighed) else weighed
    }

    // ------------------------------------------------------------ corrections by the user

    /** What the user said about this night, in the order they said it. Kept as events, so a new analysis or an import keeps it. */
    suspend fun corrections(id: String): List<LegacyTimeline.Correction> = corrections(correctionEvents(id))

    private suspend fun correctionEvents(id: String) = db.sessions().events(id, CORRECTIONS).sortedBy { said(it) }

    private fun corrections(events: List<EventEntity>): List<LegacyTimeline.Correction> =
        events.map { LegacyTimeline.Correction(it.timeMs, it.timeMs + ((it.value ?: 0f) * 1000).toLong(), it.type == "userAsleep") }

    private fun said(e: EventEntity) = e.meta?.toLongOrNull() ?: 0L

    /** Marks part of a night as asleep or awake and calculates the night again. */
    suspend fun correct(id: String, startMs: Long, endMs: Long, asleep: Boolean) {
        db.sessions().insertEvents(listOf(
            EventEntity(0, id, startMs, if (asleep) "userAsleep" else "userAwake", (endMs - startMs) / 1000f, System.currentTimeMillis().toString()),
        ))
        analyze(id)
        runCatching { HealthSync(c).writeSession(id) }
    }

    suspend fun undoCorrection(id: String) {
        db.sessions().deleteEvent(correctionEvents(id).lastOrNull()?.id ?: return)
        analyze(id)
        runCatching { HealthSync(c).writeSession(id) }
    }

    /** (Re-)analyse a stopped night from its stored events (04, 06). */
    suspend fun analyze(id: String, countAgain: Boolean = false) {
        val dao = db.sessions()
        val s = dao.get(id) ?: return
        if (s.analysisVersion == "imported") return // summary-only nights from another app have nothing to analyse
        val end = s.endMs ?: return
        val events = dao.events(id)
        val soundBased = s.movementSource != "accelerometer"
        val stored = stored(events, soundBased)
        val two = TwoSleepers.find(stored)
        val corrections = corrections(events.filter { it.type in CORRECTIONS }.sortedBy { said(it) })
        val slept = corrections.filter { it.asleep }
        val movements = movements(stored, soundBased, two).map { m ->
            // The user slept there, so what was heard is mostly not theirs.
            if (slept.any { m.timeMs >= it.startMs && m.timeMs < it.endMs }) m.copy(intensity = m.intensity * TwoSleepers.FAR_WEIGHT) else m
        }
        val sounds = dao.soundEvents(id).map { SoundEvent(SoundClass.valueOf(it.cls), it.startMs, it.endMs, it.confidence.toDouble(), it.detector) }
        val breathing = events.filter { it.type == "breathing" }.map { e ->
            e.timeMs to BreathingRate.Estimate(e.value?.toDouble(), e.meta?.toDoubleOrNull() ?: 0.0)
        }.let(BreathingRate::accept)
        val breath = BreathingRate.summary(breathing)
        val heardTimeline = LegacyTimeline.compute(
            movements, s.startMs, end, soundBased,
            talks = sounds.filter { it.cls == SoundClass.TALKING }.map { it.startMs to it.score }, upAt = s.firedAtMs, twoPeople = two != null,
        )
        val timeline = heardTimeline.corrected(corrections)
        val correctedAwakeS = timeline.awake.indices.count { timeline.awake[it] && !heardTimeline.awake[it] } * 60
        var segments: List<Segment> = timeline.segments()
        var version = LegacyTimeline.VERSION
        if (settings.sleepStages && soundBased && timeline.asleep.isNotEmpty()) {
            val n = HeuristicStager.epochCount(s.startMs, end)
            val awake = BooleanArray(n) { e -> timeline.isAwake(s.startMs + e * HeuristicStager.EPOCH_MS) }
            val heard = breath != null && breath.trackedRatio >= BreathingRate.ENOUGH_TRACKED
            val f = HeuristicStager.features(s.startMs, end, movements, if (heard) breathing else emptyList())
            val onset = ((timeline.asleep.first().first - s.startMs) / HeuristicStager.EPOCH_MS).toInt()
            segments = HeuristicStager.toSegments(HeuristicStager.stage(f, awake, onset), s.startMs, end)
            version = HeuristicStager.VERSION
        }
        dao.replaceSegments(id, segments.map { StageSegmentEntity(0, id, it.startMs, it.endMs, it.stage.name) })
        val sum = SleepSummary.of(segments, s.startMs, end)

        val snore = if (s.snoreDetection) SnoreEpisodes.compute(sounds.filter { it.cls == SoundClass.SNORING }) else null
        val anchors = (listOf(s.startMs) + movements.map { it.timeMs } + listOf(end)).sorted()
        val flat = anchors.zipWithNext().sumOf { (a, b) -> if (b - a >= 85 * 60_000L) (b - a) / 60_000 else 0 }.toInt()
        val base = s.copy(
            analysisVersion = version,
            timeInBed = sum.timeInBedS, timeAsleep = sum.timeAsleepS, latency = sum.latencyS,
            efficiency = sum.efficiency?.toFloat(), awakenings = sum.awakenings,
            snoreTime = snore?.snoreSeconds, snoreEpisodes = snore?.episodes?.size,
            coughCount = if (s.snoreDetection) sounds.count { it.cls == SoundClass.COUGHING } else null,
            noiseMedianDb = median(events.filter { it.type == "noise5min" }.map { (it.value ?: 0f).toDouble() })?.toFloat(),
            lightMedianLux = median(events.filter { it.type == "light15min" && (it.value ?: -1f) >= 0 }.map { it.value!!.toDouble() })?.toFloat(),
            breathingMedianBpm = breath?.medianBpm?.toFloat(), breathingTrackedRatio = breath?.trackedRatio?.toFloat(),
            flatLineMinutes = flat,
            movementsPerHour = Metrics.movementsPerHour(movements.map { it.timeMs to it.intensity }, s.startMs, end, accelerometer = !soundBased).toFloat(),
            updatedMs = System.currentTimeMillis(),
        )
        // A night counts once towards "usual"; analysing it again must not add it a second time.
        dao.upsert(computeMetrics(base, movements.size, correctedAwakeS, alreadyCounted = !countAgain && s.movementsPerHour != null))
    }

    /** Metrics that depend on history (06): quality, consistency, goal. */
    private suspend fun computeMetrics(s: SessionEntity, movementCount: Int, correctedAwakeS: Int, alreadyCounted: Boolean): SessionEntity {
        val history = db.sessions().allStopped().filter { it.id != s.id && it.startMs < s.startMs }.map { it.toRecord() }
        val baselineKey = "mph:${s.deviceId}:${s.movementSource}"
        val baseline = db.baselines().get(baselineKey)
        val r = Metrics.compute(
            s.toRecord().copy(correctedAwakeS = correctedAwakeS), history, movementCount,
            Metrics.Baseline(baseline?.n ?: 0, baseline?.mean ?: 0.0, baseline?.m2 ?: 0.0),
            settings.goals, alreadyCounted,
        )
        db.baselines().upsert(BaselineEntity(baselineKey, r.newBaseline.n, r.newBaseline.mean, r.newBaseline.m2))
        return s.copy(
            movementsPerHour = r.movementsPerHour?.toFloat(), sleepQuality = r.sleepQuality?.toFloat(), sqInputs = r.sqInputs,
            consistency = r.consistency?.toFloat(), consistencyState = r.consistencyState, goalStatus = r.goalStatus,
        )
    }

    // ------------------------------------------------------------ deletion and retention (07 §3)

    suspend fun deleteSession(id: String) {
        db.sessions().delete(id)
        File(clipsDir, id).deleteRecursively()
        runCatching { HealthSync(c).deleteSession(id) }
    }

    suspend fun deleteClip(clip: ClipEntity) {
        db.clips().delete(clip)
        File(clipsDir, "${clip.sessionId}/${clip.audioFile}").delete()
        File(clipsDir, "${clip.sessionId}/${clip.waveFile}").delete()
    }

    suspend fun deleteAllAudio() {
        db.clips().deleteAll()
        clipsDir.deleteRecursively()
    }

    suspend fun eraseAll(alsoSettings: Boolean, alsoHealth: Boolean) {
        if (alsoHealth) runCatching { HealthSync(c).deleteAll() }
        db.clips().deleteAll()
        db.sessions().deleteAll()
        db.baselines().deleteAll()
        clipsDir.deleteRecursively()
        if (alsoSettings) settings.prefs.edit().clear().putBoolean("onboardingDone", true).commit()
        if (alsoSettings) { AlarmScheduler.scheduleReminder(c, settings); scheduleWeeklyReport() }
    }

    /** Sessions beyond the newest N nights with clips lose their audio. Returns how many clips would go for [mode]. */
    suspend fun applyClipRetention(mode: ClipRetention = settings.clipRetention, dryRun: Boolean = false): Int {
        val keep = mode.nights ?: return 0
        val withClips = db.clips().sessionsWithClips()
        val sessions = withClips.mapNotNull { db.sessions().get(it) }.sortedByDescending { it.startMs }
        val drop = sessions.drop(keep)
        var count = 0
        for (s in drop) {
            val clips = db.clips().forSession(s.id)
            count += clips.size
            if (!dryRun) { db.clips().deleteForSession(s.id); File(clipsDir, s.id).deleteRecursively() }
        }
        return count
    }

    fun clipStorageBytes(): Long = clipsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    // ------------------------------------------------------------ weekly report (06 §12)

    fun scheduleWeeklyReport() {
        if (!settings.weeklyReport || !settings.weeklyReportNotification) { AlarmScheduler.cancel(c, AlarmScheduler.WEEKLY); return }
        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        var next = now.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)).withHour(10).withMinute(0).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusWeeks(1)
        AlarmScheduler.setExact(c, AlarmScheduler.WEEKLY, next.toInstant().toEpochMilli())
    }

    fun onWeeklyReportAlarm() {
        io.launch {
            scheduleWeeklyReport()
            val from = Instant.now().minusSeconds(7 * 86_400).toEpochMilli()
            val nights = db.sessions().stoppedSince(from)
            if (nights.isEmpty()) return@launch
            Notifications.simple(c, Notifications.CH_REPORT, Notifications.ID_REPORT,
                c.getString(R.string.report_ready_title), c.getString(R.string.report_ready_text, nights.size), route = "report")
        }
    }

    companion object {
        val CORRECTIONS = listOf("userAsleep", "userAwake")
        val BUILTIN_NOTES = listOf(
            "caffeine", "tea", "lateMeal", "stress", "exercise", "alcohol", "bath", "headache", "goodDay", "nap",
            "period", "sick", "sleepMedication", "timeOutdoors", "tired", "screenLate", "travel",
        )
    }
}

fun SessionEntity.toRecord() = NightRecord(
    id = id, startMs = startMs, endMs = endMs ?: startMs, zone = timeZone,
    timeAsleepS = timeAsleep, latencyS = latency, sleepQuality = sleepQuality?.toDouble(), movementsPerHour = movementsPerHour?.toDouble(),
    snoreS = snoreTime, coughs = coughCount, noiseDb = noiseMedianDb?.toDouble(), lightLux = lightMedianLux?.toDouble(),
    breathingBpm = breathingMedianBpm?.toDouble(), steps = steps, mood = mood, goalStatus = goalStatus, consistency = consistency?.toDouble(),
    fellAsleepMs = latency?.let { startMs + it * 1000L } ?: startMs, deviceId = deviceId, source = movementSource,
    weatherType = weatherJson?.let { w ->
        runCatching {
            val o = kotlinx.serialization.json.Json.parseToJsonElement(w) as kotlinx.serialization.json.JsonObject
            ((o["night"] ?: o["morning"]) as? kotlinx.serialization.json.JsonObject)?.get("type")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content }
        }.getOrNull()
    },
    city = locationJson?.let { l ->
        runCatching {
            ((kotlinx.serialization.json.Json.parseToJsonElement(l) as kotlinx.serialization.json.JsonObject)["city"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        }.getOrNull()
    },
)

/** Local start date-time in the session's zone. */
fun SessionEntity.localStart(): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(startMs), ZoneId.of(timeZone))
fun SessionEntity.segmentsStageTotals(segs: List<StageSegmentEntity>): Map<Stage, Long> =
    segs.groupBy { Stage.valueOf(it.stage) }.mapValues { (_, v) -> v.sumOf { it.endMs - it.startMs } }
