package com.example.pp

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal fun interface PlaybackPosition {
    fun presentedFrames(): Long
}

internal data class TimerSnapshot(val frames: Long, val savedAtNanos: Long, val running: Boolean)

// The activity and playback service access the shared clock on the main thread.
internal val timerClock = TimerClock()

internal class TimerClock(private val nowNanos: () -> Long = SystemClock::elapsedRealtimeNanos) {
    var isRunning by mutableStateOf(true)
        private set

    private var baseFrames = 0L
    private var silentSince: Long? = null
    private var playback: PlaybackPosition? = null

    val seconds: Long get() = elapsedFrames() / TimerPlayback.SAMPLE_RATE

    val needsPlayback: Boolean get() = isRunning && silentSince == null

    val framesUntilNextSecond: Int
        get() = TimerPlayback.SAMPLE_RATE - (elapsedFrames() % TimerPlayback.SAMPLE_RATE).toInt()

    fun resume() {
        isRunning = true
    }

    fun pause() {
        baseFrames = elapsedFrames()
        playback = null
        silentSince = null
        isRunning = false
    }

    fun reset() {
        baseFrames = 0
        playback = null
        silentSince = null
        isRunning = true
    }

    fun snapshot(): TimerSnapshot {
        val now = nowNanos()
        return TimerSnapshot(elapsedFrames(now), now, isRunning)
    }

    fun restore(snapshot: TimerSnapshot) {
        // Rotation can recreate the activity while the original track is still playing.
        if (playback != null) return
        baseFrames = snapshot.frames
        isRunning = snapshot.running
        silentSince = if (isRunning) snapshot.savedAtNanos else null
    }

    fun waitForSound() {
        if (playback != null) return
        baseFrames = elapsedFrames()
        silentSince = null
    }

    fun attach(audio: PlaybackPosition) {
        playback = audio
    }

    fun detach(audio: PlaybackPosition) {
        if (playback === audio) continueSilently()
    }

    fun continueSilently() {
        val now = nowNanos()
        baseFrames = elapsedFrames(now)
        playback = null
        silentSince = if (isRunning) now else null
    }

    private fun elapsedFrames(now: Long = nowNanos()): Long {
        playback?.let { return baseFrames + it.presentedFrames() }
        val start = silentSince ?: return baseFrames
        return baseFrames + TimerPlayback.framesForNanos((now - start).coerceAtLeast(0L))
    }
}
