package com.kapamilya.serena.speech

import java.nio.ByteBuffer
import java.text.Normalizer
import java.util.Locale

/**
 * Keeps English words from getting lost in the Kokoro modes.
 *
 * sherpa-onnx 2.x reads English for Kokoro from a word list only (lexicon-us-en.txt) and silently
 * leaves out every word that is not in it. That list holds mostly base forms, so besides Kapamilya
 * and Gmail also "notifications", "downloads", all digits and every word in quotes disappeared.
 *
 * [plan] looks at the text sentence by sentence. A sentence Kokoro knows completely stays as it is.
 * For the others Serena works out the missing words' phonemes, by the same rules Kokoro was trained
 * with (misaki's en.py, Apache-2.0: plurals, -ed, -ing, abbreviations), plus a short list of names
 * found on phones. A sentence that still has an unknown word goes to the other voice as a whole, so
 * the voice changes between sentences and not in the middle of one.
 *
 * Plain Kotlin without Android classes, so it can be tested on a computer.
 */
object KokoroEnglish {

    /**
     * sherpa-onnx's word list. Only a hash and a position are kept for each of its 178,000 words
     * (2 MB); the text itself stays in [data], which can be a memory-mapped file.
     */
    class Lexicon(private val data: ByteBuffer) {
        private val hashes: LongArray
        private val starts: IntArray
        val size: Int get() = hashes.size

        init {
            val end = data.limit()
            var h = LongArray(200_000)
            var s = IntArray(200_000)
            var n = 0
            var i = 0
            while (i < end) {
                val start = i
                var hash = FNV_START
                while (i < end && data.get(i) != SPACE && data.get(i) != NEWLINE) { hash = fnv(hash, data.get(i)); i++ }
                if (i > start && i < end && data.get(i) == SPACE) {
                    if (n == h.size) { h = h.copyOf(n * 2); s = s.copyOf(n * 2) }
                    h[n] = hash; s[n] = i + 1; n++
                }
                while (i < end && data.get(i) != NEWLINE) i++
                i++
            }
            // Sort both by hash. The positions fit in 24 bits (6 MB file), so sort an index instead of boxing.
            val order = (0 until n).sortedWith { a, b -> h[a].compareTo(h[b]) }
            hashes = LongArray(n) { h[order[it]] }
            starts = IntArray(n) { s[order[it]] }
        }

        operator fun contains(word: String) = hashes.binarySearch(hashOf(word)) >= 0

        /** The word's phonemes without the spaces between them, or null when the list doesn't have it. */
        fun phonemes(word: String): String? {
            val at = hashes.binarySearch(hashOf(word))
            if (at < 0) return null
            var i = starts[at]
            val bytes = java.io.ByteArrayOutputStream()
            while (i < data.limit() && data.get(i) != NEWLINE) {
                val b = data.get(i++)
                if (b != SPACE && b != RETURN) bytes.write(b.toInt())
            }
            return bytes.toString("UTF-8").takeIf { it.isNotEmpty() }
        }

        private fun hashOf(word: String): Long {
            val k = Normalizer.normalize(Normalizer.normalize(word, Normalizer.Form.NFC).lowercase(Locale.ROOT), Normalizer.Form.NFC)
            var h = FNV_START
            for (b in k.toByteArray(Charsets.UTF_8)) h = fnv(h, b)
            return h
        }

        private fun fnv(h: Long, b: Byte) = (h xor (b.toLong() and 0xff)) * 1099511628211L

        private companion object {
            const val FNV_START = -3750763034362895579L
            const val SPACE = ' '.code.toByte()
            const val NEWLINE = '\n'.code.toByte()
            const val RETURN = '\r'.code.toByte()
        }
    }

    /**
     * A stretch of text for one voice. [byKokoro] false: another voice has to read it.
     * [phonemes] set: Kokoro gets these pieces instead of the text.
     */
    data class Part(val text: String, val byKokoro: Boolean, val phonemes: List<String>? = null)

    /**
     * Cuts [text] into parts for Kokoro and for the other voice, in the original order and with
     * nothing left out. Text that Kokoro knows completely comes back unchanged, as one part.
     */
    fun plan(text: String, lexicon: Lexicon): List<Part> {
        if (isKnown(text, lexicon)) return listOf(Part(text, true))
        val whole = phonemes(text, lexicon, spellEverything = false)
        if (whole != null) return listOf(Part(text, true, whole.ifEmpty { null }))
        val parts = ArrayList<Part>()
        for (sentence in sentences(text)) {
            val spoken = phonemes(sentence, lexicon, spellEverything = false)
            val last = parts.lastOrNull()
            if (last != null && spoken != null && spoken.isEmpty()) { // only marks
                parts[parts.lastIndex] = last.copy(text = last.text + " " + sentence)
            } else if (last != null && last.byKokoro == (spoken != null)) {
                parts[parts.lastIndex] = Part(
                    last.text + " " + sentence, last.byKokoro, if (spoken == null) null else last.phonemes.orEmpty() + spoken
                )
            } else parts.add(Part(sentence, spoken != null, spoken))
        }
        return parts.ifEmpty { listOf(Part(text, true)) }
    }

    /** For places where no other voice can step in: words nobody knows are spelled out, so none is lost. */
    fun phonemesWithSpelling(text: String, lexicon: Lexicon): List<String>? =
        if (isKnown(text, lexicon)) null else phonemes(text, lexicon, spellEverything = true)?.ifEmpty { null }

    /**
     * 5.15.14: phonemes for English words inside Japanese text (app names such as Discord, Dating.com or
     * ColombianCupid), so the Japanese voice says them as words instead of Open JTalk reading them letter by
     * letter. Joined names are cut where a capital follows a small letter. Unknown words are spelled.
     */
    fun wordsInJapanese(text: String, lexicon: Lexicon): List<String>? =
        phonemes(splitJoined(text), lexicon, spellEverything = true)?.ifEmpty { null }

    /** ColombianCupid → Colombian Cupid, WhatsApp → Whats App only when the whole isn't a known word. */
    internal fun splitJoined(text: String): String = JOINED_WORD.replace(text) { m ->
        val w = m.value
        if (w.any { it.isLowerCase() } && w.drop(1).any { it.isUpperCase() }) CAMEL_CUT.replace(w, " ") else w
    }

    private val JOINED_WORD = Regex("[A-Za-z]+")
    private val CAMEL_CUT = Regex("(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")

    /** True when sherpa-onnx finds every word of [text], cutting it into words the way it does. */
    fun isKnown(text: String, lexicon: Lexicon): Boolean =
        text.split(WORD_ENDS).all { w ->
            w.isEmpty() || w.none { isSaid(it) } || w in lexicon ||
                ('-' in w && w.split('-').all { it.isBlank() || it in lexicon })
        }

    /** Letters, digits and signs that are read aloud; marks such as brackets, dashes and bullets are not. */
    private fun isSaid(c: Char) = c.isLetterOrDigit() || c in SIGNS || c.isSurrogate() ||
        c.category == CharCategory.CURRENCY_SYMBOL || c in "→←↑↓⇒★☆♪♥°©®™×÷<>~"

    private fun sentences(text: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        for (m in SENTENCE_END.findAll(text)) {
            text.substring(from, m.range.last + 1).trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
            from = m.range.last + 1
        }
        text.substring(from).trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
        return out
    }

    /** Phonemes in pieces of a sentence or a clause each; null when a word can't be worked out. */
    private fun phonemes(text: String, lexicon: Lexicon, spellEverything: Boolean): List<String>? {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { val s = THE.replace(cur.toString().trim(), "ðə "); if (s.any { it.isLetter() }) out.add(s); cur.setLength(0) }
        for (m in TOKEN.findAll(text.replace('’', '\'').replace('‘', '\'').replace(MARKS, " "))) {
            val token = m.value
            val pause = PAUSES[token[0]]
            if (pause != null) {
                while (cur.isNotEmpty() && cur.last() == ' ') cur.setLength(cur.length - 1)
                if (cur.isNotEmpty() && cur.last() !in ",.!?;") cur.append(pause)
                if (pause != ',' || cur.length >= KokoroJapanese.NEXT_CHUNK) flush() else cur.append(' ')
                continue
            }
            val word = (if (token.length > 1) token.trim('<', '>', '~') else token).trim('\'', '-', '–', '—', '•', '·', '*', '_', '|')
            if (word.none { isSaid(it) }) continue
            val ph = if (word == "a") "ɐ" else word(word, lexicon) ?: (if (spellEverything) spell(word, lexicon) else return null)
            if (ph.isEmpty()) continue
            if (cur.length + ph.length >= KokoroJapanese.HARD_LIMIT) flush()
            // Longer than any word: spelled-out codes. Keep every piece below sherpa-onnx's limit.
            for (piece in ph.chunked(KokoroJapanese.HARD_LIMIT)) {
                if (cur.length + piece.length > KokoroJapanese.HARD_LIMIT) flush()
                cur.append(piece)
            }
            cur.append(' ')
        }
        flush()
        return out
    }

    private fun word(w: String, lexicon: Lexicon): String? {
        lexicon.phonemes(w)?.let { return it }
        val lower = w.lowercase(Locale.ROOT)
        NAMES[lower]?.let { return it }
        if ('-' in w || '/' in w) {
            val parts = w.split('-', '/').filter { it.isNotEmpty() }
            if (parts.size > 1 && parts.none { p -> p.all { it.isDigit() } }) {
                return parts.map { word(it, lexicon) ?: return null }.joinToString(" ")
            }
        }
        inflected(lower) { lexicon.phonemes(it) ?: NAMES[it] }?.let { return it }
        if (w == "&") return lexicon.phonemes("and")
        number(w)?.let { words -> return words.map { lexicon.phonemes(it) ?: return null }.joinToString(" ") }
        if (w.length in 2..5 && w.all { it in 'A'..'Z' }) return letters(w, lexicon)
        // 5G, 4K, B12: a number and capital letters
        val mixed = MIXED.matchEntire(w)
        if (mixed != null) {
            return MIXED_PART.findAll(w).toList().map { word(it.value, lexicon) ?: letters(it.value, lexicon) ?: return null }.joinToString(" ")
        }
        if ('.' in w && w.none { it.isDigit() }) { // example.com
            val parts = w.split('.').filter { it.isNotEmpty() }
            if (parts.size > 1) return parts.map { word(it, lexicon) ?: return null }.joinToString(" d\u02C8\u0251t ")
        }
        return null
    }

    /** misaki's stem_s, stem_ed and stem_ing for American English. */
    private fun inflected(w: String, known: (String) -> String?): String? {
        fun s(stem: String) = stem + when (stem.last()) { in "ptkfθ" -> "s"; in "szʃʒʧʤ" -> "ᵻz"; else -> "z" }
        fun flap(stem: String) = stem.length > 1 && stem.last() == 't' && stem[stem.length - 2] in "AIOWYiuæɑəɛɪɹʊʌ"
        if (w.length > 2 && w.endsWith("s'")) known(w.dropLast(2))?.let { return s(it) }
        if (w.length >= 3 && w.endsWith('s')) {
            if (!w.endsWith("ss")) known(w.dropLast(1))?.let { return s(it) }
            if (w.endsWith("'s") || (w.length > 4 && w.endsWith("es") && !w.endsWith("ies"))) known(w.dropLast(2))?.let { return s(it) }
            if (w.length > 4 && w.endsWith("ies")) known(w.dropLast(3) + "y")?.let { return s(it) }
            if (w.endsWith("'s")) inflected(w.dropLast(2), known)?.let { return s(it) }
        }
        if (w.length >= 4 && w.endsWith('d')) {
            val stem = (if (w.endsWith("dd")) null else known(w.dropLast(1)))
                ?: (if (w.length > 4 && w.endsWith("ed") && !w.endsWith("eed")) known(w.dropLast(2)) else null)
            if (stem != null) return when {
                stem.last() in "pkfθʃsʧ" -> stem + "t"
                stem.last() == 'd' -> stem + "ᵻd"
                stem.last() != 't' -> stem + "d"
                flap(stem) -> stem.dropLast(1) + "ɾᵻd"
                else -> stem + "ᵻd"
            }
        }
        if (w.length >= 5 && w.endsWith("ing")) {
            val stem = (if (w.length > 5) known(w.dropLast(3)) else null) ?: known(w.dropLast(3) + "e")
                ?: (if (w.length > 5 && DOUBLED.containsMatchIn(w)) known(w.dropLast(4)) else null)
            if (stem != null) return (if (flap(stem)) stem.dropLast(1) + "ɾ" else stem) + "ɪŋ"
        }
        return null
    }

    /** Letter names with the stress on the last one, as misaki says abbreviations. */
    private fun letters(w: String, lexicon: Lexicon): String? {
        val names = w.map { lexicon.phonemes(it.toString()) ?: return null }
        return names.withIndex().joinToString("") { (i, p) -> if (i == names.lastIndex) p else p.replace('ˈ', 'ˌ') }
    }

    private fun spell(w: String, lexicon: Lexicon): String = w.mapNotNull { c ->
        when (c) {
            in '0'..'9' -> lexicon.phonemes(ONES[c - '0'])
            else -> SIGNS[c]?.let { lexicon.phonemes(it) } ?: if (c.isLetter()) lexicon.phonemes(c.toString()) else null
        }
    }.joinToString(" ")

    /**
     * A number in words: 0 to 9,999, also with a decimal part, a percent sign or thousands commas.
     * Longer ones and ones that start with 0 are codes or phone numbers and are left to the other voice.
     */
    private fun number(w: String): List<String>? {
        val m = NUMBER.matchEntire(w) ?: return null
        val whole = m.groupValues[1].replace(",", "")
        if (whole.length > 4 || (whole.length > 1 && whole[0] == '0')) return null
        val n = whole.toInt()
        val out = ArrayList<String>()
        if (n >= 1000) { out.add(ONES[n / 1000]); out.add("thousand") }
        if (n % 1000 >= 100) { out.add(ONES[n % 1000 / 100]); out.add("hundred") }
        val r = n % 100
        if (r in 1..19) out.add(ONES[r]) else if (r > 0) { out.add(TENS[r / 10]); if (r % 10 > 0) out.add(ONES[r % 10]) }
        if (n == 0) out.add(ONES[0])
        for (part in m.groupValues[2].split('.').drop(1)) { out.add("point"); part.mapTo(out) { ONES[it - '0'] } }
        if (m.groupValues[3].isNotEmpty()) out.add("percent")
        return out
    }

    private val WORD_ENDS = Regex("[ \\t\\r\\n,.!?;:，、。！？；：…]+")
    // A dot inside a word or a number (example.com, 3.5) is not the end of a sentence.
    private val SENTENCE_END = Regex("[.!?]+[\"”')]*(?=\\s|$)|[。！？\\n]+")
    private val TOKEN = Regex("[,.!?;:，、。！？；：…\\n]|[^ \\t\\r\\n,.!?;:，、。！？；：…]+(?:[.,][0-9]+|\\.[A-Za-z0-9]+)*%?")
    private val PAUSES = mapOf(
        ',' to ',', '，' to ',', '、' to ',', ':' to ',', '：' to ',', '.' to '.', '。' to '.', '…' to '.', '\n' to '.',
        '!' to '!', '！' to '!', '?' to '?', '？' to '?', ';' to ';', '；' to ';'
    )
    /** "the" before a consonant; the word list has only the form used before a vowel. */
    private val THE = Regex("(?<![^ ])ði (?=[^ˈˌAIOWYiuæɑəɐɛɪʊʌɔɜ])")
    private val MARKS = Regex("[\"“”()\\[\\]\\{\\}«»]+")
    private val DOUBLED = Regex("([bcdgklmnprstvxz])\\1ing$|cking$")
    private val NUMBER = Regex("([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)((?:\\.[0-9]+)*)(%?)")
    private val MIXED = Regex("(?:[A-Z]{1,3}[0-9]{1,4}|[0-9]{1,4}[A-Z]{1,3})")
    private val MIXED_PART = Regex("[A-Z]+|[0-9]+")

    private val ONES = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    )
    private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    /** Signs that are read aloud. Only used for spelling; otherwise a word with one goes to the other voice. */
    private val SIGNS = mapOf(
        '@' to "at", '#' to "hash", '%' to "percent", '+' to "plus", '=' to "equals", '&' to "and", '.' to "dot",
        '/' to "slash", '$' to "dollar", '€' to "euro", '£' to "pound", '¥' to "yen", '₱' to "peso"
    )

    /** Names and short forms often seen on a phone that the word list lacks. */
    private val NAMES: Map<String, String> = (
        "kapamilya:kˌɑpəmˈiljə serena:səɹˈinə shinji:ʃˈɪnʤi gmail:ʤˈimˌAl iphone:ˈIfˌOn ipad:ˈIpˌæd whatsapp:wˈʌtsˌæp whats:wˈʌts " +
            "spotify:spˈɑɾəfˌI tiktok:tˈɪktˌɑk tok:tˈɑk pinterest:pˈɪntɹəst reddit:ɹˈɛdɪt linkedin:lɪŋktˈɪn github:ɡˈɪthˌʌb " +
            "gitlab:ɡˈɪtlˌæb microsoft:mˈIkɹəsˌɔft samsung:sˈæmsʌŋ sony:sˈOni xbox:ˈɛksbˌɑks playstation:plˈAstˌAʃən " +
            "paypal:pˈApˌæl uber:ˈubəɹ dropbox:dɹˈɑpbˌɑks snapchat:snˈæpʧˌæt facetime:fˈAstˌIm chromecast:kɹˈOmkˌæst " +
            "airpods:ˈɛɹpˌɑdz lazada:ləzˈɑdə shopee:ʃˈɑpi gcash:ʤˈikˌæʃ viber:vˈIbəɹ cebuano:sˌɛbwˈɑnO bisaya:bɪsˈIə " +
            "wifi:wˈIfˌI login:lˈɔɡˌɪn signin:sˈInˌɪn signup:sˈInˌʌp dropdown:dɹˈɑpdˌWn popup:pˈɑpˌʌp plugin:plˈʌɡˌɪn " +
            "checkbox:ʧˈɛkbˌɑks touchscreen:tˈʌʧskɹˌin livestream:lˈIvstɹˌim autofill:ˈɔɾOfˌɪl config:kˈɑnfˌɪɡ " +
            "jan:ʤˈænjəwˌɛɹi feb:fˈɛbjəwˌɛɹi apr:ˈApɹəl aug:ˈɔɡəst sep:sɛptˈɛmbəɹ sept:sɛptˈɛmbəɹ oct:ɑktˈObəɹ " +
            "nov:nOvˈɛmbəɹ dec:disˈɛmbəɹ mon:mˈʌndˌA tue:tˈuzdˌA wed:wˈɛnzdˌA thu:θˈɜɹzdˌA fri:fɹˈIdˌA"
        ).split(' ').associate { it.substringBefore(':') to it.substringAfter(':') }
}
