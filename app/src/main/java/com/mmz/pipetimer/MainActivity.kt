package com.mmz.pipetimer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import com.mmz.pipetimer.ui.theme.PpTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var preset by mutableStateOf(TimerPreset())
    private var darkThemeOverride by mutableStateOf<Boolean?>(null)
    private var showVoiceNotificationHint by mutableStateOf(false)
    private val requestMicrophone = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            lifecycleScope.launch { withResumed { enableVoiceFromToggle() } }
        } else {
            TimerSoundService.microphoneDenied()
        }
    }
    private val requestVoiceNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        lifecycleScope.launch {
            withResumed {
                showVoiceNotificationHint = needsNotificationPermission()
                TimerSoundService.enableVoice(this@MainActivity, true)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (settings.contains("darkTheme")) {
            darkThemeOverride = settings.getBoolean("darkTheme", false)
        }
        preset = TimerPreset(
            settings.getInt("durationSeconds", 0).takeIf { it > 0 },
            settings.getInt("diameterMm", 0).takeIf { it > 0 }
        )
        TimerSoundService.selectedDurationSeconds = preset.seconds
        // The live clock can receive voice commands after the activity saves its state.
        if (!timerSessionActive) {
            savedInstanceState?.getBundle("timer")?.let { state ->
                timerClock.restore(
                    TimerSnapshot(
                        state.getLong("frames"),
                        state.getLong("savedAtNanos"),
                        state.getBoolean("running"),
                        state.getInt("durationSeconds").takeIf { it > 0 },
                        state.getBoolean("completed"),
                        state.getBoolean("stopped")
                    )
                )
            }
            timerSessionActive = true
        }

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
                    seconds, running, timerClock.isCompleted, timerClock.isStopped, preset,
                    TimerSoundService.voiceRequested, TimerSoundService.voiceStatus,
                    ::onVoiceToggle, ::onPresetSelected,
                    showVoiceNotificationHint = showVoiceNotificationHint,
                    darkTheme = darkTheme,
                    onThemeToggle = { onThemeSelected(!darkTheme) }
                ) { TimerSoundService.setTimerRunning(this, !timerClock.isRunning) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val snapshot = timerClock.snapshot()
        outState.putBundle("timer", Bundle().apply {
            putLong("frames", snapshot.frames)
            putLong("savedAtNanos", snapshot.savedAtNanos)
            putBoolean("running", snapshot.running)
            putInt("durationSeconds", snapshot.durationSeconds ?: 0)
            putBoolean("completed", snapshot.completed)
            putBoolean("stopped", snapshot.stopped)
        })
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        showVoiceNotificationHint = needsNotificationPermission()
        TimerSoundService.restoreTimer(this)
        TimerSoundService.restoreVoice(this)
    }

    override fun onDestroy() {
        if (isFinishing) {
            TimerSoundService.endSession(this)
            timerSessionActive = false
        }
        super.onDestroy()
    }

    private fun onVoiceToggle(enabled: Boolean) {
        when {
            !enabled -> TimerSoundService.enableVoice(this, false)
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            else -> enableVoiceFromToggle()
        }
    }

    private fun enableVoiceFromToggle() {
        if (needsNotificationPermission()) {
            requestVoiceNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            TimerSoundService.enableVoice(this, true)
        }
    }

    private fun needsNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    private fun onPresetSelected(selection: TimerPreset) {
        if (timerClock.isRunning) return
        preset = selection
        TimerSoundService.selectedDurationSeconds = selection.seconds
        settings.edit()
            .putInt("durationSeconds", selection.seconds ?: 0)
            .putInt("diameterMm", selection.diameterMm ?: 0)
            .apply()
    }

    private fun onThemeSelected(darkTheme: Boolean) {
        darkThemeOverride = darkTheme
        settings.edit().putBoolean("darkTheme", darkTheme).apply()
    }

    private companion object {
        var timerSessionActive = false
    }
}
