package com.kapamilya.serena.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechHistoryTest {
    @Test fun newestFirstAndOnlyBefore() {
        SpeechHistory.clear()
        SpeechHistory.add("Gmail", 1); SpeechHistory.add("受信トレイ", 2); SpeechHistory.add("未読 3件", 3); SpeechHistory.add("アシスタントです", 10)
        assertEquals(listOf("未読 3件", "受信トレイ"), SpeechHistory.lastBefore(5, 2))
    }
    @Test fun keepsAtMostThirtyAndNoRepeats() {
        SpeechHistory.clear()
        repeat(40) { SpeechHistory.add("item $it", it.toLong()) }
        SpeechHistory.add("item 39", 100)
        assertEquals(5, SpeechHistory.lastBefore(1000).size)
        assertEquals("item 39", SpeechHistory.lastBefore(1000).first())
        assertEquals(30, SpeechHistory.lastBefore(1000, 100).size)
    }
}
