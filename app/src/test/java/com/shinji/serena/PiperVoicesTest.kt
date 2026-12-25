package com.shinji.serena

import com.kapamilya.serena.speech.PiperFemaleVoiceModel
import org.junit.Assert.assertEquals
import org.junit.Test

class PiperVoicesTest {
    @Test fun russianIsDmitriAndOldSettingStillWorks() {
        assertEquals("piper-ru-RU-dmitri-male", PiperFemaleVoiceModel.forLanguageOrVoiceId("ru").voiceId)
        assertEquals(PiperFemaleVoiceModel.RU_RU_FEMALE, PiperFemaleVoiceModel.forLanguageOrVoiceId("piper-ru-RU-irina-female"))
        assertEquals(PiperFemaleVoiceModel.RU_RU_FEMALE, PiperFemaleVoiceModel.forLanguageOrVoiceId("piper-ru-RU-dmitri-male"))
    }
}
