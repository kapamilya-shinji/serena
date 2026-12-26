package com.kapamilya.serena.browser.core

/**
 * Tries every address in the encrypted way first. Only when a site cannot do that is the person asked, once per site
 * and only until the app is closed.
 */
class HttpsFirst {
    private val allowed = HashSet<String>()
    private val tried = HashSet<String>()
    /** Sites whose address was typed without "http" or "https", so the encrypted way was our guess. */
    private val guessed = HashSet<String>()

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

    /** The person typed only a name; if nothing answers the encrypted way, the plain one may be offered. */
    fun guess(url: String) { if (url.startsWith("https://", true)) guessed.add(Address.hostOf(url)) }

    /** True when [url] was opened encrypted by our own choice, so the plain way can be offered when nothing answers. */
    fun wasOurs(url: String) = wasPlain(url) || (url.startsWith("https://", true) && Address.hostOf(url).let { it in guessed && it !in allowed })

    /**
     * True when somebody wrote "http" and we made it better. Only then is a wrong certificate no reason to stop: many
     * old sites have none of their own. For a typed name it is one, because it may be an attack on the way.
     */
    fun wasPlain(url: String) = url.startsWith("https://", true) && Address.hostOf(url).let { it in tried && it !in allowed }

    /** The encrypted way worked; a later plain link to the same site is made better again. */
    fun worked(url: String) { if (url.startsWith("https://", true)) Address.hostOf(url).let { tried.remove(it); guessed.remove(it) } }

    fun allowPlain(host: String) { allowed.add(host) }
}
