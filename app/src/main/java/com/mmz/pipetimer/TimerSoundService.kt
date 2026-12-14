package com.mmz.pipetimer

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TimerSoundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var playback: TimerPlayback? = null
    private var cueJob: Job? = null
    private var voiceJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var foregroundTypes = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        active = this
        startPending = false
        if (intent?.action == ACTION_STOP_VOICE) {
            setVoicePreference(false)
        }
        // A request can be cancelled while Android is still starting the foreground service.
        val requestedType = intent?.getIntExtra(EXTRA_INITIAL_TYPE, 0) ?: 0
        refresh(requestedType)
        return START_NOT_STICKY
    }

    private fun refresh(initialType: Int = 0) {
        if (voiceEnabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceEnabled = false
            voiceStatus = R.string.voice_permission_denied
        }

        val play = mediaRequested || cueJob?.isActive == true
        val types = (if (play) MEDIA else 0) or (if (voiceEnabled) MICROPHONE else 0)
        if (types == 0) {
            if (foregroundTypes == 0 && initialType != 0) {
                try {
                    promote(initialType, listening = false)
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Could not promote a cancelled timer session", error)
                }
            }
            finish()
            return
        }

        try {
            promote(types, listening = voiceEnabled)
        } catch (error: RuntimeException) {
            if (voiceEnabled) {
                voiceFailed(error)
            } else {
                Log.w(TAG, "Could not start the timer service", error)
                pendingCue = null
                finish()
            }
            return
        }

        holdWakeLock()
        val commandCue = pendingCue
        pendingCue = null
        if (timerClock.isRunning && playback == null) {
            timerClock.waitForSound()
            if (timerClock.completeIfDue()) {
                refresh()
                return
            }
            startPlayback(playStartCue = commandCue == TimerCommandCue.START)
        } else if (commandCue != null && !playCommandCue(commandCue)) {
            refresh()
            return
        }
        if (!play) stopPlayback()
        if (voiceEnabled) {
            startListening()
        } else {
            voiceJob?.cancel()
            voiceJob = null
            if (playback == null) finish()
        }
    }

    private fun promote(types: Int, listening: Boolean) {
        if (foregroundTypes == types) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.timer_sound_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openTimer = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(if (listening) R.string.voice_control else R.string.timer_sound_channel))
            .setContentText(getString(if (listening) R.string.voice_listening else R.string.timer_sound_running))
            .setContentIntent(openTimer)
            .setOngoing(true)
            .setSilent(true)
        if (listening) {
            val stopVoice = PendingIntent.getService(
                this, 1, Intent(this, TimerSoundService::class.java).setAction(ACTION_STOP_VOICE),
                PendingIntent.FLAG_IMMUTABLE
            )
            notification.addAction(0, getString(R.string.voice_off), stopVoice)
        }
        val platformTypes = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> types
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> types and MEDIA
            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification.build(), platformTypes)
        foregroundTypes = types
    }

    @SuppressLint("WakelockTimeout")
    private fun holdWakeLock() {
        if (wakeLock != null) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pp:timer-session")
            .apply { acquire() }
    }

    private fun startPlayback(playStartCue: Boolean) {
        try {
            val audio = TimerPlayback.create(
                this, timerClock.framesUntilNextSecond, timerClock.remainingFrames, playStartCue
            )
            playback = audio
            audio.start()
            timerClock.attach(audio)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not start timer audio", error)
            stopPlayback()
            timerClock.continueSilently()
        }
    }

    private fun stopPlayback() {
        cueJob?.cancel()
        cueJob = null
        playback?.let {
            timerClock.detach(it)
            it.release()
        }
        playback = null
    }

    private fun playCommandCue(cue: TimerCommandCue): Boolean {
        return try {
            val audio = TimerPlayback.createCommandCue(cue)
            playback = audio
            audio.start()
            keepPlaybackFor(cue.durationMillis.toLong())
            true
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not play timer command cue", error)
            stopPlayback()
            false
        }
    }

    private fun finishTimerPlayback() {
        if (playback == null) {
            refresh()
            return
        }
        // The last part of the track contains the end cue. Keep it playing after the counter stops.
        keepPlaybackFor(TimerPlayback.END_CUE_MILLIS)
    }

    private fun keepPlaybackFor(cueMillis: Long) {
        cueJob = scope.launch {
            delay(cueMillis + 100)
            cueJob = null
            stopPlayback()
            refresh()
        }
    }

    private fun startListening() {
        if (voiceJob?.isActive == true) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceFailed(SecurityException("Microphone permission was revoked"))
            return
        }
        voiceJob = scope.launch {
            try {
                VoiceCommands.listen(
                    applicationContext,
                    onListening = { voiceStatus = R.string.voice_listening },
                    onCommand = { setTimerRunning(this@TimerSoundService, it.running) }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                voiceFailed(error)
            } catch (error: LinkageError) {
                voiceFailed(error)
            }
        }
    }

    private fun voiceFailed(error: Throwable) {
        Log.w(TAG, "Voice recognition stopped", error)
        voiceEnabled = false
        voiceStatus = R.string.voice_error
        refresh()
    }

    private fun setVoicePreference(enabled: Boolean) {
        saveVoicePreference(this, enabled)
        voiceEnabled = enabled
        voiceStatus = if (enabled) R.string.voice_loading else null
    }

    private fun finish() {
        if (active === this) active = null
        voiceJob?.cancel()
        voiceJob = null
        stopPlayback()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foregroundTypes = 0
        stopSelf()
    }

    override fun onDestroy() {
        if (active === this) {
            active = null
            voiceEnabled = false
            voiceStatus = null
        }
        scope.cancel()
        stopPlayback()
        wakeLock?.release()
        super.onDestroy()
    }

    internal companion object {
        private const val TAG = "TimerSoundService"
        // These inlined flags also track local state. promote() masks unsupported platform flags.
        @SuppressLint("InlinedApi")
        private const val MEDIA = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        @SuppressLint("InlinedApi")
        private const val MICROPHONE = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        private const val CHANNEL_ID = "timer_sound"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP_VOICE = "com.mmz.pipetimer.STOP_VOICE"
        private const val EXTRA_INITIAL_TYPE = "foregroundType"

        // Activity and service callbacks both access the session on the main thread.
        private var active: TimerSoundService? = null
        private var startPending = false
        private var pendingCue: TimerCommandCue? = null
        private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var deadlineJob: Job? = null
        private val mediaRequested: Boolean
            get() = timerClock.isRunning || pendingCue != null
        var selectedDurationSeconds: Int? = null
        var voiceRequested by mutableStateOf(false)
            private set
        var voiceEnabled by mutableStateOf(false)
            private set
        var voiceStatus by mutableStateOf<Int?>(null)
            private set

        fun restoreTimer(context: Context) {
            if (!timerClock.isRunning) return
            watchDeadline()
            update(context)
        }

        fun setTimerRunning(context: Context, running: Boolean) {
            if (!running && !timerClock.isRunning) return
            if (!running) timerClock.stop()
            active?.stopPlayback()
            if (running) {
                timerClock.start(selectedDurationSeconds)
            }
            pendingCue = if (running) TimerCommandCue.START else TimerCommandCue.STOP
            deadlineJob?.cancel()
            deadlineJob = null
            watchDeadline()
            update(context)
        }

        private fun watchDeadline() {
            if (!timerClock.isRunning || timerClock.durationSeconds == null || deadlineJob?.isActive == true) return
            if (timerClock.completeIfDue()) {
                active?.finishTimerPlayback()
                return
            }
            deadlineJob = timerScope.launch {
                while (timerClock.isRunning) {
                    val frames = timerClock.remainingFrames ?: break
                    if (timerClock.completeIfDue()) {
                        active?.finishTimerPlayback()
                        break
                    }
                    delay((frames * 1000 / TimerPlayback.SAMPLE_RATE).coerceIn(16, 1000))
                }
            }
        }

        private fun saveVoicePreference(context: Context, enabled: Boolean) {
            voiceRequested = enabled
            context.getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("voiceEnabled", enabled).apply()
        }

        fun enableVoice(context: Context, enabled: Boolean) {
            saveVoicePreference(context, enabled)
            applyVoice(context, enabled)
        }

        fun restoreVoice(context: Context) {
            voiceRequested = context.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("voiceEnabled", false)
            if (!voiceRequested || voiceEnabled) return
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                applyVoice(context, true)
            } else {
                microphoneDenied()
            }
        }

        private fun applyVoice(context: Context, enabled: Boolean) {
            voiceEnabled = enabled
            voiceStatus = if (enabled) R.string.voice_loading else null
            update(context)
        }

        fun microphoneDenied() {
            voiceStatus = R.string.voice_permission_denied
        }

        fun endSession(context: Context) {
            pendingCue = null
            deadlineJob?.cancel()
            deadlineJob = null
            active?.stopPlayback()
            timerClock.reset()
            applyVoice(context, false)
        }

        private fun update(context: Context) {
            active?.let {
                it.refresh()
                return
            }
            if (startPending) return
            val initialType = when {
                mediaRequested -> MEDIA
                voiceEnabled -> MICROPHONE
                else -> return
            }

            try {
                val intent = Intent(context, TimerSoundService::class.java)
                    .putExtra(EXTRA_INITIAL_TYPE, initialType)
                ContextCompat.startForegroundService(context, intent)
                startPending = true
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not start the timer service", error)
                pendingCue = null
                if (voiceEnabled) {
                    voiceEnabled = false
                    voiceStatus = R.string.voice_error
                }
                timerClock.continueSilently()
            }
        }
    }
}
