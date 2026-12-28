package com.kapamilya.serena.news

import org.junit.Assert.assertEquals
import org.junit.Test

class NewsFeedNameTest {
    @Test fun gmaFeedIsCalledGma() {
        assertEquals("GMA News", NewsFeedName.forFeed("https://data.gmanetwork.com/gno/rss/news/feed.xml", "ABS-CBN News"))
    }

    @Test fun abscbnFeedsKeepTheirName() {
        assertEquals("ABS-CBN News", NewsFeedName.forFeed("https://news.abs-cbn.com/rss", "ABS-CBN News"))
        assertEquals("ABS-CBN News", NewsFeedName.forFeed("https://news.google.com/rss/search?q=site:abs-cbn.com", "ABS-CBN News"))
    }

    @Test fun othersUnchanged() {
        assertEquals("NHKニュース", NewsFeedName.forFeed("https://www3.nhk.or.jp/rss/news/cat0.xml", "NHKニュース"))
        assertEquals("BBC News World", NewsFeedName.forFeed("not a url", "BBC News World"))
        assertEquals("X", NewsFeedName.forFeed("https://fakegmanetwork.com/feed", "X"))
    }

    @Test fun absCbnFeedsSplitIntoOwnAndStandIn() {
        val (own, standIns) = NewsFeedName.split(NewsFeedName.ABS_CBN_FEEDS, "ABS-CBN News")
        assertEquals("https://www.abs-cbn.com/feed", own.first())
        assertEquals(3, own.size)
        assertEquals(listOf("https://data.gmanetwork.com/gno/rss/news/feed.xml"), standIns)
    }

    @Test fun askIsTheDefault() {
        assertEquals(NewsFeedName.Fallback.ASK, NewsFeedName.fallbackOf(0))
        assertEquals(NewsFeedName.Fallback.ALWAYS, NewsFeedName.fallbackOf(1))
        assertEquals(NewsFeedName.Fallback.NEVER, NewsFeedName.fallbackOf(2))
        assertEquals(NewsFeedName.Fallback.ASK, NewsFeedName.fallbackOf(9))
    }
}
