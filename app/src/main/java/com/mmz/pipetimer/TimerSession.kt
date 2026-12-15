package com.mmz.pipetimer

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import java.util.UUID

// Only a recreated task has the token. A fresh launch must never resume an old timer.
internal class TimerSession(context: Context, val id: String = UUID.randomUUID().toString()) {
    private val store = context.getSharedPreferences("timerSession", Context.MODE_PRIVATE)
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun save(snapshot: TimerSnapshot) {
        store.edit {
            putString("id", id)
            putInt("boot", boot)
            putLong("frames", snapshot.frames)
            putLong("savedAtNanos", snapshot.savedAtNanos)
            putBoolean("running", snapshot.running)
            putInt("durationSeconds", snapshot.durationSeconds ?: 0)
            putBoolean("completed", snapshot.completed)
            putBoolean("stopped", snapshot.stopped)
        }
    }

    fun load(): TimerSnapshot? {
        if (store.getString("id", null) != id || store.getInt("boot", -1) != boot) return null
        val savedAt = store.getLong("savedAtNanos", -1)
        if (savedAt !in 0..SystemClock.elapsedRealtimeNanos()) return null
        return TimerSnapshot(
            store.getLong("frames", 0), savedAt, store.getBoolean("running", false),
            store.getInt("durationSeconds", 0).takeIf { it > 0 },
            store.getBoolean("completed", false), store.getBoolean("stopped", false)
        )
    }

    fun clear() = store.edit { clear() }
}
