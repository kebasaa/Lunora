package io.github.kebasaa.lunora.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.core.analysis.Stage
import java.time.Instant
import java.time.ZoneId

/** Health Connect (07 §4): write nights with stages, read steps. Everything is opt-in. */
class HealthSync(private val c: Context) {
    private val app get() = c.applicationContext as LunoraApp

    companion object {
        val PERMISSIONS = setOf(
            HealthPermission.getWritePermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(StepsRecord::class),
        )
        fun available(c: Context) = HealthConnectClient.getSdkStatus(c) == HealthConnectClient.SDK_AVAILABLE
    }

    private fun client(): HealthConnectClient? =
        if (app.settings.healthConnect && available(c)) runCatching { HealthConnectClient.getOrCreate(c) }.getOrNull() else null

    suspend fun granted(): Boolean = client()?.permissionController?.getGrantedPermissions()?.containsAll(PERMISSIONS) == true

    suspend fun writeSession(id: String) {
        val client = client() ?: return
        if (!granted()) return
        val s = app.db.sessions().get(id) ?: return
        val end = s.endMs ?: return
        val zone = ZoneId.of(s.timeZone)
        val start = Instant.ofEpochMilli(s.startMs)
        val stop = Instant.ofEpochMilli(end)
        val stages = app.db.sessions().segments(id).map {
            SleepSessionRecord.Stage(
                Instant.ofEpochMilli(it.startMs), Instant.ofEpochMilli(it.endMs),
                when (Stage.valueOf(it.stage)) {
                    Stage.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
                    Stage.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
                    Stage.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
                    Stage.REM -> SleepSessionRecord.STAGE_TYPE_REM
                    Stage.ASLEEP -> SleepSessionRecord.STAGE_TYPE_SLEEPING
                },
            )
        }
        val record = SleepSessionRecord(
            startTime = start, startZoneOffset = zone.rules.getOffset(start),
            endTime = stop, endZoneOffset = zone.rules.getOffset(stop),
            title = "Lunora", stages = stages,
            metadata = Metadata(
                clientRecordId = "lunora-$id", clientRecordVersion = s.updatedMs,
                recordingMethod = Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED,
            ),
        )
        runCatching { client.insertRecords(listOf(record)) }
        val steps = readSteps(s.startMs)
        // Read again: the mood or notes may have been set while Health Connect was busy.
        if (steps != null) app.db.sessions().get(id)?.let { app.db.sessions().upsert(it.copy(steps = steps, healthConnectId = id)) }
    }

    /** Steps between the previous session's end (or the night's midnight) and this start (06 §7.4). */
    suspend fun readSteps(startMs: Long): Int? {
        val client = client() ?: return null
        if (!granted()) return null
        val prev = app.db.sessions().allStopped().filter { (it.endMs ?: 0) < startMs }.maxOfOrNull { it.endMs ?: 0 }
        val midnight = Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault()).toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant()
        val from = maxOf(prev?.let(Instant::ofEpochMilli) ?: midnight, midnight.minusSeconds(86_400))
        val to = minOf(Instant.ofEpochMilli(startMs), Instant.now().minusSeconds(60))
        if (!to.isAfter(from)) return null
        return runCatching {
            client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(from, to)))[StepsRecord.COUNT_TOTAL]?.toInt()
        }.getOrNull()
    }

    suspend fun deleteSession(id: String) {
        val client = client() ?: return
        runCatching { client.deleteRecords(SleepSessionRecord::class, emptyList(), listOf("lunora-$id")) }
    }

    suspend fun deleteAll() {
        val client = client() ?: return
        runCatching { client.deleteRecords(SleepSessionRecord::class, TimeRangeFilter.after(Instant.EPOCH)) }
    }

    suspend fun backfill() {
        app.db.sessions().allStopped().forEach { writeSession(it.id) }
    }
}
