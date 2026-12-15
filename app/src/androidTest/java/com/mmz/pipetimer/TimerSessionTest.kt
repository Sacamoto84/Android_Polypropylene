package com.mmz.pipetimer

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimerSessionTest {
    @Test
    fun backgroundCommandsSupersedeTheSavedActivityAndStayInTheirTask() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val session = TimerSession(context)
        val clock = TimerClock()
        try {
            session.save(clock.snapshot())
            clock.start(5)
            session.save(clock.snapshot())
            assertEquals(true, TimerSession(context, session.id).load()?.running)
            clock.stop()
            val stopped = clock.snapshot()
            session.save(stopped)
            assertEquals(stopped, TimerSession(context, session.id).load())
            assertNull(TimerSession(context).load())
            session.clear()
            assertNull(TimerSession(context, session.id).load())
        } finally {
            session.clear()
        }
    }
}
