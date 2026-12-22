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

    /** 02 §6.3: re-analyse nights stored by an older analysis version (runs once per upgrade). */
    suspend fun repairOutdated() {
        val current = setOf(LegacyTimeline.VERSION, HeuristicStager.VERSION)
        db.sessions().allStopped().filter { it.endMs != null && it.analysisVersion != "imported" && it.analysisVersion !in current }.forEach { runCatching { analyze(it.id) } }
    }

    /** (Re-)analyse a stopped night from its stored events (04, 06). */
    suspend fun analyze(id: String) {
        val dao = db.sessions()
        val s = dao.get(id) ?: return
        if (s.analysisVersion == "imported") return // summary-only nights from another app have nothing to analyse
        val end = s.endMs ?: return
        val events = dao.events(id)
        val soundBased = s.movementSource != "accelerometer"
        val stored = events.filter { it.type == "movement" || it.type == "movementDelayed" }.map {
            Movement(it.timeMs, (it.value ?: 0f).toDouble(), it.type == "movementDelayed",
                if (it.meta?.contains("accel") == true) MovementSource.ACCEL else MovementSource.MIC)
        }
        // Hybrid nights (and microphone nights with a motion fallback after a restart): one fused stream (04 §1).
        val movements = if (soundBased) MovementFusion.fuse(stored) else stored
        val timeline = LegacyTimeline.compute(movements, s.startMs, end, soundBased)
        var segments: List<Segment> = timeline.segments(s.startMs, end)
        var version = LegacyTimeline.VERSION
        val sounds = dao.soundEvents(id).map { SoundEvent(SoundClass.valueOf(it.cls), it.startMs, it.endMs, it.confidence.toDouble(), it.detector) }
        val breathing = events.filter { it.type == "breathing" }.map { e ->
            e.timeMs to BreathingRate.Estimate(e.value?.toDouble(), e.meta?.toDoubleOrNull() ?: 0.0)
        }
        if (settings.sleepStages && soundBased && timeline.asleep.isNotEmpty()) {
            val n = HeuristicStager.epochCount(s.startMs, end)
            val awake = BooleanArray(n) { e ->
                val t = s.startMs + e * HeuristicStager.EPOCH_MS + HeuristicStager.EPOCH_MS / 2
                timeline.asleep.none { (a, b) -> t in a until b }
            }
            val f = HeuristicStager.features(
                s.startMs, end, movements,
                breathing.map { (t, b) -> t to b.bpm?.takeIf { b.confidence >= BreathingRate.MIN_CONFIDENCE } },
                sounds.filter { it.cls == SoundClass.SNORING }.map { it.startMs to it.endMs },
                sounds.filter { it.cls == SoundClass.TALKING || it.cls == SoundClass.SLEEP_TALKING }.map { it.startMs to it.endMs },
                events.filter { it.type == "noise5min" }.map { it.timeMs to (it.value ?: 0f).toDouble() },
            )
            val onset = ((timeline.asleep.first().first - s.startMs) / HeuristicStager.EPOCH_MS).toInt()
            segments = HeuristicStager.toSegments(HeuristicStager.stage(f, awake, onset), s.startMs, end)
            version = HeuristicStager.VERSION
        }
        dao.replaceSegments(id, segments.map { StageSegmentEntity(0, id, it.startMs, it.endMs, it.stage.name) })
        val sum = SleepSummary.of(segments, s.startMs, end)

        val snore = if (s.snoreDetection) SnoreEpisodes.compute(sounds.filter { it.cls == SoundClass.SNORING }) else null
        val breath = BreathingRate.summary(breathing.map { it.second })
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
        dao.upsert(computeMetrics(base, movements.size, alreadyCounted = s.movementsPerHour != null))
    }

    /** Metrics that depend on history (06): quality, consistency, goal. */
    private suspend fun computeMetrics(s: SessionEntity, movementCount: Int, alreadyCounted: Boolean): SessionEntity {
        val history = db.sessions().allStopped().filter { it.id != s.id && it.startMs < s.startMs }.map { it.toRecord() }
        val baselineKey = "mph:${s.deviceId}:${s.movementSource}"
        val baseline = db.baselines().get(baselineKey)
        val r = Metrics.compute(
            s.toRecord(), history, movementCount,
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
