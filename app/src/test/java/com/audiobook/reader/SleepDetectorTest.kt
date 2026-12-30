package com.audiobook.reader

import com.audiobook.reader.playback.MotionMeter
import com.audiobook.reader.playback.SleepDetector
import com.audiobook.reader.playback.SleepDetector.Mode
import com.audiobook.reader.playback.SleepDetector.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepDetectorTest {
    private val minute = 60_000L

    /** Advances second by second; returns the seconds until something other than GO_ON, or null. */
    private fun SleepDetector.run(ms: Long, playing: Boolean = true, each: (Long) -> Unit = {}): Pair<Long, Step>? {
        for (second in 1..ms / 1000) {
            each(second)
            val step = advance(1000, playing)
            if (step != Step.GO_ON) return second to step
        }
        return null
    }

    @Test fun stopsAfterStillnessAndFade() {
        val detector = SleepDetector(Mode.AUTO)
        assertEquals(630L to Step.STOP, detector.run(20 * minute))
    }

    @Test fun movementKeepsPlaying() {
        val detector = SleepDetector(Mode.AUTO)
        assertEquals(null, detector.run(60 * minute) { if (it % 540 == 0L) assertTrue(detector.moved(0.3f)) })
        assertEquals(1f, detector.volume)
    }

    @Test fun movingDuringTheFadeBringsTheSoundBack() {
        val detector = SleepDetector(Mode.AUTO)
        detector.run(10 * minute + 15_000)
        assertTrue(detector.asking)
        assertTrue(detector.volume < 0.5f)
        assertFalse("a twitch is no answer", detector.moved(0.3f))
        assertTrue(detector.moved(0.6f))
        assertFalse(detector.asking)
        assertEquals(1f, detector.volume)
        assertEquals(630L to Step.STOP, detector.run(20 * minute))
    }

    @Test fun restlessSleeperIsStoppedUnlessTheyTouchSomething() {
        val restless = SleepDetector(Mode.AUTO)
        assertEquals(7230L to Step.STOP, restless.run(180 * minute) { if (it % 60 == 0L) restless.moved(2f) })
        val awake = SleepDetector(Mode.AUTO)
        assertEquals(null, awake.run(180 * minute) { if (it % 300 == 0L) awake.moved(2f); if (it == 7215L) awake.touched() })
    }

    @Test fun timerCountsPlayingTimeOnlyAndFades() {
        val detector = SleepDetector(Mode.TIMER, timerMs = 10 * minute)
        detector.run(5 * minute)
        detector.run(20 * minute, playing = false)
        assertEquals(5 * minute, detector.remainingMs)
        detector.run(4 * minute + 45_000)
        assertTrue(detector.fading)
        assertFalse(detector.asking)
        assertEquals(0.25f, detector.volume, 0.01f)
        assertEquals(15L to Step.STOP, detector.run(minute))
    }

    @Test fun lastNightsTimerDoesNotStopBreakfast() {
        for (mode in Mode.entries) {
            assertEquals(Step.EXPIRED, SleepDetector(mode, timerMs = 10 * minute).advance(8 * 60 * minute, false))
        }
    }

    @Test fun meterIgnoresGravityAndNoticesMovement() {
        val meter = MotionMeter()
        repeat(500) { assertTrue(meter.add(0f, 0f, 9.81f) < 0.01f) }
        assertTrue(meter.add(0.4f, 0.4f, 9.81f) > SleepDetector.ANSWER_STRENGTH)
        // Turned on its side: settles within a few seconds.
        repeat(500) { meter.add(9.81f, 0f, 0f) }
        assertTrue(meter.add(9.81f, 0f, 0f) < SleepDetector.MOVE_STRENGTH)
    }
}
