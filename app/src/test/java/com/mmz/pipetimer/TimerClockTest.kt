package com.mmz.pipetimer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class TimerClockTest {
    private var now = 0L
    private val clock = TimerClock { now }.apply { start() }
    private var frames = 0L
    private val audio = PlaybackPosition { frames }

    @Test
    fun counterFollowsAudioEvenIfWallTimeAdvances() {
        clock.attach(audio)
        now += 5_000_000_000L
        frames = 47_999
        assertEquals(0L, clock.seconds)
        assertEquals(1, clock.framesUntilNextSecond)
        frames++
        assertEquals(1L, clock.seconds)
        assertEquals(48_000, clock.framesUntilNextSecond)
    }

    @Test
    fun stopKeepsElapsedTimeAndStartBeginsAtZero() {
        clock.attach(audio)
        frames = 84_000
        clock.stop()
        now += 10_000_000_000L
        assertFalse(clock.needsPlayback)
        assertTrue(clock.isStopped)
        assertEquals(1L, clock.seconds)
        val restored = TimerClock { now }
        restored.restore(clock.snapshot())
        assertTrue(restored.isStopped)
        assertEquals(84_000L, restored.snapshot().frames)
        restored.start()
        restored.waitForSound()
        assertTrue(restored.needsPlayback)
        assertFalse(restored.isStopped)
        assertEquals(48_000, restored.framesUntilNextSecond)
        assertEquals(0L, restored.seconds)
    }

    @Test
    fun stopAtOrAfterDeadlineKeepsCompletionAndClampsElapsedTime() {
        clock.start(1)
        now = 1_000_000_000L
        clock.stop()
        assertTrue(clock.isCompleted)
        assertFalse(clock.isStopped)

        clock.start(1)
        clock.attach { TimerPlayback.SAMPLE_RATE + 12_480L }
        clock.stop()
        clock.stop()
        assertTrue(clock.isCompleted)
        assertFalse(clock.isStopped)
        assertFalse(clock.isRunning)
        assertEquals(TimerPlayback.SAMPLE_RATE.toLong(), clock.snapshot().frames)
    }

    @Test
    fun stopOneFrameBeforeDeadlineRemainsManual() {
        clock.start(1)
        clock.attach { TimerPlayback.SAMPLE_RATE - 1L }
        clock.stop()
        assertTrue(clock.isStopped)
        assertFalse(clock.isCompleted)
        assertEquals(TimerPlayback.SAMPLE_RATE - 1L, clock.snapshot().frames)
    }

    @Test
    fun resumedAudioHasOnlyTheRemainingSilenceThenOneSecondOfLoopData() {
        clock.attach { 36_000 }
        clock.continueSilently()
        val beep = byteArrayOf(1, 2, 3, 4)
        val buffer = TimerPlayback.loopBuffer(beep, clock.framesUntilNextSecond)
        // 12,000 silent frames + 48,000 loop frames, mono PCM16.
        val expected = ByteArray(120_000)
        beep.copyInto(expected, 24_000)
        assertArrayEquals(expected, buffer)
    }

    @Test
    fun backgroundTimeAndAudioPositionAreAddedOnlyOnce() {
        clock.attach(audio)
        frames = 60_000
        clock.continueSilently()
        now += 2_500_000_000L
        assertFalse(clock.needsPlayback)
        clock.waitForSound()
        assertEquals(3L, clock.seconds)
        assertEquals(12_000, clock.framesUntilNextSecond)
        clock.attach { 12_000 }
        clock.detach(audio)
        assertEquals(4L, clock.seconds)
        assertTrue(clock.needsPlayback)
    }

    @Test
    fun runningSnapshotIncludesTimeWhileProcessWasDead() {
        clock.attach(audio)
        frames = 72_000
        clock.continueSilently()
        now += 250_000_000L
        val saved = clock.snapshot()
        now += 3_500_000_000L
        val restored = TimerClock { now }
        restored.restore(saved)
        restored.waitForSound()
        assertTrue(restored.isRunning)
        assertEquals(5L, restored.seconds)
        assertEquals(36_000, restored.framesUntilNextSecond)
    }

    @Test
    fun completedSnapshotKeepsTheTargetAndCanStartAgain() {
        clock.start(2)
        clock.attach(audio)
        frames = 95_999
        assertFalse(clock.completeIfDue())
        frames++
        assertTrue(clock.completeIfDue())
        val saved = clock.snapshot()
        now += 30_000_000_000L
        val restored = TimerClock { now }
        restored.restore(saved)
        assertFalse(restored.isRunning)
        assertTrue(restored.isCompleted)
        assertEquals(2L, restored.seconds)
        restored.start(2)
        assertTrue(restored.isRunning)
        assertFalse(restored.isCompleted)
        assertEquals(0L, restored.seconds)
    }

    @Test
    fun restoredFiniteTimerCompletesAtItsOriginalTarget() {
        clock.start(2)
        now += 500_000_000
        val saved = clock.snapshot()
        now += 3_000_000_000
        val restored = TimerClock { now }
        restored.restore(saved)
        assertTrue(restored.completeIfDue())
        assertEquals(2L, restored.seconds)
    }

    @Test
    fun finiteAudioPutsEndCueAfterTheLastRegularBeep() {
        val beep = byteArrayOf(1, 2)
        val cue = TimerPlayback.endCueBuffer()
        val leadInFrames = 12_000
        val oneSecond = TimerPlayback.SAMPLE_RATE
        val timed = TimerPlayback.timedBuffer(beep, cue, leadInFrames, leadInFrames + 3L * oneSecond)
        assertEquals(2, timed.repeats)
        assertArrayEquals(TimerPlayback.loopBuffer(beep, leadInFrames) + cue, timed.buffer)

        val direct = TimerPlayback.timedBuffer(beep, cue, leadInFrames, leadInFrames.toLong())
        assertEquals(0, direct.repeats)
        assertArrayEquals(ByteArray(leadInFrames * 2) + cue, direct.buffer)
    }

    @Test
    fun endCueHasTwoShortLoudTonesSeparatedBySilence() {
        val data = TimerPlayback.endCueBuffer()
        val samples = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val framesPerMillis = TimerPlayback.SAMPLE_RATE / 1000
        assertEquals(260 * framesPerMillis, samples.limit())
        fun peak(startMillis: Int, endMillis: Int): Int {
            return (startMillis * framesPerMillis until endMillis * framesPerMillis)
                .maxOf { abs(samples.get(it).toInt()) }
        }
        assertTrue(peak(0, 90) >= 27_000)
        assertEquals(0, peak(90, 115))
        assertTrue(peak(115, 230) >= 27_000)
        assertEquals(0, peak(230, 260))
    }

    @Test
    fun recreationKeepsLiveAudioAsClockSource() {
        clock.attach(audio)
        val saved = clock.snapshot()
        frames = 96_000
        clock.restore(saved)
        frames += 48_000
        assertEquals(3L, clock.seconds)
    }

    @Test
    fun stalledPlaybackIncludesMissingTimeAndReachesDeadline() {
        clock.start(5)
        clock.waitForSound()
        clock.attach(audio)
        frames = 38_400
        now = 1_000_000_000L
        assertFalse(clock.recoverStalledPlayback())
        now = 1_500_000_000L
        assertTrue(clock.recoverStalledPlayback())
        clock.detach(audio)
        assertEquals(72_000L, clock.snapshot().frames)
        assertFalse(clock.needsPlayback)
        now = 5_000_000_000L
        assertTrue(clock.completeIfDue())
        assertEquals(5L, clock.seconds)
    }

    @Test
    fun replacementTrackResumesAtNextTickWithoutCountingTheStallTwice() {
        clock.waitForSound()
        clock.attach(audio)
        now = 750_000_000L
        assertTrue(clock.recoverStalledPlayback())
        clock.waitForSound()
        assertEquals(12_000, clock.framesUntilNextSecond)
        clock.attach { 12_000 }
        now = 1_000_000_000L
        assertFalse(clock.recoverStalledPlayback())
        assertEquals(1L, clock.seconds)
        clock.stop()
        now = 3_000_000_000L
        assertFalse(clock.recoverStalledPlayback())
        assertEquals(1L, clock.seconds)
    }

    @Test
    fun delayedDeadlineCheckDoesNotReplayAnAlreadyDeliveredEndCue() {
        clock.start(2)
        clock.attach { 2L * TimerPlayback.SAMPLE_RATE + 12_480 }
        now = 5_000_000_000L
        assertFalse(clock.recoverStalledPlayback())
        assertTrue(clock.completeIfDue())
        assertFalse(clock.completeIfDue())
    }

    @Test
    fun failedAudioSetupCountsTimeSpentOpeningTheTrack() {
        clock.start(2)
        now = 300_000_000L
        clock.waitForSound()
        now = 1_100_000_000L
        clock.playbackStartFailed()
        assertEquals(1L, clock.seconds)
        clock.waitForSound()
        now = 2_000_000_000L
        clock.playbackStartFailed()
        assertTrue(clock.completeIfDue())
    }

    @Test
    fun longSilentIntervalDoesNotOverflow() {
        clock.continueSilently()
        now += 7L * 24 * 3600 * 1_000_000_000
        assertEquals(604_800L, clock.seconds)
    }
}
