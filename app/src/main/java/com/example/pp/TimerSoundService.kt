package com.example.pp

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class TimerSoundService : Service() {
    private var playback: TimerPlayback? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    // Audio has no fixed end time. The wake lock is released with the foreground service.
    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (playback != null) return START_NOT_STICKY

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.timer_sound_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openTimer = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.timer_sound_channel))
            .setContentText(getString(R.string.timer_sound_running))
            .setContentIntent(openTimer)
            .setOngoing(true)
            .setSilent(true)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
        )

        if (!TimerClock.needsPlayback) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        try {
            val audio = TimerPlayback.create(this, TimerClock.framesUntilNextSecond)
            playback = audio
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pp:timer-audio")
                .apply { acquire() }
            audio.start()
            TimerClock.attach(audio)
        } catch (failure: RuntimeException) {
            Log.e("TimerSoundService", "Could not start timer audio", failure)
            TimerClock.continueSilently()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        playback?.let {
            TimerClock.detach(it)
            it.release()
        }
        wakeLock?.release()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "timer_sound"
        const val NOTIFICATION_ID = 1
    }
}
