package com.audiobook.reader.data

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.core.net.toUri
import androidx.room.withTransaction
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Finds books in the folders the user granted. Source files are only ever read. */
class Library(private val context: Context, private val db: LibraryDb) {
    private val dao = db.dao()
    private val resolver = context.contentResolver
    private val scanLock = Mutex()

    val scanning = MutableStateFlow(false)
    val roots = MutableStateFlow(grantedRoots())
    val message = MutableStateFlow<String?>(null)

    private fun grantedRoots(): List<Uri> =
        resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }

    suspend fun addRoot(uri: Uri) {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        roots.value = grantedRoots()
        scan()
    }

    /** Hides the folder's books. Their positions stay stored and return if the folder is added again. */
    suspend fun removeRoot(uri: Uri) {
        resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        roots.value = grantedRoots()
        dao.hideRoot(uri.toString())
    }

    suspend fun scan() = scanLock.withLock {
        scanning.value = true
        try {
            withContext(Dispatchers.IO) {
                for (root in roots.value) {
                    try {
                        val found = findBooks(root)
                        db.withTransaction { store(root.toString(), found) }
                    } catch (e: Exception) {
                        // Storage may just be unplugged: leave what we know about this folder untouched.
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        Log.w(TAG, "Cannot scan $root", e)
                        message.value = "폴더를 읽을 수 없습니다: ${rootName(root)}"
                    }
                }
                readDetails()
            }
        } finally {
            scanning.value = false
        }
    }

    private class Entry(val uri: Uri, val docId: String, val name: String, val mime: String, val size: Long, val modified: Long) {
        val isDir get() = mime == Document.MIME_TYPE_DIR
        val extension get() = name.substringAfterLast('.', "").lowercase()
        val isAudio get() = !isDir && !name.startsWith(".") && (mime.startsWith("audio/") && extension !in PLAYLISTS || extension in AUDIO)
        val baseName get() = name.substringBeforeLast('.')
    }

    private class FoundChapter(val path: String, val entry: Entry) {
        val title get() = path.replace("/", " · ")
    }
    private class FoundBook(val uri: String, val title: String, val chapters: List<FoundChapter>)

    private fun list(root: Uri, docId: String): List<Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, docId)
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = resolver.query(children, columns, null, null, null) ?: throw IOException("No listing for $docId")
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    val id = it.getString(0)
                    add(
                        Entry(
                            DocumentsContract.buildDocumentUriUsingTree(root, id), id,
                            it.getString(1) ?: id, it.getString(2) ?: "", it.getLong(3), it.getLong(4),
                        )
                    )
                }
            }
        }
    }

    private fun findBooks(root: Uri): List<FoundBook> =
        list(root, DocumentsContract.getTreeDocumentId(root)).mapNotNull { entry ->
            when {
                entry.isDir && !entry.name.startsWith(".") -> {
                    val chapters = collect(root, entry, "").sortedWith(compareBy(NaturalOrder) { it.path })
                    if (chapters.isEmpty()) null else FoundBook(entry.uri.toString(), entry.name, chapters)
                }
                entry.isAudio -> FoundBook(entry.uri.toString(), entry.baseName, listOf(FoundChapter(entry.baseName, entry)))
                else -> null
            }
        }

    /** Subfolders such as "CD1", "CD2" belong to the same book. */
    private fun collect(root: Uri, dir: Entry, prefix: String): List<FoundChapter> =
        list(root, dir.docId).flatMap { entry ->
            when {
                entry.isDir && !entry.name.startsWith(".") -> collect(root, entry, "$prefix${entry.name}/")
                entry.isAudio -> listOf(FoundChapter(prefix + entry.baseName, entry))
                else -> emptyList()
            }
        }

    private suspend fun store(rootUri: String, found: List<FoundBook>) {
        val known = dao.booksInRoot(rootUri).associateBy { it.uri }
        // Last title first: "recently added" lists the newest id first, so books found together read 1, 2, 3.
        for (book in found.sortedWith(compareBy(NaturalOrder.reversed()) { it.title })) {
            val bookId = known[book.uri]?.id ?: dao.insert(Book(uri = book.uri, rootUri = rootUri, title = book.title))
            dao.setBookFound(bookId, book.title, missing = false)
            val knownChapters = dao.allChapters(bookId).associateBy { it.uri }
            val added = mutableListOf<Chapter>()
            book.chapters.forEachIndexed { index, chapter ->
                val file = chapter.entry
                val old = knownChapters[file.uri.toString()]
                if (old == null) {
                    added += Chapter(
                        bookId = bookId, uri = file.uri.toString(), title = chapter.title,
                        sortIndex = index, sizeBytes = file.size, modifiedAt = file.modified,
                    )
                } else {
                    val changed = old.sizeBytes != file.size || old.modifiedAt != file.modified
                    dao.setChapterFound(
                        old.id, chapter.title, index, file.size, file.modified, if (changed) 0 else old.durationMs,
                    )
                }
            }
            dao.insert(added)
            val present = book.chapters.mapTo(HashSet()) { it.entry.uri.toString() }
            knownChapters.values.filter { it.uri !in present }.forEach { dao.hideChapter(it.id) }
        }
        val present = found.mapTo(HashSet()) { it.uri }
        known.values.filter { it.uri !in present }.forEach { dao.setBookFound(it.id, it.title, missing = true) }
    }

    /** Fills in lengths and covers after the books are already visible, since opening every file is slow. */
    private suspend fun readDetails() {
        for (chapter in dao.chaptersWithoutDuration()) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, chapter.uri.toUri())
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                if (duration > 0) dao.setDuration(chapter.id, duration)
                val cover = coverFile(chapter.bookId)
                if (!cover.exists()) retriever.embeddedPicture?.let { saveCover(cover, it) }
            } catch (e: Exception) {
                Log.w(TAG, "Cannot read ${chapter.title}", e)
            } finally {
                retriever.release()
            }
        }
    }

    private fun saveCover(file: File, bytes: ByteArray) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    fun coverFile(bookId: Long) = File(context.filesDir, "covers/$bookId")

    fun rootName(uri: Uri): String =
        DocumentsContract.getTreeDocumentId(uri).substringAfter(':').ifEmpty { "저장소 전체" }

    private companion object {
        const val TAG = "Library"
        val AUDIO = setOf("mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "flac", "wav", "mka")
        val PLAYLISTS = setOf("m3u", "m3u8", "pls")
    }
}
