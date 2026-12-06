package com.example.pp

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.pp.ui.theme.PpTheme

class MainActivity : ComponentActivity() {
    private var soundRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            PpTheme {

                val isRunning = TimerClock.isRunning
                var counter by remember { mutableLongStateOf(TimerClock.seconds) }
                LaunchedEffect(isRunning) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        counter = TimerClock.seconds
                        if (!isRunning) return@repeatOnLifecycle
                        while (true) {
                            withFrameNanos { counter = TimerClock.seconds }
                        }
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.i),
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.Crop
                        )

                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(text = counter.toString())
                            Button(
                                modifier = Modifier
                                    .padding(8.dp)
                                    .fillMaxWidth()
                                    .height(64.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isRunning) Color(
                                        0xFF4CAF50
                                    ) else Color(0xFF2196F3)
                                ),

                                onClick = {
                                    if (TimerClock.isRunning) {
                                        TimerClock.pause()
                                        stopSound()
                                    } else {
                                        TimerClock.resume()
                                        startSound()
                                    }
                                }) {
                                Text(
                                    text = if (isRunning) "Остановить" else "Запустить",
                                    fontSize = 24.sp
                                )
                            }
                        }
                    }
                }
            }
        }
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
            TimerClock.reset()
        }
        super.onDestroy()
    }

    private fun isScreenUnlocked(): Boolean =
        getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun startSound() {
        if (!TimerClock.isRunning || soundRequested) return
        TimerClock.waitForSound()
        ContextCompat.startForegroundService(this, Intent(this, TimerSoundService::class.java))
        soundRequested = true
    }

    private fun stopSound() {
        if (!soundRequested) return
        TimerClock.continueSilently()
        stopService(Intent(this, TimerSoundService::class.java))
        soundRequested = false
    }
}
