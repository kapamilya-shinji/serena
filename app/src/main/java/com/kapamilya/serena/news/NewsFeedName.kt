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

    /** The outlet's name for articles from [feedUrl]; [asked] when the feed belongs to the source asked for. */
    fun forFeed(feedUrl: String, asked: String): String {
        val host = try { java.net.URI(feedUrl).host?.lowercase() } catch (_: Exception) { null } ?: return asked
        return BY_HOST.firstOrNull { (h, _) -> host == h || host.endsWith(".$h") }?.second ?: asked
    }
}
