package com.mmz.pipetimer

import android.content.Context
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.ExternalResource

// Run outside the activity rule so the first frame and onResume see the test settings.
class TimerSettingsRule : ExternalResource() {
    private val settings by lazy {
        InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
    }
    private val keys = listOf("durationSeconds", "diameterMm", "voiceEnabled", "darkTheme")
    private lateinit var previous: Map<String, *>

    override fun before() {
        previous = settings.all
        settings.edit(commit = true) { keys.forEach { remove(it) } }
    }

    override fun after() {
        // Instrumentation can exit immediately after the final test.
        settings.edit(commit = true) {
            for (key in keys) {
                when (val value = previous[key]) {
                    is Int -> putInt(key, value)
                    is Boolean -> putBoolean(key, value)
                    else -> remove(key)
                }
            }
        }
    }
}
