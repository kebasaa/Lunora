package io.github.kebasaa.lunora.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "session", indices = [Index("startMs")])
data class SessionEntity(
    @PrimaryKey val id: String,
    val startMs: Long,
    val endMs: Long? = null,
    val timeZone: String,
    val state: String = "running",
    val startMethod: String = "button",
    val movementSource: String = "microphone",
    val alarmMode: String = "none",
    val alarmTimeMs: Long? = null,
    val windowStartMs: Long? = null,
    val windowEndMs: Long? = null,
    val firedAtMs: Long? = null,
    val firedReason: String? = null,
    val alarmFailed: Boolean = false,
    val analysisVersion: String? = null,
    val timeInBed: Int = 0,
    val timeAsleep: Int = 0,
    val latency: Int? = null,
    val efficiency: Float? = null,
    val awakenings: Int? = null,
    val sleepQuality: Float? = null,
    val sqInputs: String? = null,
    val movementsPerHour: Float? = null,
    val consistency: Float? = null,
    val consistencyState: String = "notComputed",
    val snoreTime: Int? = null,
    val snoreTimeOther: Int? = null,
    val snoreEpisodes: Int? = null,
    val coughCount: Int? = null,
    val noiseMedianDb: Float? = null,
    val lightMedianLux: Float? = null,
    val breathingMedianBpm: Float? = null,
    val breathingTrackedRatio: Float? = null,
    /** From Health Connect, up to 0.2. No longer filled, kept for older nights and exports. */
    val steps: Int? = null,
    val weatherJson: String? = null,
    val locationJson: String? = null,
    val goalStatus: String = "none",
    val mood: String? = null,
    val levelOffsetDb: Float = 7.19f,
    val calibrated: Boolean = false,
    val flatLineMinutes: Int = 0,
    val dropoutRatio: Float = 0f,
    val audioSource: String? = null,
    val snoreDetection: Boolean = true,
    val deviceId: String = "",
    val soundStats: String? = null,
    /** Unused since 0.3. Kept, so that the database stays the same. */
    val healthConnectId: String? = null,
    val createdMs: Long = System.currentTimeMillis(),
    val updatedMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "event",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId", "timeMs")],
)
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val timeMs: Long,
    val type: String,
    val value: Float? = null,
    val meta: String? = null,
)

@Entity(
    tableName = "stage_segment",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class StageSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val startMs: Long,
    val endMs: Long,
    val stage: String,
)

@Entity(
    tableName = "sound_event",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class SoundEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val startMs: Long,
    val endMs: Long,
    @ColumnInfo(name = "class") val cls: String,
    val confidence: Float,
    val score: Float,
    val detector: String,
)

@Entity(
    tableName = "clip",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class ClipEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val startMs: Long,
    val endMs: Long,
    @ColumnInfo(name = "class") val cls: String,
    val score: Float,
    val meanConfidence: Float,
    val rule: String,
    val playbackGain: Float,
    val audioFile: String,
    val waveFile: String,
    val userLabel: String? = null,
    val snorer: String? = null,
)

@Entity(tableName = "note")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val builtinKey: String? = null,
    val sortOrder: Int = 0,
    val hidden: Boolean = false,
)

@Entity(
    tableName = "session_note",
    primaryKeys = ["sessionId", "noteId"],
    foreignKeys = [
        ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(NoteEntity::class, ["id"], ["noteId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("noteId")],
)
data class SessionNoteEntity(val sessionId: String, val noteId: Long)

@Entity(tableName = "baseline")
data class BaselineEntity(@PrimaryKey val key: String, val n: Int, val mean: Double, val m2: Double)

@Dao
interface SessionDao {
    @Upsert suspend fun upsert(s: SessionEntity)
    @Query("SELECT * FROM session WHERE id = :id") suspend fun get(id: String): SessionEntity?
    @Query("SELECT * FROM session WHERE id = :id") fun observe(id: String): Flow<SessionEntity?>
    @Query("SELECT * FROM session WHERE state != 'running' ORDER BY startMs DESC") fun observeStopped(): Flow<List<SessionEntity>>
    @Query("SELECT * FROM session WHERE state != 'running' ORDER BY startMs DESC") suspend fun allStopped(): List<SessionEntity>
    @Query("SELECT * FROM session WHERE state != 'running' AND startMs >= :from ORDER BY startMs") suspend fun stoppedSince(from: Long): List<SessionEntity>
    @Query("SELECT * FROM session WHERE state = 'running' LIMIT 1") suspend fun running(): SessionEntity?
    @Query("DELETE FROM session WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM session") suspend fun deleteAll()

    @Insert suspend fun insertEvents(e: List<EventEntity>)
    @Query("SELECT * FROM event WHERE sessionId = :id ORDER BY timeMs") suspend fun events(id: String): List<EventEntity>
    @Query("SELECT * FROM event WHERE sessionId = :id AND type IN (:types) ORDER BY timeMs") suspend fun events(id: String, types: List<String>): List<EventEntity>

    @Query("DELETE FROM event WHERE id = :eventId") suspend fun deleteEvent(eventId: Long)

    @Query("DELETE FROM stage_segment WHERE sessionId = :id") suspend fun clearSegments(id: String)
    @Insert suspend fun insertSegments(s: List<StageSegmentEntity>)
    @Query("SELECT * FROM stage_segment WHERE sessionId = :id ORDER BY startMs") suspend fun segments(id: String): List<StageSegmentEntity>

    @Transaction
    suspend fun replaceSegments(id: String, s: List<StageSegmentEntity>) { clearSegments(id); insertSegments(s) }

    @Insert suspend fun insertSoundEvents(e: List<SoundEventEntity>)
    @Query("SELECT * FROM sound_event WHERE sessionId = :id ORDER BY startMs") suspend fun soundEvents(id: String): List<SoundEventEntity>
}

@Dao
interface ClipDao {
    @Upsert suspend fun upsert(c: ClipEntity)
    @Delete suspend fun delete(c: ClipEntity)
    @Query("SELECT * FROM clip WHERE sessionId = :id ORDER BY startMs") fun observeForSession(id: String): Flow<List<ClipEntity>>
    @Query("SELECT * FROM clip ORDER BY startMs DESC") fun observeAll(): Flow<List<ClipEntity>>
    @Query("SELECT * FROM clip ORDER BY startMs DESC") suspend fun all(): List<ClipEntity>
    @Query("SELECT * FROM clip WHERE sessionId = :id") suspend fun forSession(id: String): List<ClipEntity>
    @Query("DELETE FROM clip WHERE sessionId = :id") suspend fun deleteForSession(id: String)
    @Query("DELETE FROM clip") suspend fun deleteAll()
    @Query("SELECT DISTINCT sessionId FROM clip") suspend fun sessionsWithClips(): List<String>
}

@Dao
interface NoteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(n: NoteEntity): Long
    @Upsert suspend fun upsert(n: NoteEntity)
    @Query("SELECT * FROM note ORDER BY sortOrder, id") fun observeAll(): Flow<List<NoteEntity>>
    @Query("SELECT * FROM note ORDER BY sortOrder, id") suspend fun all(): List<NoteEntity>
    @Query("SELECT COUNT(*) FROM note") suspend fun count(): Int
    @Query("DELETE FROM note WHERE id = :id AND builtinKey IS NULL") suspend fun deleteCustom(id: Long)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun link(l: List<SessionNoteEntity>)
    @Query("DELETE FROM session_note WHERE sessionId = :sid") suspend fun unlinkAll(sid: String)
    @Query("SELECT noteId FROM session_note WHERE sessionId = :sid") suspend fun noteIds(sid: String): List<Long>
    @Query("SELECT * FROM session_note") suspend fun allLinks(): List<SessionNoteEntity>
    @Query("SELECT noteId FROM session_note WHERE sessionId = :sid") fun observeNoteIds(sid: String): Flow<List<Long>>
}

@Dao
interface BaselineDao {
    @Upsert suspend fun upsert(b: BaselineEntity)
    @Query("SELECT * FROM baseline WHERE `key` = :key") suspend fun get(key: String): BaselineEntity?
    @Query("DELETE FROM baseline") suspend fun deleteAll()
}

@Database(
    entities = [
        SessionEntity::class, EventEntity::class, StageSegmentEntity::class, SoundEventEntity::class,
        ClipEntity::class, NoteEntity::class, SessionNoteEntity::class, BaselineEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class LunoraDb : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun clips(): ClipDao
    abstract fun notes(): NoteDao
    abstract fun baselines(): BaselineDao

    companion object {
        fun create(context: Context): LunoraDb =
            Room.databaseBuilder(context, LunoraDb::class.java, "lunora.db").build()
    }
}
