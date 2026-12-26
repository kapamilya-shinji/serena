package com.kapamilya.serena.browser.core

import java.net.IDN
import java.util.Locale

/** The name of a site, as something to listen to and to judge by ear. */
object SiteName {
    /** Endings under which people register names, where the last two parts alone do not say whose site it is. */
    private val twoPart = setOf("co", "ac", "go", "or", "ne", "gr", "ed", "lg", "ad", "com", "net", "org", "edu", "gov", "mil", "gob", "nom", "sch", "ngo", "gen", "ltd", "plc", "me", "nhs", "police", "web", "info", "id")
    /** Places where every visitor can put pages under a name of their own. */
    private val shared = setOf("github.io", "gitlab.io", "blogspot.com", "web.app", "firebaseapp.com", "pages.dev", "workers.dev", "vercel.app", "netlify.app", "herokuapp.com", "azurewebsites.net", "cloudfront.net", "amazonaws.com", "wordpress.com", "wixsite.com", "weebly.com", "glitch.me", "neocities.org", "fc2.com", "sakura.ne.jp", "xsrv.jp", "translate.goog")

    /** The part of the host that somebody owns: "login.example.co.jp" is "example.co.jp". */
    fun owner(host: String): String {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        if (Address.isLocal(h) || h.firstOrNull() == '[' || h.all { it.isDigit() || it == '.' }) return h
        val p = h.split('.')
        if (p.size <= 2) return h
        for (s in shared) if (h.endsWith(".$s")) return h.removeSuffix(".$s").substringAfterLast('.') + "." + s
        val n = if (p.last().length == 2 && p[p.size - 2] in twoPart) 3 else 2
        return p.takeLast(n).joinToString(".")
    }

    fun sameOwner(a: String, b: String) = owner(a) == owner(b)

    /** What to show and say: no "www.", and other alphabets as themselves, not as "xn--". */
    fun shown(host: String): String {
        val h = host.lowercase(Locale.ROOT).trimEnd('.').removePrefix("www.")
        if (!h.contains("xn--")) return h
        val u = try { IDN.toUnicode(h, IDN.ALLOW_UNASSIGNED) } catch (_: Exception) { return h }
        // A name made to look like another one is given in its raw form, which sounds as strange as it is.
        return if (looksForged(u)) h else u
    }

    /** Letters of other alphabets that look or sound like Latin ones: "pаypal" with a Russian "а". */
    fun looksForged(host: String): Boolean {
        val u = if (host.contains("xn--")) try { IDN.toUnicode(host, IDN.ALLOW_UNASSIGNED) } catch (_: Exception) { return true } else host
        val labels = u.split('.')
        val top = labels.last()
        return labels.dropLast(1).any { label ->
            val kinds = label.filter { it.isLetter() }.map { script(it) }.toSet()
            val lookalike = kinds.any { it == 'c' || it == 'g' }
            when {
                lookalike && 'l' in kinds -> true
                // Only look-alike letters, under an ending that is not of that alphabet.
                lookalike && top.all { it.code < 128 } && label.filter { it.isLetter() }.all { it in "аеорсухіјѕһԁԛԝӏοανρικυχτ" } -> true
                // Marks and invisible characters have no place in a name.
                label.any { Character.getType(it) == Character.FORMAT.toInt() } -> true
                else -> false
            }
        }
    }
    private fun script(c: Char): Char = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.LATIN -> 'l'
        Character.UnicodeScript.CYRILLIC -> 'c'
        Character.UnicodeScript.GREEK -> 'g'
        else -> 'o'
    }

    /** "google.com.sign-in.example.net": a known name in front of somebody else's. */
    fun borrowsName(host: String): String? {
        val own = owner(host)
        val front = host.lowercase(Locale.ROOT).trimEnd('.').removeSuffix(own).trimEnd('.')
        if (front.isEmpty()) return null
        return known.firstOrNull { k -> own != k && !own.endsWith(".$k") && (front == k || front.endsWith(".$k") || front.contains("$k.") || front.contains("$k-") || front.contains(k.replace('.', '-') + "-")) }
    }
    private val known = listOf("google.com", "apple.com", "icloud.com", "amazon.co.jp", "amazon.com", "microsoft.com", "paypal.com", "facebook.com", "instagram.com", "line.me", "rakuten.co.jp", "yahoo.co.jp", "docomo.ne.jp", "smbc.co.jp", "mufg.jp", "mizuhobank.co.jp", "japanpost.jp", "gcash.com", "bdo.com.ph", "bpi.com.ph")
}
