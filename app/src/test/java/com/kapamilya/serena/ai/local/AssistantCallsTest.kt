package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.15.12: understanding a spoken call request (no call is ever placed in a test). */
class AssistantCallsTest {
    @Test fun japaneseNames() {
        assertEquals(AssistantCalls.Target.Name("ジュン"), AssistantCalls.parse("ジュンに電話して"))
        assertEquals(AssistantCalls.Target.Name("ジュン"), AssistantCalls.parse("ジュンさんに電話かけて"))
        assertEquals(AssistantCalls.Target.Name("ジュン"), AssistantCalls.parse("ジュンさんの携帯に電話して"))
    }

    @Test fun numbers() {
        assertEquals(AssistantCalls.Target.Number("09012345678"), AssistantCalls.parse("090-1234-5678に電話して"))
        assertEquals(AssistantCalls.Target.Number("09012345678"), AssistantCalls.parse("０９０１２３４５６７８に電話"))
        assertEquals(AssistantCalls.Target.Number("119"), AssistantCalls.parse("119に電話して"))
    }

    @Test fun otherLanguages() {
        assertEquals(AssistantCalls.Target.Name("Maria"), AssistantCalls.parse("Call Maria"))
        assertEquals(AssistantCalls.Target.Name("Maria"), AssistantCalls.parse("Tawagan mo si Maria"))
        assertEquals(AssistantCalls.Target.Name("María"), AssistantCalls.parse("Llama a María"))
    }

    @Test fun notACall() {
        assertNull(AssistantCalls.parse("聞こえる？"))
        assertNull(AssistantCalls.parse("電話して"))
        assertNull(AssistantCalls.parse("今日の天気は？"))
    }

    @Test fun emergencyAndPaidNumbers() {
        assertTrue(AssistantCalls.isEmergency("110"))
        assertTrue(AssistantCalls.isEmergency("119"))
        assertTrue(AssistantCalls.isEmergency("911"))
        assertFalse(AssistantCalls.isEmergency("09012345678"))
        assertTrue(AssistantCalls.isPaidNumber("0570123456"))
        assertFalse(AssistantCalls.isPaidNumber("0312345678"))
    }

    @Test fun digitsAreSpokenInGroups() {
        assertEquals("0 9 0 1, 2 3 4 5, 6 7 8", AssistantCalls.spokenDigits("09012345678"))
    }

    @Test fun choices() {
        assertEquals(0, AssistantCalls.parseChoice("1番", 3))
        assertEquals(1, AssistantCalls.parseChoice("2番", 3))
        assertEquals(2, AssistantCalls.parseChoice("三番", 3))
        assertNull(AssistantCalls.parseChoice("4番", 3))
        assertNull(AssistantCalls.parseChoice(null, 3))
    }
}
