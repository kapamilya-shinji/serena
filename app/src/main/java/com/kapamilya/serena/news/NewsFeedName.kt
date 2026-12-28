package com.kapamilya.serena.news

/**
 * 5.15.62 (Shinji: "そのバグ自体直しとけ"): a news source can fall back to another outlet's feed (ABS-CBN's list
 * ends with GMA's feed). The articles are then named after the outlet they really come from, not the source
 * that was asked for. Pure, for tests.
 */
object NewsFeedName {
    private val BY_HOST = listOf(
        "gmanetwork.com" to "GMA News"
    )

    /** ABS-CBN's feeds, newest address first (5.15.62: its old /rss address now ends in an error), then GMA's as the stand-in. */
    val ABS_CBN_FEEDS = listOf(
        "https://www.abs-cbn.com/feed",
        "https://news.abs-cbn.com/rss",
        "https://news.google.com/rss/search?q=site:abs-cbn.com&hl=en-PH&gl=PH&ceid=PH:en",
        "https://data.gmanetwork.com/gno/rss/news/feed.xml"
    )

    /** What to do when the outlet asked for can't be read and another outlet's feed could stand in (Shinji, Dec 28). */
    enum class Fallback { ASK, ALWAYS, NEVER }

    fun fallbackOf(stored: Int): Fallback = Fallback.values().getOrElse(stored) { Fallback.ASK }

    /** The feeds of the outlet asked for, and the stand-in feeds of other outlets, in their order. */
    fun split(feeds: List<String>, asked: String): Pair<List<String>, List<String>> =
        feeds.partition { forFeed(it, asked) == asked }

    /** The outlet's name for articles from [feedUrl]; [asked] when the feed belongs to the source asked for. */
    fun forFeed(feedUrl: String, asked: String): String {
        val host = try { java.net.URI(feedUrl).host?.lowercase() } catch (_: Exception) { null } ?: return asked
        return BY_HOST.firstOrNull { (h, _) -> host == h || host.endsWith(".$h") }?.second ?: asked
    }
}
