package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** 5.15.27: sorting assistant requests into web lookups. */
class AssistantWebTest {
    @Test fun kinds() {
        assertEquals("news", AssistantWeb.kind("今日のニュース"))
        assertEquals("news", AssistantWeb.kind("NHKのニュースを読んで"))
        assertEquals("weather", AssistantWeb.kind("明日の天気は？"))
        assertEquals("weather", AssistantWeb.kind("What's the weather like?"))
        assertEquals("sports", AssistantWeb.kind("大谷の試合の結果"))
        assertEquals("earthquake", AssistantWeb.kind("さっき地震あった？"))
        assertEquals("currency", AssistantWeb.kind("100ドルは何円？"))
        assertEquals("who_what", AssistantWeb.kind("ChatGPTって何"))
        assertEquals("who_what", AssistantWeb.kind("who is Taylor Swift"))
        assertEquals("who_what", AssistantWeb.kind("Sino si Jose Rizal"))
        assertEquals("news", AssistantWeb.kind("balita ngayon"))
        assertEquals("news", AssistantWeb.kind("noticias de hoy"))
    }

    @Test fun notWebLookups() {
        assertNull(AssistantWeb.kind("聞こえる？"))
        assertNull(AssistantWeb.kind("ニュースのメールを開いて"))
        assertNull(AssistantWeb.kind("この画面には何が書いてある？"))
        assertNull(AssistantWeb.kind("通知を読んで"))
        assertNull(AssistantWeb.kind(""))
    }

    @Test fun topics() {
        assertEquals("大谷の試合", AssistantWeb.topic("大谷の試合の結果"))
        assertEquals("", AssistantWeb.topic("今日のニュース"))
        assertTrue(AssistantWeb.topic("大垣のニュースを教えて").startsWith("大垣"))
        assertEquals("Taylor Swift", AssistantWeb.wikiKeyword("who is Taylor Swift?"))
    }

    @Test fun newsUrls() {
        val ja = AssistantWeb.newsLocale(Locale.JAPANESE)
        assertEquals("ja-JP", ja.first)
        assertTrue(AssistantWeb.googleNewsSearchUrl("大谷", ja).startsWith("https://news.google.com/rss/search?q="))
        assertEquals("en-PH", AssistantWeb.newsLocale(Locale("tl")).first)
    }
}
