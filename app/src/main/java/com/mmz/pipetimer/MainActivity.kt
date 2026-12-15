package com.mmz.pipetimer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import com.mmz.pipetimer.ui.theme.PpTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var windowTaskId = -1
    private var darkThemeOverride by mutableStateOf<Boolean?>(null)
    private val requestMicrophone = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            lifecycleScope.launch {
                withResumed { TimerSoundService.enableVoice(this@MainActivity, true) }
            }
        } else {
            TimerSoundService.microphoneDenied(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (settings.contains("darkTheme")) {
            darkThemeOverride = settings.getBoolean("darkTheme", false)
        }
        openWindows++
        windowTaskId = taskId
        TimerSoundService.beginSession(this, savedInstanceState?.getString("timerSession"), windowTaskId)

        setContent {
            val darkTheme = darkThemeOverride ?: isSystemInDarkTheme()
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !darkTheme
                bars.isAppearanceLightNavigationBars = !darkTheme
            }
            PpTheme(darkTheme = darkTheme) {
                val running = timerClock.isRunning
                var seconds by remember { mutableLongStateOf(timerClock.seconds) }
                LaunchedEffect(running) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        seconds = timerClock.seconds
                        if (!running) return@repeatOnLifecycle
                        while (true) {
                            withFrameNanos { seconds = timerClock.seconds }
                        }
                    }
                }
                TimerScreen(
                    seconds, running, timerClock.isCompleted, timerClock.isStopped, TimerSoundService.preset,
                    TimerSoundService.voiceEnabled, TimerSoundService.voiceStatus,
                    TimerSoundService.soundUnavailable,
                    ::onVoiceToggle, { TimerSoundService.selectPreset(this, it) },
                    darkTheme = darkTheme,
                    onThemeToggle = { onThemeSelected(!darkTheme) }
                ) { TimerSoundService.setTimerRunning(this, !running) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("timerSession", TimerSoundService.saveSession())
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        TimerSoundService.restoreTimer(this)
        TimerSoundService.restoreVoice(this)
    }

    override fun onDestroy() {
        openWindows--
        if (isFinishing && openWindows == 0 && timerTaskIds().none { it != windowTaskId }) {
            TimerSoundService.endSession(this)
        }
        super.onDestroy()
    }

    private fun onVoiceToggle(enabled: Boolean) {
        if (enabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            TimerSoundService.enableVoice(this, enabled)
        }
    }

    private fun onThemeSelected(darkTheme: Boolean) {
        darkThemeOverride = darkTheme
        settings.edit { putBoolean("darkTheme", darkTheme) }
    }

    private companion object {
        // Stopped windows still own the shared session while another task is in front.
        var openWindows = 0
    }
}
