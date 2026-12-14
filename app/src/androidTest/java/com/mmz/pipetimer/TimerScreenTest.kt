package com.mmz.pipetimer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TimerScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun themeSwitchPersistsAcrossActivityRecreation() {
        val toDark = "Включить тёмную тему"
        val toLight = "Включить светлую тему"
        if (compose.onAllNodesWithContentDescription(toLight).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithContentDescription(toLight).performClick()
        }

        compose.onNodeWithContentDescription(toDark).performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription(toLight).assertIsDisplayed()
        compose.activityRule.scenario.onActivity { activity ->
            val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            assertEquals(false, bars.isAppearanceLightStatusBars)
        }

        compose.onNodeWithContentDescription(toLight).performClick()
        compose.onNodeWithContentDescription(toDark).assertIsDisplayed()
        compose.activityRule.scenario.onActivity { activity ->
            val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            assertEquals(true, bars.isAppearanceLightStatusBars)
        }
    }

    @Test
    fun diameterAndManualTimeUseTheSelectedDuration() {
        compose.onNodeWithText("Без ограничения").performClick()
        compose.onNodeWithText("20 мм · нагрев 5 с").performClick()
        compose.runOnIdle { assertEquals(5, TimerSoundService.selectedDurationSeconds) }

        compose.onNodeWithText("20 мм · нагрев 5 с").performClick()
        compose.onNodeWithText("Задать время вручную").performClick()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("2")
        compose.onNodeWithText("Применить").performClick()
        compose.onNodeWithText("Вручную · 2 с").assertIsDisplayed()
        compose.onNodeWithText("Старт").performClick()
        compose.waitUntil(10_000) { compose.runOnIdle { timerClock.isCompleted } }
        compose.onNodeWithText("Время вышло").assertIsDisplayed()
        compose.onNodeWithText("2 с").assertIsDisplayed()

        compose.onNodeWithText("Вручную · 2 с").performClick()
        compose.onNodeWithText("Без ограничения").performClick()
    }

    @Test
    fun unlimitedTimerKeepsPlayingWhenActivityStops() {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { TimerSoundService.selectedDurationSeconds = null }
        compose.onNodeWithText("Старт").performClick()
        compose.waitUntil(10_000) {
            compose.runOnIdle { timerClock.needsPlayback && timerClock.seconds >= 1 }
        }

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        val secondsInBackground = compose.runOnIdle {
            assertTrue(timerClock.needsPlayback)
            timerClock.seconds
        }
        compose.waitUntil(10_000) {
            compose.runOnIdle { timerClock.needsPlayback && timerClock.seconds > secondsInBackground }
        }

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Стоп").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Остановлен").assertIsDisplayed()
    }

    @Test
    fun stopKeepsElapsedTimeAndRestartResetsAfterRecreation() {
        // Playback runs on the device clock while the UI samples it every frame.
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Старт").performClick()
        compose.waitUntil(10_000) { compose.runOnIdle { timerClock.seconds >= 1 } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Стоп").performClick()
        compose.mainClock.advanceTimeBy(100)
        val stopped = compose.runOnIdle { timerClock.snapshot() }
        compose.activityRule.scenario.recreate()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Остановлен").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(stopped.frames >= TimerPlayback.SAMPLE_RATE)
            assertEquals(stopped.frames, timerClock.snapshot().frames)
        }
        compose.onNodeWithText("Старт").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Идёт отсчёт").assertIsDisplayed()
        compose.waitUntil(10_000) {
            compose.runOnIdle { timerClock.seconds >= 1 }
        }
        compose.runOnIdle { assertTrue(timerClock.needsPlayback) }
    }
}
