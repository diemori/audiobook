package com.audiobook.reader.ui

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.audiobook.reader.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture

/** What is playing now. */
data class NowPlaying(
    val bookId: Long,
    val chapterId: Long,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float,
    val loading: Boolean,
    val error: Boolean,
)

/** [mode] is one of the service's SLEEP_ values or minutes. [asking]: fading out unless the listener reacts. */
data class Sleep(val mode: Int, val remainingMs: Long, val asking: Boolean)

class PlayerConnection(private val context: Context) {
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    var now by mutableStateOf<NowPlaying?>(null)
        private set
    var sleep by mutableStateOf<Sleep?>(null)
        private set

    fun connect() {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()
                override fun onDisconnected(controller: MediaController) {
                    this@PlayerConnection.controller = null
                    now = null
                    sleep = null
                }
            })
            .buildAsync().also { pending ->
                pending.addListener({
                    if (pending.isCancelled) return@addListener
                    controller = runCatching { pending.get() }.getOrNull()?.apply {
                        addListener(object : Player.Listener {
                            override fun onEvents(player: Player, events: Player.Events) = refresh()
                        })
                    }
                    refresh()
                }, ContextCompat.getMainExecutor(context))
            }
    }

    fun disconnect() {
        future?.let(MediaController::releaseFuture)
        future = null
        controller = null
    }

    fun refresh() {
        val player = controller ?: return
        val item = player.currentMediaItem
        now = item?.mediaMetadata?.extras?.getLong(PlaybackService.EXTRA_BOOK_ID)?.let { book ->
            NowPlaying(
                bookId = book,
                chapterId = item.mediaId.toLong(),
                isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null,
                positionMs = player.currentPosition,
                durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0,
                speed = player.playbackParameters.speed,
                loading = player.playbackState == Player.STATE_BUFFERING,
                error = player.playerError != null,
            )
        }
        val extras = player.sessionExtras
        val mode = extras.getInt(PlaybackService.EXTRA_SLEEP_MODE)
        val since = extras.getLong(PlaybackService.EXTRA_SLEEP_SINCE)
        val passed = if (since > 0) SystemClock.elapsedRealtime() - since else 0
        sleep = if (mode == PlaybackService.SLEEP_OFF) null else Sleep(
            mode,
            (extras.getLong(PlaybackService.EXTRA_SLEEP_REMAINING) - passed).coerceAtLeast(0),
            extras.getBoolean(PlaybackService.EXTRA_SLEEP_ASKING),
        )
    }

    /** Continues the book, or one of its chapters, from where it was left. */
    fun play(bookId: Long, chapterId: Long? = null) {
        val args = Bundle()
        args.putLong(PlaybackService.ARG_BOOK, bookId)
        if (chapterId != null) args.putLong(PlaybackService.ARG_CHAPTER, chapterId)
        controller?.sendCustomCommand(PlaybackService.PLAY_BOOK, args)
    }

    fun goBack(night: Long, earlierMs: Long) {
        val args = Bundle()
        args.putLong(PlaybackService.ARG_NIGHT, night)
        args.putLong(PlaybackService.ARG_EARLIER, earlierMs)
        controller?.sendCustomCommand(PlaybackService.GO_BACK, args)
    }

    fun pause() { controller?.pause() }
    fun skipBack() { controller?.seekBack() }
    fun skipForward() { controller?.seekForward() }
    fun seekTo(positionMs: Long) { controller?.seekTo(positionMs) }
    fun setSpeed(speed: Float) { controller?.setPlaybackSpeed(speed) }

    fun setSleep(minutes: Int) {
        val args = Bundle()
        args.putInt(PlaybackService.ARG_MINUTES, minutes)
        controller?.sendCustomCommand(PlaybackService.SLEEP_TIMER, args)
    }
}
