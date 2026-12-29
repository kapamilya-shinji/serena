package com.kapamilya.serena.timer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerAskTest {
    @Test fun asks() {
        assertTrue(TimerAsk.asksTimeLeft("タイマーあと何分？"))
        assertTrue(TimerAsk.asksTimeLeft("タイマーの残りは？"))
        assertTrue(TimerAsk.asksTimeLeft("How long is left on the timer?"))
        assertTrue(TimerAsk.asksTimeLeft("¿Cuánto le queda al temporizador?"))
    }

    @Test fun setsAreNotAsks() {
        assertFalse(TimerAsk.asksTimeLeft("タイマーを5分にセットして"))
        assertFalse(TimerAsk.asksTimeLeft("3分タイマーかけて"))
        assertFalse(TimerAsk.asksTimeLeft("set a timer for 5 minutes"))
        assertFalse(TimerAsk.asksTimeLeft("今日のニュース"))
    }
}
