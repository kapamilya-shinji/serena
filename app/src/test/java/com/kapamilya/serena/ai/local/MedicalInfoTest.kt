package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.15.28: sorting health questions, and keeping doses and emergencies safe. */
class MedicalInfoTest {
    @Test fun medicalQuestions() {
        listOf("インフルエンザの症状を教えて", "ロキソニンの副作用は？", "What are the symptoms of diabetes?", "Ano ang sintomas ng dengue",
            "efectos secundarios del ibuprofeno").forEach { assertTrue(it, MedicalInfo.isMedical(it)) }
        listOf("今日のニュース", "聞こえる？", "大谷の試合の結果").forEach { assertFalse(it, MedicalInfo.isMedical(it)) }
    }

    @Test fun doseAndEmergency() {
        assertTrue(MedicalInfo.asksDose("頭痛薬は何錠飲めばいい？"))
        assertTrue(MedicalInfo.asksDose("How many pills should I take?"))
        assertFalse(MedicalInfo.asksDose("インフルエンザの症状を教えて"))
        assertTrue(MedicalInfo.isEmergency("胸が痛くて息が苦しい"))
        assertTrue(MedicalInfo.isEmergency("I can't breathe"))
        assertFalse(MedicalInfo.isEmergency("風邪の症状"))
    }

    @Test fun terms() {
        assertEquals("インフルエンザ", MedicalInfo.term("インフルエンザの症状を教えて"))
        assertEquals("diabetes", MedicalInfo.term("What are the symptoms of diabetes?"))
    }

    @Test fun plainText() {
        val raw = "&lt;p&gt;Flu is a &lt;span class=\"qt0\"&gt;respiratory&lt;/span&gt; infection.&lt;/p&gt;&lt;p&gt;It spreads.&lt;/p&gt;"
        assertEquals("Flu is a respiratory infection. It spreads.", MedicalInfo.plain(raw))
        assertEquals("A. B.", MedicalInfo.sentences("A. B. C.", 2))
    }

    @Test fun onlyAMatchingTopicIsRead() {
        assertTrue(MedicalInfo.mentions("Influenza. Flu is a respiratory infection.", "Influenza"))
        assertTrue(MedicalInfo.mentions("Diabetes. Diabetes is a disease.", "diabetes"))
        assertFalse(MedicalInfo.mentions("Pain Relievers. Pain relievers are medicines.", "Loxoprofen"))
    }
}
