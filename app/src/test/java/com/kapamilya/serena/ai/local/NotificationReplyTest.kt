package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationReplyTest {
    @Test fun replyWithWords() {
        assertEquals("今行くよ", NotificationReply.parse("今行くよって返信して"))
        assertEquals("ありがとう", NotificationReply.parse("「ありがとう」と返事して"))
        assertEquals("on my way", NotificationReply.parse("reply saying on my way"))
        assertEquals("ya voy", NotificationReply.parse("responde diciendo ya voy"))
    }
    @Test fun replyWithoutWords() {
        assertEquals("", NotificationReply.parse("返信して"))
        assertEquals("", NotificationReply.parse("reply to the message"))
    }
    @Test fun notReply() {
        assertEquals(null, NotificationReply.parse("今日のニュース"))
        assertEquals(null, NotificationReply.parse("Gmail を開いて既読にしてくれ"))
        assertEquals(null, NotificationReply.parse("未読の返信を読んで"))
        assertEquals(null, NotificationReply.parse("read the replies"))
    }
}
