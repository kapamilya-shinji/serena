package com.kapamilya.serena.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerWatchTest {
    private val min = 60_000L

    @Test fun saysOneMinuteLeftOnce() {
        val w = TimerWatch()
        w.running("t", 5 * min, 0L)
        assertEquals(4 * min, w.nextCheckAtMs(0L))
        assertTrue(w.dueOneMinute(2 * min).isEmpty())
        assertEquals(1, w.dueOneMinute(4 * min).size)
        assertTrue(w.dueOneMinute(4 * min + 1000).isEmpty())
        assertNull(w.nextCheckAtMs(4 * min))
    }

    @Test fun aCancelledTimerIsNeverSaid() {
        val w = TimerWatch()
        w.running("t", 5 * min, 0L)
        w.gone("t")
        assertTrue(w.dueOneMinute(4 * min).isEmpty())
        assertNull(w.nextCheckAtMs(0L))
    }

    @Test fun aShortTimerIsNotSaidLate() {
        val w = TimerWatch()
        w.running("t", 30_000L, 0L)
        assertTrue(w.dueOneMinute(1000L).isEmpty())
    }

    @Test fun aResetTimerMayBeSaidAgain() {
        val w = TimerWatch()
        w.running("t", 5 * min, 0L)
        assertEquals(1, w.dueOneMinute(4 * min).size)
        w.running("t", 10 * min, 4 * min) // +5 min or restarted
        assertEquals(1, w.dueOneMinute(9 * min).size)
    }

    @Test fun secondsLeftSoonestFirst() {
        val w = TimerWatch()
        w.running("a", 10 * min, 0L); w.running("b", 2 * min, 0L)
        assertEquals(listOf(120L, 600L), w.secondsLeft(0L))
    }
}
