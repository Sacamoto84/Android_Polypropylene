package com.example.pp

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// The activity and the playback service use this clock on the main thread.
internal object TimerClock {
    var isRunning by mutableStateOf(true)
        private set

    private var baseFrames = 0L
    private var silentSince: Long? = null
    private var playback: TimerPlayback? = null

    val seconds: Long get() = elapsedFrames() / TimerPlayback.SAMPLE_RATE

    val needsPlayback: Boolean get() = isRunning && silentSince == null

    val framesUntilNextSecond: Int
        get() = TimerPlayback.SAMPLE_RATE - (elapsedFrames() % TimerPlayback.SAMPLE_RATE).toInt()

    fun resume() {
        isRunning = true
    }

    fun pause() {
        baseFrames = seconds * TimerPlayback.SAMPLE_RATE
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

    fun waitForSound() {
        if (playback != null) return
        baseFrames = elapsedFrames()
        silentSince = null
    }

    fun attach(audio: TimerPlayback) {
        playback = audio
    }

    fun detach(audio: TimerPlayback) {
        if (playback === audio) continueSilently()
    }

    fun continueSilently() {
        baseFrames = elapsedFrames()
        playback = null
        silentSince = if (isRunning) SystemClock.elapsedRealtimeNanos() else null
    }

    private fun elapsedFrames(): Long {
        playback?.let { return baseFrames + it.presentedFrames() }
        val start = silentSince ?: return baseFrames
        return baseFrames + TimerPlayback.framesForNanos(SystemClock.elapsedRealtimeNanos() - start)
    }
}
