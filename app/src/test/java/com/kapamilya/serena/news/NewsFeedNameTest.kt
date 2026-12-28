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
}
