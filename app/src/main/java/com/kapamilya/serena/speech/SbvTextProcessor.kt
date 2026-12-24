package com.kapamilya.serena.speech

import android.content.Context
import org.json.JSONObject

/**
 * Style-Bert-VITS2's Japanese text processing, ported to Kotlin from sbv2-api's sbv2_core
 * (jtalk.rs, norm.rs, nlp.rs, tts_util.rs; MIT, after Style-Bert-VITS2's g2p.py, LGPL-3.0).
 * Turns a Japanese sentence into phoneme ids, tones, language ids, the text the BERT model
 * reads, and how many phonemes belong to each of its characters (word2ph).
 */
class SbvTextProcessor(context: Context) {

    class Parsed(
        val bertText: String,
        val phones: LongArray,
        val tones: LongArray,
        val langIds: LongArray,
        val word2ph: IntArray
    )

    private val kataToPhonemes = HashMap<String, Pair<String?, String>>()
    private val phonemesToKata = HashMap<String, String>()
    private val consonants = HashSet<String>()
    private val moraPattern: List<String>
    private val symbolToId: Map<String, Int>

    init {
        val json = JSONObject(context.assets.open("sbv2/mora_list.json").bufferedReader().use { it.readText() })
        for (key in listOf("minimum", "additional")) {
            val arr = json.getJSONArray(key)
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val mora = m.getString("mora")
                val c = if (m.isNull("consonant")) null else m.getString("consonant")
                val v = m.getString("vowel")
                kataToPhonemes[mora] = c to v
                if (key == "minimum") phonemesToKata[(c ?: "") + v] = mora
                if (c != null) consonants.add(c)
            }
        }
        moraPattern = kataToPhonemes.keys.sortedByDescending { it.length }
        val normal = (ZH_SYMBOLS + JP_SYMBOLS + EN_SYMBOLS).toSortedSet().toList()
        val symbols = listOf("_") + normal + PUNCTUATIONS + listOf("SP", "UNK")
        symbolToId = symbols.withIndex().associate { it.value to it.index }
    }

    fun parse(context: Context, input: String): Parsed? {
        // num2word: Open JTalk turns digits into words; join the words' surfaces.
        val first = SbvJTalkFrontend.analyze(context, input) ?: return null
        val numText = first.words.joinToString("") { surfaceAndPron(it).first }
        val normalized = normalizeText(numText)
        if (normalized.isBlank()) return null
        val analysed = SbvJTalkFrontend.analyze(context, normalized) ?: return null

        val (seqText, seqKata) = textToSeqKata(analysed.words)
        if (seqText.isEmpty()) return null
        val phoneToneWoPunct = g2phoneToneWoPunct(analysed.labels)
        val sepPhonemes = handleLong(seqKata.map { kataToPhonemeList(it) }.toMutableList())
        val phoneWithPunct = sepPhonemes.flatten()
        val phoneTone = alignTones(phoneWithPunct, phoneToneWoPunct)

        val word2ph = ArrayList<Int>()
        for ((token, phonemes) in seqText.zip(sepPhonemes)) {
            // One entry per character, punctuation included, so word2ph matches the BERT text.
            word2ph.addAll(distributePhone(phonemes.size, token.length))
        }
        val pt = ArrayList<Pair<String, Int>>()
        pt.add("_" to 0); pt.addAll(phoneTone); pt.add("_" to 0)
        val w2p = ArrayList<Int>(); w2p.add(1); w2p.addAll(word2ph); w2p.add(1)

        val phones = pt.map { (symbolToId[it.first] ?: symbolToId.getValue("UNK")).toLong() }
        val tones = pt.map { (it.second + 6).toLong() }
        val langs = List(phones.size) { 1L }
        val bertText = seqText.joinToString("")
        if (w2p.size != bertText.length + 2) return null
        return Parsed(
            bertText,
            intersperse(phones),
            intersperse(tones),
            intersperse(langs),
            IntArray(w2p.size) { i -> w2p[i] * 2 + if (i == 0) 1 else 0 }
        )
    }

    private fun intersperse(xs: List<Long>): LongArray {
        val out = LongArray(xs.size * 2 + 1)
        for (i in xs.indices) out[i * 2 + 1] = xs[i]
        return out
    }

    /** Open JTalk's NJD line: string,pos,...,read,pron,acc/mora,chain_rule,chain_flag. */
    private fun surfaceAndPron(line: String): Pair<String, String> {
        if (line.startsWith(",,")) {
            val rest = line.substring(2).split(',')
            return "," to (rest.getOrNull(8) ?: "")
        }
        val parts = line.split(',')
        return (parts.getOrNull(0) ?: "") to (parts.getOrNull(9) ?: "")
    }

    private fun textToSeqKata(words: List<String>): Pair<List<String>, List<String>> {
        val seqText = ArrayList<String>()
        val seqKata = ArrayList<String>()
        for (line in words) {
            val (string, pron) = surfaceAndPron(line)
            var yomi = pron.replace("’", "")
            val word = replacePunctuation(string)
            if (word.isEmpty()) continue
            val allPunct = word.all { it.toString() in PUNCTUATIONS }
            if (allPunct) {
                yomi = word
            } else if (yomi == "、" || yomi.isEmpty() || !KATAKANA.containsMatchIn(yomi)) {
                yomi = "'".repeat(word.length)
            } else if (yomi == "？") {
                yomi = "?"
            }
            seqText.add(word)
            seqKata.add(yomi)
        }
        return seqText to seqKata
    }

    private fun kataToPhonemeList(input: String): List<String> {
        if (input.all { it.toString() in PUNCTUATIONS }) return input.map { it.toString() }
        var text = input
        for (mora in moraPattern) {
            val (c, v) = kataToPhonemes.getValue(mora)
            text = text.replace(mora, if (c == null) " $v" else " $c $v")
        }
        text = LONG.replace(text) { m ->
            val first = m.groupValues[1]
            first + " $first".repeat(m.groupValues[2].length)
        }
        return text.trim().split(' ').filter { it.isNotEmpty() }
    }

    private fun handleLong(sep: MutableList<List<String>>): List<List<String>> {
        for (i in sep.indices) {
            val ph = sep[i].toMutableList()
            if (ph.isEmpty()) continue
            if (ph[0] == "ー") {
                val prev = if (i > 0) sep[i - 1].lastOrNull() else null
                ph[0] = if (prev != null && prev in VOWELS) prev else "ー"
            }
            for (e in ph.indices) {
                if (ph[e] == "ー" && e > 0) ph[e] = ph[e - 1].last().toString()
            }
            sep[i] = ph
        }
        return sep
    }

    private fun distributePhone(nPhone: Int, nWord: Int): List<Int> {
        if (nWord <= 0) return emptyList()
        val per = IntArray(nWord)
        repeat(nPhone) {
            var min = 0
            for (k in per.indices) if (per[k] < per[min]) min = k
            per[min]++
        }
        return per.toList()
    }

    private fun alignTones(phones: List<String>, tones: List<Pair<String, Int>>): List<Pair<String, Int>> {
        val result = ArrayList<Pair<String, Int>>()
        var t = 0
        for (p in phones) {
            when {
                t >= tones.size -> result.add(p to 0)
                p == tones[t].first -> { result.add(p to tones[t].second); t++ }
                p in PUNCTUATIONS -> result.add(p to 0)
                else -> throw IllegalStateException("Mismatched phoneme: $p")
            }
        }
        return result
    }

    private fun fixPhoneTone(list: List<Pair<String, Int>>): List<Pair<String, Int>> {
        val values = list.map { it.second }.toSet()
        return when {
            values.size <= 1 -> list.map { it.first to 0 }
            values == setOf(0, 1) -> list
            values == setOf(-1, 0) -> list.map { it.first to (if (it.second == -1) 0 else 1) }
            else -> list.map { it.first to it.second.coerceIn(0, 1) }
        }
    }

    private fun g2phoneToneWoPunct(labels: List<String>): List<Pair<String, Int>> {
        val prosody = g2pProsody(labels)
        val results = ArrayList<Pair<String, Int>>()
        var phrase = ArrayList<Pair<String, Int>>()
        var tone = 0
        for (letter in prosody) {
            when (letter) {
                "^" -> {}
                "$", "?", "_", "#" -> { results.addAll(fixPhoneTone(phrase)); phrase = ArrayList(); tone = 0 }
                "[" -> tone += 1
                "]" -> tone -= 1
                else -> phrase.add((if (letter == "cl") "q" else letter) to tone)
            }
        }
        results.addAll(fixPhoneTone(phrase))
        return results
    }

    private fun num(regex: Regex, s: String): Int = regex.find(s)?.groupValues?.get(1)?.toIntOrNull() ?: -50

    /** pyopenjtalk's g2p prosody: phonemes with accent marks from the full-context labels. */
    private fun g2pProsody(labels: List<String>): List<String> {
        val out = ArrayList<String>()
        for ((n, lab) in labels.withIndex()) {
            var p3 = P3.find(lab)?.groupValues?.get(1) ?: continue
            if (p3 in setOf("A", "I", "U", "E", "O")) p3 = p3.lowercase()
            if (p3 == "sil") {
                if (n == 0) out.add("^")
                else if (n == labels.size - 1) out.add(if (num(E3, lab) == 1) "?" else "$")
                continue
            } else if (p3 == "pau") {
                out.add("_"); continue
            } else out.add(p3)
            val a1 = num(A1, lab)
            val a2 = num(A2, lab)
            val a3 = num(A3, lab)
            val f1 = num(F1, lab)
            val a2Next = if (n + 1 < labels.size) num(A2, labels[n + 1]) else -50
            if (a3 == 1 && a2Next == 1 && "aeiouAEIOUNcl".contains(p3)) out.add("#")
            else if (a1 == 0 && a2Next == a2 + 1 && a2 != f1) out.add("]")
            else if (a2 == 1 && a2Next == 2) out.add("[")
        }
        return out
    }

    companion object {
        val PUNCTUATIONS = listOf("!", "?", "…", ",", ".", "'", "-")
        val VOWELS = setOf("a", "i", "u", "e", "o", "N")
        private val KATAKANA = Regex("[\\u30A0-\\u30FF]")
        private val LONG = Regex("(\\w)(ー*)") // Android (ICU): \\w already covers kana and kanji; (?U) is not accepted there
        private val P3 = Regex("-(.*?)\\+")
        private val A1 = Regex("/A:([0-9\\-]+)\\+")
        private val A2 = Regex("\\+(\\d+)\\+")
        private val A3 = Regex("\\+(\\d+)/")
        private val F1 = Regex("/F:(\\d+)_")
        private val E3 = Regex("!(\\d+)_")

        private val REPLACE = linkedMapOf(
            "：" to ",", "；" to ",", "，" to ",", "。" to ".", "！" to "!", "？" to "?", "\n" to ".",
            "．" to ".", "…" to "...", "···" to "...", "・・・" to "...", "·" to ",", "・" to ",", "、" to ",",
            "$" to ".", "“" to "'", "”" to "'", "\"" to "'", "‘" to "'", "’" to "'", "（" to "'", "）" to "'",
            "(" to "'", ")" to "'", "《" to "'", "》" to "'", "【" to "'", "】" to "'", "[" to "'", "]" to "'",
            "\u02d7" to "-", "\u2010" to "-", "\u2012" to "-", "\u2013" to "-", "\u2014" to "-", "\u2015" to "-",
            "\u2043" to "-", "\u2212" to "-", "\u23af" to "-", "\u23e4" to "-", "\u2500" to "-", "\u2501" to "-",
            "\u2e3a" to "-", "\u2e3b" to "-", "「" to "'", "」" to "'"
        )
        private val CLEANUP = Regex(
            "[^\\u3040-\\u309F\\u30A0-\\u30FF\\u4E00-\\u9FFF\\u3400-\\u4DBF\\u3005" +
                "\\u0041-\\u005A\\u0061-\\u007A\\uFF21-\\uFF3A\\uFF41-\\uFF5A\\u0370-\\u03FF\\u1F00-\\u1FFF" +
                "!?…,.'\\-]+"
        )

        fun replacePunctuation(input: String): String {
            var t = input
            for ((k, v) in REPLACE) t = t.replace(k, v)
            return CLEANUP.replace(t, "")
        }

        fun normalizeText(input: String): String =
            replacePunctuation(input.replace("~", "ー").replace("～", "ー").replace("〜", "ー"))

        val ZH_SYMBOLS = listOf(
            "E", "En", "a", "ai", "an", "ang", "ao", "b", "c", "ch", "d", "e", "ei", "en", "eng", "er",
            "f", "g", "h", "i", "i0", "ia", "ian", "iang", "iao", "ie", "in", "ing", "iong", "ir", "iu",
            "j", "k", "l", "m", "n", "o", "ong", "ou", "p", "q", "r", "s", "sh", "t", "u", "ua", "uai",
            "uan", "uang", "ui", "un", "uo", "v", "van", "ve", "vn", "w", "x", "y", "z", "zh", "AA", "EE", "OO"
        )
        val JP_SYMBOLS = listOf(
            "N", "a", "a:", "b", "by", "ch", "d", "dy", "e", "e:", "f", "g", "gy", "h", "hy", "i", "i:",
            "j", "k", "ky", "m", "my", "n", "ny", "o", "o:", "p", "py", "q", "r", "ry", "s", "sh", "t",
            "ts", "ty", "u", "u:", "w", "y", "z", "zy"
        )
        val EN_SYMBOLS = listOf(
            "aa", "ae", "ah", "ao", "aw", "ay", "b", "ch", "d", "dh", "eh", "er", "ey", "f", "g", "hh",
            "ih", "iy", "jh", "k", "l", "m", "n", "ng", "ow", "oy", "p", "r", "s", "sh", "t", "th", "uh",
            "uw", "V", "w", "y", "z", "zh"
        )
    }
}
