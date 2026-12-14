package com.example.pp

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.pp.ui.theme.PpTheme

class MainActivity : ComponentActivity() {
    private var soundRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        savedInstanceState?.getBundle("timer")?.let { state ->
            timerClock.restore(
                TimerSnapshot(
                    state.getLong("frames"),
                    state.getLong("savedAtNanos"),
                    state.getBoolean("running")
                )
            )
        }

        setContent {
            PpTheme {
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
                TimerScreen(seconds, running) {
                    if (timerClock.isRunning) {
                        timerClock.pause()
                        stopSound()
                    } else {
                        timerClock.resume()
                        startSound()
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val snapshot = timerClock.snapshot()
        outState.putBundle("timer", Bundle().apply {
            putLong("frames", snapshot.frames)
            putLong("savedAtNanos", snapshot.savedAtNanos)
            putBoolean("running", snapshot.running)
        })
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        startSound()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isScreenUnlocked()) stopSound()
    }

    override fun onStop() {
        super.onStop()
        // Turning off or locking the display also stops the Activity.
        if (!isChangingConfigurations && isScreenUnlocked()) stopSound()
    }

    override fun onDestroy() {
        if (isFinishing) {
            stopSound()
            timerClock.reset()
        }
        super.onDestroy()
    }

    private fun isScreenUnlocked(): Boolean =
        getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun startSound() {
        if (!timerClock.isRunning || soundRequested) return
        timerClock.waitForSound()
        ContextCompat.startForegroundService(this, Intent(this, TimerSoundService::class.java))
        soundRequested = true
    }

    private fun stopSound() {
        if (!soundRequested) return
        timerClock.continueSilently()
        stopService(Intent(this, TimerSoundService::class.java))
        soundRequested = false
    }
}
