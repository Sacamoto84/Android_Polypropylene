package com.mmz.pipetimer

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimerSessionTest {
    @Test
    fun newWindowRestoresOnlyWhenAnotherOwnerSurvivesProcessDeath() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val original = TimerSession(context)
        val clock = TimerClock().apply { start(50) }
        try {
            val saved = clock.snapshot()
            original.save(saved, setOf(11, 12))
            val newWindow = TimerSession.open(context, null, setOf(12))
            assertEquals(original.id, newWindow.id)
            assertEquals(saved, newWindow.load())
            newWindow.save(saved, setOf(12, 13))
            assertEquals(saved, TimerSession.open(context, null, setOf(13)).load())
            assertEquals(saved, TimerSession.open(context, original.id, emptySet()).load())
            assertNull(TimerSession.open(context, null, setOf(11)).load())
            assertNull(TimerSession.open(context, null, emptySet()).load())
        } finally {
            original.clear()
        }
    }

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
