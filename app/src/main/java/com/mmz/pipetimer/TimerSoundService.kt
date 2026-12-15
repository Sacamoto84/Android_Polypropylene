package com.mmz.pipetimer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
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
import androidx.core.content.edit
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
    private var retryPlayback = true

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        active = this
        startPending = false
        if (intent?.action == ACTION_STOP_VOICE) {
            voiceRequested = false
            voiceEnabled = false
            voiceStatus = null
        }
        // A request can be cancelled while Android is still starting the foreground service.
        val requestedType = intent?.getIntExtra(EXTRA_INITIAL_TYPE, 0) ?: 0
        refresh(requestedType)
        return START_NOT_STICKY
    }

    private fun refresh(initialType: Int = 0) {
        if (voiceEnabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            markVoiceDisabled(R.string.voice_permission_denied)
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
                soundUnavailable = timerClock.isRunning
                cuePending = false
                finish()
            }
            return
        }

        holdWakeLock()
        // Android may deliver the service start after the entire countdown has elapsed.
        // Choose the cue from the current state, never from the original command.
        val playCue = cuePending
        cuePending = false
        if (timerClock.isRunning && playback == null && !soundUnavailable) {
            if (playCue) retryPlayback = true
            timerClock.waitForSound()
            if (timerClock.completeIfDue()) {
                onTimerCompleted()
            } else {
                startPlayback(playStartCue = playCue)
            }
        } else if (playCue && timerClock.isCompleted) {
            finishTimerPlayback()
        } else if (playCue && timerClock.isStopped && !playCommandCue(TimerCommandCue.STOP)) {
            refresh()
            return
        }
        if (!play) stopPlayback()
        if (voiceEnabled) {
            startListening()
        } else {
            voiceJob?.cancel()
            voiceJob = null
            if (playback == null && !timerClock.isRunning) finish()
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

        val platformTypes = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> types
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> types and MEDIA
            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(listening), platformTypes)
        foregroundTypes = types
    }

    private fun updateNotification() {
        // Android 13+ still requires the notification passed to startForeground,
        // but the app does not request access to the notification drawer.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && foregroundTypes != 0) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.areNotificationsEnabled()) {
                manager.notify(NOTIFICATION_ID, notification(voiceEnabled))
            }
        }
    }

    private fun notification(listening: Boolean): Notification {
        val message = when {
            soundUnavailable && timerClock.isRunning -> R.string.timer_sound_unavailable
            listening -> voiceStatus ?: R.string.voice_loading
            else -> R.string.timer_sound_running
        }
        val openTimer = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(if (listening) R.string.voice_control else R.string.timer_sound_channel))
            .setContentText(getString(message))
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
        return notification.build()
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
            if (soundUnavailable) {
                soundUnavailable = false
                updateNotification()
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not start timer audio", error)
            stopPlayback()
            timerClock.playbackStartFailed()
            soundUnavailable = true
            updateNotification()
        }
    }

    private fun checkPlayback() {
        if (timerClock.recoverStalledPlayback()) {
            stopPlayback()
            soundUnavailable = true
            updateNotification()
        }
        if (soundUnavailable && retryPlayback) {
            retryPlayback = false
            timerClock.waitForSound()
            if (timerClock.remainingFrames != 0L) startPlayback(playStartCue = false)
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
            try {
                val cue = TimerPlayback.createEndCue()
                playback = cue
                cue.start()
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not play end cue", error)
                stopPlayback()
                refresh()
                return
            }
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
                    onMicrophoneState = { muted ->
                        voiceStatus = if (muted) R.string.voice_muted else R.string.voice_listening
                        updateNotification()
                    },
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
        markVoiceDisabled(R.string.voice_error)
        refresh()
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

    override fun onTaskRemoved(rootIntent: Intent?) {
        // stopWithTask would also stop playback when only one of several tasks is removed.
        if (timerTaskIds().isEmpty()) {
            endSession(this)
        }
        super.onTaskRemoved(rootIntent)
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
        private var cuePending = false
        private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var deadlineJob: Job? = null
        private var session: TimerSession? = null
        var soundUnavailable by mutableStateOf(false)
            private set
        private val mediaRequested: Boolean
            get() = timerClock.isRunning || cuePending
        var preset by mutableStateOf(TimerPreset())
            private set
        // A permission revocation and re-grant can both happen while the process is dead.
        // Only an explicit switch action in this process authorizes recording.
        private var voiceRequested = false
        var voiceEnabled by mutableStateOf(false)
            private set
        var voiceStatus by mutableStateOf<Int?>(null)
            private set

        fun beginSession(context: Context, id: String?, taskId: Int) {
            val otherTasks = context.timerTaskIds() - taskId
            if (session == null) {
                val settings = context.getSharedPreferences("settings", MODE_PRIVATE)
                if (settings.contains("voiceEnabled")) settings.edit { remove("voiceEnabled") }
                preset = TimerPreset(
                    settings.getInt("durationSeconds", 0).takeIf { it > 0 },
                    settings.getInt("diameterMm", 0).takeIf { it > 0 }
                )
                val current = TimerSession.open(context, id, otherTasks)
                session = current
                current.load()?.let(timerClock::restore)
            }
            session?.save(timerClock.snapshot(), otherTasks + taskId)
        }

        fun selectPreset(context: Context, selection: TimerPreset) {
            if (timerClock.isRunning) return
            preset = selection
            context.getSharedPreferences("settings", MODE_PRIVATE).edit {
                putInt("durationSeconds", selection.seconds ?: 0)
                putInt("diameterMm", selection.diameterMm ?: 0)
            }
        }

        fun saveSession(): String? = session?.apply { save(timerClock.snapshot()) }?.id

        fun restoreTimer(context: Context) {
            if (!timerClock.isRunning) return
            watchDeadline()
            update(context)
        }

        fun setTimerRunning(context: Context, running: Boolean) {
            // Repeated voice commands must not restart a timer already in progress.
            if (running == timerClock.isRunning) return
            if (!running) {
                if (timerClock.recoverStalledPlayback()) active?.stopPlayback()
                timerClock.stop()
                if (timerClock.isCompleted) {
                    onTimerCompleted()
                    return
                }
            }
            active?.stopPlayback()
            if (running) {
                soundUnavailable = false
                timerClock.start(preset.seconds)
            }
            saveSession()
            cuePending = true
            deadlineJob?.cancel()
            deadlineJob = null
            watchDeadline()
            update(context)
        }

        private fun onTimerCompleted() {
            saveSession()
            // An existing track already contains the end cue. A pending service needs its own.
            cuePending = active == null && (cuePending || startPending)
            active?.finishTimerPlayback()
        }

        private fun watchDeadline() {
            if (!timerClock.isRunning || deadlineJob?.isActive == true) return
            if (timerClock.completeIfDue()) {
                onTimerCompleted()
                return
            }
            deadlineJob = timerScope.launch {
                while (timerClock.isRunning) {
                    active?.checkPlayback()
                    if (timerClock.completeIfDue()) {
                        onTimerCompleted()
                        break
                    }
                    val frames = timerClock.remainingFrames ?: TimerPlayback.SAMPLE_RATE.toLong()
                    delay((frames * 1000 / TimerPlayback.SAMPLE_RATE).coerceIn(16, 200))
                }
            }
        }

        fun enableVoice(context: Context, enabled: Boolean) {
            voiceRequested = enabled
            applyVoice(context, enabled)
        }

        fun restoreVoice(context: Context) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                if (voiceRequested || voiceEnabled) microphoneDenied(context)
                return
            }
            if (voiceStatus == R.string.voice_permission_denied) voiceStatus = null
            if (voiceRequested && !voiceEnabled) applyVoice(context, true)
        }

        private fun applyVoice(context: Context, enabled: Boolean) {
            voiceEnabled = enabled
            voiceStatus = if (enabled) R.string.voice_loading else null
            update(context)
        }

        private fun markVoiceDisabled(status: Int) {
            voiceRequested = false
            voiceEnabled = false
            voiceStatus = status
        }

        fun microphoneDenied(context: Context) {
            markVoiceDisabled(R.string.voice_permission_denied)
            update(context)
        }

        fun endSession(context: Context) {
            cuePending = false
            deadlineJob?.cancel()
            deadlineJob = null
            active?.stopPlayback()
            timerClock.reset()
            session?.clear()
            session = null
            soundUnavailable = false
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
                soundUnavailable = timerClock.isRunning
                cuePending = false
                if (voiceEnabled) {
                    markVoiceDisabled(R.string.voice_error)
                }
                timerClock.continueSilently()
            }
        }
    }
}
