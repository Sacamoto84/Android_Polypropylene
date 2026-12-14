package com.example.pp

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper

internal class TimerPlayback private constructor(private val track: AudioTrack) :
    AudioTrack.OnPlaybackPositionUpdateListener, PlaybackPosition {
    private val timestamp = AudioTimestamp()
    private var lastTimestampPoll: Long? = null
    private var timestampFrames: Long? = null
    private var headFrames = 0L
    private var position = 0L

    fun start() {
        val handler = Handler(Looper.getMainLooper())
        track.setPlaybackPositionUpdateListener(this, handler)
        track.positionNotificationPeriod = SAMPLE_RATE
        track.addOnRoutingChangedListener({
            lastTimestampPoll = null
            timestampFrames = null
        }, handler)
        track.play()
    }

    fun release() {
        track.setPlaybackPositionUpdateListener(null)
        track.release()
    }

    override fun presentedFrames(): Long {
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

        fun create(context: Context, leadInFrames: Int): TimerPlayback {
            val beep = context.resources.openRawResource(R.raw.beep).use { it.readBytes() }
            val buffer = loopBuffer(beep, leadInFrames)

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
                check(track.setLoopPoints(leadInFrames, leadInFrames + SAMPLE_RATE, -1) == AudioTrack.SUCCESS)
                return TimerPlayback(track)
            } catch (failure: RuntimeException) {
                track.release()
                throw failure
            }
        }
    }
}
