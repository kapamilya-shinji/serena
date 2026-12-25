package com.kapamilya.serena.ai.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.15.30: asks to mark mails as read, from Shinji's own words in his test. */
class AssistantMarkReadTest {
    @Test fun shinjisWords() {
        assertTrue(AssistantMarkRead.wants("ホームに戻って Gmail を開いて既読にしてくれ"))
        assertTrue(AssistantHome.mentionsGoHome("ホームに戻って Gmail を開いて既読にしてくれ"))
        assertFalse(AssistantMarkRead.justThisOne("ホームに戻って Gmail を開いて既読にしてくれ"))
    }

    @Test fun otherWays() {
        listOf("既読にして", "未読のメールを全部既読にして", "読んだことにして", "基読にして", "mark them as read", "mark all as read",
            "markahan bilang nabasa", "marcar como leídos").forEach { assertTrue(it, AssistantMarkRead.wants(it)) }
        listOf("未読にして", "未読に戻して", "mark as unread", "今日のニュース", "メールを読んで").forEach { assertFalse(it, AssistantMarkRead.wants(it)) }
        assertTrue(AssistantMarkRead.justThisOne("このメールを既読にして"))
    }
}
