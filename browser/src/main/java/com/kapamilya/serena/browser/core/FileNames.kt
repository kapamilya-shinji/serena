package com.kapamilya.serena.browser.core

import java.net.URLDecoder
import java.nio.charset.Charset
import java.util.Locale

/** The name for a downloaded file. A site chooses it, so it is cleaned before anybody hears it or the phone uses it. */
object FileNames {
    private val star = Regex("filename\\*\\s*=\\s*\"?([^'\";]+)'[^']*'([^;\"]+)", RegexOption.IGNORE_CASE)
    private val quoted = Regex("filename\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\"", RegexOption.IGNORE_CASE)
    private val plain = Regex("filename\\s*=\\s*([^;\"]+)", RegexOption.IGNORE_CASE)

    fun of(url: String, disposition: String?, mime: String?, extensionFor: (String) -> String?): String {
        var name = disposition?.let { fromHeader(it) }.orEmpty()
        if (clean(name).isEmpty()) name = if (Address.isWeb(url)) decode(url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', "").trimEnd('/').substringAfterLast('/')) else ""
        name = clean(name).ifEmpty { "download" }
        val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val ext = name.substringAfterLast('.', "")
        // "page.php" that is really a PDF gets the ending that lets the right app open it.
        if (type.isNotEmpty() && type != "application/octet-stream" && type != "binary/octet-stream" && type != "application/force-download") {
            val right = extensionFor(type)
            if (right != null && (ext.isEmpty() || ext.length > 5 || ext.lowercase(Locale.ROOT) in setOf("php", "asp", "aspx", "cgi", "jsp", "do"))) name = name.removeSuffix(".$ext") + "." + right
        }
        return name
    }

    private fun fromHeader(h: String): String {
        star.find(h)?.let { m ->
            try { return URLDecoder.decode(m.groupValues[2].trim().replace("+", "%2B"), Charset.forName(m.groupValues[1].trim()).name()) } catch (_: Exception) { /* the plain name below */ }
        }
        val raw = quoted.find(h)?.groupValues?.get(1)?.replace(Regex("\\\\(.)"), "$1") ?: plain.find(h)?.groupValues?.get(1)?.trim() ?: return ""
        // Many Japanese servers send UTF-8 bytes that arrive as Latin letters.
        if (raw.any { it.code in 0x80..0xFF } && raw.all { it.code <= 0xFF }) {
            val u = String(raw.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
            if (!u.contains('\uFFFD')) return u
        }
        return if (raw.contains('%')) decode(raw) else raw
    }

    private fun decode(s: String) = try { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { s }

    fun clean(s: String): String {
        var n = s.replace('\\', '/').substringAfterLast('/')
        // Direction marks can make "exe.jpg" out of "gpj.exe".
        n = n.filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }
        n = n.replace(Regex("[:*?\"<>|]"), "_").replace(Regex("\\s+"), " ").trim().trimStart('.').trim()
        if (n.length > 120) { val e = n.substringAfterLast('.', "").take(10); n = n.take(105) + if (e.isEmpty()) "" else ".$e" }
        return n.trimEnd('.', ' ')
    }

    /** Files that can change the phone or a computer when they are opened. */
    fun canHarm(name: String): Boolean = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in
        setOf("apk", "apks", "xapk", "apkm", "aab", "dex", "jar", "exe", "msi", "bat", "cmd", "com", "scr", "ps1", "vbs", "js", "sh", "run", "deb", "rpm", "dmg", "pkg", "appimage", "iso", "lnk", "reg", "html", "htm", "svg")
    fun isApp(name: String): Boolean = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("apk", "apks", "xapk", "apkm", "aab")
}
