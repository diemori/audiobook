package com.audiobook.reader.playback

import android.content.Context
import android.database.sqlite.SQLiteException
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.audiobook.reader.data.SerialWriter
import com.audiobook.reader.data.SleepDao
import com.audiobook.reader.data.SleepEvent
import com.audiobook.reader.data.SleepFiles
import com.audiobook.reader.data.SleepSample
import com.audiobook.reader.data.SleepSession
import java.io.DataOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs a [SleepDetector] against the real phone and records the night: movement, answers, and for a while after the
 * stop, whether it stayed quiet. Everything stays on the phone. Main thread only.
 */
class SleepTracker(
    private val context: Context,
    private val scope: CoroutineScope,
    private val log: SerialWriter<SleepDao>,
    private val files: SleepFiles,
    private val player: Host,
) : SensorEventListener {

    class Place(val chapterId: Long, val positionMs: Long)

    interface Host {
        fun place(): Place?
        fun setVolume(volume: Float)
        /** The listener seems asleep, or the time is up. */
        fun stopForSleep()
        /** Mode, fade or clock changed. */
        fun onSleepChanged()
    }

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val power = context.getSystemService(PowerManager::class.java)
    /** Playback keeps the phone awake; after the stop we must do so ourselves to see whether it stays quiet. */
    private val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audiobook:sleep").apply { setReferenceCounted(false) }
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private var detector: SleepDetector? = null
    var minutes = PlaybackService.SLEEP_OFF
        private set
    val remainingMs get() = detector?.remainingMs ?: 0
    val fading get() = detector?.fading == true
    /** A press now answers the question instead of controlling playback. */
    val asking get() = detector?.asking == true

    private var sessionId = 0L
    private var playing = false
    private var steppedAt = 0L
    private var ticker: Job? = null

    private val meter = MotionMeter()
    private val samples = mutableListOf<SleepSample>()
    private var sampledAt = 0L
    private var awakeSavedAt = 0L
    private var volume = 1f
    private var stopping = false

    private var startedAt = 0L
    private var motion = ArrayList<MotionReading>(READINGS_PER_WRITE)
    /** Only touched by the writing thread. */
    private var motionFile: DataOutputStream? = null

    fun start(minutes: Int, bookId: Long, speed: Float, timerMs: Long = minutes * 60_000L) {
        end(SleepSession.END_CANCELLED)
        finishRecording()
        val place = player.place() ?: return
        val now = System.currentTimeMillis()
        this.minutes = minutes
        detector = when (minutes) {
            PlaybackService.SLEEP_CHAPTER_END -> SleepDetector(SleepDetector.Mode.CHAPTER_END)
            PlaybackService.SLEEP_AUTO -> SleepDetector(
                SleepDetector.Mode.AUTO,
                stillLimitMs = settings.getLong("sleepStillMs", SleepDetector.STILL_LIMIT_MS),
            )
            else -> SleepDetector(SleepDetector.Mode.TIMER, timerMs = timerMs)
        }
        sessionId = now
        val session = SleepSession(now, bookId, minutes, speed, now, place.chapterId, place.positionMs)
        record { insert(session) }
        steppedAt = SystemClock.elapsedRealtime()
        sampledAt = steppedAt
        awakeSavedAt = steppedAt
        meter.reset()
        startedAt = steppedAt
        record {
            files.trim()
            motionFile = files.openMotion(now)
        }
        SleepSoundService.start(context, now)
        accelerometer?.let { sensors.registerListener(this, it, SENSOR_PERIOD_US, Handler(Looper.getMainLooper())) }
        ticker = scope.launch {
            while (isActive) {
                delay(if (fading) FADE_TICK_MS else TICK_MS)
                step()
            }
        }
        player.onSleepChanged()
    }

    fun onPlayingChanged(isPlaying: Boolean) {
        // Settle the time that passed in the old state first. After a night on pause this is where the timer expires.
        step()
        if (playing == isPlaying) return
        playing = isPlaying
        if (detector != null) {
            event(if (isPlaying) SleepEvent.PLAYING else SleepEvent.PAUSED)
            player.onSleepChanged()
        }
    }

    /** The listener pressed something. */
    fun touched() {
        val detector = detector ?: return
        event(if (detector.asking) SleepEvent.ANSWERED else SleepEvent.TOUCHED)
        detector.touched()
        awake(force = true)
        applyVolume()
    }

    /** The sleep function is over; keeps observing for a while unless it was merely switched off. */
    fun end(reason: String) {
        if (detector == null) return
        detector = null
        minutes = PlaybackService.SLEEP_OFF
        val place = player.place()
        val id = sessionId
        val now = System.currentTimeMillis()
        if (place != null) record { setStopped(id, now, place.chapterId, place.positionMs, reason) }
        ticker?.cancel()
        if (reason == SleepSession.END_CANCELLED) {
            finishRecording()
        } else {
            event(SleepEvent.STOPPED)
            wakeLock.acquire(AFTER_STOP_MS + 5_000)
            ticker = scope.launch {
                val until = SystemClock.elapsedRealtime() + AFTER_STOP_MS
                while (SystemClock.elapsedRealtime() < until) {
                    delay(TICK_MS)
                    sample()
                }
                finishRecording()
            }
        }
        applyVolume()
        player.onSleepChanged()
    }

    fun release() {
        end(SleepSession.END_CANCELLED)
        finishRecording()
        log.flushBlocking()
    }

    private fun finishRecording() {
        ticker?.cancel()
        ticker = null
        sensors.unregisterListener(this)
        SleepSoundService.stop(context)
        writeSamples()
        writeMotion()
        record {
            motionFile?.close()
            motionFile = null
        }
        if (wakeLock.isHeld) wakeLock.release()
    }

    private fun step() {
        if (stopping) return // Pausing below reports back here.
        val detector = detector ?: return
        val now = SystemClock.elapsedRealtime()
        val wasFading = detector.fading
        val step = detector.advance(now - steppedAt, playing)
        steppedAt = now
        sample()
        when (step) {
            SleepDetector.Step.STOP -> {
                // Pause while still silent, then restore the volume for next time.
                val reason = if (minutes == PlaybackService.SLEEP_AUTO) SleepSession.END_ASLEEP else SleepSession.END_TIMER
                stopping = true
                player.stopForSleep()
                stopping = false
                end(reason)
            }
            SleepDetector.Step.EXPIRED -> end(SleepSession.END_CANCELLED)
            SleepDetector.Step.GO_ON -> {
                applyVolume()
                if (detector.fading && !wasFading) event(SleepEvent.FADING)
                if (detector.fading != wasFading) player.onSleepChanged()
            }
        }
    }

    private fun applyVolume() {
        val wanted = detector?.volume ?: 1f
        if (wanted != volume) {
            volume = wanted
            player.setVolume(wanted)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        // Sensor timestamps share the elapsedRealtime clock.
        motion += MotionReading((event.timestamp / 1_000_000 - startedAt).toInt(), event.values[0], event.values[1], event.values[2])
        if (motion.size >= READINGS_PER_WRITE) writeMotion()
        val strength = meter.add(event.values[0], event.values[1], event.values[2])
        val detector = detector ?: return
        val wasAsking = detector.asking
        if (!playing || !detector.moved(strength)) return
        if (wasAsking) event(SleepEvent.ANSWERED)
        awake(force = wasAsking)
        if (wasAsking) {
            applyVolume()
            player.onSleepChanged()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    /** Remembers this place as heard while awake. */
    private fun awake(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - awakeSavedAt < AWAKE_SAVE_MS) return
        val place = player.place() ?: return
        awakeSavedAt = now
        val id = sessionId
        val at = System.currentTimeMillis()
        record { setAwake(id, at, place.chapterId, place.positionMs) }
    }

    private fun event(type: String) {
        val event = SleepEvent(sessionId = sessionId, at = System.currentTimeMillis(), type = type)
        record { insert(event) }
    }

    private fun sample() {
        val now = SystemClock.elapsedRealtime()
        if (now - sampledAt < SAMPLE_MS) return
        sampledAt = now
        val place = player.place() ?: return
        samples += SleepSample(
            sessionId, System.currentTimeMillis(), meter.readings, meter.mean, meter.max, meter.x, meter.y, meter.z,
            place.chapterId, place.positionMs, playing, volume, power.isInteractive,
        )
        meter.reset()
        if (samples.size >= SAMPLES_PER_WRITE) writeSamples()
    }

    private class MotionReading(val ms: Int, val x: Float, val y: Float, val z: Float)

    private fun writeMotion() {
        if (motion.isEmpty()) return
        val batch = motion
        motion = ArrayList(READINGS_PER_WRITE)
        record {
            motionFile?.run {
                for (reading in batch) {
                    writeInt(reading.ms)
                    writeFloat(reading.x)
                    writeFloat(reading.y)
                    writeFloat(reading.z)
                }
                flush()
            }
        }
    }

    /** A full disk or records deleted meanwhile must not stop the book. */
    private fun record(block: SleepDao.() -> Unit) = log.write {
        try {
            block()
        } catch (e: SQLiteException) {
            Log.w(TAG, "Not recorded", e)
        } catch (e: IOException) {
            Log.w(TAG, "Not recorded", e)
        }
    }

    private fun writeSamples() {
        if (samples.isEmpty()) return
        val batch = samples.toList()
        samples.clear()
        record { insert(batch) }
    }

    private companion object {
        const val TAG = "SleepTracker"
        const val SENSOR_PERIOD_US = 20_000
        const val READINGS_PER_WRITE = 500
        const val TICK_MS = 1_000L
        const val FADE_TICK_MS = 200L
        const val SAMPLE_MS = 5_000L
        const val SAMPLES_PER_WRITE = 6
        const val AWAKE_SAVE_MS = 1_000L
        const val AFTER_STOP_MS = 10 * 60_000L
    }
}
