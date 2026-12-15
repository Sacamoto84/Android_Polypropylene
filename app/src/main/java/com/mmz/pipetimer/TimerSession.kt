package com.mmz.pipetimer

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import java.util.UUID

// Android can keep tasks after dropping every Activity instance in the process.
internal fun Context.timerTaskIds(): Set<Int> =
    getSystemService(ActivityManager::class.java).appTasks.mapNotNullTo(mutableSetOf()) { task ->
        val info = try {
            task.taskInfo ?: return@mapNotNullTo null
        } catch (_: IllegalArgumentException) {
            // The task was removed between listing it and reading its info.
            return@mapNotNullTo null
        }
        if (info.numActivities == 0) return@mapNotNullTo null
        @Suppress("DEPRECATION")
        val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.taskId else info.id
        id.takeIf { it >= 0 }
    }

internal class TimerSession(context: Context, val id: String = UUID.randomUUID().toString()) {
    private val store = context.getSharedPreferences("timerSession", Context.MODE_PRIVATE)
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun save(snapshot: TimerSnapshot, taskIds: Set<Int>? = null) {
        store.edit {
            if (taskIds != null) putStringSet("taskIds", taskIds.mapTo(mutableSetOf()) { it.toString() })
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

    companion object {
        fun open(context: Context, token: String?, otherTasks: Set<Int>): TimerSession {
            if (token != null) return TimerSession(context, token)
            // A new window can join a saved session only while another owner still exists.
            val store = context.getSharedPreferences("timerSession", Context.MODE_PRIVATE)
            val owners = store.getStringSet("taskIds", null).orEmpty()
            val previous = store.getString("id", null)
            return if (previous != null && otherTasks.any { it.toString() in owners }) {
                TimerSession(context, previous)
            } else {
                TimerSession(context)
            }
        }
    }
}
