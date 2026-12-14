package com.example.pp

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TimerScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun pauseSurvivesRecreationAndResumesFromTheSamePosition() {
        // Playback runs on the device clock while the UI samples it every frame.
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        compose.waitUntil(10_000) { compose.runOnIdle { timerClock.seconds >= 1 } }
        compose.onNodeWithText("Остановить").performClick()
        compose.mainClock.advanceTimeBy(100)
        val paused = compose.runOnIdle { timerClock.snapshot() }
        compose.activityRule.scenario.recreate()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Пауза").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(paused.frames, timerClock.snapshot().frames)
        }
        compose.onNodeWithText("Продолжить").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Идёт отсчёт").assertIsDisplayed()
        compose.waitUntil(10_000) {
            compose.runOnIdle { timerClock.seconds > paused.frames / TimerPlayback.SAMPLE_RATE }
        }
        compose.runOnIdle { assertTrue(timerClock.needsPlayback) }
    }
}
