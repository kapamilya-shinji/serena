package com.kapamilya.serena.browser

import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/** Asks a page something with assets/page.js. The page itself has no way to call the app. */
class PageScript(private val c: Context) {
    private fun asset(name: String) = c.assets.open(name).bufferedReader().use { it.readText() }
    private val page by lazy { asset("page.js").trim() }
    private val readability by lazy { asset("readability.js") }

    fun ask(web: WebView?, command: String, argument: JSONObject = JSONObject(), answer: (String?) -> Unit) {
        if (web == null) { answer(null); return }
        // U+2028 and U+2029 end a line in older engines, also inside a text.
        val arg = argument.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        val before = if (command == "read") "$readability\n;" else ""
        try { web.evaluateJavascript("$before($page)(${JSONObject.quote(command)},$arg)") { answer(it) } } catch (_: Exception) { answer(null) }
    }

    /** Words that icon names are made of, and how to say them in the person's language. */
    fun nameWords(): JSONObject {
        val list = JSONArray()
        for (line in c.resources.getStringArray(R.array.icon_words)) {
            val (keys, word) = line.split('=', limit = 2).takeIf { it.size == 2 } ?: continue
            list.put(JSONArray().put(JSONArray(keys.split(',').map { it.trim() })).put(word.trim()))
        }
        return JSONObject().put("words", list).put("prefix", c.getString(R.string.guessed_name, "%s"))
    }
}
