package com.shinji.serena.speech

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.util.Log
import com.shinji.serena.SerenaScreenReaderService
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * KapamilyaVoiceBridge (100% Pure Kotlin Edition for Kapamilya Serena)
 *
 * Ports the complete philosophy and architecture of "Kapamilya Voice for NVDA" into Android:
 * 1. Multi-Engine Speech Synthesis Switching:
 *    - System Default TTS (`system`)
 *    - Microsoft Edge Neural Natural Voice (`natural` / `natural_en`) with persistent LRU MP3 cache
 *    - Google Speech Services (`google` - `com.google.android.tts`)
 *    - eSpeak-NG Android (`espeak` / `espeak_en` - `com.reecedunn.espeak` / `com.redzoc.ramees.tts.espeak`)
 *    - Samsung TTS (`samsung` - `com.samsung.SMT`)
 * 2. Unicode Multilingual Auto-Router & JIS X 0208 (EUC-JP) Chinese/Japanese Coexistence:
 *    - Guarantees 0% false positives on Japanese Kanji & numbers (`5683`, `1個`, `2時間`, etc.)
 *    - Automatically detects Simplified/Traditional Chinese (`zh-CN` / `zh-TW`), Korean Hangul (`ko-KR`),
 *      Russian Cyrillic (`ru-RU`), Arabic (`ar-SA`), Hindi Devanagari (`hi-IN`), Thai (`th-TH`),
 *      Hebrew (`he-IL`), Greek (`el-GR`), Vietnamese (`vi-VN`), Spanish (`es-ES`), Tagalog (`fil-PH`), and English (`en`).
 * 3. 7-Dialect Regional English & Taglish Pronunciation Engine:
 *    - Australian (`en-AU`), Singaporean (`en-SG`), Irish (`en-IE`), New Zealand (`en-NZ`),
 *      British (`en-GB`), American (`en-US`), and Philippine Taglish (`fil-PH`).
 * 4. Authentic Tagalog / "Kapamilya" Pronunciation Guard:
 *    - Ensures "Kapamilya" is always pronounced as authentic "Ka-pa-MIL-ya" (カパミリャ) and never corrupted
 *      into "kapamulya" by English dark-L phonology.
 *
 * Author: Shinji Sakiyama <shinjisakiyama@gmail.com>
 * Three Core Pillars: Bayanihan • Magna Carta • Kapamilya
 */
enum class KapamilyaEngineMode(val id: String, val labelJa: String, val enginePackage: String?) {
    SYSTEM_DEFAULT("system", "システム標準TTS ＋ 7地域英語・タグリッシュ", null),
    NATURAL("natural", "Natural Voice (日本語 七海/圭太 ＋ 7地域英語・タグリッシュ＋多言語 Neural)", null),
    NATURAL_EN("natural_en", "システム標準TTS (日本語) ＋ Natural Voice (英語・タグリッシュ・外国語 Neural)", null),
    GOOGLE("google", "Google 音声サービス (日本語 ＋ 7地域英語・多言語)", "com.google.android.tts"),
    ESPEAK_EN("espeak_en", "システム標準TTS (日本語) ＋ eSpeak-NG (英語・中国語・多言語共存)", "com.reecedunn.espeak"),
    ESPEAK("espeak", "eSpeak-NG (日本語＋中国語＋英語・多言語共存)", "com.reecedunn.espeak"),
    SAMSUNG("samsung", "Samsung TTS (日本語 ＋ 英語・多言語)", "com.samsung.SMT");

    companion object {
        fun fromId(id: String?): KapamilyaEngineMode {
            if (id.isNullOrBlank()) return SYSTEM_DEFAULT
            return entries.find { it.id.equals(id.trim(), ignoreCase = true) } ?: SYSTEM_DEFAULT
        }
    }
}

enum class KapamilyaUnicodeRouterMode(val id: String, val labelJa: String) {
    AUTO_LOCALE("auto_locale", "自動言語切替 (Unicode判定で中国語・韓国語・タガログ語等を自動切替)"),
    NATURAL("natural", "Natural Voice (Unicode言語判定で自動Neural発音: 中国語・韓国語・タガログ語等)"),
    ESPEAK("espeak", "eSpeak-NG (Unicode言語判定で自動eSpeak発音: 中国語・韓国語・ロシア語・アラビア語等)"),
    GOOGLE("google", "Google 音声サービス (Unicode言語判定で自動Google発音)"),
    OFF("off", "オフ (メイン音声エンジン設定に従う)");

    companion object {
        fun fromId(id: String?): KapamilyaUnicodeRouterMode {
            if (id.isNullOrBlank()) return AUTO_LOCALE
            return entries.find { it.id.equals(id.trim(), ignoreCase = true) } ?: AUTO_LOCALE
        }
    }
}

enum class KapamilyaDialectMode(
    val id: String,
    val labelJa: String,
    val locale: Locale,
    val naturalVoiceName: String
) {
    EN_AU("en-AU", "オーストラリア英語 (en-AU / Natasha)", Locale("en", "AU"), "en-AU-NatashaNeural"),
    EN_SG("en-SG", "シンガポール英語 (en-SG / Luna)", Locale("en", "SG"), "en-SG-LunaNeural"),
    EN_IE("en-IE", "アイルランド英語 (en-IE / Emily)", Locale("en", "IE"), "en-IE-EmilyNeural"),
    EN_NZ("en-NZ", "ニュージーランド英語 (en-NZ / Molly)", Locale("en", "NZ"), "en-NZ-MollyNeural"),
    EN_GB("en-GB", "イギリス英語 (en-GB / Sonia)", Locale.UK, "en-GB-SoniaNeural"),
    EN_US("en-US", "アメリカ英語 (en-US / Aria)", Locale.US, "en-US-AriaNeural"),
    TL_PH("tl-PH", "フィリピン・タグリッシュ (tl-PH / Blessica)", Locale.forLanguageTag("fil-PH"), "fil-PH-BlessicaNeural");

    companion object {
        fun fromId(id: String?): KapamilyaDialectMode {
            if (id.isNullOrBlank()) return EN_AU
            return entries.find { it.id.equals(id.trim(), ignoreCase = true) } ?: EN_AU
        }
    }
}

data class MultilingualSegment(
    val langCode: String,
    val text: String
)

class KapamilyaVoiceBridge(
    private val context: Context,
    private val prefs: SharedPreferences
) {
    companion object {
        private const val TAG = "KapamilyaVoiceBridge"
        const val KEY_ENGINE_MODE = "kapamilya_engine_mode"
        const val KEY_UNICODE_ROUTER = "kapamilya_unicode_router"
        const val KEY_ENGLISH_DIALECT = "kapamilya_english_dialect"
        const val KEY_FORCE_NATIVE_ENGLISH = "kapamilya_force_native_english"

        private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        private const val SEC_MS_GEC_VERSION = "1-130.0.2849.68"
        private const val WIN_EPOCH = 11644473600L
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0"

        // Strictly Chinese-only pronouns/particles that exist in JIS Level 2 but are never used in Japanese text
        private val CHINESE_GRAMMAR_CHARS: Set<Char> = "你您她它咱吗嗎".toSet()

        private val VIETNAMESE_CHARS: Set<Char> = (
            "ăâđêôơưĂÂĐÊÔƠƯ" +
            "àảãáạằẳẵắặầẩẫấậèẻẽéẹềểễếệìỉĩíịòỏõóọồổỗốộờởỡớợùủũúụừửữứựỳỷỹýỵ" +
            "ÀẢÃÁẠẰẲẴẮẶẦẨẪẤẬÈẺẼÉẸỀỂỄẾỆÌỈĨÍỊÒỎÕÓỌỒỔỖỐỘỜỞỠỚỢÙỦŨÚỤỪỬỮỨỰỲỶỸÝỴ"
        ).toSet()

        private val NATURAL_VOICE_MAP_LANG: Map<String, String> = mapOf(
            "ja" to "ja-JP-NanamiNeural",
            "zh-cn" to "zh-CN-XiaoxiaoNeural",
            "zh-tw" to "zh-TW-HsiaoChenNeural",
            "zh-hk" to "zh-HK-HiuMaanNeural",
            "zh" to "zh-CN-XiaoxiaoNeural",
            "ko" to "ko-KR-SunHiNeural",
            "ru" to "ru-RU-SvetlanaNeural",
            "ar" to "ar-SA-ZariyahNeural",
            "hi" to "hi-IN-SwaraNeural",
            "th" to "th-TH-PremwadeeNeural",
            "vi" to "vi-VN-HoaiMyNeural",
            "el" to "el-GR-AthinaNeural",
            "he" to "he-IL-HilaNeural",
            "es" to "es-ES-ElviraNeural",
            "fr" to "fr-FR-DeniseNeural",
            "de" to "de-DE-KatjaNeural",
            "nl" to "nl-NL-ColetteNeural",
            "tl" to "fil-PH-BlessicaNeural",
            "fil" to "fil-PH-BlessicaNeural",
            "fil-ph" to "fil-PH-BlessicaNeural"
        )

        // Core Sacred Covenant & Taglish Lexicon:
        // Key -> Pair(Japanese Katakana reading, English phonetic respelling that avoids dark-L "kapamulya")
        private val CORE_TAGLISH_PHONETICS: Map<String, Pair<String, String>> = mapOf(
            "kapamilya" to Pair("カパミリャ", "Kah-pah-meel-yah"),
            "bayanihan" to Pair("バヤニハン", "Bah-yah-nee-hahn"),
            "mabuhay" to Pair("マブーハイ", "Mah-boo-high"),
            "salamat" to Pair("サラマット", "Sah-lah-maht"),
            "maraming" to Pair("マラミング", "Mah-rah-ming"),
            "pamilya" to Pair("パミリャ", "Pah-meel-yah"),
            "tahanan" to Pair("タハナン", "Tah-hah-nahn"),
            "mahal" to Pair("マハル", "Mah-hahl"),
            "kumusta" to Pair("クムスタ", "Koo-moos-tah"),
            "kamusta" to Pair("カムスタ", "Kah-moos-tah"),
            "magandang" to Pair("マガンダン", "Mah-gahn-dahng"),
            "paalam" to Pair("パアラム", "Pah-ah-lahm"),
            "pilipinas" to Pair("ピリピナス", "Pee-lee-pee-nahs"),
            "taglish" to Pair("タグリッシュ", "Tag-lish")
        )

        private val TAGALOG_SENTENCE_MARKERS: List<String> = listOf(
            "maligayang pagdating",
            "narito na ang iyong",
            "pamilya tayo",
            "mahal ka namin",
            "ingat lagi",
            "hanggang sa muli",
            "aking kapamilya",
            "maraming salamat",
            "mahal kita",
            "mag-ingat ka palagi",
            "magandang araw",
            "magandang umaga",
            "magandang gabi",
            "mata ng kapamilya"
        )

        private val CAMEL_LOWER_TO_UPPER_RE = Regex("([a-z])([A-Z])")
        private val CAMEL_ACRONYM_TO_WORD_RE = Regex("([A-Z]{2,})([A-Z][a-z])")
        private val SNAKE_CASE_RE = Regex("([A-Za-z0-9])_([A-Za-z0-9])")

        private val SHORTCUT_RE = Regex(
            "^(?:(?:Alt|Ctrl|Control|Shift|Win|NVDA|Insert|CapsLock)\\s*\\+\\s*)+[A-Za-z0-9\\+\\-\\s]+$",
            RegexOption.IGNORE_CASE
        )

        private val TOKEN_SPLIT_RE = Regex(
            "([A-Za-z\\u00C0-\\u024F][A-Za-z0-9\\u00C0-\\u024F'\\-\\+\\*&_=@#\\s,\\.\\!\\?\\:;\\(\\)/]*[A-Za-z0-9\\u00C0-\\u024F\\.\\!\\?]" +
            "|[A-Za-z\\u00C0-\\u024F]{2,}" +
            "|[\\uAC00-\\uD7AF\\u1100-\\u11FF\\u3130-\\u318F]+" +
            "|[\\u0400-\\u052F]+" +
            "|[\\u0600-\\u06FF\\u0750-\\u077F]+" +
            "|[\\u0900-\\u097F]+" +
            "|[\\u0E00-\\u0E7F]+" +
            "|[\\u0590-\\u05FF]+" +
            "|[\\u0370-\\u03FF]+" +
            "|[、。，！？；：\\n]+)"
        )

        private val eucJpCharset: Charset? = try {
            Charset.forName("EUC-JP")
        } catch (_: Exception) {
            try {
                Charset.forName("Shift_JIS")
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Returns true if CJK ideograph [ch] does not exist in Japanese JIS X 0208 (EUC-JP)
         * or is an exclusively Chinese grammar character.
         * Guarantees 0% false positives on standard Japanese Kanji (個, 間, 時, 分, 年, 月, 日, etc.) and numbers.
         */
        fun isNonJapaneseChineseChar(ch: Char): Boolean {
            if (ch in CHINESE_GRAMMAR_CHARS) return true
            val cp = ch.code
            if (!((cp in 0x4E00..0x9FFF) || (cp in 0x3400..0x4DBF))) return false
            val charset = eucJpCharset ?: return false
            return try {
                !charset.newEncoder().canEncode(ch)
            } catch (_: Exception) {
                false
            }
        }

        fun hasJapaneseKana(text: String): Boolean {
            for (ch in text) {
                val cp = ch.code
                if ((cp in 0x3040..0x30FF) || (cp in 0xFF66..0xFF9F)) return true
            }
            return false
        }

        fun splitCamelCaseIdentifiers(text: String): String {
            if (text.isEmpty()) return text
            var s = CAMEL_LOWER_TO_UPPER_RE.replace(text, "$1 $2")
            s = CAMEL_ACRONYM_TO_WORD_RE.replace(s, "$1 $2")
            s = SNAKE_CASE_RE.replace(s, "$1 $2")
            return s
        }

        /**
         * Detect language of a segment using Unicode blocks and JIS X 0208 Chinese/Japanese heuristics.
         */
        fun detectSegmentLanguage(segText: String, hintLang: String = "ja"): String {
            val trimmed = segText.trim()
            if (trimmed.isEmpty()) return "ja"
            val lower = trimmed.lowercase(Locale.ROOT)

            if (TAGALOG_SENTENCE_MARKERS.any { lower.contains(it) }) {
                return "fil-ph"
            }

            val hl = hintLang.lowercase(Locale.ROOT).replace('_', '-')
            if (hl.startsWith("zh")) {
                return if ("tw" in hl || "hk" in hl || "hant" in hl) "zh-tw" else "zh-cn"
            }
            if (hl.startsWith("fil") || hl.startsWith("tl")) {
                return "fil-ph"
            }

            var hasKana = false
            var hasHangul = false
            var hasCyrillic = false
            var hasArabic = false
            var hasDevanagari = false
            var hasThai = false
            var hasHebrew = false
            var hasGreek = false
            var hasViet = false
            var hasLatin = false
            var cjkCount = 0
            var zhMarkerCount = 0

            for (ch in trimmed) {
                val cp = ch.code
                when {
                    (cp in 0x3040..0x30FF) || (cp in 0xFF66..0xFF9F) -> hasKana = true
                    (cp in 0xAC00..0xD7AF) || (cp in 0x1100..0x11FF) || (cp in 0x3130..0x318F) -> hasHangul = true
                    cp in 0x0400..0x052F -> hasCyrillic = true
                    (cp in 0x0600..0x06FF) || (cp in 0x0750..0x077F) -> hasArabic = true
                    cp in 0x0900..0x097F -> hasDevanagari = true
                    cp in 0x0E00..0x0E7F -> hasThai = true
                    cp in 0x0590..0x05FF -> hasHebrew = true
                    cp in 0x0370..0x03FF -> hasGreek = true
                    ch in VIETNAMESE_CHARS -> hasViet = true
                    (cp in 0x0041..0x005A) || (cp in 0x0061..0x007A) || (cp in 0x00C0..0x024F) -> hasLatin = true
                    (cp in 0x4E00..0x9FFF) || (cp in 0x3400..0x4DBF) -> {
                        cjkCount++
                        if (isNonJapaneseChineseChar(ch)) {
                            zhMarkerCount++
                        }
                    }
                }
            }

            if (hasHangul) return "ko"
            if (hasCyrillic) return "ru"
            if (hasArabic) return "ar"
            if (hasDevanagari) return "hi"
            if (hasThai) return "th"
            if (hasHebrew) return "he"
            if (hasGreek) return "el"
            if (hasViet) return "vi"
            if (hasKana) return "ja"
            if (cjkCount > 0) {
                return if (zhMarkerCount >= 1) "zh-cn" else "ja"
            }
            if (hasLatin) {
                if (trimmed.any { it in "ñÑ¿¡" }) return "es"
                return "en"
            }
            return "ja"
        }

        private fun hasAlnumOrCjk(s: String): Boolean {
            for (ch in s) {
                val cp = ch.code
                if (ch.isLetterOrDigit() ||
                    (cp in 0x3040..0x9FFF) ||
                    (cp in 0x3400..0x4DBF) ||
                    (cp in 0xAC00..0xD7AF)
                ) {
                    return true
                }
            }
            return false
        }

        /**
         * Split mixed utterance into list of [MultilingualSegment] `(langCode, segmentText)`.
         */
        fun splitMultilingualSegments(text: String, hintLang: String = "ja"): List<MultilingualSegment> {
            if (text.isBlank()) return emptyList()
            val utteranceHasKana = hasJapaneseKana(text)

            val parts = mutableListOf<String>()
            var lastIdx = 0
            for (match in TOKEN_SPLIT_RE.findAll(text)) {
                if (match.range.first > lastIdx) {
                    parts.add(text.substring(lastIdx, match.range.first))
                }
                parts.add(match.value)
                lastIdx = match.range.last + 1
            }
            if (lastIdx < text.length) {
                parts.add(text.substring(lastIdx))
            }

            val results = mutableListOf<MultilingualSegment>()
            for (part in parts) {
                val s = part.trim()
                if (s.isEmpty()) continue
                if (!hasAlnumOrCjk(s)) {
                    if (results.isNotEmpty()) {
                        val prev = results.last()
                        results[results.lastIndex] = prev.copy(text = prev.text + s)
                    }
                    continue
                }
                var langCode = detectSegmentLanguage(s, hintLang = hintLang)
                if (utteranceHasKana && langCode == "en" && SHORTCUT_RE.matches(s)) {
                    langCode = "ja"
                }
                if (results.isNotEmpty() && results.last().langCode == langCode) {
                    val prev = results.last()
                    val endsWithCjkPunct = prev.text.endsWith("、") || prev.text.endsWith("。") ||
                        prev.text.endsWith("，") || prev.text.endsWith("(") || prev.text.endsWith("（")
                    val sep = if (langCode == "ja" || endsWithCjkPunct) "" else " "
                    results[results.lastIndex] = prev.copy(text = prev.text + sep + s)
                } else {
                    results.add(MultilingualSegment(langCode, s))
                }
            }
            return results
        }

        /**
         * Protects "Kapamilya", "Bayanihan", "Mabuhay", "Salamat", etc. so English dark-L
         * never corrupts "Kapamilya" into "kapamulya".
         */
        fun applyKapamilyaTaglishPhonetics(text: String, targetLangCode: String, dialect: KapamilyaDialectMode): String {
            val lc = targetLangCode.lowercase(Locale.ROOT)
            // Native Filipino voice already pronounces Tagalog orthography natively!
            if (lc.startsWith("fil") || lc.startsWith("tl") || dialect == KapamilyaDialectMode.TL_PH) {
                return text
            }
            var out = text
            for ((word, readings) in CORE_TAGLISH_PHONETICS) {
                val (jaReading, enReading) = readings
                val replacement = if (lc.startsWith("ja")) jaReading else enReading
                val regex = Regex("\\b$word\\b", RegexOption.IGNORE_CASE)
                out = regex.replace(out, replacement)
            }
            return out
        }
    }

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val secondaryEngines = ConcurrentHashMap<String, TextToSpeech>()
    private val secondaryEngineReady = ConcurrentHashMap<String, Boolean>()
    private var activeMediaPlayer: MediaPlayer? = null

    private val mp3Cache = object : LinkedHashMap<String, ByteArray>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean {
            return size > 200
        }
    }

    var engineMode: KapamilyaEngineMode
        get() = KapamilyaEngineMode.fromId(prefs.getString(KEY_ENGINE_MODE, KapamilyaEngineMode.SYSTEM_DEFAULT.id))
        set(value) {
            prefs.edit().putString(KEY_ENGINE_MODE, value.id).apply()
        }

    var unicodeRouterMode: KapamilyaUnicodeRouterMode
        get() = KapamilyaUnicodeRouterMode.fromId(prefs.getString(KEY_UNICODE_ROUTER, KapamilyaUnicodeRouterMode.AUTO_LOCALE.id))
        set(value) {
            prefs.edit().putString(KEY_UNICODE_ROUTER, value.id).apply()
        }

    var englishDialectMode: KapamilyaDialectMode
        get() = KapamilyaDialectMode.fromId(prefs.getString(KEY_ENGLISH_DIALECT, KapamilyaDialectMode.EN_AU.id))
        set(value) {
            prefs.edit().putString(KEY_ENGLISH_DIALECT, value.id).apply()
        }

    fun cycleEngineMode(): KapamilyaEngineMode {
        val all = KapamilyaEngineMode.entries
        val next = all[(all.indexOf(engineMode) + 1) % all.size]
        engineMode = next
        return next
    }

    fun cycleUnicodeRouterMode(): KapamilyaUnicodeRouterMode {
        val all = KapamilyaUnicodeRouterMode.entries
        val next = all[(all.indexOf(unicodeRouterMode) + 1) % all.size]
        unicodeRouterMode = next
        return next
    }

    fun cycleEnglishDialectMode(): KapamilyaDialectMode {
        val all = KapamilyaDialectMode.entries
        val next = all[(all.indexOf(englishDialectMode) + 1) % all.size]
        englishDialectMode = next
        return next
    }

    fun resolveLocaleForSegment(segLang: String): Locale {
        return when (segLang.lowercase(Locale.ROOT)) {
            "ja" -> Locale.JAPANESE
            "en" -> englishDialectMode.locale
            "fil-ph", "fil", "tl" -> Locale.forLanguageTag("fil-PH")
            "zh-tw", "zh-hk" -> Locale.TRADITIONAL_CHINESE
            "zh-cn", "zh" -> Locale.SIMPLIFIED_CHINESE
            "ko" -> Locale.KOREAN
            "ru" -> Locale.forLanguageTag("ru-RU")
            "ar" -> Locale.forLanguageTag("ar-SA")
            "hi" -> Locale.forLanguageTag("hi-IN")
            "th" -> Locale.forLanguageTag("th-TH")
            "vi" -> Locale.forLanguageTag("vi-VN")
            "el" -> Locale.forLanguageTag("el-GR")
            "he" -> Locale.forLanguageTag("he-IL")
            "es" -> Locale.forLanguageTag("es-ES")
            "fr" -> Locale.FRENCH
            "de" -> Locale.GERMAN
            else -> englishDialectMode.locale
        }
    }

    fun stop() {
        try {
            activeMediaPlayer?.stop()
            activeMediaPlayer?.release()
            activeMediaPlayer = null
        } catch (_: Exception) {}
        for ((_, engine) in secondaryEngines) {
            try {
                engine.stop()
            } catch (_: Exception) {}
        }
    }

    fun shutdown() {
        stop()
        for ((_, engine) in secondaryEngines) {
            try {
                engine.shutdown()
            } catch (_: Exception) {}
        }
        secondaryEngines.clear()
        secondaryEngineReady.clear()
    }

    private fun getOrInitSecondaryTts(pkgName: String, onReady: ((TextToSpeech) -> Unit)? = null): TextToSpeech? {
        val existing = secondaryEngines[pkgName]
        if (existing != null && secondaryEngineReady[pkgName] == true) {
            onReady?.invoke(existing)
            return existing
        }
        if (existing == null) {
            try {
                var createdTts: TextToSpeech? = null
                createdTts = TextToSpeech(context.applicationContext, { status ->
                    if (status == TextToSpeech.SUCCESS && createdTts != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            val attrs = AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                            createdTts?.setAudioAttributes(attrs)
                        }
                        secondaryEngineReady[pkgName] = true
                        createdTts?.let { onReady?.invoke(it) }
                    }
                }, pkgName)
                secondaryEngines[pkgName] = createdTts
            } catch (e: Exception) {
                Log.w(TAG, "Secondary TTS engine $pkgName not available: ${e.message}")
            }
        }
        return null
    }

    /**
     * Synthesizes a multilingual utterance using the active Kapamilya Engine Mode,
     * Unicode Router Mode, and 7-Dialect English & Taglish lexicon.
     * Returns true if completely handled by KapamilyaVoiceBridge, or false to let default single-locale TTS speak.
     */
    fun speakMultilingual(
        rawText: String,
        primaryTts: TextToSpeech?,
        queueMode: Int,
        rate: Float,
        pitch: Float,
        params: Bundle?,
        forcedLocale: Locale? = null
    ): Boolean {
        if (rawText.isBlank() || primaryTts == null) return false

        val activeEngine = engineMode
        val activeRouter = unicodeRouterMode
        val activeDialect = englishDialectMode

        if (queueMode == TextToSpeech.QUEUE_FLUSH) {
            stop()
            try {
                primaryTts.stop()
            } catch (_: Exception) {}
        }

        val normalizedText = splitCamelCaseIdentifiers(rawText)
        val segments = if (forcedLocale != null) {
            listOf(MultilingualSegment(forcedLocale.toLanguageTag().lowercase(Locale.ROOT), normalizedText))
        } else {
            splitMultilingualSegments(normalizedText, hintLang = "ja").ifEmpty {
                listOf(MultilingualSegment("ja", normalizedText))
            }
        }

        for ((index, seg) in segments.withIndex()) {
            val segQueueMode = if (index == 0) queueMode else TextToSpeech.QUEUE_ADD
            val segLang = seg.langCode
            val isNonJp = !segLang.startsWith("ja")
            val isUnicodeForeign = isNonJp && segLang != "en"

            var segText = applyKapamilyaTaglishPhonetics(seg.text, segLang, activeDialect)
            if (isNonJp) {
                segText = segText.replace("、", ", ").replace("。", ". ").replace("（", "(").replace("）", ")")
            }

            // Determine target backend for this segment
            val targetBackend: String = when {
                isUnicodeForeign && activeRouter != KapamilyaUnicodeRouterMode.OFF -> activeRouter.id
                activeEngine in listOf(
                    KapamilyaEngineMode.NATURAL,
                    KapamilyaEngineMode.GOOGLE,
                    KapamilyaEngineMode.ESPEAK,
                    KapamilyaEngineMode.SAMSUNG
                ) -> activeEngine.id
                activeEngine == KapamilyaEngineMode.NATURAL_EN && isNonJp -> "natural"
                activeEngine == KapamilyaEngineMode.ESPEAK_EN && isNonJp -> "espeak"
                else -> "system"
            }

            val segLocale = forcedLocale ?: resolveLocaleForSegment(segLang)

            if (targetBackend == "natural") {
                val voiceShort = when {
                    segLang.startsWith("ja") -> "ja-JP-NanamiNeural"
                    segLang == "en" -> activeDialect.naturalVoiceName
                    else -> NATURAL_VOICE_MAP_LANG[segLang.lowercase(Locale.ROOT)] ?: activeDialect.naturalVoiceName
                }
                bgExecutor.execute {
                    val mp3Bytes = fetchEdgeNaturalVoiceMp3(segText, voiceShort, rate, pitch)
                    if (mp3Bytes != null && mp3Bytes.isNotEmpty()) {
                        playMp3BytesOnAccessibilityStream(mp3Bytes)
                    } else {
                        mainHandler.post {
                            speakWithAndroidTts(primaryTts, segText, segLocale, segQueueMode, rate, pitch, params)
                        }
                    }
                }
            } else if (targetBackend in listOf("espeak", "google", "samsung")) {
                val pkg = when (targetBackend) {
                    "espeak" -> "com.reecedunn.espeak"
                    "google" -> "com.google.android.tts"
                    "samsung" -> "com.samsung.SMT"
                    else -> null
                }
                val secTts = if (pkg != null) getOrInitSecondaryTts(pkg) else null
                val chosenTts = secTts ?: primaryTts
                speakWithAndroidTts(chosenTts, segText, segLocale, segQueueMode, rate, pitch, params)
            } else {
                speakWithAndroidTts(primaryTts, segText, segLocale, segQueueMode, rate, pitch, params)
            }
        }
        return true
    }

    private fun speakWithAndroidTts(
        tts: TextToSpeech,
        text: String,
        targetLocale: Locale,
        queueMode: Int,
        rate: Float,
        pitch: Float,
        params: Bundle?
    ) {
        try {
            tts.setSpeechRate(rate)
            tts.setPitch(pitch)
            val avail = tts.isLanguageAvailable(targetLocale)
            if (avail >= TextToSpeech.LANG_AVAILABLE) {
                tts.language = targetLocale
            } else if (targetLocale.language == "fil" || targetLocale.language == "tl") {
                val tlLocale = Locale.forLanguageTag("tl-PH")
                if (tts.isLanguageAvailable(tlLocale) >= TextToSpeech.LANG_AVAILABLE) {
                    tts.language = tlLocale
                } else {
                    tts.language = Locale.US
                }
            } else if (targetLocale.language == "en") {
                tts.language = Locale.US
            }
        } catch (_: Exception) {}

        val utteranceId = "kapamilyaSeg_${System.nanoTime()}"
        val res = tts.speak(text, queueMode, params, utteranceId)
        if (res == TextToSpeech.ERROR) {
            tts.speak(text, queueMode, null, utteranceId)
        }
    }

    // =========================================================================
    // Microsoft Edge Neural Natural Voice Client (100% Pure Kotlin TLS WebSocket)
    // =========================================================================

    private fun generateSecMsGec(): String {
        val ticks = (System.currentTimeMillis() / 1000L) + WIN_EPOCH
        val rounded = ticks - (ticks % 300L)
        val winTicks = rounded * 10_000_000L
        val toHash = "${winTicks}${TRUSTED_CLIENT_TOKEN}"
        val digest = MessageDigest.getInstance("SHA-256").digest(toHash.toByteArray(Charsets.US_ASCII))
        return digest.joinToString("") { "%02X".format(it) }
    }

    private fun fetchEdgeNaturalVoiceMp3(
        text: String,
        voiceShort: String,
        rate: Float,
        pitch: Float
    ): ByteArray? {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return null

        val parts = voiceShort.split("-")
        val voiceFull = if (parts.size >= 3) {
            "Microsoft Server Speech Text to Speech Voice (${parts[0]}-${parts[1]}, ${parts.drop(2).joinToString("-")})"
        } else {
            voiceShort
        }

        val ratePct = ((rate - 1.0f) * 100f).toInt().coerceIn(-50, 150)
        val pitchHz = ((pitch - 1.0f) * 40f).toInt().coerceIn(-30, 30)
        val rateStr = if (ratePct >= 0) "+${ratePct}%" else "${ratePct}%"
        val pitchStr = if (pitchHz >= 0) "+${pitchHz}Hz" else "${pitchHz}Hz"

        val cacheKey = "$cleanText|$voiceFull|$rateStr|$pitchStr"
        synchronized(mp3Cache) {
            mp3Cache[cacheKey]?.let { return it }
        }

        var sslSocket: SSLSocket? = null
        return try {
            val host = "speech.platform.bing.com"
            val port = 443
            val connId = UUID.randomUUID().toString().replace("-", "")
            val gec = generateSecMsGec()
            val path = "/consumer/speech/synthesize/readaloud/edge/v1" +
                "?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
                "&ConnectionId=$connId" +
                "&Sec-MS-GEC=$gec" +
                "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION"

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sslSocket = (factory.createSocket(host, port) as SSLSocket).apply {
                soTimeout = 4000
                tcpNoDelay = true
                startHandshake()
            }

            val rndBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val wsKey = Base64.encodeToString(rndBytes, Base64.NO_WRAP)
            val muid = UUID.randomUUID().toString().replace("-", "").uppercase(Locale.ROOT)
            val handshakeReq = buildString {
                append("GET $path HTTP/1.1\r\n")
                append("Host: $host\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: $wsKey\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("User-Agent: $USER_AGENT\r\n")
                append("Origin: chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold\r\n")
                append("Cookie: muid=$muid;\r\n\r\n")
            }

            val out = sslSocket.outputStream
            val inp = sslSocket.inputStream
            out.write(handshakeReq.toByteArray(Charsets.UTF_8))
            out.flush()

            val headerBuf = ByteArrayOutputStream()
            while (!headerBuf.toString("ISO-8859-1").contains("\r\n\r\n")) {
                val b = inp.read()
                if (b == -1) break
                headerBuf.write(b)
            }

            val sdf = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val ts = sdf.format(Date())
            val cfgMsg = "X-Timestamp:$ts\r\n" +
                "Content-Type:application/json; charset=utf-8\r\n" +
                "Path:speech.config\r\n\r\n" +
                "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{" +
                "\"sentenceBoundaryEnabled\":\"true\",\"wordBoundaryEnabled\":\"false\"" +
                "},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"
            sendWsTextFrame(out, cfgMsg)

            val escapedText = cleanText
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;")

            val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
                "<voice name='$voiceFull'>" +
                "<prosody pitch='$pitchStr' rate='$rateStr' volume='+0%'>$escapedText</prosody>" +
                "</voice></speak>"
            val ssmlMsg = "X-RequestId:${UUID.randomUUID().toString().replace("-", "")}\r\n" +
                "Content-Type:application/ssml+xml\r\n" +
                "X-Timestamp:${ts}Z\r\n" +
                "Path:ssml\r\n\r\n$ssml"
            sendWsTextFrame(out, ssmlMsg)

            val mp3Out = ByteArrayOutputStream()
            while (true) {
                val frame = recvWsFrame(inp) ?: break
                val (opcode, data) = frame
                if (opcode == 2 && data.size >= 2) {
                    val hdrLen = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    if (data.size >= 2 + hdrLen) {
                        val hdrStr = String(data, 2, hdrLen, Charsets.ISO_8859_1)
                        if (hdrStr.contains("Path:audio")) {
                            mp3Out.write(data, 2 + hdrLen, data.size - (2 + hdrLen))
                        }
                    }
                } else if (opcode == 1) {
                    val txt = String(data, Charsets.UTF_8)
                    if (txt.contains("turn.end")) break
                } else if (opcode == 8) {
                    break
                }
            }

            val result = mp3Out.toByteArray()
            if (result.isNotEmpty() && cleanText.length <= 120) {
                synchronized(mp3Cache) {
                    mp3Cache[cacheKey] = result
                }
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Edge Natural Voice fallback to local TTS: ${e.message}")
            null
        } finally {
            try {
                sslSocket?.close()
            } catch (_: Exception) {}
        }
    }

    private fun sendWsTextFrame(out: OutputStream, text: String) {
        val payload = text.toByteArray(Charsets.UTF_8)
        val mask = ByteArray(4).also { SecureRandom().nextBytes(it) }
        val header = ByteArrayOutputStream()
        header.write(0x81)
        val len = payload.size
        when {
            len < 126 -> header.write(0x80 or len)
            len < 65536 -> {
                header.write(0x80 or 126)
                header.write((len shr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(0x80 or 127)
                for (i in 7 downTo 0) {
                    header.write(((len.toLong() shr (i * 8)) and 0xFF).toInt())
                }
            }
        }
        header.write(mask)
        val masked = ByteArray(len)
        for (i in 0 until len) {
            masked[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        out.write(header.toByteArray())
        out.write(masked)
        out.flush()
    }

    private fun readExact(inp: InputStream, n: Int): ByteArray? {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = inp.read(buf, off, n - off)
            if (r <= 0) return null
            off += r
        }
        return buf
    }

    private fun recvWsFrame(inp: InputStream): Pair<Int, ByteArray>? {
        val hdr = readExact(inp, 2) ?: return null
        val opcode = hdr[0].toInt() and 0x0F
        val masked = (hdr[1].toInt() and 0x80) != 0
        var length = hdr[1].toInt() and 0x7F
        if (length == 126) {
            val ext = readExact(inp, 2) ?: return null
            length = ((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)
        } else if (length == 127) {
            val ext = readExact(inp, 8) ?: return null
            var l = 0L
            for (b in ext) {
                l = (l shl 8) or (b.toLong() and 0xFFL)
            }
            length = l.toInt()
        }
        val maskKey = if (masked) readExact(inp, 4) ?: return null else null
        val payload = readExact(inp, length) ?: return null
        if (masked && maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }
        }
        return Pair(opcode, payload)
    }

    private fun playMp3BytesOnAccessibilityStream(mp3Bytes: ByteArray) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        mainHandler.post {
            try {
                activeMediaPlayer?.release()
                val mp = MediaPlayer()
                activeMediaPlayer = mp
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                mp.setAudioAttributes(attrs)
                mp.setDataSource(object : MediaDataSource() {
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                        if (position >= mp3Bytes.size) return -1
                        val available = (mp3Bytes.size - position).toInt()
                        val toCopy = minOf(size, available)
                        System.arraycopy(mp3Bytes, position.toInt(), buffer, offset, toCopy)
                        return toCopy
                    }

                    override fun getSize(): Long = mp3Bytes.size.toLong()
                    override fun close() {}
                })
                mp.setOnCompletionListener { player ->
                    try {
                        player.release()
                    } catch (_: Exception) {}
                    if (activeMediaPlayer === player) {
                        activeMediaPlayer = null
                    }
                }
                mp.prepare()
                mp.start()
            } catch (e: Exception) {
                Log.w(TAG, "playMp3BytesOnAccessibilityStream error: ${e.message}")
            }
        }
    }
}
