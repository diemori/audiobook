package com.audiobook.reader.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.audiobook.reader.App
import com.audiobook.reader.MainActivity
import com.audiobook.reader.data.Book
import com.audiobook.reader.data.Chapter
import com.audiobook.reader.data.SleepSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Plays one book at a time and keeps its progress stored.
 *
 * A force-stop gives no callback, so progress is written every [SAVE_INTERVAL_MS] while playing and at once whenever
 * playback pauses, jumps, changes chapter or fails.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as App
    private val progress get() = app.progress

    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession

    private var bookId: Long? = null
    /** Resume point of each chapter in the loaded book. */
    private val positions = HashMap<Long, Long>()
    /** Lengths confirmed by the player; the scanner's may be estimates. */
    private val durations = HashMap<Long, Long>()

    private var saveJob: Job? = null
    private var loadJob: Job? = null
    private lateinit var sleep: SleepTracker
    /** Mode and remaining time of a sleep timer waiting for the next book to load. */
    private var sleepToFollow: Pair<Int, Long>? = null

    override fun onCreate() {
        super.onCreate()
        // Count real MP3 frames, so that a stored position points at the same words every time.
        val extractors = DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
        val files = ExactMp3DataSource.Factory(DefaultDataSource.Factory(this))
        player = ExoPlayer.Builder(this, DefaultMediaSourceFactory(files, extractors))
            .setAudioAttributes(
                // Speech pauses, rather than fading under, a navigation prompt.
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(SKIP_BACK_MS)
            .setSeekForwardIncrementMs(SKIP_FORWARD_MS)
            .build()
        sleep = SleepTracker(this, scope, app.sleepLog, app.sleepFiles, SleepHost())
        player.addListener(ProgressListener())

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, BookPlayer(player))
            .setCallback(SessionCallback())
            .setSessionActivity(openApp)
            .setMediaButtonPreferences(
                listOf(
                    CommandButton.Builder(CommandButton.ICON_SKIP_BACK_15)
                        .setPlayerCommand(Player.COMMAND_SEEK_BACK).setDisplayName("15초 뒤로")
                        .setSlots(CommandButton.SLOT_BACK).build(),
                    CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30)
                        .setPlayerCommand(Player.COMMAND_SEEK_FORWARD).setDisplayName("30초 앞으로")
                        .setSlots(CommandButton.SLOT_FORWARD).build(),
                )
            )
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        saveCurrent()
        sleep.release()
        scope.cancel()
        session.release()
        player.release()
        progress.flushBlocking()
        super.onDestroy()
    }

    // --- Progress ---

    private fun saveCurrent() {
        val book = bookId ?: return
        val chapter = player.currentMediaItem?.chapterId ?: return
        savePosition(chapter, player.currentPosition)
        val now = System.currentTimeMillis()
        progress.write { setCurrent(book, chapter, now) }
    }

    private fun savePosition(chapter: Long, positionMs: Long) {
        val duration = durations[chapter]
        if (duration != null && positionMs >= duration - END_TOLERANCE_MS) {
            markCompleted(chapter)
            return
        }
        // At least 1: 0 is reserved for "not being read", which lets a finished chapter be told from a replayed one.
        val position = positionMs.coerceAtLeast(1)
        positions[chapter] = position
        progress.write { setPosition(chapter, position) }
    }

    /** Listening has gone on for a while, so the way back from the last night is no longer needed. */
    private fun closeLastNight() {
        val book = bookId ?: return
        val chapter = player.currentMediaItem?.chapterId ?: return
        val position = player.currentPosition
        val now = System.currentTimeMillis()
        app.sleepLog.write { close(book, now, chapter, position) }
    }

    private fun markCompleted(chapter: Long) {
        positions[chapter] = 0
        progress.write { setCompleted(chapter) }
    }

    private inner class ProgressListener : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            saveJob?.cancel()
            saveCurrent()
            sleep.onPlayingChanged(isPlaying)
            if (isPlaying) {
                saveJob = scope.launch {
                    var saves = 0
                    while (isActive) {
                        delay(SAVE_INTERVAL_MS)
                        saveCurrent()
                        if (++saves == SAVES_UNTIL_MOVED_ON) closeLastNight()
                    }
                }
            }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            val left = old.mediaItem?.chapterId
            val entered = new.mediaItem?.chapterId
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                if (left != null) markCompleted(left)
                val resumeAt = positions[entered] ?: 0
                if (resumeAt > 0) player.seekTo(resumeAt)
            } else if (left != null && left != entered) {
                savePosition(left, old.positionMs)
            }
            if (reason != Player.DISCONTINUITY_REASON_REMOVE) saveCurrent()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                // The "until the end of this chapter" sleep timer fired; wait at the next chapter.
                player.currentMediaItem?.let { markCompleted(it.chapterId) }
                sleep.end(SleepSession.END_CHAPTER)
                val next = player.currentMediaItemIndex + 1
                if (next < player.mediaItemCount) seekToChapter(next)
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            // Emptying the player on the way to another book also reports "ended".
            if (state == Player.STATE_ENDED && player.mediaItemCount > 0) {
                player.currentMediaItem?.let { markCompleted(it.chapterId) }
                sleep.end(SleepSession.END_BOOK)
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) return
            val chapter = player.currentMediaItem?.chapterId ?: return
            val duration = player.duration
            if (duration != C.TIME_UNSET && duration > 0 && durations.put(chapter, duration) != duration) {
                progress.write { setDuration(chapter, duration) }
            }
        }

        override fun onPlaybackParametersChanged(parameters: PlaybackParameters) {
            val book = bookId ?: return
            progress.write { setSpeed(book, parameters.speed) }
        }

        override fun onPlayerError(error: PlaybackException) = saveCurrent()
    }

    // --- Opening books ---

    private class Opened(val book: Book, val chapters: List<Chapter>, val startIndex: Int) {
        val items = chapters.map { it.toMediaItem(book) }
        val startMs = chapters[startIndex].positionMs
    }

    /** Reads a book and decides where to continue. Returns null if none of its files are available. */
    private suspend fun open(book: Book, chapterId: Long?): Opened? {
        val dao = app.db.dao()
        var chapters = dao.chapters(book.id)
        if (chapters.isEmpty()) return null
        if (chapterId == null && chapters.all { it.completed && it.positionMs == 0L }) {
            progress.write { restartBook(book.id) }
            progress.flush()
            chapters = dao.chapters(book.id)
            return Opened(book, chapters, 0)
        }
        var index = chapters.indexOfFirst { it.id == (chapterId ?: book.currentChapterId) }.coerceAtLeast(0)
        val current = chapters[index]
        // Stopped exactly at the end of a chapter: continue with the next one.
        if (chapterId == null && current.completed && current.positionMs == 0L && index < chapters.lastIndex) index++
        return Opened(book, chapters, index)
    }

    private fun adopt(opened: Opened) {
        bookId = opened.book.id
        positions.clear()
        durations.clear()
        opened.chapters.forEach { positions[it.id] = it.positionMs }
        player.setPlaybackSpeed(opened.book.speed)
    }

    private fun playBook(id: Long, chapterId: Long?) {
        loadJob?.cancel()
        if (id == bookId && player.mediaItemCount > 0 && player.playbackState != Player.STATE_ENDED && player.playerError == null) {
            val index = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).chapterId == chapterId }
            if (chapterId == null || index != null) {
                if (index != null && index != player.currentMediaItemIndex) seekToChapter(index)
                player.play()
                return
            }
        }
        saveCurrent()
        player.pause()
        loadJob = scope.launch { load(id, chapterId) }
    }

    /** Lets go of the old book first, so nothing of it is recorded under the new one. */
    private fun leaveBook() {
        if (sleep.minutes != SLEEP_OFF) {
            sleepToFollow = sleep.minutes to sleep.remainingMs
            sleep.end(SleepSession.END_CANCELLED)
        }
        bookId = null
        player.clearMediaItems()
    }

    private suspend fun load(id: Long, chapterId: Long?) {
        progress.flush()
        val opened = app.db.dao().book(id)?.let { open(it, chapterId) } ?: return
        leaveBook()
        adopt(opened)
        player.setMediaItems(opened.items, opened.startIndex, opened.startMs)
        player.prepare()
        player.play()
        // The sleep function follows to the new book.
        sleepToFollow?.let { (minutes, remainingMs) -> sleep.start(minutes, id, opened.book.speed, remainingMs) }
        sleepToFollow = null
    }

    private fun seekToChapter(index: Int) {
        player.seekTo(index, positions[player.getMediaItemAt(index).chapterId] ?: 0)
    }

    // --- Sleep timer ---

    private fun setSleepTimer(minutes: Int) {
        val book = bookId
        if (minutes == SLEEP_OFF || book == null) sleep.end(SleepSession.END_CANCELLED)
        else sleep.start(minutes, book, player.playbackParameters.speed)
    }

    private inner class SleepHost : SleepTracker.Host {
        override fun place() =
            player.currentMediaItem?.let { SleepTracker.Place(it.chapterId, player.currentPosition) }

        override fun setVolume(volume: Float) { player.volume = volume }
        override fun stopForSleep() = player.pause()

        override fun onSleepChanged() {
            player.pauseAtEndOfMediaItems = sleep.minutes == SLEEP_CHAPTER_END
            val extras = Bundle()
            extras.putInt(EXTRA_SLEEP_MODE, sleep.minutes)
            extras.putLong(EXTRA_SLEEP_REMAINING, sleep.remainingMs)
            // The timer stands still while paused; 0 says so.
            extras.putLong(EXTRA_SLEEP_SINCE, if (player.isPlaying) SystemClock.elapsedRealtime() else 0)
            extras.putBoolean(EXTRA_SLEEP_ASKING, sleep.asking)
            session.setSessionExtras(extras)
        }
    }

    /** Returns to where the listener was last awake, or earlier, and forgets what played on without them. */
    private fun goBack(sessionId: Long, earlierMs: Long) {
        loadJob?.cancel()
        loadJob = scope.launch {
            app.sleepLog.flush()
            val night = app.sleepDb.dao().session(sessionId) ?: return@launch
            val book = app.db.dao().book(night.bookId) ?: return@launch
            val chapters = app.db.dao().chapters(book.id)
            val awake = chapters.indexOfFirst { it.id == night.awakeChapterId }
            if (awake < 0) return@launch
            val stopped = chapters.indexOfFirst { it.id == night.stopChapterId }
            // Each press of "earlier" goes further back than the last.
            val from = night.resumedPositionMs ?: night.awakePositionMs
            val position = ((if (earlierMs > 0) from else night.awakePositionMs) - earlierMs).coerceAtLeast(1)

            saveCurrent()
            player.pause()
            leaveBook()
            progress.write {
                for (index in awake..stopped) {
                    // Heard to the end only by a sleeper. Within one chapter an earlier completion still holds.
                    if (stopped > awake) setUnheard(chapters[index].id)
                }
                setPosition(night.awakeChapterId, position)
            }
            val now = System.currentTimeMillis()
            app.sleepLog.write {
                setOutcome(sessionId, SleepSession.OUTCOME_WENT_BACK, now, night.awakeChapterId, position)
            }
            load(book.id, night.awakeChapterId)
        }
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            if (controller.packageName == packageName) {
                builder.setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(PLAY_BOOK).add(SLEEP_TIMER).add(GO_BACK).build()
                )
            }
            return builder.build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (command) {
                PLAY_BOOK -> {
                    sleep.touched()
                    playBook(args.getLong(ARG_BOOK), args.getLong(ARG_CHAPTER).takeIf { it > 0 })
                }
                GO_BACK -> goBack(args.getLong(ARG_NIGHT), args.getLong(ARG_EARLIER))
                SLEEP_TIMER -> setSleepTimer(args.getInt(ARG_MINUTES))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** While the volume fades, a headset press means "I'm still listening", not "pause". */
        override fun onMediaButtonEvent(
            session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent,
        ): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            if (key?.action != KeyEvent.ACTION_DOWN || !sleep.asking) return false
            sleep.touched()
            return true
        }

        override fun onPlayerCommandRequest(
            session: MediaSession, controller: MediaSession.ControllerInfo, playerCommand: Int,
        ): Int {
            if (playerCommand in TOUCH_COMMANDS) sleep.touched()
            return SessionResult.RESULT_SUCCESS
        }

        /** Play was pressed on a headset or the system media card while nothing was loaded. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            progress.flush()
            val opened = app.db.dao().lastPlayedBook()?.let { open(it, null) }
                ?: throw UnsupportedOperationException("No book to resume")
            if (isForPlayback) adopt(opened)
            MediaItemsWithStartPosition(opened.items, opened.startIndex, opened.startMs)
        }
    }

    companion object {
        const val SAVE_INTERVAL_MS = 5_000L
        const val SKIP_BACK_MS = 15_000L
        const val SKIP_FORWARD_MS = 30_000L
        private const val END_TOLERANCE_MS = 500L
        /** Two minutes. */
        private const val SAVES_UNTIL_MOVED_ON = 24
        private val TOUCH_COMMANDS = setOf(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SET_SPEED_AND_PITCH,
        )

        const val SLEEP_OFF = 0
        const val SLEEP_CHAPTER_END = -1
        const val SLEEP_AUTO = -2
        const val EXTRA_SLEEP_MODE = "sleepMode"
        const val EXTRA_SLEEP_REMAINING = "sleepRemaining"
        const val EXTRA_SLEEP_SINCE = "sleepSince"
        const val EXTRA_SLEEP_ASKING = "sleepAsking"

        val PLAY_BOOK = SessionCommand("playBook", Bundle.EMPTY)
        val SLEEP_TIMER = SessionCommand("sleepTimer", Bundle.EMPTY)
        val GO_BACK = SessionCommand("goBack", Bundle.EMPTY)
        const val ARG_BOOK = "book"
        const val ARG_NIGHT = "night"
        const val ARG_EARLIER = "earlier"
        const val ARG_CHAPTER = "chapter"
        const val ARG_MINUTES = "minutes"
        const val EXTRA_BOOK_ID = "bookId"
    }
}

private val MediaItem.chapterId get() = mediaId.toLong()

private fun Chapter.toMediaItem(book: Book) = MediaItem.Builder()
    .setMediaId(id.toString())
    .setUri(uri)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(book.title)
            .setAlbumTitle(book.title)
            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
            .setExtras(Bundle().apply { putLong(PlaybackService.EXTRA_BOOK_ID, book.id) })
            .build()
    )
    .build()
