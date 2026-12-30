package com.audiobook.reader.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * One use of the sleep timer. Kept apart from the library, and out of cloud backup, because it describes the
 * listener rather than the books.
 *
 * What can be trusted when learning from it: answering a fade ([SleepEvent.ANSWERED]) proves the listener was awake;
 * no answer, followed by stillness in the samples taken after the stop, suggests sleep. Where they chose to resume
 * ([outcome]) is only a hint, since nobody remembers clearly where they drifted off.
 */
@Entity(tableName = "sessions", indices = [Index("bookId")])
data class SleepSession(
    /** Wall clock at the start; also identifies the session. */
    @PrimaryKey val startedAt: Long,
    val bookId: Long,
    val mode: Int,
    val speed: Float,
    /** Last sign of being awake. */
    val awakeAt: Long,
    val awakeChapterId: Long,
    val awakePositionMs: Long,
    val stoppedAt: Long? = null,
    val stopChapterId: Long? = null,
    val stopPositionMs: Long? = null,
    /** One of the END_ values; null if the app died meanwhile. */
    val endReason: String? = null,
    /** What the listener did next; null until known. */
    val outcome: String? = null,
    val resumedAt: Long? = null,
    val resumedChapterId: Long? = null,
    val resumedPositionMs: Long? = null,
    /** Listening has moved on, so the way back is no longer offered. */
    val closed: Boolean = false,
) {
    companion object {
        const val END_ASLEEP = "ASLEEP"
        const val END_TIMER = "TIMER"
        const val END_CHAPTER = "CHAPTER"
        const val END_BOOK = "BOOK"
        const val END_CANCELLED = "CANCELLED"

        const val OUTCOME_WENT_BACK = "WENT_BACK"
        // CONTINUED is set by [SleepDao.close].
    }
}

/** Movement over a few seconds, in m/s² with gravity removed. */
@Entity(
    tableName = "samples", primaryKeys = ["sessionId", "at"],
    foreignKeys = [ForeignKey(SleepSession::class, ["startedAt"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
)
data class SleepSample(
    val sessionId: Long,
    val at: Long,
    val readings: Int,
    val meanMotion: Float,
    val maxMotion: Float,
    /** Direction of gravity: how the phone lies. */
    val gravityX: Float,
    val gravityY: Float,
    val gravityZ: Float,
    val chapterId: Long,
    val positionMs: Long,
    val playing: Boolean,
    val volume: Float,
    val screenOn: Boolean,
)

@Entity(
    tableName = "events", indices = [Index("sessionId")],
    foreignKeys = [ForeignKey(SleepSession::class, ["startedAt"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
)
data class SleepEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val at: Long,
    val type: String,
) {
    companion object {
        const val FADING = "FADING"
        const val ANSWERED = "ANSWERED"
        const val TOUCHED = "TOUCHED"
        const val PLAYING = "PLAYING"
        const val PAUSED = "PAUSED"
        const val STOPPED = "STOPPED"
        /** sound.aac begins here. */
        const val SOUND = "SOUND"
    }
}

/** How many nights are stored, and from when to when. */
data class SleepSpan(val count: Int, val firstAt: Long, val lastAt: Long)

@Dao
interface SleepDao {
    @Insert fun insert(session: SleepSession)
    @Insert fun insert(samples: List<SleepSample>)
    @Insert fun insert(event: SleepEvent)

    @Query("UPDATE sessions SET awakeAt = :at, awakeChapterId = :chapterId, awakePositionMs = :positionMs WHERE startedAt = :id")
    fun setAwake(id: Long, at: Long, chapterId: Long, positionMs: Long)

    @Query(
        "UPDATE sessions SET stoppedAt = :at, stopChapterId = :chapterId, stopPositionMs = :positionMs, endReason = :reason " +
            "WHERE startedAt = :id"
    )
    fun setStopped(id: Long, at: Long, chapterId: Long, positionMs: Long, reason: String)

    @Query(
        "UPDATE sessions SET outcome = :outcome, resumedAt = :at, resumedChapterId = :chapterId, resumedPositionMs = :positionMs " +
            "WHERE startedAt = :id"
    )
    fun setOutcome(id: Long, outcome: String, at: Long, chapterId: Long, positionMs: Long)

    @Query(
        "UPDATE sessions SET closed = 1, outcome = COALESCE(outcome, 'CONTINUED'), resumedAt = COALESCE(resumedAt, :at), " +
            "resumedChapterId = COALESCE(resumedChapterId, :chapterId), resumedPositionMs = COALESCE(resumedPositionMs, :positionMs) " +
            "WHERE bookId = :bookId AND closed = 0 AND endReason IS NOT NULL"
    )
    fun close(bookId: Long, at: Long, chapterId: Long, positionMs: Long)

    /** The night whose way back is still worth offering. */
    @Query(
        "SELECT * FROM sessions WHERE bookId = :bookId AND closed = 0 AND endReason IS NOT NULL " +
            "AND endReason != 'CANCELLED' ORDER BY startedAt DESC LIMIT 1"
    )
    fun lastStop(bookId: Long): Flow<SleepSession?>

    @Query("SELECT * FROM sessions WHERE startedAt = :id")
    suspend fun session(id: Long): SleepSession?

    @Query("SELECT COUNT(*) AS count, COALESCE(MIN(startedAt), 0) AS firstAt, COALESCE(MAX(COALESCE(stoppedAt, startedAt)), 0) AS lastAt FROM sessions")
    fun span(): Flow<SleepSpan>

    @Query("SELECT * FROM sessions ORDER BY startedAt")
    suspend fun sessions(): List<SleepSession>

    @Query("SELECT * FROM samples WHERE sessionId = :id ORDER BY at")
    suspend fun samples(id: Long): List<SleepSample>

    @Query("SELECT * FROM events WHERE sessionId = :id ORDER BY id")
    suspend fun events(id: Long): List<SleepEvent>

    @Query("DELETE FROM sessions")
    suspend fun deleteAll()
}

@Database(entities = [SleepSession::class, SleepSample::class, SleepEvent::class], version = 1)
abstract class SleepDb : RoomDatabase() {
    abstract fun dao(): SleepDao
}
