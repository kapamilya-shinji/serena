package com.kapamilya.serena.browser.core

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** What page.js answers. A page can put anything in here, so every text is cut and cleaned and nothing is trusted. */
object PageAnswers {
    enum class Kind(val code: String) { HEADING("h"), LINK("a"), BUTTON("b"), FIELD("f"), PART("l"), IMAGE("i"), TABLE("t"), MEDIA("m"), FRAME("x") }

    class Item(val kind: Kind, val type: String, val name: String, val ref: Int, val url: String, val state: Set<String>, val problem: String) {
        val level get() = type.toIntOrNull()?.coerceIn(1, 6) ?: 2
    }
    class Items(val list: List<Item>, val whole: Boolean)
    class Window(val ref: Int, val name: String, val cookies: Boolean)
    class Summary(val headings: Int, val links: Int, val fields: Int, val buttons: Int, val frames: Int, val password: Boolean, val main: Boolean, val windows: List<Window>)
    class Link(val text: String, val url: String)
    class Block(val kind: String, val level: Int, val text: String, val links: List<Link>)
    class Reading(val title: String, val by: String, val language: String, val blocks: List<Block>, val whole: Boolean, val article: Boolean)
    class Hit(val ref: Int, val text: String)
    class Landing(val ok: Boolean, val name: String)

    /** evaluateJavascript gives a JSON string that holds our JSON text. */
    private fun open(raw: String?): JSONObject? = try {
        val inner = raw?.let { JSONTokener(it).nextValue() } as? String
        inner?.let { JSONObject(it) }?.takeIf { !it.has("error") }
    } catch (_: Exception) { null } catch (_: StackOverflowError) { null }

    private fun JSONObject.text(key: String, max: Int = 400): String = (opt(key) as? String).orEmpty().filter { it >= ' ' }.take(max)
    private fun JSONObject.count(key: String) = optInt(key, 0).coerceIn(0, 99_999)
    private inline fun <T : Any> JSONArray?.each(max: Int, read: (JSONObject) -> T?): List<T> {
        val out = ArrayList<T>()
        if (this != null) for (i in 0 until minOf(length(), max)) optJSONObject(i)?.let(read)?.let(out::add)
        return out
    }
    private fun web(u: String) = if (Address.isWeb(u) && Address.hostOf(u).isNotEmpty()) u else ""

    fun items(raw: String?): Items? = open(raw)?.let { o ->
        Items(o.optJSONArray("items").each(2000) { i ->
            val kind = Kind.entries.firstOrNull { it.code == i.optString("k") } ?: return@each null
            val s = i.optJSONArray("s")
            Item(kind, i.text("v", 20), i.text("n"), i.optInt("r", -1), web(i.text("u", 4000)),
                if (s == null) emptySet() else (0 until minOf(s.length(), 10)).map { s.optString(it).take(20) }.toSet(), i.text("e", 200))
        }, o.optBoolean("whole", true))
    }

    private fun windows(a: JSONArray?) = a.each(10) { Window(it.optInt("r", -1), it.text("n", 130), it.optBoolean("c")) }
    fun windows(raw: String?): List<Window>? = open(raw)?.let { windows(it.optJSONArray("windows")) }

    fun summary(raw: String?): Summary? = open(raw)?.let {
        Summary(it.count("h"), it.count("a"), it.count("f"), it.count("b"), it.count("x"), it.optBoolean("password"), it.optBoolean("main"), windows(it.optJSONArray("windows")))
    }

    fun reading(raw: String?): Reading? = open(raw)?.let { o ->
        Reading(o.text("title"), o.text("by", 130), o.text("lang", 20).takeIf { Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]+)*").matches(it) }.orEmpty(),
            o.optJSONArray("blocks").each(3000) { b ->
                val t = b.text("t", 6000)
                if (t.isEmpty()) null else Block(b.text("k", 2), b.text("v", 2).toIntOrNull()?.coerceIn(1, 6) ?: 2, t,
                    b.optJSONArray("l").each(20) { l -> web(l.text("u", 4000)).takeIf { it.isNotEmpty() }?.let { u -> Link(l.text("t", 130), u) } })
            }, o.optBoolean("whole", true), o.optBoolean("article"))
    }

    fun hits(raw: String?): List<Hit>? = open(raw)?.let { o -> o.optJSONArray("hits").each(100) { Hit(it.optInt("r", -1), it.text("n")) } }
    fun landing(raw: String?): Landing = open(raw)?.let { Landing(it.optBoolean("ok"), it.text("n")) } ?: Landing(false, "")
    fun number(raw: String?): Int = open(raw)?.count("n") ?: 0
}
