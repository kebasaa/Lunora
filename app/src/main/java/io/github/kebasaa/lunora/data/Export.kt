package io.github.kebasaa.lunora.data

import android.content.Context
import android.net.Uri
import io.github.kebasaa.lunora.BuildConfig
import io.github.kebasaa.lunora.core.analysis.Stage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Export and import (07 §5): Lunora archive (.zip) or CSV. */
class Exporter(private val c: Context, private val db: LunoraDb, private val settings: Settings) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val clipsDir = File(c.filesDir, "clips")

    private fun n(v: Number?): JsonElement = v?.let { JsonPrimitive(it) } ?: JsonNull
    private fun s(v: String?): JsonElement = v?.let { JsonPrimitive(it) } ?: JsonNull

    private suspend fun sessionJson(e: SessionEntity, withEvents: Boolean): JsonObject {
        val dao = db.sessions()
        return buildJsonObject {
            put("id", e.id); put("startMs", e.startMs); put("endMs", n(e.endMs)); put("timeZone", e.timeZone)
            put("state", e.state); put("startMethod", e.startMethod); put("movementSource", e.movementSource)
            put("alarm", buildJsonObject {
                put("mode", e.alarmMode); put("timeMs", n(e.alarmTimeMs)); put("windowStartMs", n(e.windowStartMs))
                put("windowEndMs", n(e.windowEndMs)); put("firedAtMs", n(e.firedAtMs)); put("firedReason", s(e.firedReason))
                put("failed", e.alarmFailed)
            })
            put("analysisVersion", s(e.analysisVersion))
            put("metrics", buildJsonObject {
                put("timeInBed", e.timeInBed); put("timeAsleep", e.timeAsleep); put("latency", n(e.latency))
                put("efficiency", n(e.efficiency)); put("awakenings", n(e.awakenings)); put("sleepQuality", n(e.sleepQuality))
                put("movementsPerHour", n(e.movementsPerHour)); put("consistency", n(e.consistency)); put("consistencyState", e.consistencyState)
                put("snoreTime", n(e.snoreTime)); put("snoreTimeOther", n(e.snoreTimeOther)); put("snoreEpisodes", n(e.snoreEpisodes))
                put("coughCount", n(e.coughCount)); put("noiseMedianDb", n(e.noiseMedianDb)); put("lightMedianLux", n(e.lightMedianLux))
                put("breathingMedianBpm", n(e.breathingMedianBpm)); put("breathingTrackedRatio", n(e.breathingTrackedRatio))
                put("steps", n(e.steps)); put("flatLineMinutes", e.flatLineMinutes); put("dropoutRatio", e.dropoutRatio)
            })
            put("sqInputs", e.sqInputs?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } ?: JsonNull)
            put("weather", e.weatherJson?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } ?: JsonNull)
            put("location", e.locationJson?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } ?: JsonNull)
            put("goalStatus", e.goalStatus); put("mood", s(e.mood))
            put("noteIds", JsonArray(db.notes().noteIds(e.id).map { JsonPrimitive(it) }))
            put("calibration", buildJsonObject { put("levelOffsetDb", e.levelOffsetDb); put("calibrated", e.calibrated) })
            put("soundStats", e.soundStats?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } ?: JsonNull)
            put("deviceId", e.deviceId)
            put("stages", buildJsonArray {
                dao.segments(e.id).forEach { add(buildJsonObject { put("startMs", it.startMs); put("endMs", it.endMs); put("stage", it.stage.lowercase()) }) }
            })
            // Without events the user's corrections still go along: nothing can recreate them.
            put("events", buildJsonArray {
                (if (withEvents) dao.events(e.id) else dao.events(e.id, Repository.CORRECTIONS)).forEach { ev ->
                    add(buildJsonObject {
                        put("t", ev.timeMs); put("type", ev.type); put("v", n(ev.value))
                        put("meta", ev.meta?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } ?: JsonNull)
                    })
                }
            })
            put("soundEvents", buildJsonArray {
                dao.soundEvents(e.id).forEach {
                    add(buildJsonObject {
                        put("startMs", it.startMs); put("endMs", it.endMs); put("class", it.cls.lowercase())
                        put("confidence", it.confidence); put("score", it.score); put("detector", it.detector)
                    })
                }
            })
            put("clips", buildJsonArray {
                db.clips().forSession(e.id).forEach {
                    add(buildJsonObject {
                        put("id", it.id); put("startMs", it.startMs); put("endMs", it.endMs); put("class", it.cls.lowercase())
                        put("score", it.score); put("meanConfidence", it.meanConfidence); put("rule", it.rule)
                        put("playbackGain", it.playbackGain); put("userLabel", s(it.userLabel)); put("snorer", s(it.snorer))
                        put("audio", "clips/${e.id}/${it.audioFile}"); put("wave", "clips/${e.id}/${it.waveFile}")
                    })
                }
            })
        }
    }

    suspend fun exportArchive(out: OutputStream, includeAudio: Boolean, withEvents: Boolean = true, from: Long? = null, to: Long? = null) {
        val sessions = db.sessions().allStopped().sortedBy { it.startMs }.filter { (from == null || it.startMs >= from) && (to == null || it.startMs <= to) }
        ZipOutputStream(out.buffered()).use { z ->
            fun entry(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            entry("manifest.json", json.encodeToString(JsonObject.serializer(), buildJsonObject {
                put("format", "lunora-export"); put("formatVersion", 1); put("appVersion", BuildConfig.VERSION_NAME)
                put("createdMs", System.currentTimeMillis()); put("sessionCount", sessions.size); put("includesAudio", includeAudio)
                put("units", buildJsonObject {
                    put("time", "epoch-ms-utc"); put("duration", "s"); put("temperature", "C"); put("pressure", "kPa"); put("fractions", "0..1")
                })
            }).toByteArray())
            z.putNextEntry(ZipEntry("sessions.jsonl"))
            for (sItem in sessions) { z.write(json.encodeToString(JsonObject.serializer(), sessionJson(sItem, withEvents)).toByteArray()); z.write('\n'.code) }
            z.closeEntry()
            entry("notes.json", json.encodeToString(JsonArray.serializer(), buildJsonArray {
                db.notes().all().forEach { add(buildJsonObject { put("id", it.id); put("name", it.name); put("builtinKey", s(it.builtinKey)); put("sortOrder", it.sortOrder); put("hidden", it.hidden) }) }
            }).toByteArray())
            entry("goals.json", (settings.prefs.getString("goals", null) ?: "[]").toByteArray())
            entry("sessions.csv", csv(sessions).toByteArray())
            if (includeAudio) for (sItem in sessions) for (cl in db.clips().forSession(sItem.id)) {
                for (f in listOf(cl.audioFile, cl.waveFile)) {
                    val file = File(clipsDir, "${sItem.id}/$f")
                    if (file.exists()) entry("clips/${sItem.id}/$f", file.readBytes())
                }
            }
        }
    }

    private fun q(v: Any?): String {
        val t = v?.toString() ?: return ""
        return if (t.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + t.replace("\"", "\"\"") + "\"" else t
    }

    suspend fun csv(given: List<SessionEntity>? = null): String {
        val sessions = given ?: db.sessions().allStopped().sortedBy { it.startMs }
        val fmt = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        val notes = db.notes().all().associateBy { it.id }
        val cols = listOf(
            "start_local", "end_local", "time_zone", "sleep_quality_pct", "time_in_bed_s", "time_asleep_s", "latency_s",
            "awake_s", "light_s", "rem_s", "deep_s", "efficiency_pct", "consistency_pct", "movements_per_hour",
            "snore_s", "snore_other_s", "snore_episodes_per_h", "coughs_per_h", "noise_median_db", "light_median_lux",
            "breathing_bpm", "steps", "weather_type", "temperature_c", "pressure_kpa", "city", "alarm_mode",
            "window_start_local", "window_end_local", "woke_by", "mood", "notes", "analysis_version",
        )
        val sb = StringBuilder(cols.joinToString(",")).append("\r\n")
        for (e in sessions) {
            val zone = ZoneId.of(e.timeZone)
            fun t(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).format(fmt) }
            val st = db.sessions().segments(e.id).groupBy { it.stage }.mapValues { (_, v) -> v.sumOf { it.endMs - it.startMs } / 1000 }
            val h = e.timeInBed / 3600.0
            val weather = e.weatherJson?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
            val w = (weather?.get("morning") as? JsonObject) ?: (weather?.get("night") as? JsonObject)
            val row = listOf(
                t(e.startMs), t(e.endMs), e.timeZone, e.sleepQuality?.let { Math.round(it * 100) }, e.timeInBed, e.timeAsleep, e.latency,
                st[Stage.AWAKE.name], st[Stage.LIGHT.name] ?: st[Stage.ASLEEP.name], st[Stage.REM.name], st[Stage.DEEP.name],
                e.efficiency?.let { Math.round(it * 100) }, e.consistency?.let { Math.round(it * 100) }, e.movementsPerHour,
                e.snoreTime, e.snoreTimeOther, e.snoreEpisodes?.let { if (h > 0) "%.2f".format(java.util.Locale.ROOT, it / h) else null },
                e.coughCount?.let { "%.2f".format(java.util.Locale.ROOT, it / maxOf(1.0, h)) }, e.noiseMedianDb, e.lightMedianLux,
                e.breathingMedianBpm, e.steps, w?.get("type")?.jsonPrimitive?.content, w?.get("temperatureC")?.jsonPrimitive?.doubleOrNull,
                w?.get("pressureKPa")?.jsonPrimitive?.doubleOrNull,
                e.locationJson?.let { runCatching { json.parseToJsonElement(it).jsonObject["city"]?.jsonPrimitive?.content }.getOrNull() },
                e.alarmMode, t(e.windowStartMs), t(e.windowEndMs), e.firedReason?.lowercase(), e.mood,
                db.notes().noteIds(e.id).mapNotNull { notes[it]?.name }.joinToString(" | "), e.analysisVersion,
            )
            sb.append(row.joinToString(",") { q(it) }).append("\r\n")
        }
        return sb.toString()
    }

    data class ImportResult(val imported: Int, val skipped: Int)

    /**
     * Nights from another app's CSV (07 §5.4): summary values only (no events), start method "imported".
     * Nights that start within 5 min of an existing one are skipped. Consistency is computed; nothing else.
     */
    suspend fun importGeneric(nights: List<io.github.kebasaa.lunora.core.io.GenericCsv.Night>): ImportResult {
        val dao = db.sessions()
        val existing = dao.allStopped().map { it.startMs }.sorted()
        val zone = java.time.ZoneId.systemDefault().id
        var added = 0; var skipped = 0
        val ids = ArrayList<String>()
        for (n in nights) {
            if (existing.any { kotlin.math.abs(it - n.startMs) < 5 * 60_000 }) { skipped++; continue }
            val id = java.util.UUID.randomUUID().toString()
            dao.upsert(SessionEntity(
                id = id, startMs = n.startMs, endMs = n.endMs, timeZone = zone, state = "stopped", startMethod = "imported",
                movementSource = "imported", analysisVersion = "imported", timeInBed = ((n.endMs - n.startMs) / 1000).toInt(),
                timeAsleep = ((n.endMs - n.startMs) / 1000).toInt(), sleepQuality = n.quality?.toFloat(),
            ))
            ids += id; added++
        }
        val all = dao.allStopped().map { it.toRecord() }
        for (id in ids) {
            val s = dao.get(id) ?: continue
            val c = io.github.kebasaa.lunora.core.metrics.Metrics.consistency(s.toRecord(), all.filter { it.id != id && it.startMs < s.startMs })
            dao.upsert(s.copy(consistency = c?.toFloat()))
        }
        return ImportResult(added, skipped)
    }

    /** Import a Lunora archive, merging by session id (07 §5.4). */
    suspend fun importArchive(input: InputStream, replace: Boolean): ImportResult {
        val tmp = File(c.cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(tmp, e.name).canonicalFile
                if (!f.path.startsWith(tmp.canonicalPath + File.separator)) continue // zip-slip guard
                if (e.isDirectory) { f.mkdirs(); continue }
                f.parentFile?.mkdirs()
                f.outputStream().use { z.copyTo(it) }
            }
        }
        val manifest = json.parseToJsonElement(File(tmp, "manifest.json").readText()).jsonObject
        require(manifest["format"]?.jsonPrimitive?.content == "lunora-export") { "Not a Lunora archive" }

        // Notes by name, built-ins by key.
        val noteMap = HashMap<Long, Long>()
        File(tmp, "notes.json").takeIf { it.exists() }?.let { nf ->
            val existing = db.notes().all()
            json.parseToJsonElement(nf.readText()).jsonArray.forEach { el ->
                val o = el.jsonObject
                val oldId = o["id"]!!.jsonPrimitive.longOrNull ?: return@forEach
                val key = o["builtinKey"]?.jsonPrimitive?.takeIf { it !is JsonNull }?.contentOrNullSafe()
                val name = o["name"]!!.jsonPrimitive.content
                val match = existing.firstOrNull { (key != null && it.builtinKey == key) || (key == null && it.builtinKey == null && it.name == name) }
                noteMap[oldId] = match?.id ?: db.notes().insert(NoteEntity(name = name, builtinKey = key, sortOrder = o["sortOrder"]?.jsonPrimitive?.intOrNull ?: 99))
            }
        }
        var imported = 0; var skipped = 0
        File(tmp, "sessions.jsonl").takeIf { it.exists() }?.forEachLine { line ->
            if (line.isBlank()) return@forEachLine
            val o = json.parseToJsonElement(line).jsonObject
            val id = o["id"]!!.jsonPrimitive.content
            kotlinx.coroutines.runBlocking {
                if (db.sessions().get(id) != null) { if (!replace) { skipped++; return@runBlocking }; db.sessions().delete(id) }
                importSession(o, tmp, noteMap)
                imported++
            }
        }
        tmp.deleteRecursively()
        return ImportResult(imported, skipped)
    }

    private fun JsonPrimitive.contentOrNullSafe(): String? = if (this is JsonNull) null else content

    private suspend fun importSession(o: JsonObject, tmp: File, noteMap: Map<Long, Long>) {
        fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
        fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
        fun JsonObject.f(k: String) = (this[k] as? JsonPrimitive)?.floatOrNull
        fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
        val id = o.str("id")!!
        // The id becomes a folder name for the clips, and an archive may come from anywhere.
        require(id.matches(Regex("[A-Za-z0-9-]{1,64}"))) { "Unexpected night id" }
        val a = o["alarm"] as? JsonObject ?: JsonObject(emptyMap())
        val m = o["metrics"] as? JsonObject ?: JsonObject(emptyMap())
        val cal = o["calibration"] as? JsonObject ?: JsonObject(emptyMap())
        db.sessions().upsert(
            SessionEntity(
                id = id, startMs = o.l("startMs")!!, endMs = o.l("endMs"), timeZone = o.str("timeZone") ?: ZoneId.systemDefault().id,
                state = o.str("state") ?: "stopped", startMethod = o.str("startMethod") ?: "imported",
                movementSource = o.str("movementSource") ?: "microphone", alarmMode = a.str("mode") ?: "none", alarmTimeMs = a.l("timeMs"),
                windowStartMs = a.l("windowStartMs"), windowEndMs = a.l("windowEndMs"), firedAtMs = a.l("firedAtMs"), firedReason = a.str("firedReason"),
                analysisVersion = o.str("analysisVersion"), timeInBed = m.i("timeInBed") ?: 0, timeAsleep = m.i("timeAsleep") ?: 0,
                latency = m.i("latency"), efficiency = m.f("efficiency"), awakenings = m.i("awakenings"), sleepQuality = m.f("sleepQuality"),
                movementsPerHour = m.f("movementsPerHour"), consistency = m.f("consistency"), consistencyState = m.str("consistencyState") ?: "notComputed",
                snoreTime = m.i("snoreTime"), snoreTimeOther = m.i("snoreTimeOther"), snoreEpisodes = m.i("snoreEpisodes"), coughCount = m.i("coughCount"),
                noiseMedianDb = m.f("noiseMedianDb"), lightMedianLux = m.f("lightMedianLux"), breathingMedianBpm = m.f("breathingMedianBpm"),
                breathingTrackedRatio = m.f("breathingTrackedRatio"), steps = m.i("steps"), flatLineMinutes = m.i("flatLineMinutes") ?: 0,
                dropoutRatio = m.f("dropoutRatio") ?: 0f, goalStatus = o.str("goalStatus") ?: "none", mood = o.str("mood"),
                levelOffsetDb = cal.f("levelOffsetDb") ?: 7.19f, calibrated = (cal["calibrated"] as? JsonPrimitive)?.booleanOrNull ?: false,
                deviceId = o.str("deviceId") ?: "imported",
                sqInputs = o["sqInputs"]?.takeIf { it !is JsonNull }?.toString(), weatherJson = o["weather"]?.takeIf { it !is JsonNull }?.toString(),
                locationJson = o["location"]?.takeIf { it !is JsonNull }?.toString(), soundStats = o["soundStats"]?.takeIf { it !is JsonNull }?.toString(),
            ),
        )
        (o["stages"] as? JsonArray)?.map { it.jsonObject }?.let { st ->
            db.sessions().insertSegments(st.map { StageSegmentEntity(0, id, it.l("startMs")!!, it.l("endMs")!!, it.str("stage")!!.uppercase()) })
        }
        (o["events"] as? JsonArray)?.map { it.jsonObject }?.let { ev ->
            db.sessions().insertEvents(ev.map { EventEntity(0, id, it.l("t")!!, it.str("type")!!, it.f("v"), it["meta"]?.takeIf { m2 -> m2 !is JsonNull }?.toString()) })
        }
        (o["soundEvents"] as? JsonArray)?.map { it.jsonObject }?.let { se ->
            db.sessions().insertSoundEvents(se.map {
                SoundEventEntity(0, id, it.l("startMs")!!, it.l("endMs")!!, it.str("class")!!.uppercase(), it.f("confidence") ?: 0f, it.f("score") ?: 0f, it.str("detector") ?: "dsp")
            })
        }
        (o["noteIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.longOrNull?.let(noteMap::get) }?.let { ids ->
            db.notes().link(ids.map { SessionNoteEntity(id, it) })
        }
        (o["clips"] as? JsonArray)?.map { it.jsonObject }?.forEach { cl ->
            val audio = cl.str("audio") ?: return@forEach
            val wave = cl.str("wave") ?: return@forEach
            val src = File(tmp, audio)
            if (!src.exists() || ".." in audio.split('/') || ".." in wave.split('/')) return@forEach
            val dir = File(clipsDir, id).apply { mkdirs() }
            src.copyTo(File(dir, src.name), overwrite = true)
            File(tmp, wave).takeIf { it.exists() }?.copyTo(File(dir, File(wave).name), overwrite = true)
            db.clips().upsert(
                ClipEntity(cl.str("id")!!, id, cl.l("startMs")!!, cl.l("endMs")!!, cl.str("class")!!.uppercase(), cl.f("score") ?: 0f,
                    cl.f("meanConfidence") ?: 0f, cl.str("rule") ?: "threshold", cl.f("playbackGain") ?: 1f, src.name, File(wave).name,
                    cl.str("userLabel"), cl.str("snorer")),
            )
        }
    }

    fun shareUri(uri: Uri) = uri
}
