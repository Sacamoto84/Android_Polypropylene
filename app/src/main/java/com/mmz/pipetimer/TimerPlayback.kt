package com.mmz.pipetimer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRouting
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.sin

internal enum class TimerCommandCue(val durationMillis: Int, val frequency: Int) {
    START(180, 1500),
    STOP(350, 440)
}

internal class TimerPlayback private constructor(private val track: AudioTrack) :
    AudioTrack.OnPlaybackPositionUpdateListener, PlaybackPosition {
    private val timestamp = AudioTimestamp()
    private var lastTimestampPoll: Long? = null
    private var timestampFrames: Long? = null
    private var headFrames = 0L
    private var position = 0L
    private var released = false
    private val routingListener = AudioRouting.OnRoutingChangedListener {
        lastTimestampPoll = null
        timestampFrames = null
    }

    fun start() {
        val handler = Handler(Looper.getMainLooper())
        track.setPlaybackPositionUpdateListener(this, handler)
        track.positionNotificationPeriod = SAMPLE_RATE
        track.addOnRoutingChangedListener(routingListener, handler)
        track.play()
    }

    fun release() {
        if (released) return
        released = true
        track.setPlaybackPositionUpdateListener(null)
        track.removeOnRoutingChangedListener(routingListener)
        track.release()
    }

    override fun presentedFrames(): Long {
        // A position callback already queued on the main looper can outlive the track.
        if (released) return position
        return try {
            readPosition()
        } catch (_: IllegalStateException) {
            // A dead track stops advancing. The clock watchdog will replace it.
            position
        }
    }

    private fun readPosition(): Long {
        val now = System.nanoTime()
        val head = unwrap(track.playbackHeadPosition.toLong(), headFrames)
        headFrames = maxOf(headFrames, head)

        // Refresh the presentation estimate each tick so device clock drift cannot accumulate.
        val pollInterval = if (timestampFrames == null) 100_000_000L else NANOS_PER_SECOND
        if (now - (lastTimestampPoll ?: (now - pollInterval)) >= pollInterval) {
            lastTimestampPoll = now
            timestampFrames = if (track.getTimestamp(timestamp)) {
                unwrap(timestamp.framePosition, headFrames).takeIf { it > 0 }
            } else {
                null
            }
        }

        // The playback head bounds the estimate if delivery stalls or the audio route changes.
        val presented = timestampFrames?.let {
            it + framesForNanos(now - timestamp.nanoTime)
        } ?: headFrames
        position = maxOf(position, minOf(presented, headFrames))
        return position
    }

    override fun onPeriodicNotification(track: AudioTrack) {
        // Keep the 32-bit playback head unwrapped even while the screen is off.
        presentedFrames()
    }

    override fun onMarkerReached(track: AudioTrack) = Unit

    private fun unwrap(value: Long, reference: Long): Long {
        val difference = (value - reference).toInt()
        return reference + difference
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val END_CUE_MILLIS = 260L
        private const val BYTES_PER_FRAME = 2
        private const val NANOS_PER_SECOND = 1_000_000_000L

        fun framesForNanos(nanos: Long): Long =
            nanos / NANOS_PER_SECOND * SAMPLE_RATE +
                nanos % NANOS_PER_SECOND * SAMPLE_RATE / NANOS_PER_SECOND

        fun loopBuffer(beep: ByteArray, leadInFrames: Int): ByteArray {
            require(leadInFrames in 1..SAMPLE_RATE)
            require(beep.size <= SAMPLE_RATE * BYTES_PER_FRAME && beep.size % BYTES_PER_FRAME == 0)
            val buffer = ByteArray((leadInFrames + SAMPLE_RATE) * BYTES_PER_FRAME)
            beep.copyInto(buffer, leadInFrames * BYTES_PER_FRAME)
            return buffer
        }

        internal data class AudioLoop(val buffer: ByteArray, val repeats: Int)

        fun timedBuffer(beep: ByteArray, endCue: ByteArray, leadInFrames: Int, remainingFrames: Long): AudioLoop {
            val beepCount = ((remainingFrames - leadInFrames) / SAMPLE_RATE).toInt()
            val buffer = if (beepCount == 0) ByteArray(leadInFrames * BYTES_PER_FRAME)
            else loopBuffer(beep, leadInFrames)
            return AudioLoop(buffer + endCue, (beepCount - 1).coerceAtLeast(0))
        }

        private fun ByteArray.addTone(startMillis: Int, durationMillis: Int, frequency: Int, amplitude: Int = 12_000) {
            val framesPerMillis = SAMPLE_RATE / 1000
            val frameCount = durationMillis * framesPerMillis
            val fadeFrames = 12 * framesPerMillis
            for (frame in 0 until frameCount) {
                val envelope = minOf(frame, frameCount - 1 - frame, fadeFrames).toDouble() / fadeFrames
                val sample = (amplitude * envelope * sin(2 * PI * frequency * frame / SAMPLE_RATE)).toInt()
                val offset = (startMillis * framesPerMillis + frame) * BYTES_PER_FRAME
                this[offset] = sample.toByte()
                this[offset + 1] = (sample shr 8).toByte()
            }
        }

        fun endCueBuffer(): ByteArray = ByteArray(bytesForMillis(END_CUE_MILLIS.toInt())).apply {
            addTone(0, 90, 760, amplitude = 28_000)
            addTone(115, 115, 1300, amplitude = 28_000)
        }

        private fun bytesForMillis(millis: Int): Int = millis * (SAMPLE_RATE / 1000) * BYTES_PER_FRAME

        fun createCommandCue(cue: TimerCommandCue): TimerPlayback {
            val buffer = ByteArray(bytesForMillis(cue.durationMillis + 50))
            buffer.addTone(0, cue.durationMillis, cue.frequency)
            return createTrack(buffer, leadInFrames = 0, repeats = 0)
        }

        fun createEndCue(): TimerPlayback = createTrack(endCueBuffer(), leadInFrames = 0, repeats = 0)

        fun create(context: Context, leadInFrames: Int, remainingFrames: Long?, playStartCue: Boolean): TimerPlayback {
            val beep = context.resources.openRawResource(R.raw.beep).use { it.readBytes() }
            val (buffer, repeats) = if (remainingFrames == null) {
                AudioLoop(loopBuffer(beep, leadInFrames), -1)
            } else {
                timedBuffer(beep, endCueBuffer(), leadInFrames, remainingFrames)
            }

            if (playStartCue) {
                val cue = TimerCommandCue.START
                val availableMillis = leadInFrames / (SAMPLE_RATE / 1000)
                buffer.addTone(0, minOf(availableMillis, cue.durationMillis), cue.frequency)
            }
            return createTrack(buffer, leadInFrames, repeats)
        }

        private fun createTrack(buffer: ByteArray, leadInFrames: Int, repeats: Int): TimerPlayback {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(buffer.size)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    }
                }
                .build()

            try {
                check(track.write(buffer, 0, buffer.size) == buffer.size)
                if (repeats != 0) {
                    check(track.setLoopPoints(leadInFrames, leadInFrames + SAMPLE_RATE, repeats) == AudioTrack.SUCCESS)
                }
                return TimerPlayback(track)
            } catch (failure: RuntimeException) {
                track.release()
                throw failure
            }
        }
    }
}
