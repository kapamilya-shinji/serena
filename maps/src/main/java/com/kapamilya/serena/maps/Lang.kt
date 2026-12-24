package com.kapamilya.serena.maps

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** The app speaks Japanese, English, Tagalog, Cebuano and Spanish. Tagalog and Cebuano are never mixed. */
object Lang {
    val SUPPORTED = listOf("ja", "en", "tl", "ceb", "es")

    fun code(c: Context): String {
        val chosen = Prefs.language(c)
        if (chosen in SUPPORTED) return chosen
        return when (val l = Locale.getDefault().language.lowercase(Locale.ROOT)) {
            "fil", "tl" -> "tl"
            "ceb", "bis" -> "ceb"
            in SUPPORTED -> l
            else -> "en"
        }
    }

    fun locale(code: String): Locale = when (code) {
        "ja" -> Locale.JAPAN
        "tl" -> Locale.forLanguageTag("fil-PH")
        "ceb" -> Locale.forLanguageTag("ceb-PH")
        "es" -> Locale.forLanguageTag("es-ES")
        else -> Locale.US
    }

    fun locale(c: Context): Locale = locale(code(c))

    /** A context whose texts are in the chosen language, whatever the phone's own language is. */
    fun wrap(base: Context): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale(code(base)))
        return base.createConfigurationContext(config)
    }

    /** map data uses these codes for name:xx */
    fun osmCode(c: Context): String = when (val x = code(c)) {
        "tl" -> "tl"
        else -> x
    }
}
