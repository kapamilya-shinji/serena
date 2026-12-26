package com.kapamilya.serena.browser.core

/**
 * Tries every address in the encrypted way first. Only when a site cannot do that is the person asked, once per site
 * and only until the app is closed.
 */
class HttpsFirst {
    private val allowed = HashSet<String>()
    private val tried = HashSet<String>()

    /** The address to open instead of [url], or null when it is fine as it is. */
    fun better(url: String): String? {
        if (!Address.isPlain(url)) return null
        val h = Address.hostOf(url)
        if (h.isEmpty() || Address.isLocal(h) || h in allowed) return null
        // Something like example.com:8080 has no fixed encrypted counterpart.
        if (Regex("^http://[^/?#]*:\\d+", RegexOption.IGNORE_CASE).containsMatchIn(url) && !Regex("^http://[^/?#]*:80([/?#]|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)) return null
        // The site itself sent us back from https to http: going on would never end.
        if (!tried.add(h)) return null
        return Address.secure(url).replaceFirst(Regex("^(https://[^/?#:]*):80(?=[/?#]|$)"), "$1")
    }

    /** True when [url] was only opened encrypted because of [better], so the plain way can be offered. */
    fun wasOurs(url: String) = Address.hostOf(url).let { it in tried && it !in allowed } && url.startsWith("https://", true)

    /** The encrypted way worked; a later plain link to the same site is made better again. */
    fun worked(url: String) { if (url.startsWith("https://", true)) tried.remove(Address.hostOf(url)) }

    fun allowPlain(host: String) { allowed.add(host) }
}
