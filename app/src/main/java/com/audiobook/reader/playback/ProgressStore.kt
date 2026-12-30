package com.audiobook.reader.playback

import com.audiobook.reader.data.LibraryDao
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** Writes reading progress in order, one at a time, away from the main thread. */
class ProgressStore(private val dao: LibraryDao) {
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()

    fun write(block: LibraryDao.() -> Unit) {
        executor.execute { dao.block() }
    }

    /** Suspends until every write queued so far is stored. */
    suspend fun flush() = withContext(dispatcher) {}

    /** Blocks briefly; for the last moments of a service. */
    fun flushBlocking() {
        runCatching { executor.submit {}.get(2, TimeUnit.SECONDS) }
    }
}
