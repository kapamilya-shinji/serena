package com.kapamilya.serena.launcher.core

import java.text.Normalizer
import java.util.Locale

/**
 * Makes app names comparable: full/half width, upper/lower case, katakana/hiragana, voiced marks and
 * accents do not matter. Pure Java, no Android and no ICU data, so it cannot fail on a phone.
 */
object LabelText {
    private const val SMALL = "ぁぃぅぇぉっゃゅょゎゕゖ"
    private const val LARGE = "あいうえおつやゆよわかけ"

    /** For searching and sorting. */
    fun normalize(text: String): String {
        val folded = try {
            Normalizer.normalize(text, Normalizer.Form.NFKC)
        } catch (_: Exception) {
            text
        }.lowercase(Locale.ROOT)
        val out = StringBuilder(folded.length)
        for (c in folded) {
            when (c) {
                in '\u30A1'..'\u30F6' -> out.append(c - 0x60) // katakana -> hiragana
                else -> if (!c.isWhitespace() && !Character.isISOControl(c)) out.append(c)
            }
        }
        return stripMarks(out.toString())
    }

    /** が -> か, ぱ -> は, é -> e, ñ -> n. */
    private fun stripMarks(s: String): String {
        val split = try {
            Normalizer.normalize(s, Normalizer.Form.NFD)
        } catch (_: Exception) {
            s
        }
        val out = StringBuilder(split.length)
        for (c in split) {
            val type = Character.getType(c)
            if (type == Character.NON_SPACING_MARK.toInt() || c == '\u3099' || c == '\u309A') continue
            out.append(c)
        }
        return out.toString()
    }

    /** First letter or digit of the normalized name, with small kana made large; null when there is none. */
    fun firstLetter(normalized: String): Int? {
        var i = 0
        while (i < normalized.length) {
            val cp = normalized.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) {
                val small = if (cp < 0x10000) SMALL.indexOf(cp.toChar()) else -1
                return if (small >= 0) LARGE[small].code else cp
            }
            i += Character.charCount(cp)
        }
        return null
    }
}
