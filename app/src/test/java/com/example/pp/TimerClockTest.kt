package com.example.pp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerClockTest {
    private var now = 0L
    private val clock = TimerClock { now }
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
    fun pausePreservesFractionUntilNextBeep() {
        clock.attach(audio)
        frames = 84_000
        clock.pause()
        now += 10_000_000_000L
        frames = 0
        assertFalse(clock.needsPlayback)
        assertEquals(1L, clock.seconds)
        clock.resume()
        clock.waitForSound()
        assertTrue(clock.needsPlayback)
        assertEquals(12_000, clock.framesUntilNextSecond)
        clock.attach(audio)
        frames = 12_000
        assertEquals(2L, clock.seconds)
    }

    @Test
    fun resumedAudioHasOnlyTheRemainingSilenceThenOneSecondOfLoopData() {
        clock.attach { 36_000 }
        clock.pause()
        clock.resume()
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
    fun pausedSnapshotDoesNotCountBackgroundTime() {
        clock.attach(audio)
        frames = 72_000
        clock.pause()
        val saved = clock.snapshot()
        now += 30_000_000_000L
        val restored = TimerClock { now }
        restored.restore(saved)
        assertFalse(restored.isRunning)
        assertEquals(1L, restored.seconds)
        assertEquals(24_000, restored.framesUntilNextSecond)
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
    fun longSilentIntervalDoesNotOverflow() {
        clock.continueSilently()
        now += 7L * 24 * 3600 * 1_000_000_000
        assertEquals(604_800L, clock.seconds)
    }
}
