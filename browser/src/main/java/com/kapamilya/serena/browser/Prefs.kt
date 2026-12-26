package com.kapamilya.serena.browser

import android.content.Context
import com.kapamilya.serena.browser.core.SearchPlace

/** The person's choices. No page address is kept here, except sites where the advert blocker is off. */
class Prefs(c: Context) {
    private val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    enum class Keep { YES, UNTIL_CLOSED, NO }
    enum class Tell { SHORT, NORMAL, FULL }

    private inline fun <reified T : Enum<T>> read(key: String, other: T): T = p.getString(key, null)?.let { n -> enumValues<T>().firstOrNull { it.name == n } } ?: other
    private fun write(key: String, v: Enum<*>) = p.edit().putString(key, v.name).apply()

    var search: SearchPlace get() = read("search", SearchPlace.GOOGLE); set(v) = write("search", v)
    var history: Keep get() = read("history", Keep.YES); set(v) = write("history", v)
    var tell: Tell get() = read("tell", Tell.NORMAL); set(v) = write("tell", v)
    var blockAds: Boolean get() = p.getBoolean("ads", true); set(v) = p.edit().putBoolean("ads", v).apply()
    var guessNames: Boolean get() = p.getBoolean("names", true); set(v) = p.edit().putBoolean("names", v).apply()
    var reopenTabs: Boolean get() = p.getBoolean("reopen", true); set(v) = p.edit().putBoolean("reopen", v).apply()
    var textSize: Int get() = p.getInt("text", 100).coerceIn(50, 300); set(v) = p.edit().putInt("text", v).apply()
    var engineAsked: Long get() = p.getLong("engine_asked", 0); set(v) = p.edit().putLong("engine_asked", v).apply()
    var adSites: Set<String> get() = p.getStringSet("ad_sites", emptySet()).orEmpty().toSet(); set(v) = p.edit().putStringSet("ad_sites", v).apply()
}
