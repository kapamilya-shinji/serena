package com.kapamilya.serena.browser.core

/**
 * Leaves out advertising and tracking that comes from other companies than the page itself. For somebody who listens
 * to a page, every advert is a detour. This is comfort, not protection: the engine does not ask about every request.
 */
class AdBlock(lines: Sequence<String>) {
    private val hosts: Set<String> = lines.map { it.substringBefore('#').trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
    val size get() = hosts.size

    fun listed(host: String): Boolean {
        var h = host
        while (true) {
            if (h in hosts) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }

    /** [pageHost] is the site that is open, [url] something it asks for. A site's own things always pass. */
    fun blocks(pageHost: String, url: String): Boolean {
        val h = Address.hostOf(url)
        return h.isNotEmpty() && pageHost.isNotEmpty() && listed(h) && !SiteName.sameOwner(h, pageHost)
    }
}
