package com.audiobook.reader.playback

/**
 * Decides when to fade out and stop. Knows nothing of sensors or players, only of time and what it is told.
 *
 * Stillness alone cannot tell sleep from quiet listening, so in [Mode.AUTO] the fade is a question: any movement or
 * button press during it means "still awake" and playback carries on.
 */
class SleepDetector(
    private val mode: Mode,
    timerMs: Long = 0,
    private val stillLimitMs: Long = STILL_LIMIT_MS,
) {
    enum class Mode { AUTO, TIMER, CHAPTER_END }
    enum class Step { GO_ON, STOP, EXPIRED }

    var remainingMs = timerMs
        private set
    private var stillMs = 0L
    private var untouchedMs = 0L
    private var pausedMs = 0L
    private var askingMs: Long? = null
    private var onlyTouchCounts = false

    /** Waiting for a sign of being awake. */
    val asking get() = askingMs != null
    val fading get() = asking || mode == Mode.TIMER && remainingMs < FADE_MS

    val volume: Float
        get() {
            val left = when (mode) {
                Mode.AUTO -> askingMs?.let { FADE_MS - it } ?: FADE_MS
                Mode.TIMER -> remainingMs
                Mode.CHAPTER_END -> FADE_MS
            }
            val share = (left.toFloat() / FADE_MS).coerceIn(0f, 1f)
            return share * share // Hearing is not linear; this sounds even.
        }

    /** Time passed. The timers only run while the book is [playing]. */
    fun advance(ms: Long, playing: Boolean): Step {
        if (!playing) {
            pausedMs += ms
            // Otherwise last night's setting would stop the book during breakfast.
            return if (pausedMs >= PAUSE_LIMIT_MS) Step.EXPIRED else Step.GO_ON
        }
        pausedMs = 0
        when (mode) {
            Mode.CHAPTER_END -> Unit
            Mode.TIMER -> {
                remainingMs -= ms
                if (remainingMs <= 0) return Step.STOP
            }
            Mode.AUTO -> {
                stillMs += ms
                untouchedMs += ms
                val asked = askingMs
                if (asked != null) {
                    askingMs = asked + ms
                    if (asked + ms >= FADE_MS) return Step.STOP
                } else if (untouchedMs >= UNTOUCHED_LIMIT_MS || stillMs >= stillLimitMs) {
                    // A restless sleeper would keep the book going all night, so at some point only a touch counts.
                    onlyTouchCounts = untouchedMs >= UNTOUCHED_LIMIT_MS
                    askingMs = 0
                }
            }
        }
        return Step.GO_ON
    }

    /** The phone moved. Returns whether that counts as being awake. */
    fun moved(strength: Float): Boolean {
        if (strength < if (asking) ANSWER_STRENGTH else MOVE_STRENGTH) return false
        if (asking && onlyTouchCounts) return false
        stillMs = 0
        askingMs = null
        return true
    }

    /** A button was pressed. */
    fun touched() {
        stillMs = 0
        untouchedMs = 0
        askingMs = null
        onlyTouchCounts = false
    }

    companion object {
        const val FADE_MS = 30_000L
        const val STILL_LIMIT_MS = 10 * 60_000L
        const val UNTOUCHED_LIMIT_MS = 2 * 60 * 60_000L
        const val PAUSE_LIMIT_MS = 30 * 60_000L

        // m/s². First guesses for a phone lying on a mattress; to be tuned with recorded nights.
        const val MOVE_STRENGTH = 0.2f
        const val ANSWER_STRENGTH = 0.5f
    }
}
