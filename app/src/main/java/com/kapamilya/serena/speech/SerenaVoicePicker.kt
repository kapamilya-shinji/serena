package com.kapamilya.serena.speech

import android.content.SharedPreferences
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Picks the voice Serena speaks with on an Android TTS engine (Google TTS and others).
 *
 * Before 5.14.2 Serena only called setLanguage(), so the engine used its own default voice for
 * the language, often the smallest one, and the other installed voices ("voice 1, 2, 3 …") could
 * not be chosen. Now:
 *  - every installed voice for the language can be chosen (menu: "Choose a voice"),
 *  - with no choice saved, Serena takes the best voice: highest quality, works without internet,
 *    and a female voice when the name shows it.
 * Android does not say whether a voice is female or male, so the female choice goes by known
 * voice-name codes and can be wrong; the user can pick another voice by ear.
 */
object SerenaVoicePicker {
    private const val KEY_PREFIX = "tts_voice_"

    // Voice-name codes that engines use for female voices (Google TTS and others), and for male ones.
    private val FEMALE_HINTS = listOf("female", "-f-", "htm", "jab", "sfg", "tpf", "iol", "sfs", "cfn", "tpc", "fil-ph-x-fie", "es-es-x-eea", "es-us-x-esc", "en-us-x-tpf", "en-us-x-sfg", "en-us-x-iol")
    private val MALE_HINTS = listOf("-m-", "jac", "jad", "iom", "tpd", "iob", "sfb", "fil-ph-x-fid", "fil-ph-x-fic")

    fun voicesFor(tts: TextToSpeech?, locale: Locale): List<Voice> {
        val all = try { tts?.voices } catch (_: Exception) { null } ?: return emptyList()
        val lang = locale.language.lowercase(Locale.ROOT)
        val langs = if (lang in setOf("fil", "tl")) setOf("fil", "tl", "tgl") else setOf(lang)
        return all.filter { v ->
            v.locale.language.lowercase(Locale.ROOT) in langs &&
                !v.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        }.sortedBy { it.name }
    }

    fun isLikelyFemale(v: Voice): Boolean {
        // 5.14.8: a measured pitch beats any guess from the voice's name.
        SerenaVoiceGenderProbe.measuredFemale(v.name)?.let { return it }
        val n = (v.name + " " + v.features.orEmpty().joinToString(" ")).lowercase(Locale.ROOT)
        if ("female" in n) return true
        if (MALE_HINTS.any { it in n }) return false
        return FEMALE_HINTS.any { it in n }
    }

    private fun score(v: Voice, locale: Locale): Int {
        var s = v.quality // 100 … 500
        if (!v.isNetworkConnectionRequired) s += 120 // works offline; a screen reader must never go silent
        if (v.latency <= Voice.LATENCY_NORMAL) s += 20
        if (v.locale.country.equals(locale.country, ignoreCase = true)) s += 30
        if (isLikelyFemale(v)) s += 200
        return s
    }

    fun bestVoice(voices: List<Voice>, locale: Locale): Voice? = voices.maxByOrNull { score(it, locale) }

    fun savedVoiceName(prefs: SharedPreferences, locale: Locale): String? =
        prefs.getString(KEY_PREFIX + locale.language.lowercase(Locale.ROOT), null)

    fun saveVoice(prefs: SharedPreferences, locale: Locale, name: String?) {
        prefs.edit().putString(KEY_PREFIX + locale.language.lowercase(Locale.ROOT), name).apply()
    }

    /** Sets the saved voice for [locale], or the best one. Returns the voice used, or null. */
    fun apply(tts: TextToSpeech?, prefs: SharedPreferences, locale: Locale): Voice? {
        if (tts == null) return null
        val voices = voicesFor(tts, locale)
        if (voices.isEmpty()) return null
        val saved = savedVoiceName(prefs, locale)
        val chosen = voices.firstOrNull { it.name == saved } ?: bestVoice(voices, locale) ?: return null
        return try {
            if (tts.voice?.name != chosen.name) tts.voice = chosen
            chosen
        } catch (_: Exception) { null }
    }
}
