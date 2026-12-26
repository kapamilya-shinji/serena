package com.kapamilya.serena.browser.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** One remembered page. */
data class Page(val url: String, val title: String, val time: Long)

/**
 * Bookmarks, history and the open tabs, each in a small file of this app that no other app can read and that is left
 * out of backups. Writing happens through [later], in order, so a slow phone does not make the screen wait. A file that cannot be read is set aside, never a reason to stop.
 */
class Shelf(private val dir: File, private val now: () -> Long = System::currentTimeMillis, private val later: (() -> Unit) -> Unit = { it() }) {
    companion object { const val HISTORY_LIMIT = 2000; const val KEEP_DAYS = 90L }

    private var marks: MutableList<Page> = read("bookmarks.json")
    private var past: MutableList<Page> = read("history.json").filter { it.time > now() - KEEP_DAYS * 86_400_000L }.toMutableList()

    val bookmarks: List<Page> get() = marks.toList()
    /** Newest first. */
    val history: List<Page> get() = past.asReversed().toList()

    fun isMarked(url: String) = marks.any { it.url == url }
    fun mark(url: String, title: String) { if (Address.isWeb(url)) { marks.removeAll { it.url == url }; marks.add(Page(url, title.take(300), now())); write("bookmarks.json", marks) } }
    fun rename(url: String, title: String) { val i = marks.indexOfFirst { it.url == url }; if (i >= 0) { marks[i] = marks[i].copy(title = title.take(300)); write("bookmarks.json", marks) } }
    fun unmark(url: String) { if (marks.removeAll { it.url == url }) write("bookmarks.json", marks) }

    fun visited(url: String, title: String) {
        if (!Address.isWeb(url)) return
        past.removeAll { it.url == url }
        past.add(Page(url, title.take(300), now()))
        while (past.size > HISTORY_LIMIT) past.removeAt(0)
        write("history.json", past)
    }
    fun forget(url: String) { if (past.removeAll { it.url == url }) write("history.json", past) }
    fun forgetSite(host: String) { val o = SiteName.owner(host); if (past.removeAll { SiteName.owner(Address.hostOf(it.url)) == o }) write("history.json", past) }
    fun forgetAll() { past.clear(); write("history.json", past) }

    /** Remembered pages that fit what is being typed. Looked up here only; nothing typed is sent anywhere. */
    fun suggest(typed: String, max: Int = 6): List<Page> {
        val q = typed.trim().lowercase()
        if (q.length < 2) return emptyList()
        return (marks.asReversed() + past.asReversed()).asSequence()
            .filter { it.title.lowercase().contains(q) || it.url.substringAfter("://").lowercase().contains(q) }
            .distinctBy { it.url }.take(max).toList()
    }

    fun saveTabs(tabs: List<Page>, current: Int) {
        val o = JSONObject().put("current", current).put("tabs", array(tabs))
        replace("tabs.json", o.toString())
    }
    fun openTabs(): Pair<List<Page>, Int> = try {
        val o = JSONObject(File(dir, "tabs.json").readText())
        val l = pages(o.getJSONArray("tabs"))
        l to o.optInt("current", 0).coerceIn(0, maxOf(0, l.size - 1))
    } catch (_: Exception) { emptyList<Page>() to 0 }
    fun forgetTabs() = later { File(dir, "tabs.json").delete() }

    private fun array(l: List<Page>) = JSONArray().also { a -> l.forEach { a.put(JSONObject().put("u", it.url).put("t", it.title).put("d", it.time)) } }
    private fun pages(a: JSONArray) = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Page(it.optString("u"), it.optString("t"), it.optLong("d")) } }.filter { Address.isWeb(it.url) }

    private fun read(name: String): MutableList<Page> {
        val f = File(dir, name)
        if (!f.exists()) return ArrayList()
        return try { pages(JSONArray(f.readText())).toMutableList() } catch (_: Exception) {
            f.renameTo(File(dir, "$name.unreadable")); ArrayList()
        }
    }
    private fun write(name: String, l: List<Page>) = replace(name, array(l).toString())

    /** Written next to the old file and then put in its place, so a stop in the middle loses nothing. */
    private fun replace(name: String, text: String) = later {
        try {
            dir.mkdirs()
            val t = File(dir, "$name.new")
            FileOutputStream(t).use { it.write(text.toByteArray()); it.fd.sync() }
            if (!t.renameTo(File(dir, name))) t.delete()
        } catch (_: Exception) { /* a full phone must not stop the browsing */ }
    }
}
