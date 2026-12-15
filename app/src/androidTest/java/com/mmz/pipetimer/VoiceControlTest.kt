package com.mmz.pipetimer

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VoiceControlTest {
    @get:Rule(order = 0)
    val settings = TimerSettingsRule()

    @get:Rule(order = 1)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun deniedMicrophoneTurnsOffSwitchAndDoesNotRestartOnRecreation() {
        val toggle = compose.onNodeWithContentDescription("Голосовое управление")
        toggle.performClick()
        toggle.assertIsOn()
        val context = compose.activity.applicationContext
        compose.runOnIdle { TimerSoundService.microphoneDenied(context) }
        toggle.assertIsOff()
        compose.activityRule.scenario.recreate()
        toggle.assertIsOff()
        compose.runOnIdle { assertFalse(TimerSoundService.voiceEnabled) }
    }

    @Test
    fun previousProcessPreferenceCannotStartRecordingAfterPermissionReturns() {
        val context = compose.activity.applicationContext
        val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        settings.edit().putBoolean("voiceEnabled", true).apply()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Голосовое управление").assertIsOff()
        compose.runOnIdle { assertFalse(TimerSoundService.voiceEnabled) }
    }

    @Test
    fun failedServiceStartDoesNotEnableTheMicrophoneOnResume() {
        val context = object : ContextWrapper(compose.activity) {
            override fun startForegroundService(service: Intent): Nothing =
                throw IllegalStateException("Service unavailable")

            override fun startService(service: Intent): Nothing =
                throw IllegalStateException("Service unavailable")
        }
        compose.runOnIdle { TimerSoundService.enableVoice(context, true) }
        val toggle = compose.onNodeWithContentDescription("Голосовое управление")
        toggle.assertIsOff()
        compose.onNodeWithText("Не удалось запустить голосовое управление").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        toggle.assertIsOff()
        compose.runOnIdle { assertFalse(TimerSoundService.voiceEnabled) }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun voiceStopKeepsElapsedTimeWithScreenOff() {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        val listening = "Слушаю «Старт» и «Стоп»"
        compose.onNodeWithText(listening).assertDoesNotExist()
        compose.onNodeWithContentDescription("Голосовое управление").performClick()
        compose.waitUntil(20_000) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithText(listening).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(listening).assertIsDisplayed()

        val context = compose.activity.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertFalse(context.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
        }
        val power = context.getSystemService(PowerManager::class.java)
        val audio = context.getSystemService(AudioManager::class.java)
        try {
            runShell("input keyevent KEYCODE_SLEEP")
            compose.waitUntil(5_000) { !power.isInteractive }

            compose.runOnIdle {
                TimerSoundService.setTimerRunning(context, TimerVoiceCommand.START.running)
            }
            compose.waitUntil(10_000) { compose.runOnIdle { timerClock.seconds >= 1 } }
            val stopped = compose.runOnIdle {
                TimerSoundService.setTimerRunning(context, TimerVoiceCommand.START.running)
                assertTrue(timerClock.seconds >= 1)
                TimerSoundService.setTimerRunning(context, TimerVoiceCommand.STOP.running)
                assertFalse(timerClock.isRunning)
                assertTrue(timerClock.seconds >= 1)
                timerClock.snapshot()
            }
            compose.waitUntil(5_000) {
                audio.activeRecordingConfigurations.any { !it.isClientSilenced }
            }
            compose.runOnIdle {
                assertTrue(timerClock.snapshot().frames == stopped.frames)
                TimerSoundService.setTimerRunning(context, TimerVoiceCommand.START.running)
                assertTrue(timerClock.isRunning)
                assertTrue(timerClock.needsPlayback)
                assertTrue(TimerSoundService.voiceEnabled)
            }
        } finally {
            runShell("input keyevent KEYCODE_WAKEUP")
            runShell("wm dismiss-keyguard")
        }

        compose.runOnIdle { TimerSoundService.endSession(context) }
        compose.activityRule.scenario.recreate()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithContentDescription("Голосовое управление").assertIsOn()
        compose.onNodeWithContentDescription("Голосовое управление").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText(listening).assertDoesNotExist()
    }

    private fun runShell(command: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
            .use { output ->
                val message = output.bufferedReader().readText()
                check(message.isBlank()) { message }
            }
    }
}
