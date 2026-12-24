package com.kapamilya.serena.speech

import java.text.Normalizer

/**
 * Japanese text to Kokoro phonemes.
 *
 * sherpa-onnx reads only English and Chinese text for Kokoro, but it accepts phonemes directly
 * (GenerationConfig.phonemeCodepoints). Kokoro's Japanese voices were trained on the phonemes that
 * misaki (hexgrad/misaki, Apache-2.0; its Japanese part is adapted from polm/cutlet, MIT) writes:
 * one short IPA string for each kana, with a space between words. The kana table and the rules for
 * ん, っ and ー below follow misaki's cutlet.py. The readings come from Open JTalk, which Serena
 * already ships for its other Japanese voices, so numbers, counters and kanji are read by Open JTalk.
 *
 * Plain Kotlin without Android classes, so it can be tested on a computer.
 */
object KokoroJapanese {

    /** Splits the text into parts short enough for one Open JTalk analysis. */
    private const val MAX_SENTENCE_CHARS = 100

    /** The first piece is short, so the voice starts soon; later pieces are made while it plays. */
    const val FIRST_CHUNK = 32
    const val NEXT_CHUNK = 60

    /** sherpa-onnx ends the whole app when a piece has 510 phonemes or more; stay far below that. */
    const val HARD_LIMIT = 180

    private val KANA: Map<String, String> = (
            "ァ:a ア:a ィ:i イ:i ゥ:ɯ ウ:ɯ ェ:e エ:e ォ:o オ:o カ:ka ガ:ɡa キ:kʲi ギ:ɡʲi ク:kɯ グ:ɡɯ ケ:ke ゲ:ɡe コ:ko ゴ:ɡo " +
            "サ:sa ザ:ʣa シ:ɕi ジ:ʥi ス:sɨ ズ:zɨ セ:se ゼ:ʣe ソ:so ゾ:ʣo タ:ta ダ:da チ:ʨi ヂ:ʥi ツ:ʦɨ ヅ:zɨ テ:te デ:de ト:to " +
            "ド:do ナ:na ニ:ɲi ヌ:nɯ ネ:ne ノ:no ハ:ha バ:ba パ:pa ヒ:çi ビ:bʲi ピ:pʲi フ:ɸɯ ブ:bɯ プ:pɯ ヘ:he ベ:be ペ:pe " +
            "ホ:ho ボ:bo ポ:po マ:ma ミ:mʲi ム:mɯ メ:me モ:mo ャ:ja ヤ:ja ュ:jɯ ユ:jɯ ョ:jo ヨ:jo ラ:ɾa リ:ɾʲi ル:ɾɯ レ:ɾe " +
            "ロ:ɾo ヮ:βa ワ:βa ヰ:i ヱ:e ヲ:o ヴ:vɯ ヵ:ka ヶ:ke ヷ:va ヸ:vʲi ヹ:ve ヺ:vo イェ:je ウィ:βi ウェ:βe ウォ:βo キェ:kʲe " +
            "キャ:kʲa キュ:kʲɨ キョ:kʲo ギャ:ɡʲa ギュ:ɡʲɨ ギョ:ɡʲo クァ:kᵝa クィ:kᵝi クェ:kᵝe クォ:kᵝo グァ:ɡᵝa グィ:ɡᵝi グェ:ɡᵝe " +
            "グォ:ɡᵝo シェ:ɕe シャ:ɕa シュ:ɕɨ ショ:ɕo ジェ:ʥe ジャ:ʥa ジュ:ʥɨ ジョ:ʥo チェ:ʨe チャ:ʨa チュ:ʨɨ チョ:ʨo ヂャ:ʥa ヂュ:ʥɨ " +
            "ヂョ:ʥo ツァ:ʦa ツィ:ʦʲi ツェ:ʦe ツォ:ʦo ティ:tʲi テュ:tʲɨ ディ:dʲi デュ:dʲɨ トゥ:tɯ ドゥ:dɯ ニェ:ɲe ニャ:ɲa ニュ:ɲɨ ニョ:ɲo " +
            "ヒェ:çe ヒャ:ça ヒュ:çɨ ヒョ:ço ビャ:bʲa ビュ:bʲɨ ビョ:bʲo ピャ:pʲa ピュ:pʲɨ ピョ:pʲo ファ:ɸa フィ:ɸʲi フェ:ɸe フォ:ɸo " +
            "フュ:ɸʲɨ フョ:ɸʲo ミャ:mʲa ミュ:mʲɨ ミョ:mʲo リャ:ɾʲa リュ:ɾʲɨ リョ:ɾʲo ヴァ:va ヴィ:vʲi ヴェ:ve ヴォ:vo ヴュ:bʲɨ ヴョ:bʲo"
        ).split(' ').associate { it.substringBefore(':') to it.substringAfter(':') }

    private const val SMALL = "ァィゥェォャュョヮ"
    private const val E_ROW = "エケゲセゼテデネヘベペメレェ"
    private const val O_ROW = "オコゴソゾトドノホボポモヨロョ"
    private val KATAKANA_ONLY = Regex("[ァ-ヶー]+")

    /** Marks that make Kokoro pause; every other mark only separates words. */
    private val PAUSE = mapOf(
        '、' to ',', '，' to ',', ',' to ',', '。' to '.', '．' to '.', '.' to '.',
        '！' to '!', '!' to '!', '？' to '?', '?' to '?', '…' to '…',
        '：' to ',', ':' to ',', '；' to ',', ';' to ',', '／' to ',', '/' to ','
    )

    private val JIS = try { java.nio.charset.Charset.forName("Shift_JIS") } catch (_: Exception) { null }
    private val SENTENCE = Regex("[^。！？!?\\n]*[。！？!?\\n]+|[^。！？!?\\n]+")
    /** Runs of emoji with their joiners and skin tones: the emoji planes and the pictures among the older signs. */
    private val EMOJI = Regex(
        "(?:(?:[\\x{1F000}-\\x{1FAFF}\u231A\u231B\u23E9-\u23F3\u23F8-\u23FA\u2600-\u2604\u260E\u2611\u2614\u2615\u2618\u261D\u2620-\u263A" +
            "\u2640\u2642\u2648-\u2653\u267B\u267F\u2692-\u26FF\u2702-\u2712\u2716-\u2764\u2795-\u2797\u2B05-\u2B55])" +
            "(?:[\uFE0E\uFE0F\u200D\u20E3\\x{E0020}-\\x{E007F}])*\\s*)+"
    )

    private val CLOCK = Regex("(?<![0-9:])([01]?[0-9]|2[0-3]):([0-5][0-9])(?![0-9:])")
    private val DATE = Regex("(?<![0-9/])([12][0-9]{3})/([01]?[0-9])/([0-3]?[0-9])(?![0-9/])")
    private val MINUS = Regex("(^|[^0-9A-Za-z\\-])[\\-\u2212]([0-9])")
    private val RANGE = Regex("([0-9])[~\u301C]([0-9])")
    private val GENERATION = Regex("(?<![0-9A-Za-z.])([3-6])G(?![0-9A-Za-z])")
    private val UNIT = Regex("([0-9]) ?(KB|MB|TB|GHz|MHz|kHz|Hz|Mbps|Gbps|mAh)(?![A-Za-z])")
    private val UNIT_READING = mapOf(
        "KB" to "キロバイト", "MB" to "メガバイト", "TB" to "テラバイト", "GHz" to "ギガヘルツ",
        "MHz" to "メガヘルツ", "kHz" to "キロヘルツ", "Hz" to "ヘルツ", "Mbps" to "メガビーピーエス",
        "Gbps" to "ギガビーピーエス", "mAh" to "ミリアンペアアワー"
    )
    private val DIGITS = listOf("ゼロ", "ワン", "ツー", "スリー", "フォー", "ファイブ", "シックス")

    /** Older or personal-name forms of kanji that Open JTalk's dictionary lacks, and what they stand for. */
    private val KANJI_FORMS = mapOf(
        "髙" to "高", "﨑" to "崎", "𠮷" to "吉", "濵" to "浜", "濱" to "浜", "德" to "徳", "內" to "内", "醬" to "醤", "鷗" to "鴎",
        "顚" to "顛", "剝" to "剥", "頰" to "頬", "塡" to "填", "𠮟" to "叱", "餠" to "餅", "瘦" to "痩", "繫" to "繋", "蟬" to "蝉",
        "摑" to "掴", "嚙" to "噛", "麵" to "麺", "蠟" to "蝋", "簞" to "箪", "搔" to "掻", "屛" to "屏", "瀨" to "瀬",
        "㈱" to "株式会社", "㈲" to "有限会社"
    )

    /** Signs with a meaning that Open JTalk passes over in silence. */
    private val SIGN_NAMES = mapOf(
        '★' to "ほし", '☆' to "ほし", '♪' to "おんぷ", '♫' to "おんぷ", '♬' to "おんぷ", '♥' to "ハート", '♡' to "ハート",
        '→' to "右矢印", '←' to "左矢印", '↑' to "上矢印", '↓' to "下矢印", '⇒' to "右矢印", '○' to "まる", '◯' to "まる", '〇' to "まる",
        '◎' to "二重まる", '△' to "三角", '※' to "コメジルシ", '＝' to "イコール",
        '=' to "イコール", '$' to "ドル", '€' to "ユーロ", '£' to "ポンド", '¥' to "円", '₱' to "ペソ", '#' to "シャープ", '♯' to "シャープ",
        '°' to "度", '©' to "コピーライト", '∞' to "無限大", '≠' to "ノットイコール"
    )
    private val MONEY = Regex("([\\$€£¥₱]) ?([0-9][0-9,]*(?:\\.[0-9]+)?)")
    private val HASHTAG = Regex("#(?=[^0-9\\s#])")
    private val SLASHED = Regex("(?<=[0-9])/(?=[0-9])")
    private val KANJI_DIGITS = Regex("[一二三四五六七八九〇]*(?:[一二三四五六七八九]〇|〇[一二三四五六七八九])[一二三四五六七八九〇]*")
    private val CROSS = Regex("(?<![0-9] ?)×|×(?! ?[0-9])")

    /**
     * Frequent words Open JTalk reads wrongly, written so that it reads them right. Collected by
     * running Serena's own screen texts and lists of everyday words through it and comparing the
     * result with a second dictionary (UniDic).
     */
    private val READINGS: List<Pair<Regex, String>> = listOf(
        // 雨が降りそう was read おりそう. "To get off" keeps おり.
        "(?<=[雨雪雹霰雷][がはもの]?)降り" to "ふり",
        "(?<!(?:を|駅|バス|電車|車|タクシー|階段|エレベーター|飛行機|山|坂|席)[^、。]{0,10})降りそう" to "ふりそう",
        "一時雨" to "一時、雨", "一時雪" to "一時、雪",
        "何時(?!代)" to "ナンジ", "何分(?!の)" to "ナンプン", "何の" to "ナンノ", "何です" to "ナンデス", "何でし" to "ナンデシ", "何だ" to "ナンダ",
        "(?<![0-9一二三四五六七八九十])今日中" to "きょうじゅう", "(?<![月0-9一二三四五六七八九十])一日(?![目中])" to "イチニチ",
        "(?<![月火水木金土日今昨])夜中" to "よなか", "この後" to "このあと", "明後日" to "アサッテ", "一昨日" to "おととい", "一昨年" to "おととし",
        "(?<![一-龥の])他(?=[のにはがもをで、。 ]|$)" to "ほか", "他人事" to "ひとごと", "重複" to "ちょうふく",
        "税抜(?!き)" to "ゼーヌキ", "羽田" to "ハネダ", "日本(?=人|円|製|産|時間|中|一|$|[^一-龥])" to "にほん",
        "録(?=[らりるれろっ])" to "と", "冷やし" to "ひやし", "冷やす" to "ひやす", "冷やせ" to "ひやせ", "汚(?=[さしすせそ](?!れ))" to "よご",
        "被(?=[らりるれろっ])" to "かぶ", "空く" to "あく", "潜(?=[らりるれろっ])" to "もぐ",
        "晴れる" to "はれる", "貼り付け" to "はりつけ", "貼付け" to "はりつけ", "読み込め" to "よみこめ", "斜め" to "ななめ", "少し" to "すこし", "軽め" to "かるめ",
        "留ま" to "とどま", "切替" to "切り替え", "切り替ええ" to "切り替え", "簡体字" to "かんたいじ", "四角" to "しかく", "墨訳" to "すみやく",
        "黄色" to "きいろ", "緑色" to "みどりいろ", "茶色" to "ちゃいろ", "桜色" to "さくらいろ", "クリーム色" to "クリームいろ", "すき家" to "スキヤ",
        "(?<=ドア|扉|窓|口|穴|店|蓋|ふた|鍵|幕|目)が開(?=[いかきくけこ])" to "があ",
        "辛(?=い(?:カレー|ラーメン|料理|食べ物|もの|物|味|ソース|スープ|キムチ|お菓子|鍋|の[がはもを]))" to "から",
        "^音(?=$|[のをがはに、。 ])" to "おと", "上手い" to "うまい", "醤油" to "しょうゆ"
    ).map { (from, to) -> Regex(from) to to }

    /**
     * One spoken word: its phonemes, how good a place it is to start a new piece (0 = never,
     * 1 = a new accent phrase, 2 = also after a particle such as は or を), and the pause after it (0 = none).
     */
    private class Word(val ph: StringBuilder, val start: Int, var pause: Char = '\u0000')

    /** Cleans up the text before Open JTalk reads it: emoji out, times, dates and units in words. */
    fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        var text = input.replace("°C", "度").replace("℃", "度")
        for ((form, usual) in KANJI_FORMS) text = text.replace(form, usual)
        for (c in text) {
            when {
                c.isSurrogate() || c == '\uFE0F' || c == '\uFE0E' || c == '\u200D' || c == '\u20E3' -> sb.append(' ')
                c == '\n' || c == '\r' -> sb.append('。')
                c < ' ' || c == '\u007F' || c in '\u200B'..'\u200F' || c in '\u202A'..'\u202E' -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        var t = Normalizer.normalize(sb, Normalizer.Form.NFKC)
        t = MONEY.replace(t) { it.groupValues[2] + SIGN_NAMES.getValue(it.groupValues[1][0]) }
        t = HASHTAG.replace(t, "ハッシュタグ、")
        t = KANJI_DIGITS.replace(t) { m -> m.value.map { "〇一二三四五六七八九".indexOf(it) }.joinToString("") }
        t = CROSS.replace(t, " ばつ ")
        t = RANGE.replace(t) { it.groupValues[1] + "から" + it.groupValues[2] }
        t = CLOCK.replace(t) {
            val m = it.groupValues[2].toInt()
            it.groupValues[1].toInt().toString() + "時" + (if (m == 0) "" else "${m}分")
        }
        t = DATE.replace(t) { "${it.groupValues[1]}年${it.groupValues[2].toInt()}月${it.groupValues[3].toInt()}日" }
        t = MINUS.replace(t) { it.groupValues[1] + "マイナス" + it.groupValues[2] }
        t = GENERATION.replace(t) { DIGITS[it.groupValues[1].toInt()] + "ジー" }
        t = UNIT.replace(t) { it.groupValues[1] + UNIT_READING.getValue(it.groupValues[2]) }
        t = SLASHED.replace(t, "スラッシュ")
        if (t.any { it in SIGN_NAMES }) t = buildString { for (c in t) SIGN_NAMES[c]?.let { append(' ').append(it).append(' ') } ?: append(c) }
        for ((from, to) in READINGS) t = from.replace(t, to)
        return t.trim()
    }

    /**
     * Cuts [text] into parts for Kokoro and for the other voice, in the original order and with
     * nothing left out: emoji go to the other voice by themselves, and so does a whole sentence with
     * a character that Open JTalk's dictionary doesn't have.
     */
    fun plan(text: String): List<KokoroEnglish.Part> = splitEmoji(text).flatMap { part ->
        if (!part.byKokoro) return@flatMap listOf(part)
        var known = part.text
        for ((form, usual) in KANJI_FORMS) known = known.replace(form, usual)
        val jis = JIS?.newEncoder() ?: return@flatMap listOf(part)
        if (known.none { isUnknown(it, jis) }) return@flatMap listOf(part)
        val out = ArrayList<KokoroEnglish.Part>()
        for (m in SENTENCE.findAll(part.text)) {
            var usual = m.value
            for ((form, to) in KANJI_FORMS) usual = usual.replace(form, to)
            val readable = usual.none { isUnknown(it, jis) }
            val last = out.lastOrNull()
            if (last != null && last.byKokoro == readable) out[out.lastIndex] = last.copy(text = last.text + m.value)
            else out.add(KokoroEnglish.Part(m.value, readable))
        }
        out
    }

    /** Cuts emoji out as parts of their own for the other voice; Kokoro can't say them. */
    fun splitEmoji(text: String): List<KokoroEnglish.Part> {
        val out = ArrayList<KokoroEnglish.Part>()
        var from = 0
        fun plain(to: Int) { text.substring(from, to).takeIf { it.isNotBlank() }?.let { out.add(KokoroEnglish.Part(it, true)) } }
        for (m in EMOJI.findAll(text)) {
            plain(m.range.first)
            out.add(KokoroEnglish.Part(m.value.trim(), false))
            from = m.range.last + 1
        }
        if (out.isEmpty() && from == 0) return listOf(KokoroEnglish.Part(text, true))
        plain(text.length)
        return out
    }

    /** Open JTalk's dictionary covers the characters of the Japanese standard set (JIS X 0208). */
    private fun isUnknown(c: Char, jis: java.nio.charset.CharsetEncoder): Boolean = (c.isLetter() || c.isSurrogate()) && c.code >= 0x2E80 && !jis.canEncode(c)

    /** Cuts normalized text into sentences, and long sentences at a comma or a space. */
    fun sentences(text: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { val s = cur.toString().trim(); if (s.isNotEmpty()) out.add(s); cur.setLength(0) }
        for ((i, c) in text.withIndex()) {
            cur.append(c)
            val next = text.getOrNull(i + 1)
            if (c in "。！？!?" && (next == null || next !in "。！？!?」』）)")) flush()
            else if (cur.length >= MAX_SENTENCE_CHARS) {
                val cut = cur.lastIndexOfAny(charArrayOf('、', ',', ' ', '・'))
                if (cut > MAX_SENTENCE_CHARS / 3) {
                    val rest = cur.substring(cut + 1)
                    cur.setLength(cut + 1); flush(); cur.append(rest)
                } else flush()
            }
        }
        flush()
        return out
    }

    /** Katakana reading to Kokoro's IPA, by misaki's rules. */
    fun kanaToIpa(kana: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < kana.length) {
            val k = kana[i]
            val n = kana.getOrNull(i + 1)
            if (n != null) {
                val two = KANA[kana.substring(i, i + 2)]
                if (two != null) { out.append(two); i += 2; continue }
                val base = KANA[k.toString()]
                if (n in SMALL && k !in SMALL && base != null) {
                    out.append(base.dropLast(1)).append(KANA.getValue(n.toString())); i += 2; continue
                }
            }
            when (k) {
                'ー' -> out.append('ː')
                'ッ' -> out.append('ʔ')
                'ン' -> out.append(nasal(n?.let { KANA[it.toString()] }))
                else -> KANA[k.toString()]?.let { out.append(it) }
            }
            i++
        }
        return out.toString()
    }

    private fun nasal(next: String?): Char = when (next?.firstOrNull()) {
        'm', 'p', 'b' -> 'm'
        'k', 'ɡ' -> 'ŋ'
        'ɲ', 'ʨ', 'ʥ' -> 'ɲ'
        'n', 't', 'd', 'ɾ', 'z' -> 'n'
        else -> 'ɴ'
    }

    /** Open JTalk writes セッテイ and イイ; Kokoro learned the spoken セッテー and イー. */
    private fun spoken(surface: String, pos: String, pron: String): String {
        var p = pron.replace("’", "").replace("'", "")
        if (surface == "件" && p == "ゲン") p = "ケン" // Open JTalk reads 三件 as サンゲン
        if (KATAKANA_ONLY.matches(surface) || p.startsWith("エイチ")) return p
        val sb = StringBuilder(p)
        for (i in 1 until sb.length) {
            if (sb[i] == 'イ' && (sb[i - 1] in E_ROW || sb[i - 1] == 'イ')) sb[i] = 'ー'
            // A few nouns (量 リョウ) are written this way in the dictionary; verbs (思う) keep their ウ.
            if (sb[i] == 'ウ' && pos == "名詞" && sb[i - 1] in O_ROW) sb[i] = 'ー'
        }
        return sb.toString()
    }

    /**
     * Turns Open JTalk's word lines (NJD_sprint: surface, part of speech, ..., reading, pronunciation,
     * accent/mora count, chain rule, chain flag) into Kokoro phonemes, cut into pieces that are
     * synthesised and played one after another. Empty when there is nothing to pronounce.
     * [first] is true for the first sentence of a text: its first piece is kept short.
     */
    fun phonemeChunks(words: List<String>, first: Boolean): List<String> {
        val units = ArrayList<Word>()
        var prevPos = ""
        for (line in words) {
            val f = line.split(',')
            if (f.size < 13) continue
            // Counted from the end, so a comma as the word itself doesn't shift the fields.
            val n = f.size
            val surface = f.subList(0, n - 12).joinToString(",")
            val pos = f[n - 12]
            val pron = f[n - 4]
            val chained = f[n - 1].trim() == "1"
            val moras = f[n - 3].substringAfter('/', "0").toIntOrNull() ?: 0
            val ipa = if (moras > 0) kanaToIpa(spoken(surface, pos, pron)) else ""
            if (ipa.isEmpty()) {
                val mark = surface.firstNotNullOfOrNull { PAUSE[it] }
                val last = units.lastOrNull()
                if (mark != null && last != null && (last.pause == '\u0000' || last.pause == ',')) last.pause = mark
                prevPos = ""
                continue
            }
            val last = units.lastOrNull()
            val inflected = prevPos == "動詞" || prevPos == "形容詞" || prevPos == "助動詞"
            // 食べ＋た, 切り替え＋まし＋た, さ＋れ＋た, 行っ＋て are one word for Kokoro; です stays a word of its own.
            val ending = (pos == "助動詞" && !pron.startsWith("デ") && !pron.startsWith("ダ")) ||
                (pos == "動詞" && f[n - 11] == "接尾") || (pos == "助詞" && (surface == "て" || surface == "で"))
            val join = last != null && last.pause == '\u0000' && (
                last.ph.endsWith("ʔ") || ipa.startsWith("ː") || ipa.startsWith("ʔ") ||
                    (inflected && ending)
                )
            if (join) last!!.ph.append(ipa) else units.add(Word(StringBuilder(ipa), if (chained) 0 else if (prevPos == "助詞") 2 else 1))
            prevPos = pos
        }
        return chunk(units, first)
    }

    private fun chunk(units: List<Word>, first: Boolean): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { val s = cur.toString().trim(); if (s.isNotEmpty()) out.add(s); cur.setLength(0) }
        for ((i, u) in units.withIndex()) {
            val limit = if (first && out.isEmpty()) FIRST_CHUNK else NEXT_CHUNK
            // Without a comma, cut after a particle once the piece is long, elsewhere only when it is very long.
            val enough = (u.start == 2 && cur.length >= limit) || (u.start == 1 && cur.length >= limit * 2)
            if (cur.length + u.ph.length >= HARD_LIMIT || (enough && remaining(units, i) > 8)) flush()
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(u.ph)
            if (cur.length > HARD_LIMIT) { // one unbroken word (cannot happen in real text)
                val s = cur.toString(); cur.setLength(0)
                s.chunked(HARD_LIMIT).forEach { out.add(it) }
                continue
            }
            if (u.pause != '\u0000') {
                cur.append(u.pause)
                if (cur.length >= limit / 2 || u.pause != ',') flush()
            }
        }
        flush()
        return out
    }

    private fun remaining(units: List<Word>, from: Int): Int {
        var n = 0
        for (i in from until units.size) { n += units[i].ph.length; if (units[i].pause != '\u0000' || n > 8) break }
        return n
    }

    /** Phonemes as Unicode code points, one array for each piece, the way sherpa-onnx takes them. */
    fun codepoints(chunks: List<String>): Array<IntArray> =
        Array(chunks.size) { i -> chunks[i].map { it.code }.toIntArray() }
}
