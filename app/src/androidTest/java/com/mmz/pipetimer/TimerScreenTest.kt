package com.mmz.pipetimer

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TimerScreenTest {
    @get:Rule(order = 0)
    val settings = TimerSettingsRule()

    @get:Rule(order = 1)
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
        compose.onNodeWithTag("timerPreset").performClick()
        compose.onNodeWithText("25 мм · нагрев 7 с").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("25 мм · нагрев 7 с").assertIsDisplayed()
        compose.onNodeWithTag("timerPreset").performClick()
        compose.onNodeWithText("20 мм · нагрев 5 с").performClick()
        compose.runOnIdle { assertEquals(TimerPreset(5, 20), TimerSoundService.preset) }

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
    }

    @Test
    fun releasingStopAfterCompletionDoesNotStartANewTimer() {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { TimerSoundService.selectPreset(compose.activity, TimerPreset(2)) }
        compose.onNodeWithText("Старт").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Стоп").performTouchInput { down(center) }
        compose.waitUntil(10_000) { compose.runOnIdle { timerClock.isCompleted } }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Старт").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Время вышло").assertIsDisplayed()
        compose.onNodeWithText("2 с").assertIsDisplayed()
        compose.onNodeWithText("Старт").performClick()
        compose.runOnIdle { assertTrue(timerClock.isRunning) }
    }

    @Test
    fun oversizedOrInvalidPasteDoesNotReplaceManualDraftOrBreakSaving() {
        compose.onNodeWithTag("timerPreset").performClick()
        compose.onNodeWithText("Задать время вручную").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("123")
        field.performTextInput("x")
        field.performTextInput("1".repeat(300_000))
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("123").assertIsDisplayed()
        compose.onNodeWithText("Применить").performClick()
        compose.onNodeWithText("Вручную · 123 с").assertIsDisplayed()
    }

    @Test
    fun manualDraftSurvivesRecreationAndClosesWhenAnotherWindowChangesThePreset() {
        compose.onNodeWithTag("timerPreset").performClick()
        compose.onNodeWithText("Задать время вручную").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("123")
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("123").assertIsDisplayed()
        compose.activityRule.scenario.onActivity {
            TimerSoundService.selectPreset(it, TimerPreset(7, 25))
        }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.activityRule.scenario.recreate()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("25 мм · нагрев 7 с").assertIsDisplayed()
    }

    @Test
    fun closingAnotherWindowKeepsItsPresetAndRunningTimer() {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val first = compose.activity
        val other = instrumentation.startActivitySync(
            Intent(first, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        )
        try {
            instrumentation.runOnMainSync {
                assertTrue(first.taskId != other.taskId)
                TimerSoundService.selectPreset(other, TimerPreset(50, 110))
                TimerSoundService.setTimerRunning(other, true)
            }
            compose.waitUntil(10_000) { compose.runOnIdle { timerClock.seconds >= 1 } }
        } finally {
            instrumentation.runOnMainSync { other.finish() }
        }
        compose.waitUntil(10_000) {
            compose.runOnIdle { other.isDestroyed && first.lifecycle.currentState == Lifecycle.State.RESUMED }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("110 мм · нагрев 50 с").assertIsDisplayed()
        compose.onNodeWithText("Стоп").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(50, timerClock.durationSeconds)
            assertTrue(timerClock.seconds >= 1 && timerClock.needsPlayback)
        }
    }

    @Test
    fun unlimitedTimerKeepsPlayingWhenActivityStops() {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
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
