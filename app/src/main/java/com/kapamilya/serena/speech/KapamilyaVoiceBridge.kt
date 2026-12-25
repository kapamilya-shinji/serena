package com.kapamilya.serena.speech

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.MediaPlayer
import com.kapamilya.serena.translation.SerenaLocalizationBridge
import com.kapamilya.serena.tts.KapamilyaStudioNeuralEngine
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.Log
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * KapamilyaVoiceBridge (100% Pure Android Standard TTS & Open JTalk Edition — Zero Microsoft Voice Dependency)
 *
 * 1. Multi-Engine Speech Synthesis Switching (100% Legal on Android):
 *    - User-Specified System Default TTS (`system` — Default)
 *    - Open JTalk Engine (`open_jtalk` — Default voice: `tohoku-f01-neutral` latest Tohoku University model, switchable to `mei_normal`, etc.)
 *    - Google Speech Services (`google` - `com.google.android.tts` for native Android `fil-PH` Tagalog, Japanese, and 7-Dialect English)
 *    - eSpeak-NG Android (`espeak` / `espeak_en` - `com.reecedunn.espeak`)
 *    - Samsung TTS (`samsung` - `com.samsung.SMT`)
 * 2. Unicode Multilingual Auto-Router & JIS X 0208 (EUC-JP) Chinese/Japanese Coexistence:
 *    - Guarantees 0% false positives on Japanese Kanji & numbers (`5683`, `1個`, `2時間`, etc.)
 *    - Automatically detects Tagalog (`fil-PH`), Simplified/Traditional Chinese (`zh-CN` / `zh-TW`), Korean Hangul (`ko-KR`),
 *      Russian Cyrillic (`ru-RU`), Arabic (`ar-SA`), Hindi Devanagari (`hi-IN`), Thai (`th-TH`),
 *      Hebrew (`he-IL`), Greek (`el-GR`), Vietnamese (`vi-VN`), Spanish (`es-ES`), and English (`en`).
 * 3. 7-Dialect Regional English & Taglish Pronunciation Engine:
 *    - Australian (`en-AU`), Singaporean (`en-SG`), Irish (`en-IE`), New Zealand (`en-NZ`),
 *      British (`en-GB`), American (`en-US`), and Philippine Taglish (`fil-PH`).
 *
 * Author: Shinji Sakiyama <shinjisakiyama@gmail.com>
 * Three Core Pillars: Bayanihan • Magna Carta • Kapamilya
 */
enum class KapamilyaEngineMode(val id: String, val labelJa: String, val enginePackage: String?) {
    SYSTEM_DEFAULT("system", "標準（スマホの音声エンジン。外国語は自動で切り替え）", null),
    KOKORO_STUDIO("kokoro_studio", "Kokoro-82M（日本語と英語。スペイン語・タガログ語などは標準の声。初めて選んだときに約330MBダウンロード）", null),
    OPEN_JTALK("open_jtalk", "Open JTalk エンジン（デフォルト: 東北大学最新モデル tohoku-f01-neutral / mei_normal 切替可）", null),
    PIPER_FEMALE("piper_female", "Piper 女性の声（英語・スペイン語・フランス語・ドイツ語・ロシア語。日本語とタガログ語とセブアノ語は Piper に声が無いので別の声。初めて選んだときに英語の声をダウンロード）", null),
    // 5.15.20 (Shinji: "ちゃんと直そっかね"): the label said 1,100+ languages, but Serena maps only the
    // languages in KapamilyaMmsModelManager.VERIFIED_CODES, and Tagalog goes to Google. The id "mms" stays.
    MMS_MULTILINGUAL("mms", "Meta MMS オフライン（セブアノ語、英語、スペイン語、フランス語、ドイツ語、ロシア語、ベトナム語の7言語・言語ごとにダウンロード。日本語は別の声、タガログ語は Google の女性の声）", null),
    KOKORO_EMBEDDED("kokoro_embedded", "Kokoro-82M 高音質オフライン（日本語と英語。ほかの言語は標準の声。初めて選んだときに約330MBダウンロード）", null),
    GOOGLE("google", "Google 音声サービス (多言語強制切替・女性音優先)", "com.google.android.tts"),
    ESPEAK_EN("espeak_en", "ユーザー指定の標準TTS (日本語) ＋ eSpeak-NG (英語・中国語・多言語共存)", "com.reecedunn.espeak"),
    ESPEAK("espeak", "eSpeak-NG (日本語＋中国語＋英語・多言語共存)", "com.reecedunn.espeak"),
    SAMSUNG("samsung", "Samsung TTS (日本語 ＋ 英語・多言語)", "com.samsung.SMT"),
    SBV2_TSUKUYOMI("sbv2_tsukuyomi", "Style-Bert-VITS2（お試し。日本語はつくよみちゃん、英語は Kokoro、ほかの言葉は Google。つくよみちゃんは CV.夢前黎。初めて選んだときに約1.6GBと、英語の Kokoro の約330MBをダウンロード。メモリ6GB以上のスマホ向けで、しゃべり出しに時間がかかる）", null),
    VOICEVOX_NEMO("voicevox_nemo", "VOICEVOX Nemo 女声（日本語だけ。「声を選ぶ」で女声1〜6。初めて選んだときに声と辞書をダウンロード。クレジット: VOICEVOX Nemo）", null),
        CHIBI_TTS("chibi_tts", "chibi-tts（日本語だけの小さな声、声は mio。初めて選んだときに約10MBダウンロード。日本語以外は標準の声）", null);

    companion object {
        fun fromId(id: String?): KapamilyaEngineMode {
            if (id.isNullOrBlank()) return SYSTEM_DEFAULT
            return entries.find { it.id.equals(id.trim(), ignoreCase = true) } ?: SYSTEM_DEFAULT
        }
    }
}

enum class KapamilyaUnicodeRouterMode(val id: String, val labelJa: String) {
    AUTO_LOCALE("auto_locale", "自動言語切替 (多言語が来たら Google 多言語TTS または Piper 女性音声へ強制自動切替)"),
    PIPER_FEMALE("piper_female", "Piper 女性の声（英語・スペイン語・フランス語・ドイツ語・ロシア語だけ。ほかの言語は別の声）"),
    GOOGLE("google", "Google 音声サービス (多言語が来たら強制的に Google 多言語TTS 女性音へ切替)"),
    ESPEAK("espeak", "eSpeak-NG (Unicode言語判定で自動eSpeak発音: 中国語・韓国語・ロシア語・アラビア語等)"),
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
    val locale: Locale
) {
    EN_AU("en-AU", "オーストラリア英語 (en-AU)", Locale("en", "AU")),
    EN_SG("en-SG", "シンガポール英語 (en-SG)", Locale("en", "SG")),
    EN_IE("en-IE", "アイルランド英語 (en-IE)", Locale("en", "IE")),
    EN_NZ("en-NZ", "ニュージーランド英語 (en-NZ)", Locale("en", "NZ")),
    EN_GB("en-GB", "イギリス英語 (en-GB)", Locale.UK),
    EN_US("en-US", "アメリカ英語 (en-US)", Locale.US),
    TL_PH("tl-PH", "フィリピン・タグリッシュ (fil-PH)", Locale.forLanguageTag("fil-PH"));

    companion object {
        fun fromId(id: String?): KapamilyaDialectMode {
            if (id.isNullOrBlank()) return EN_AU
            return entries.find { it.id.equals(id.trim(), ignoreCase = true) } ?: EN_AU
        }
    }
}

data class MultilingualSegment(
    val langCode: String,
    val text: String,
    /** Holds something Kokoro can't say: in the Kokoro modes Google reads this part. */
    val notForKokoro: Boolean = false
)

class KapamilyaVoiceBridge(
    private val context: Context,
    private val prefs: SharedPreferences
) {
    companion object {
        private const val TAG = "KapamilyaVoiceBridge"
        const val KEY_ENGINE_MODE = "kapamilya_engine_mode"
        private const val KEY_INSTALL_MARK = "kapamilya_engine_install_mark"
        private const val KEY_MODE_RESET_VERSION = "kapamilya_engine_mode_reset_version"
        const val KEY_UNICODE_ROUTER = "kapamilya_unicode_router"
        const val KEY_ENGLISH_DIALECT = "kapamilya_english_dialect"

        private val CHINESE_GRAMMAR_CHARS: Set<Char> = "你您她它咱吗嗎".toSet()

        private val VIETNAMESE_CHARS: Set<Char> = (
            "ăâđêôơưĂÂĐÊÔƠƯ" +
            "àảãáạằẳẵắặầẩẫấậèẻẽéẹềểễếệìỉĩíịòỏõóọồổỗốộờởỡớợùủũúụừửữứựỳỷỹýỵ" +
            "ÀẢÃÁẠẰẲẴẮẶẦẨẪẤẬÈẺẼÉẸỀỂỄẾỆÌỈĨÍỊÒỎÕÓỌỒỔỖỐỘỜỞỠỚỢÙỦŨÚỤỪỬỮỨỰỲỶỸÝỴ"
        ).toSet()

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
            "taglish" to Pair("タグリッシュ", "Tag-lish"),
            "pagbabalik" to Pair("パグババリック", "Pahg-bah-bah-leek"),
            "na-unlock" to Pair("ナアンロック", "Nah-unlock"),
            "bantay" to Pair("バンタイ", "Bahn-tay"),
            "magpahinga" to Pair("マグパヒンガ", "Mahg-pah-heen-gah")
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
            "naka-lock na ang screen",
            "na-unlock na ang screen",
            "maligayang pagbabalik",
            "nandito lang ako",
            "magpahinga ka muna",
            "mata ng kapamilya",
            "live tagapagsalaysay",
            "tagasuri ng paninda",
            "tagabasa ng dokumento at talaan",
            "kapamilya bayanihan link",
            "tulay ng telepono at pc",
            "bayanihan gabay",
            "tinig ng serena",
            "kapamilya kausap",
            "bukas na ang mata ng kapamilya",
            "naka-hinto na ang",
            "narito na ang mata ng kapamilya",
            "bukas na ang bayanihan gabay",
            "bukas na ang kapamilya bayanihan link",
            "natanggap na mula sa kapamilya",
            "naipadala na sa kapamilya",
            "ilalarawan ko na ang buong video",
            "susuriin ko na ang larawan ng produkto",
            "aayusin ko ang pdf",
            "magkakaugnay na ang iyong telepono at pc"
        )

        // Comprehensive Tier-1 Unambiguous Tagalog Vocabulary (3+ chars, never normal English words; 1 hit = Tagalog)
        private val TAGALOG_TIER1_WORDS: Set<String> = setOf(
            // Grammar markers, particles, linkers & enclitics
            "ang", "mga", "nang", "opo", "oho", "daw", "raw", "din", "rin", "lang", "lamang",
            "muna", "naman", "kasi", "kaya", "tuloy", "sana", "yata", "pala", "nga", "nina", "kina",
            // Personal, possessive & demonstrative pronouns
            "ako", "ikaw", "siya", "kami", "tayo", "kayo", "sila", "niya", "namin", "natin",
            "ninyo", "nila", "akin", "aking", "iyo", "iyong", "kanya", "kanyang", "kaniya", "kaniyang",
            "amin", "aming", "atin", "ating", "inyo", "inyong", "kanila", "kanilang", "kata", "kita",
            "ito", "itong", "iyan", "iyang", "iyon", "dito", "diyan", "doon", "rito", "riyan", "roon",
            "ganito", "ganyan", "ganoon", "nito", "niyan", "noon", "heto", "hayan", "hayun",
            // Interrogatives, conjunctions, modals & negation
            "ano", "anong", "sino", "sinong", "saan", "saang", "nasaan", "nasa", "kailan", "bakit",
            "paano", "paanong", "ilan", "ilang", "alin", "aling", "kanino", "kaninong", "kumusta", "kamusta",
            "magkano", "pero", "kaso", "habang", "kapag", "kung", "dahil", "upang", "kahit", "maski",
            "bago", "bagong", "pagkatapos", "sakali", "subalit", "ngunit", "datapwat", "samantala",
            "hindi", "huwag", "wala", "walang", "meron", "mayroon", "merong", "mayroong",
            "puwede", "pwede", "puwedeng", "pwedeng", "maaari", "maaaring", "kailangan", "kailangang",
            "dapat", "gusto", "gustong", "ibig", "nais", "ayaw", "alam", "marahil", "siguro",
            "talaga", "talagang", "totoo", "totoong", "syempre", "siyempre", "mismo", "halos",
            "lahat", "bawat", "iba", "ibang", "kapwa", "sarili", "sariling", "tulad", "parang",
            "kaysa", "mula", "hanggang", "tungkol", "laban", "ayon", "bukod",
            // Everyday verbs & inflections
            "kumain", "kain", "kakain", "kumakain", "kinain", "pagkain", "inom", "uminom", "iinom",
            "tulog", "matulog", "natulog", "matutulog", "gising", "gumising", "lakad", "maglakad", "naglakad",
            "takbo", "tumakbo", "sakay", "sumakay", "baba", "bumaba", "pasok", "pumasok", "labas", "lumabas",
            "uwi", "umuwi", "uuwi", "alis", "umalis", "aalis", "dating", "dumating", "pagdating",
            "balik", "bumalik", "pagbabalik", "tingin", "tumingin", "kinig", "makinig", "rinig", "narinig",
            "sabi", "sinabi", "nagsabi", "sabihin", "usap", "kausap", "tanong", "magtanong", "tinanong",
            "sagot", "sumagot", "bigay", "ibigay", "nagbigay", "kuha", "kumuha", "kinuha", "bili", "bumili",
            "bayad", "magbayad", "gawa", "gumawa", "ginawa", "trabaho", "magtrabaho", "aral", "nag-aaral",
            "basa", "magbasa", "tagabasa", "sulat", "magsulat", "susulatan", "tulong", "tumulong",
            "pupunta", "pumunta", "punta", "gagawin", "ginagawa", "nakita", "makita",
            // Everyday nouns, greetings, time & adjectives
            "mahal", "minamahal", "salamat", "maraming", "mabuhay", "ingat", "mag-ingat",
            "umaga", "tanghali", "hapon", "gabi", "araw", "buwan", "taon", "oras", "ngayon", "ngayong",
            "bukas", "kahapon", "mamaya", "kanina", "lagi", "palagi", "minsan", "madalas",
            "bahay", "tahanan", "pamilya", "kapamilya", "bayanihan", "kaibigan", "kapatid", "magulang",
            "nanay", "tatay", "anak", "asawa", "tao", "taong", "bata", "batang", "matanda", "babae", "lalaki",
            "tubig", "kanin", "ulam", "pera", "buhay", "puso", "isip", "mata", "kamay", "paa", "ulo", "mukha",
            "boses", "tinig", "salita", "wika", "bansa", "pilipinas", "pilipino", "tagalog", "taglish",
            "maganda", "magandang", "mabuti", "mabuting", "masama", "masamang", "malaki", "malaking",
            "maliit", "marami", "kaunti", "mabilis", "mabagal", "mainit", "malamig", "masaya", "malungkot",
            "pagod", "gutom", "uhaw", "luma", "tama", "mali", "isa", "isang", "dalawa", "dalawang",
            "tatlo", "tatlong", "apat", "lima", "limang", "anim", "pito", "walo", "siyam", "sampu",
            "unang", "pangalawa", "ikatlo", "huli", "huling", "gitna", "taas", "ibaba", "kaliwa", "kanan",
            "harap", "likod", "loob", "gitnang", "maligayang", "narito", "nandito", "naka-lock", "na-unlock",
            "magpahinga", "bantay", "dangal", "tagapagsalaysay", "tagasuri", "paninda", "dokumento",
            "talaan", "tulay", "telepono", "gabay", "naka-hinto", "ilalarawan", "susuriin", "aayusin",
            "patlang", "magkakaugnay", "natanggap", "naipadala", "larawan", "produkto", "buong", "wakas",
            "simula", "mensahe", "paksa", "petsa", "paalala", "babala", "tala", "pangalan", "tirahan",
            "halaga", "kabuuang", "sukli", "resibo", "tindahan", "kusina", "kwarto", "banyo", "bintana", "pinto"
        )

        // Tier-2 2-letter Tagalog enclitics/particles (2+ hits in a clause or 1 hit alongside Tier-1 = Tagalog)
        private val TAGALOG_TIER2_PARTICLES: Set<String> = setOf(
            "ng", "sa", "na", "pa", "ba", "po", "ho", "ka", "ko", "mo", "ni", "ay", "oo"
        )

        // Core English vocabulary for sub-clause English vs Tagalog boundary detection
        private val ENGLISH_CORE_WORDS: Set<String> = setOf(
            "the", "and", "for", "that", "with", "this", "from", "have", "has", "had", "are", "was", "were",
            "will", "would", "could", "should", "what", "when", "where", "which", "who", "whom", "whose",
            "how", "why", "your", "you", "they", "their", "them", "there", "here", "about", "into", "over",
            "after", "before", "between", "under", "again", "further", "then", "once", "hello", "welcome",
            "thank", "thanks", "please", "download", "release", "official", "website", "click", "button",
            "window", "message", "subject", "today", "tomorrow", "yesterday", "morning", "afternoon",
            "evening", "night", "friend", "friends", "world", "system", "setting", "settings", "screen",
            "reader", "voice", "email", "mail", "folder", "file", "document", "search", "next", "previous",
            "open", "close", "save", "cancel", "delete", "send", "reply", "forward", "inbox", "update"
        )

        // Tagalog verbal/adjectival prefix & hyphen morphology
        private val TAGALOG_MORPHOLOGY_RE = Regex(
            "\\b(?:(?:nag|mag|na|ma|pa|ka|taga|pinaka|ika|pag|ipag|maki|naki|paki)-[a-z]{2,}" +
            "|(?:nakaka|makaka|pinaka|pagka|pakiki|nakiki|makiki|ikapag|ipagpa|nakapag|makapag|nagpa|magpa|nagka|magka|tagapag)[a-z]{3,})\\b",
            RegexOption.IGNORE_CASE
        )

        private val LATIN_WORD_RE = Regex("[A-Za-z\\u00C0-\\u024F']+(?:-[A-Za-z\\u00C0-\\u024F']+)?")

        private val CAMEL_LOWER_TO_UPPER_RE = Regex("([a-z])([A-Z])")
        private val CAMEL_ACRONYM_TO_WORD_RE = Regex("([A-Z]{2,})([A-Z][a-z])")
        private val SNAKE_CASE_RE = Regex("([A-Za-z0-9])_([A-Za-z0-9])")

        private val SHORTCUT_RE = Regex(
            "^(?:(?:Alt|Ctrl|Control|Shift|Win|NVDA|Insert|CapsLock)\\s*\\+\\s*)+[A-Za-z0-9\\+\\-\\s]+$",
            RegexOption.IGNORE_CASE
        )

        private val TOKEN_SPLIT_RE = Regex(
            "([A-Za-z\\u00C0-\\u024F][A-Za-z0-9\\u00C0-\\u024F'\\-\\+\\*&_=@#\\s]*[A-Za-z0-9\\u00C0-\\u024F]" +
            "|[A-Za-z\\u00C0-\\u024F]+" +
            "|[\\uAC00-\\uD7AF\\u1100-\\u11FF\\u3130-\\u318F]+" +
            "|[\\u0400-\\u052F]+" +
            "|[\\u0600-\\u06FF\\u0750-\\u077F]+" +
            "|[\\u0900-\\u097F]+" +
            "|[\\u0E00-\\u0E7F]+" +
            "|[\\u0590-\\u05FF]+" +
            "|[\\u0370-\\u03FF]+" +
            "|[、。，！？；：,\\.\\!\\?\\:;\\(\\)/\\[\\]\\n]+)"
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

        fun isTagalogLatinText(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT)
            if (TAGALOG_SENTENCE_MARKERS.any { lower.contains(it) }) return true
            if (TAGALOG_MORPHOLOGY_RE.containsMatchIn(lower)) return true

            var score = 0
            for (m in LATIN_WORD_RE.findAll(text)) {
                val rawWord = m.value
                val w = rawWord.lowercase(Locale.ROOT)
                if (w in TAGALOG_TIER1_WORDS) {
                    score += 2
                    if (score >= 2) return true
                } else if (w in TAGALOG_TIER2_PARTICLES) {
                    val isAllCapsAbbrev = rawWord.length == 2 && rawWord[0].isUpperCase() && rawWord[1].isUpperCase() && w != "ng"
                    if (!isAllCapsAbbrev) {
                        score += 1
                        if (score >= 2) return true
                    }
                }
            }
            return score >= 2
        }

        private fun isPureLatinClause(s: String): Boolean {
            var hasLatin = false
            for (ch in s) {
                val cp = ch.code
                if ((cp in 0x3040..0x9FFF) || (cp in 0x3400..0x4DBF) || (cp in 0xAC00..0xD7AF) || (cp in 0x0400..0x0E7F)) {
                    return false
                }
                if ((cp in 0x0041..0x005A) || (cp in 0x0061..0x007A) || (cp in 0x00C0..0x024F)) {
                    hasLatin = true
                }
            }
            return hasLatin && s.none { it in VIETNAMESE_CHARS }
        }

        private fun splitLatinClauseByEnAndTagalog(clause: String): List<MultilingualSegment> {
            val words = LATIN_WORD_RE.findAll(clause).toList()
            if (words.size < 2) {
                val lang = detectSegmentLanguage(clause, hintLang = "en")
                return listOf(MultilingualSegment(lang, clause))
            }

            val wordTags = IntArray(words.size)
            var hasTl = false
            var hasEn = false
            for (i in words.indices) {
                val raw = words[i].value
                val w = raw.lowercase(Locale.ROOT)
                val isAllCaps2 = raw.length == 2 && raw[0].isUpperCase() && raw[1].isUpperCase() && w != "ng"
                when {
                    w in TAGALOG_TIER1_WORDS || TAGALOG_MORPHOLOGY_RE.matches(w) -> {
                        wordTags[i] = 1
                        hasTl = true
                    }
                    w in TAGALOG_TIER2_PARTICLES && !isAllCaps2 -> {
                        wordTags[i] = 1
                        hasTl = true
                    }
                    w in ENGLISH_CORE_WORDS -> {
                        wordTags[i] = -1
                        hasEn = true
                    }
                    else -> wordTags[i] = 0
                }
            }

            if (!hasTl || !hasEn) {
                val lang = if (isTagalogLatinText(clause)) "fil-ph" else if (clause.any { it in "ñÑ¿¡" }) "es" else "en"
                return listOf(MultilingualSegment(lang, clause))
            }

            val resolvedLang = Array(words.size) { "" }
            var currentLang = ""
            for (i in words.indices) {
                if (wordTags[i] == 1) currentLang = "fil-ph"
                else if (wordTags[i] == -1) currentLang = "en"
                resolvedLang[i] = currentLang
            }
            currentLang = ""
            for (i in words.indices.reversed()) {
                if (wordTags[i] == 1) currentLang = "fil-ph"
                else if (wordTags[i] == -1) currentLang = "en"
                if (resolvedLang[i].isEmpty()) resolvedLang[i] = currentLang
            }
            for (i in words.indices) {
                if (resolvedLang[i].isEmpty()) resolvedLang[i] = "fil-ph"
            }

            val subSegments = mutableListOf<MultilingualSegment>()
            var segStartChar = 0
            var activeLang = resolvedLang[0]
            for (i in 1 until words.size) {
                if (resolvedLang[i] != activeLang) {
                    val splitPos = words[i].range.first
                    val chunk = clause.substring(segStartChar, splitPos).trim()
                    if (chunk.isNotEmpty()) {
                        subSegments.add(MultilingualSegment(activeLang, chunk))
                    }
                    segStartChar = splitPos
                    activeLang = resolvedLang[i]
                }
            }
            val tail = clause.substring(segStartChar).trim()
            if (tail.isNotEmpty()) {
                subSegments.add(MultilingualSegment(activeLang, tail))
            }
            return subSegments
        }

        fun detectSegmentLanguage(segText: String, hintLang: String = "ja"): String {
            val trimmed = segText.trim()
            if (trimmed.isEmpty()) return "ja"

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
                if (isTagalogLatinText(trimmed)) return "fil-ph"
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

                val subParts: List<MultilingualSegment> = if (isPureLatinClause(s) && !(utteranceHasKana && SHORTCUT_RE.matches(s))) {
                    splitLatinClauseByEnAndTagalog(s)
                } else {
                    var langCode = detectSegmentLanguage(s, hintLang = hintLang)
                    if (utteranceHasKana && langCode == "en" && (SHORTCUT_RE.matches(s) || (s.length == 1 && s[0].isLetter()))) {
                        langCode = "ja"
                    }
                    listOf(MultilingualSegment(langCode, s))
                }

                for (sub in subParts) {
                    val langCode = sub.langCode
                    val subText = sub.text
                    if (results.isNotEmpty() && results.last().langCode == langCode) {
                        val prev = results.last()
                        val endsWithCjkPunct = prev.text.endsWith("、") || prev.text.endsWith("。") ||
                            prev.text.endsWith("，") || prev.text.endsWith("(") || prev.text.endsWith("（")
                        val sep = if (langCode == "ja" || endsWithCjkPunct) "" else " "
                        results[results.lastIndex] = prev.copy(text = prev.text + sep + subText)
                    } else {
                        results.add(MultilingualSegment(langCode, subText))
                    }
                }
            }
            return results
        }

        fun applyKapamilyaTaglishPhonetics(text: String, targetLangCode: String, dialect: KapamilyaDialectMode): String {
            val lc = targetLangCode.lowercase(Locale.ROOT)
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
    private val secondaryEngines = ConcurrentHashMap<String, TextToSpeech>()
    private val secondaryEngineReady = ConcurrentHashMap<String, Boolean>()
    private val speechGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    init {
        // 5.15.3: start from the standard voice mode (Shinji's rule):
        // - a new install always starts on "standard", even when Android's backup brings old settings back;
        // - a test build goes back to "standard" once, on the first start after each update;
        // - a signed release keeps the mode the user chose across updates.
        // Only the speech engine mode is touched. Runs before anything speaks, also on the lock screen
        // after a restart (these settings live in device-protected storage).
        try { resetEngineModeWhenInstalledOrTestUpdated() } catch (_: Throwable) {}
        // 5.14.2: if the last run died inside an offline engine, switch to Google before anything speaks.
        try { EngineCrashGuard.recoverAtStartup(context, prefs) } catch (_: Throwable) {}
    }

    private fun resetEngineModeWhenInstalledOrTestUpdated() {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        val version = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        val installMark = prefs.getLong(KEY_INSTALL_MARK, -1L)
        val versionMark = prefs.getLong(KEY_MODE_RESET_VERSION, -1L)
        val freshInstall = pi.firstInstallTime == pi.lastUpdateTime
        // A mark from another install means the settings came back from a backup.
        val restored = installMark != -1L && installMark != pi.firstInstallTime
        val newInstall = installMark != pi.firstInstallTime && (freshInstall || restored)
        val testUpdate = com.kapamilya.serena.BuildConfig.DEBUG && versionMark != version
        val edit = prefs.edit()
        if (newInstall || testUpdate) {
            Log.i(TAG, "Engine mode reset to standard (newInstall=$newInstall, testUpdate=$testUpdate)")
            edit.putString(KEY_ENGINE_MODE, KapamilyaEngineMode.SYSTEM_DEFAULT.id)
            // The speech service (KapamilyaTtsDispatcher) keeps its own copy of the mode.
            try {
                com.kapamilya.serena.SafeContextUtils.getSafeContext(context)
                    .getSharedPreferences("kapamilya_voice_prefs", Context.MODE_PRIVATE)
                    .edit().putString(KEY_ENGINE_MODE, KapamilyaEngineMode.SYSTEM_DEFAULT.id).commit()
            } catch (_: Throwable) {}
        }
        edit.putLong(KEY_INSTALL_MARK, pi.firstInstallTime).putLong(KEY_MODE_RESET_VERSION, version).commit()
    }

    init {
        // Pre-warm Google Multilingual Natural TTS so Tagalog, English, Japanese, Spanish, etc. speak at highest quality immediately
        try {
            getOrInitSecondaryTts("com.google.android.tts")
        } catch (_: Exception) {}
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

    /**
     * Runs an offline engine so that an error never takes Serena down: a caught error switches
     * to Google's voice and says the text with it; a crash in native code is caught at the next
     * start by [EngineCrashGuard].
     */
    private fun runGuarded(engine: String, sync: Boolean, action: Runnable, fallback: () -> Unit) {
        val guarded = Runnable {
            if (EngineCrashGuard.isDisabled(context, engine)) {
                try { fallback() } catch (_: Throwable) {}
                return@Runnable
            }
            EngineCrashGuard.begin(context, engine)
            var failed = false
            try {
                action.run()
            } catch (t: Throwable) {
                failed = true
                Log.e("KapamilyaVoiceBridge", "Engine $engine failed: ${t.message}", t)
            } finally {
                EngineCrashGuard.end(context)
            }
            if (failed) {
                EngineCrashGuard.failedNow(context, prefs, engine)
                try { fallback() } catch (_: Throwable) {}
            }
        }
        if (sync) guarded.run() else bgExecutor.execute(guarded)
    }

    private fun speakGoogleFallback(text: String, locale: Locale, queueMode: Int, rate: Float, pitch: Float, params: Bundle?, primaryTts: TextToSpeech) {
        val google = try { getOrInitSecondaryTts("com.google.android.tts") } catch (_: Throwable) { null }
        speakWithAndroidTts(google ?: primaryTts, text, locale, queueMode, rate, pitch, params)
    }

    private fun isTagalogSegment(lang: String): Boolean {
        val l = lang.lowercase(Locale.ROOT)
        return l.startsWith("fil") || l.startsWith("tl") || l == "tgl"
    }

    private fun googleInstalled(): Boolean = try {
        context.packageManager.getPackageInfo("com.google.android.tts", 0); true
    } catch (_: Throwable) { false }

    private fun googleSpeaksFilipino(): Boolean = try {
        val g = getOrInitSecondaryTts("com.google.android.tts")
        g != null && g.isLanguageAvailable(Locale.forLanguageTag("fil-PH")) >= TextToSpeech.LANG_AVAILABLE
    } catch (_: Throwable) { false }

    /**
     * 5.15.5: a mode that runs another app's speech engine (Google, Samsung, eSpeak) is offered only
     * when that engine is installed and turned on on this phone. Decided by what the phone has,
     * never by the maker's name: a Galaxy without Samsung's engine doesn't get it, a Pixel with it does.
     * Modes whose voices Serena downloads itself are always offered.
     */
    fun isEngineModeAvailable(mode: KapamilyaEngineMode): Boolean {
        val pkg = mode.enginePackage ?: return true
        return try {
            val pm = context.packageManager
            val services = pm.queryIntentServices(android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
            services.any { it.serviceInfo?.packageName == pkg && it.serviceInfo?.enabled != false && it.serviceInfo?.applicationInfo?.enabled != false }
        } catch (_: Throwable) { true }
    }

    fun availableEngineModes(): List<KapamilyaEngineMode> =
        KapamilyaEngineMode.entries.filter { isEngineModeAvailable(it) }

    /**
     * 5.15.5: if the chosen engine was uninstalled or turned off, go back to "standard".
     * Returns true once, when the mode was changed, so the caller can say so.
     */
    fun dropUnavailableEngineMode(): Boolean = try {
        val mode = engineMode
        if (!isEngineModeAvailable(mode)) {
            Log.i(TAG, "Engine ${mode.id} is not installed or is turned off; back to standard")
            engineMode = KapamilyaEngineMode.SYSTEM_DEFAULT
            try {
                com.kapamilya.serena.SafeContextUtils.getSafeContext(context)
                    .getSharedPreferences("kapamilya_voice_prefs", Context.MODE_PRIVATE)
                    .edit().putString(KEY_ENGINE_MODE, KapamilyaEngineMode.SYSTEM_DEFAULT.id).apply()
            } catch (_: Throwable) {}
            true
        } else false
    } catch (_: Throwable) { false }

    fun cycleEngineMode(): KapamilyaEngineMode {
        val all = availableEngineModes().ifEmpty { listOf(KapamilyaEngineMode.SYSTEM_DEFAULT) }
        val cur = all.indexOf(engineMode)
        val next = all[(cur + 1) % all.size]
        engineMode = next
        EngineCrashGuard.clearDisabled(context)
        // 5.14.2: picking a Kokoro mode starts the one-time Kokoro download right away
        // (before, nothing downloaded until a sentence happened to go through Kokoro).
        if (next == KapamilyaEngineMode.KOKORO_EMBEDDED || next == KapamilyaEngineMode.KOKORO_STUDIO) {
            try { KapamilyaKokoroSynthesizer.ensureModelAsync(context) } catch (_: Throwable) {}
        }
        if (next == KapamilyaEngineMode.SBV2_TSUKUYOMI) {
            try { SbvEngine.ensureReadyAsync(context) } catch (_: Throwable) {}
            // English in this mode is read by Kokoro, so its voices are fetched too (Shinji: fetch what can be fetched).
            try { KapamilyaKokoroSynthesizer.ensureModelAsync(context) } catch (_: Throwable) {}
        }
        if (next == KapamilyaEngineMode.VOICEVOX_NEMO) {
            try { VoicevoxEngine.ensureReadyAsync(context) } catch (_: Throwable) {}
        }
        if (next == KapamilyaEngineMode.CHIBI_TTS) {
            try { ChibiTtsEngine.ensureLoaded(context, announce = true) } catch (_: Throwable) {}
        }
        // Same for Piper: fetch the English voice now (Piper has no Japanese, Tagalog or Cebuano voice).
        if (next == KapamilyaEngineMode.PIPER_FEMALE) {
            try {
                KapamilyaPiperSynthesizer.ensureVoiceAsync(context, PiperFemaleVoiceModel.forLanguageOrVoiceId("en", englishDialectMode))
            } catch (_: Throwable) {}
        }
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
            "ceb-ph", "ceb", "bis" -> Locale.forLanguageTag("ceb-PH")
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
        speechGeneration.incrementAndGet()
        KapamilyaOpenJTalkSynthesizer.stopAudioTrack()
        KapamilyaPiperSynthesizer.stopAudioTrack()
        KapamilyaMmsSynthesizer.stopAudioTrack()
        KapamilyaKokoroSynthesizer.stopAudioTrack()
        for ((_, engine) in secondaryEngines) {
            try {
                engine.stop()
            } catch (_: Exception) {}
        }
    }

    /** True when the part before was played to its end by Serena itself (Kokoro), false when only handed over. */
    @Volatile private var previousPartHeard = false

    /**
     * 5.15.8: wait until what was just handed to the speech engine has finished. A network voice can
     * take a moment to start, so first wait up to [startWaitMs] for it to start; before, the next part of
     * a mixed-language text was sent too early with QUEUE_FLUSH and cut off the part before it.
     */
    private fun waitForPreviousSpeech(primaryTts: TextToSpeech?, gen: Int, startWaitMs: Int) {
        // Kokoro returns only when its part has been heard, so there is no start to wait for.
        var waited = if (previousPartHeard) startWaitMs else 0
        while (waited < startWaitMs && speechGeneration.get() == gen && !isAnyTtsSpeaking(primaryTts)) {
            try { Thread.sleep(40) } catch (_: Exception) {}
            waited += 40
        }
        var waitedMs = 0
        while (waitedMs < 15000 && speechGeneration.get() == gen && isAnyTtsSpeaking(primaryTts)) {
            try { Thread.sleep(45) } catch (_: Exception) {}
            waitedMs += 45
        }
    }

    private fun isAnyTtsSpeaking(primaryTts: TextToSpeech?): Boolean {
        try {
            if (KapamilyaOpenJTalkSynthesizer.isPlaying()) return true
            if (primaryTts?.isSpeaking == true) return true
        } catch (_: Exception) {}
        for ((_, engine) in secondaryEngines) {
            try {
                if (engine.isSpeaking) return true
            } catch (_: Exception) {}
        }
        return false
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
                    } else {
                        secondaryEngines.remove(pkgName)
                        try { createdTts?.shutdown() } catch (_: Exception) {}
                    }
                }, pkgName)
                secondaryEngines[pkgName] = createdTts
            } catch (e: Exception) {
                Log.w(TAG, "Secondary TTS engine $pkgName not available: ${e.message}")
            }
        }
        return null
    }

    private fun dispatchSingleSegment(
        seg: MultilingualSegment,
        segQueueMode: Int,
        primaryTts: TextToSpeech,
        activeEngine: KapamilyaEngineMode,
        activeRouter: KapamilyaUnicodeRouterMode,
        activeDialect: KapamilyaDialectMode,
        rate: Float,
        pitch: Float,
        params: Bundle?,
        forcedLocale: Locale?,
        runDirectAudioSync: Boolean
    ) {
        previousPartHeard = false
        val segLang = seg.langCode
        val isNonJp = !segLang.startsWith("ja")
        val isUnicodeForeign = isNonJp && segLang != "en"

        var segText = applyKapamilyaTaglishPhonetics(seg.text, segLang, activeDialect)
        val studioLang = KapamilyaStudioNeuralEngine.detectLanguageSegment(segText)
        segText = when (studioLang) {
            KapamilyaStudioNeuralEngine.StudioLang.CEBUANO ->
                KapamilyaStudioNeuralEngine.applyPhilippineAustronesianG2P(segText, isCebuano = true)
            KapamilyaStudioNeuralEngine.StudioLang.TAGALOG ->
                KapamilyaStudioNeuralEngine.applyPhilippineAustronesianG2P(segText, isCebuano = false)
            KapamilyaStudioNeuralEngine.StudioLang.JAPANESE,
            KapamilyaStudioNeuralEngine.StudioLang.ENGLISH,
            KapamilyaStudioNeuralEngine.StudioLang.SPANISH ->
                KapamilyaStudioNeuralEngine.applyKokoro82MStudioProsody(segText, studioLang)
        }
        if (isNonJp) {
            segText = segText.replace("、", ", ").replace("。", ". ").replace("（", "(").replace("）", ")")
        }

        val targetBackend: String = when {
            // 5.14.2: Meta MMS has one male voice for Tagalog; use Google's female Filipino voice instead
            // when it is installed, so Tagalog stays female.
            // 5.14.8: Tagalog always goes to Google's (female) Filipino voice when Google's speech
            // engine is installed, in every engine mode. Before, Kokoro, Piper and chibi-tts modes
            // passed Tagalog on to Meta MMS (one male voice) or the system voice.
            isTagalogSegment(segLang) && googleInstalled() -> "google"
            seg.notForKokoro -> "google"
            activeEngine == KapamilyaEngineMode.MMS_MULTILINGUAL -> "mms"
            activeEngine == KapamilyaEngineMode.KOKORO_STUDIO -> "kokoro_embedded"
            activeEngine == KapamilyaEngineMode.CHIBI_TTS && !isNonJp -> "chibi_tts"
            activeEngine == KapamilyaEngineMode.VOICEVOX_NEMO && !isNonJp -> "voicevox"
            activeEngine == KapamilyaEngineMode.SBV2_TSUKUYOMI && !isNonJp -> "sbv2"
            // 5.15.5 (Shinji's three-step rule): in the Style-Bert-VITS2 mode English goes to Kokoro
            // once its voices are on the phone; until then, and for every other language, the normal route (Google).
            activeEngine == KapamilyaEngineMode.SBV2_TSUKUYOMI &&
                segLang.lowercase(Locale.ROOT).startsWith("en") &&
                KapamilyaKokoroSynthesizer.isAvailable(context) -> "kokoro_embedded"
            activeEngine == KapamilyaEngineMode.KOKORO_EMBEDDED -> "kokoro_embedded"
            activeEngine == KapamilyaEngineMode.PIPER_FEMALE -> "piper_female"
            isNonJp && activeRouter == KapamilyaUnicodeRouterMode.PIPER_FEMALE -> "piper_female"
            activeEngine == KapamilyaEngineMode.OPEN_JTALK && !isNonJp -> "open_jtalk"
            isNonJp && activeRouter == KapamilyaUnicodeRouterMode.AUTO_LOCALE -> "google_or_piper_female"
            isUnicodeForeign && activeRouter != KapamilyaUnicodeRouterMode.OFF -> activeRouter.id
            activeEngine in listOf(
                KapamilyaEngineMode.GOOGLE,
                KapamilyaEngineMode.ESPEAK,
                KapamilyaEngineMode.SAMSUNG
            ) -> activeEngine.id
            activeEngine == KapamilyaEngineMode.ESPEAK_EN && isNonJp -> "espeak"
            else -> "system"
        }

        val segLocale = forcedLocale ?: resolveLocaleForSegment(segLang)

        if (targetBackend == "open_jtalk") {
            val model = KapamilyaOpenJTalkSynthesizer.getSelectedVoiceModel(context)
            val action = Runnable {
                KapamilyaOpenJTalkSynthesizer.speakDirectAudioTrack(
                    context = context,
                    text = segText,
                    voiceModel = model,
                    speedMultiplier = rate,
                    pitchMultiplier = pitch,
                    flush = (segQueueMode == TextToSpeech.QUEUE_FLUSH)
                )
            }
            runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
        } else if (targetBackend == "piper_female") {
            val piperModel = PiperFemaleVoiceModel.forLanguageOrVoiceId(segLang, activeDialect)
            val action = Runnable {
                val handled = KapamilyaPiperSynthesizer.speakDirectFemaleAudioTrack(
                    context = context,
                    text = segText,
                    model = piperModel,
                    speedMultiplier = rate,
                    pitchMultiplier = pitch,
                    flush = (segQueueMode == TextToSpeech.QUEUE_FLUSH)
                )
                if (!handled) {
                    // Piper voice not on the device yet: fetch it once (en/es/fr/de/ru).
                    KapamilyaPiperSynthesizer.ensureVoiceAsync(context, piperModel)
                    // No Piper model for this language (fil/ja/zh/ko/vi):
                    // route through the dispatcher's real engines (MMS / Kokoro /
                    // Open JTalk) and only then to the system TTS — never silence.
                    val dispatched = KapamilyaTtsDispatcher.synthesize(
                        context = context,
                        text = seg.text,
                        hintLang = segLang,
                        speed = rate,
                        pitch = pitch
                    )
                    if (dispatched == null || dispatched.pcm.isEmpty()) {
                        speakWithAndroidTts(primaryTts, segText, segLocale, segQueueMode, rate, pitch, params)
                    } else {
                        KapamilyaPiperSynthesizer.playPcm16(
                            pcm = dispatched.pcm,
                            sampleRate = dispatched.sampleRate
                        )
                    }
                }
            }
            runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
        } else if (targetBackend == "sbv2") {
            val action = Runnable {
                val handled = SbvEngine.speakBlocking(context, seg.text, rate)
                if (!handled) speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts)
            }
            runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
        } else if (targetBackend == "voicevox") {
            val action = Runnable {
                val handled = VoicevoxEngine.speakBlocking(context, seg.text, rate)
                if (!handled) speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts)
            }
            runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
        } else if (targetBackend == "chibi_tts") {
            // chibi-tts reads the original Japanese text with its own reading/accent front-end.
            val action = Runnable {
                val handled = ChibiTtsEngine.speakBlocking(context, seg.text, rate)
                if (!handled) speakWithAndroidTts(primaryTts, segText, segLocale, segQueueMode, rate, pitch, params)
            }
            runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
        } else if (targetBackend == "mms") {
            // MMS consumes RAW orthography: feed the original segment text,
            // never the G2P / phonetic respelling prepared for system TTS.
            // If the language model is not on the device yet, kick off its
            // download for next time and fall back to the system route so
            // this utterance is still spoken.
            val mmsCode = KapamilyaMmsModelManager.code3ForLanguage(segLang)
            val action = Runnable {
                val handled = mmsCode != null && KapamilyaMmsSynthesizer.speakDirectAudioTrack(
                    context = context,
                    text = seg.text,
                    code3 = mmsCode,
                    speedMultiplier = rate,
                    flush = (segQueueMode == TextToSpeech.QUEUE_FLUSH)
                )
                if (!handled) {
                    if (mmsCode != null) {
                        KapamilyaMmsModelManager.ensureModelAsync(context, mmsCode)
                    }
                    speakWithAndroidTts(primaryTts, segText, segLocale, segQueueMode, rate, pitch, params)
                }
            }
            runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
        } else if (targetBackend == "kokoro_embedded") {
            // Embedded Kokoro-82M consumes RAW orthography: feed the original
            // segment text, never the G2P / phonetic respelling prepared for
            // system TTS. Languages Kokoro does not cover (tl/ceb/...) and
            // builds without the bundled model fall back to the system route
            // so this utterance is still spoken.
            val kokoroLang = KapamilyaKokoroSynthesizer.langKeyForSegment(segLang)
            // Speech that was replaced while it waited for its turn (quick flicks) is not spoken.
            val myGen = speechGeneration.get()
            val action = Runnable {
                val handled = kokoroLang != null && KapamilyaKokoroSynthesizer.speakDirectAudioTrack(
                    context = context,
                    text = seg.text,
                    langKey = kokoroLang,
                    speedMultiplier = rate,
                    flush = (segQueueMode == TextToSpeech.QUEUE_FLUSH),
                    isStale = { speechGeneration.get() != myGen }
                )
                previousPartHeard = handled
                if (!handled) {
                    if (kokoroLang != null) {
                        // Model not in this build: fetch it once for next time.
                        KapamilyaKokoroSynthesizer.ensureModelAsync(context)
                    }
                    speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts)
                }
            }
            runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
        } else if (targetBackend == "google_or_piper_female") {
            val googleTts = getOrInitSecondaryTts("com.google.android.tts")
            val chosenTts = googleTts ?: primaryTts
            val avail = try { chosenTts.isLanguageAvailable(segLocale) } catch (_: Exception) { TextToSpeech.LANG_NOT_SUPPORTED }
            if (avail >= TextToSpeech.LANG_AVAILABLE) {
                speakWithAndroidTts(chosenTts, segText, segLocale, segQueueMode, rate, pitch, params)
            } else {
                val piperModel = PiperFemaleVoiceModel.forLanguageOrVoiceId(segLang, activeDialect)
                val action = Runnable {
                    KapamilyaPiperSynthesizer.speakDirectFemaleAudioTrack(
                        context = context,
                        text = segText,
                        model = piperModel,
                        speedMultiplier = rate,
                        pitchMultiplier = pitch,
                        flush = (segQueueMode == TextToSpeech.QUEUE_FLUSH)
                    )
                }
                runGuarded(targetBackend, runDirectAudioSync, action) { speakGoogleFallback(segText, segLocale, segQueueMode, rate, pitch, params, primaryTts) }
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
        val languageSegments = if (forcedLocale != null) {
            listOf(MultilingualSegment(forcedLocale.toLanguageTag().lowercase(Locale.ROOT), normalizedText))
        } else {
            splitMultilingualSegments(normalizedText, hintLang = "ja").ifEmpty {
                listOf(MultilingualSegment("ja", normalizedText))
            }
        }
        // What Kokoro can't say (an English word it doesn't know, emoji, a rare kanji) goes to Google, in its place.
        val kokoroMode = activeEngine == KapamilyaEngineMode.KOKORO_STUDIO || activeEngine == KapamilyaEngineMode.KOKORO_EMBEDDED
        val segments = languageSegments.flatMap { seg ->
            val key = KapamilyaKokoroSynthesizer.langKeyForSegment(seg.langCode)
            if (key != null && (kokoroMode || (key == "en" && activeEngine == KapamilyaEngineMode.SBV2_TSUKUYOMI))) {
                KapamilyaKokoroSynthesizer.plan(seg.text, key).map { seg.copy(text = it.text, notForKokoro = !it.byKokoro) }
            } else listOf(seg)
        }

        // 5.15.6: speech added to the queue (QUEUE_ADD) waits for what is already being said instead of
        // cancelling it. Before, every new text started a new "generation", which dropped the parts of a
        // text in several languages that had not been spoken yet: the shake status (a Tagalog greeting,
        // then time, battery, Wi-Fi, carrier...) lost everything after the greeting once the location and
        // weather lines were added, so only the weather was heard. Only QUEUE_FLUSH cancels now.
        if (queueMode != TextToSpeech.QUEUE_FLUSH) {
            val joinGen = speechGeneration.get()
            bgExecutor.execute {
                for ((idx, seg) in segments.withIndex()) {
                    if (speechGeneration.get() != joinGen) return@execute
                    waitForPreviousSpeech(primaryTts, joinGen, startWaitMs = if (idx == 0) 0 else 1200)
                    if (speechGeneration.get() != joinGen) return@execute
                    dispatchSingleSegment(
                        seg = seg,
                        segQueueMode = TextToSpeech.QUEUE_ADD,
                        primaryTts = primaryTts,
                        activeEngine = activeEngine,
                        activeRouter = activeRouter,
                        activeDialect = activeDialect,
                        rate = rate,
                        pitch = pitch,
                        params = params,
                        forcedLocale = forcedLocale,
                        runDirectAudioSync = true
                    )
                }
            }
            return true
        }

        val myGen = speechGeneration.incrementAndGet()

        dispatchSingleSegment(
            seg = segments[0],
            segQueueMode = queueMode,
            primaryTts = primaryTts,
            activeEngine = activeEngine,
            activeRouter = activeRouter,
            activeDialect = activeDialect,
            rate = rate,
            pitch = pitch,
            params = params,
            forcedLocale = forcedLocale,
            runDirectAudioSync = false
        )

        if (segments.size > 1) {
            bgExecutor.execute {
                for (i in 1 until segments.size) {
                    if (speechGeneration.get() != myGen) return@execute
                    waitForPreviousSpeech(primaryTts, myGen, startWaitMs = 1200)
                    if (speechGeneration.get() != myGen) return@execute
                    dispatchSingleSegment(
                        seg = segments[i],
                        segQueueMode = TextToSpeech.QUEUE_ADD,
                        primaryTts = primaryTts,
                        activeEngine = activeEngine,
                        activeRouter = activeRouter,
                        activeDialect = activeDialect,
                        rate = rate,
                        pitch = pitch,
                        params = params,
                        forcedLocale = forcedLocale,
                        runDirectAudioSync = true
                    )
                }
            }
        }
        return true
    }

    private fun selectFemaleVoiceForLocale(tts: TextToSpeech, targetLocale: Locale) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        try {
            val voices = tts.voices ?: return
            val lang = targetLocale.language.lowercase(Locale.ROOT)
            val country = targetLocale.country.lowercase(Locale.ROOT)
            val matching = voices.filter { v ->
                val vLang = v.locale.language.lowercase(Locale.ROOT)
                (vLang == lang || (lang in listOf("fil", "tl") && vLang in listOf("fil", "tl", "tgl")))
            }
            if (matching.isEmpty()) return
            // 5.14.8: measure the pitch of voices whose gender isn't known yet (once, in the
            // background), so "female" is a fact and not a guess from the voice's name.
            try {
                SerenaVoiceGenderProbe.init(context)
                // 5.15.1: measure with the engine these voices belong to (before, the phone's default
                // engine was used, so Google's voices could get another engine's pitch).
                val enginePkg = secondaryEngines.entries.firstOrNull { it.value === tts }?.key ?: tts.defaultEngine
                SerenaVoiceGenderProbe.probeAsync(enginePkg, lang, matching)
            } catch (_: Throwable) {}
            // 5.14.2: the voice the user chose in Serena's voice menu wins.
            SerenaVoicePicker.savedVoiceName(prefs, targetLocale)?.let { saved ->
                matching.firstOrNull { it.name == saved }?.let { tts.voice = it; return }
            }
            // 5.14.2: one shared rule for "best voice": female (by name), offline, highest quality.
            val bestFemale = SerenaVoicePicker.bestVoice(matching, targetLocale)
            if (bestFemale != null) {
                tts.voice = bestFemale
            }
        } catch (_: Exception) {}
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
                selectFemaleVoiceForLocale(tts, targetLocale)
            } else if (targetLocale.language == "fil" || targetLocale.language == "tl") {
                val tlLocale = Locale.forLanguageTag("tl-PH")
                if (tts.isLanguageAvailable(tlLocale) >= TextToSpeech.LANG_AVAILABLE) {
                    tts.language = tlLocale
                    selectFemaleVoiceForLocale(tts, tlLocale)
                } else {
                    tts.language = Locale.US
                    selectFemaleVoiceForLocale(tts, Locale.US)
                }
            } else if (targetLocale.language == "en") {
                tts.language = Locale.US
                selectFemaleVoiceForLocale(tts, Locale.US)
            }
        } catch (_: Exception) {}

        val utteranceId = "kapamilyaSeg_${System.nanoTime()}"
        val res = tts.speak(text, queueMode, params, utteranceId)
        if (res == TextToSpeech.ERROR) {
            tts.speak(text, queueMode, null, utteranceId)
        }
    }

    fun isEnabled(): Boolean = true

    fun speak(
        text: String,
        queueMode: Int = TextToSpeech.QUEUE_FLUSH,
        rate: Float = 1.0f,
        pitch: Float = 1.0f,
        explicitLocale: Locale? = null
    ): Boolean {
        val googleTts = getOrInitSecondaryTts("com.google.android.tts") ?: return false
        return speakMultilingual(
            rawText = text,
            primaryTts = googleTts,
            queueMode = queueMode,
            rate = rate,
            pitch = pitch,
            params = null,
            forcedLocale = explicitLocale
        )
    }
}
