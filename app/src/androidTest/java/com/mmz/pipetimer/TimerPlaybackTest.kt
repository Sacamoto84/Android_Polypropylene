package com.mmz.pipetimer

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class TimerPlaybackTest {
    @Test
    fun positionReadAfterReleaseReturnsLastKnownPosition() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val playback = TimerPlayback.createCommandCue(TimerCommandCue.START)
            val lastPosition = try {
                playback.start()
                playback.presentedFrames()
            } finally {
                playback.release()
            }

            assertEquals(lastPosition, playback.presentedFrames())
        }
    }
}
