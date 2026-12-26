package com.kapamilya.serena.browser.core

import java.net.URLEncoder
import java.util.Locale

/** What the person typed or another app sent, turned into an address, or into words to search for. */
sealed class Typed {
    data class Go(val url: String) : Typed()
    data class Search(val words: String) : Typed()
    /** An address this browser never opens, such as javascript: or file:. */
    data class Refused(val scheme: String) : Typed()
    object Nothing : Typed()
}

object Address {
    private val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(.*)$", RegexOption.DOT_MATCHES_ALL)
    private val port = Regex("^\\d{1,5}([/?#].*)?$")
    private val host = Regex("^[\\p{L}\\p{N}]([\\p{L}\\p{N}\\p{M}_-]*[\\p{L}\\p{N}\\p{M}])?(\\.[\\p{L}\\p{N}]([\\p{L}\\p{N}\\p{M}_-]*[\\p{L}\\p{N}\\p{M}])?)+\\.?$")
    private val ip4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    /** Schemes that could run code in a page or read this phone. */
    private val never = setOf("javascript", "file", "content", "data", "blob", "filesystem", "chrome", "about", "view-source", "android-app", "jar", "ws", "wss", "ftp")

    fun read(text: String): Typed {
        // Full-width letters are what a Japanese keyboard gives for an address.
        val s = narrow(text.trim())
        if (s.isEmpty()) return Typed.Nothing
        val spaces = s.any { it.isWhitespace() }
        scheme.matchEntire(s)?.let { m ->
            val name = m.groupValues[1].lowercase(Locale.ROOT); val rest = m.groupValues[2]
            if (name == "http" || name == "https") {
                val u = "$name:" + (if (rest.startsWith("//")) rest else "//" + rest.trimStart('/'))
                return if (!spaces && hostOf(u).isNotEmpty()) Typed.Go(u) else Typed.Search(text.trim())
            }
            // "example.com:8080" looks like a scheme, and so does "note: buy milk".
            if (name in never && !spaces) return Typed.Refused(name)
            if (!spaces && port.matches(rest) && (name.contains('.') || name == "localhost")) return Typed.Go(first(name) + s)
            return Typed.Search(text.trim())
        }
        if (spaces) return Typed.Search(text.trim())
        val h = s.substringBefore('/').substringBefore('?').substringBefore('#')
        val bare = h.substringBefore(':')
        val afterPort = h.substringAfter(':', "")
        if (afterPort.isNotEmpty() && !port.matches(afterPort)) return Typed.Search(text.trim())
        if (h.contains('@')) return Typed.Search(text.trim())
        val looksLikeHost = ip4.matches(bare) || bare == "localhost" ||
            (host.matches(bare) && bare.trimEnd('.').substringAfterLast('.').let { it.length >= 2 && it.any(Char::isLetter) })
        return if (looksLikeHost) Typed.Go(first(bare) + s) else Typed.Search(text.trim())
    }

    /** Addresses without http or https are tried in the safe way first; things in the home have no certificate. */
    private fun first(host: String) = if (isLocal(host)) "http://" else "https://"

    fun hostOf(url: String): String {
        val m = Regex("^https?://([^/?#]*)", RegexOption.IGNORE_CASE).find(url.replace('\\', '/')) ?: return ""
        val a = m.groupValues[1].substringAfterLast('@')
        val h = if (a.startsWith("[")) a.substringBefore(']') + "]" else a.substringBefore(':')
        return h.trimEnd('.').lowercase(Locale.ROOT)
    }

    fun isWeb(url: String?) = url != null && (url.startsWith("https://", true) || url.startsWith("http://", true))
    fun isPlain(url: String?) = url != null && url.startsWith("http://", true)
    fun secure(url: String) = "https" + url.substring(4)

    /** The phone itself, the home network: no outside certificate can exist for these. */
    fun isLocal(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.startsWith("[")) return true
        if (!ip4.matches(h)) return !h.contains('.')
        val p = h.split('.').map { it.toIntOrNull() ?: 256 }
        return p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 169 && p[1] == 254)
    }

    fun withoutFragment(url: String) = url.substringBefore('#')

    private fun narrow(s: String): String = buildString {
        for (c in s) append(when {
            c in '\uFF01'..'\uFF5E' -> c - 0xFEE0
            c == '\u3002' || c == '\uFF61' -> if (s.any { it in 'a'..'z' || it in '\uFF41'..'\uFF5A' }) '.' else c
            c == '\u3000' -> ' '
            else -> c
        })
    }
}

/** Places to search. The words go only to the one that is chosen. */
enum class SearchPlace(val title: String, private val start: String) {
    GOOGLE("Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("Bing", "https://www.bing.com/search?q="),
    YAHOO_JAPAN("Yahoo! JAPAN", "https://search.yahoo.co.jp/search?p="),
    WIKIPEDIA("Wikipedia", "");

    fun url(words: String, language: String): String {
        val q = URLEncoder.encode(words, "UTF-8")
        return if (this == WIKIPEDIA) "https://${wiki(language)}.wikipedia.org/w/index.php?search=$q" else start + q
    }
    private fun wiki(language: String) = when (language) { "fil" -> "tl"; "ja", "tl", "ceb", "es", "en" -> language; else -> "en" }
}
