package com.audiobook.reader.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** A folder of audio files, or a single loose file in the library root. */
@Entity(tableName = "books", indices = [Index("uri", unique = true)])
data class Book(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val rootUri: String,
    val title: String,
    val currentChapterId: Long? = null,
    val speed: Float = 1f,
    val lastPlayedAt: Long = 0,
    /** Not found by the last scan. Kept so the reading position returns if the files do. */
    val missing: Boolean = false,
)

/** One audio file. Each chapter remembers its own position. */
@Entity(
    tableName = "chapters",
    indices = [Index("uri", unique = true), Index("bookId")],
    foreignKeys = [ForeignKey(Book::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class Chapter(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val uri: String,
    val title: String,
    val sortIndex: Int,
    val sizeBytes: Long,
    val modifiedAt: Long,
    /** 0 until known. */
    val durationMs: Long = 0,
    /** Where to resume. 0 means "from the start", also after the chapter was finished. */
    val positionMs: Long = 0,
    /** Heard to the end at least once; stays set while the chapter is being replayed. */
    val completed: Boolean = false,
    val missing: Boolean = false,
)

data class BookSummary(
    @Embedded val book: Book,
    val chapterCount: Int,
    val completedCount: Int,
    val totalMs: Long,
    val listenedMs: Long,
    val currentNumber: Int,
) {
    val finished get() = completedCount == chapterCount
    val started get() = listenedMs > 0 || completedCount > 0
    val progress get() = if (totalMs > 0) (listenedMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
}

@Dao
interface LibraryDao {
    @Query(
        """
        SELECT b.*, COUNT(c.id) AS chapterCount,
            SUM(c.completed) AS completedCount,
            SUM(c.durationMs) AS totalMs,
            SUM(CASE WHEN c.completed THEN c.durationMs ELSE c.positionMs END) AS listenedMs,
            SUM(c.sortIndex <= COALESCE(
                (SELECT x.sortIndex FROM chapters x WHERE x.id = b.currentChapterId), -1)) AS currentNumber
        FROM books b JOIN chapters c ON c.bookId = b.id AND c.missing = 0
        WHERE b.missing = 0
        GROUP BY b.id
        """
    )
    /** In no particular order; see [BookSort]. */
    fun library(): Flow<List<BookSummary>>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND missing = 0 ORDER BY sortIndex")
    fun chaptersFlow(bookId: Long): Flow<List<Chapter>>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND missing = 0 ORDER BY sortIndex")
    suspend fun chapters(bookId: Long): List<Chapter>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun book(id: Long): Book?

    @Query("SELECT * FROM books WHERE lastPlayedAt > 0 AND missing = 0 ORDER BY lastPlayedAt DESC LIMIT 1")
    suspend fun lastPlayedBook(): Book?

    // Progress writes are blocking on purpose: they run on one serial thread, so they cannot overtake each other.
    @Query("UPDATE chapters SET positionMs = :positionMs WHERE id = :id")
    fun setPosition(id: Long, positionMs: Long)

    @Query("UPDATE chapters SET completed = 1, positionMs = 0 WHERE id = :id")
    fun setCompleted(id: Long)

    /** Undoes what played on to a sleeper. */
    @Query("UPDATE chapters SET completed = 0, positionMs = 0 WHERE id = :id")
    fun setUnheard(id: Long)

    @Query("UPDATE books SET currentChapterId = :chapterId, lastPlayedAt = :now WHERE id = :bookId")
    fun setCurrent(bookId: Long, chapterId: Long, now: Long)

    @Query("UPDATE books SET speed = :speed WHERE id = :bookId")
    fun setSpeed(bookId: Long, speed: Float)

    @Query("UPDATE chapters SET durationMs = :durationMs WHERE id = :id")
    fun setDuration(id: Long, durationMs: Long)

    @Query("UPDATE chapters SET completed = 0, positionMs = 0 WHERE bookId = :bookId")
    fun restartBook(bookId: Long)

    // Scanning
    @Query("SELECT * FROM books WHERE rootUri = :rootUri")
    suspend fun booksInRoot(rootUri: String): List<Book>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId")
    suspend fun allChapters(bookId: Long): List<Chapter>

    @Query("SELECT * FROM chapters WHERE missing = 0 AND durationMs = 0")
    suspend fun chaptersWithoutDuration(): List<Chapter>

    @Query("UPDATE books SET missing = :missing, title = :title WHERE id = :id")
    suspend fun setBookFound(id: Long, title: String, missing: Boolean)

    @Query("UPDATE books SET missing = 1 WHERE rootUri = :rootUri")
    suspend fun hideRoot(rootUri: String)

    @Query(
        "UPDATE chapters SET title = :title, sortIndex = :sortIndex, sizeBytes = :size, modifiedAt = :modifiedAt, " +
            "durationMs = :durationMs, missing = 0 WHERE id = :id"
    )
    suspend fun setChapterFound(id: Long, title: String, sortIndex: Int, size: Long, modifiedAt: Long, durationMs: Long)

    @Query("UPDATE chapters SET missing = 1 WHERE id = :id")
    suspend fun hideChapter(id: Long)

    @Insert suspend fun insert(book: Book): Long
    @Insert suspend fun insert(chapters: List<Chapter>)
}

@Database(entities = [Book::class, Chapter::class], version = 1)
abstract class LibraryDb : RoomDatabase() {
    abstract fun dao(): LibraryDao
}
