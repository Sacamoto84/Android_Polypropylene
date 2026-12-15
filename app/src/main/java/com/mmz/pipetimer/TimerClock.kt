package com.mmz.pipetimer

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal fun interface PlaybackPosition {
    fun presentedFrames(): Long
}

internal data class TimerSnapshot(
    val frames: Long,
    val savedAtNanos: Long,
    val running: Boolean,
    val durationSeconds: Int? = null,
    val completed: Boolean = false,
    val stopped: Boolean = false
)

// The activity and playback service access the shared clock on the main thread.
internal val timerClock = TimerClock()

internal class TimerClock(private val nowNanos: () -> Long = SystemClock::elapsedRealtimeNanos) {
    var isRunning by mutableStateOf(false)
        private set
    var isCompleted by mutableStateOf(false)
        private set
    var isStopped by mutableStateOf(false)
        private set
    var durationSeconds: Int? = null
        private set

    private var baseFrames = 0L
    private var silentSince: Long? = null
    private var playback: PlaybackPosition? = null
    private var playbackSince = 0L

    val seconds: Long
        get() = (elapsedFrames() / TimerPlayback.SAMPLE_RATE)
            .coerceAtMost(durationSeconds?.toLong() ?: Long.MAX_VALUE)

    val remainingFrames: Long?
        get() = durationSeconds?.let {
            (it.toLong() * TimerPlayback.SAMPLE_RATE - elapsedFrames()).coerceAtLeast(0)
        }

    val needsPlayback: Boolean get() = isRunning && silentSince == null

    val framesUntilNextSecond: Int
        get() = TimerPlayback.SAMPLE_RATE - (elapsedFrames() % TimerPlayback.SAMPLE_RATE).toInt()

    fun start(durationSeconds: Int? = null) {
        reset()
        this.durationSeconds = durationSeconds
        isRunning = true
        continueSilently()
    }

    fun completeIfDue(): Boolean {
        val duration = durationSeconds ?: return false
        if (!isRunning || remainingFrames != 0L) return false
        baseFrames = duration.toLong() * TimerPlayback.SAMPLE_RATE
        playback = null
        silentSince = null
        isRunning = false
        isCompleted = true
        return true
    }

    fun stop() {
        if (!isRunning) return
        // Freeze one sample so a late stop cannot overwrite an elapsed deadline.
        baseFrames = elapsedFrames()
        playback = null
        silentSince = null
        if (completeIfDue()) return
        isRunning = false
        isStopped = true
    }

    fun reset() {
        baseFrames = 0
        playback = null
        silentSince = null
        durationSeconds = null
        isRunning = false
        isCompleted = false
        isStopped = false
    }

    fun snapshot(): TimerSnapshot {
        val now = nowNanos()
        return TimerSnapshot(elapsedFrames(now), now, isRunning, durationSeconds, isCompleted, isStopped)
    }

    fun restore(snapshot: TimerSnapshot) {
        // Rotation can recreate the activity while the original track is still playing.
        if (playback != null) return
        baseFrames = snapshot.frames
        isRunning = snapshot.running
        durationSeconds = snapshot.durationSeconds
        isCompleted = snapshot.completed
        isStopped = snapshot.stopped
        silentSince = if (isRunning) snapshot.savedAtNanos else null
    }

    fun waitForSound() {
        if (playback != null) return
        playbackSince = nowNanos()
        baseFrames = elapsedFrames(playbackSince)
        silentSince = null
    }

    fun attach(audio: PlaybackPosition) {
        if (silentSince != null) waitForSound()
        playback = audio
    }

    // Let audio drive the display through normal output latency. If delivery falls
    // far behind, account for the entire gap before releasing or replacing the track.
    fun recoverStalledPlayback(): Boolean {
        val audio = playback ?: return false
        val now = nowNanos()
        val expected = TimerPlayback.framesForNanos(now - playbackSince)
        val actual = audio.presentedFrames()
        // A delayed main thread can wake up after the entire end cue has played.
        val target = durationSeconds?.toLong()?.times(TimerPlayback.SAMPLE_RATE)
        if (target != null && baseFrames + actual >= target) return false
        if (expected - actual < TimerPlayback.SAMPLE_RATE / 2) return false
        baseFrames += expected
        silentSince = now
        playback = null
        return true
    }

    fun detach(audio: PlaybackPosition) {
        if (playback === audio) continueSilently()
    }

    fun playbackStartFailed() {
        if (isRunning && playback == null && silentSince == null) silentSince = playbackSince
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
