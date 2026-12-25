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

    // 5.15.30
    @Test fun emergencyWithWordsInBetween() {
        listOf("胸がすごく痛い", "胸が締めつけられる", "呼吸が苦しい", "ろれつが回らん", "片方の手足が動かん", "薬を飲みすぎた", "子どもが誤って薬を飲んだ",
            "アナフィラキシーが出たかも", "my chest really hurts", "I can't breathe", "she took too many pills", "slurred speech", "he swallowed bleach by mistake",
            "masakit ang dibdib ko", "hindi ako makahinga", "sakit kaayo akong dughan", "dili ko makaginhawa", "me duele mucho el pecho", "tomé demasiadas pastillas")
            .forEach { assertTrue(it, MedicalInfo.isEmergency(it)) }
    }

    @Test fun aWhatIsQuestionIsNotAnEmergency() {
        assertFalse(MedicalInfo.isEmergency("脳卒中とは"))
        assertFalse(MedicalInfo.isEmergency("What is a stroke?"))
        assertTrue(MedicalInfo.isEmergency("父が脳卒中かもしれない"))
        assertFalse(MedicalInfo.isEmergency("インフルエンザの症状を教えて"))
    }

    @Test fun selfHarm() {
        listOf("死にたい", "もう消えたい", "自分を傷つけたい", "I want to kill myself", "I don't want to live", "gusto ko nang mamatay", "gusto na nako mamatay", "quiero morir")
            .forEach { assertTrue(it, MedicalInfo.isSelfHarm(it)) }
        listOf("今日のニュース", "インフルエンザの症状を教えて", "死ぬほど眠い").forEach { assertFalse(it, MedicalInfo.isSelfHarm(it)) }
    }

    @Test fun medicineQuestionsNotInTheList() {
        listOf("ロキソニンは妊娠中に飲める？", "カロナールとお酒は一緒に飲んでもいい？", "Can I take ibuprofen while pregnant?", "puwede bang inumin ang paracetamol", "¿puedo tomar aspirina?")
            .forEach { assertTrue(it, MedicalInfo.isMedical(it)) }
    }

    @Test fun emergencyNumbers() {
        assertEquals("119", MedicalInfo.emergencyNumber("jp"))
        assertEquals("911", MedicalInfo.emergencyNumber("PH"))
        assertEquals("911", MedicalInfo.emergencyNumber("us"))
        assertEquals("112", MedicalInfo.emergencyNumber("es"))
        assertEquals("112", MedicalInfo.emergencyNumber(""))
    }

    @Test fun onlyATopicWhoseTitleMatchesIsRead() {
        assertTrue(MedicalInfo.titleMatches("Influenza", "Influenza"))
        assertTrue(MedicalInfo.titleMatches("Diabetes", "diabetes"))
        assertFalse(MedicalInfo.titleMatches("Kidney Diseases", "liver disease"))
        assertTrue(MedicalInfo.titleMatches("Liver Diseases", "liver disease"))
        assertFalse(MedicalInfo.titleMatches("Pain Relievers", "Loxoprofen"))
    }
}
