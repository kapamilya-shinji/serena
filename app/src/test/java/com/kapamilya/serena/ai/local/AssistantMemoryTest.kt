package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.15.30: understanding remember, recall and forget, and never keeping secrets. */
class AssistantMemoryTest {
    @Test fun names() {
        assertEquals(AssistantMemory.Ask.Name("シンジ"), AssistantMemory.understand("私の名前はシンジです"))
        assertEquals(AssistantMemory.Ask.Name("シンジ"), AssistantMemory.understand("シンジって呼んで"))
        assertEquals(AssistantMemory.Ask.Name("Shinji"), AssistantMemory.understand("Call me Shinji"))
        assertEquals(AssistantMemory.Ask.Name("Shinji"), AssistantMemory.understand("my name is Shinji"))
        assertEquals(AssistantMemory.Ask.Name("Shinji"), AssistantMemory.understand("ang pangalan ko ay Shinji"))
        assertEquals(AssistantMemory.Ask.Name("Shinji"), AssistantMemory.understand("me llamo Shinji"))
        assertFalse(AssistantMemory.understand("私の名前は覚えとる？") is AssistantMemory.Ask.Name)
    }

    @Test fun rememberRecallForget() {
        assertEquals(AssistantMemory.Ask.Remember("全盲でTalkBackを使っとる"), AssistantMemory.understand("全盲でTalkBackを使っとるって覚えといて"))
        assertEquals(AssistantMemory.Ask.Remember("I like coffee"), AssistantMemory.understand("remember that I like coffee"))
        assertEquals(AssistantMemory.Ask.Recall, AssistantMemory.understand("何覚えとる？"))
        assertEquals(AssistantMemory.Ask.Recall, AssistantMemory.understand("What do you remember about me?"))
        assertEquals(AssistantMemory.Ask.ForgetAll, AssistantMemory.understand("全部忘れて"))
        assertEquals(AssistantMemory.Ask.Forget("コーヒー"), AssistantMemory.understand("コーヒーのことを忘れて"))
        assertNull(AssistantMemory.understand("今日のニュース"))
        assertNull(AssistantMemory.understand("これ覚えてる？"))
    }

    @Test fun secretsAreNeverKept() {
        listOf("パスワードはabc123", "カード番号 4111111111111111", "暗証番号は1234", "my password is hunter2", "123456").forEach { assertTrue(it, AssistantMemory.isSecret(it)) }
        listOf("コーヒーが好き", "全盲でTalkBackを使っとる", "I like jazz").forEach { assertFalse(it, AssistantMemory.isSecret(it)) }
    }
}
