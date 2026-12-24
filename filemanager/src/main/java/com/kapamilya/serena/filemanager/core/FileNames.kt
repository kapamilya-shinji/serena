package com.kapamilya.serena.filemanager.core

import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

/** Rules about names: what is allowed, how to avoid a clash, and how names are sorted and searched. */
object FileNames {
    private const val TEMP_PREFIX = ".kapamilya-part-"
    private const val MAX_BYTES = 255
    private const val FORBIDDEN = "\\/:*?\"<>|"

    enum class Bad { EMPTY, DOTS, CHARACTER, TOO_LONG }
    class Check(val bad: Bad?, val character: Char? = null)

    fun tempName() = TEMP_PREFIX + UUID.randomUUID().toString().take(12)
    fun isTemp(name: String) = name.startsWith(TEMP_PREFIX)

    /** Spaces around a typed name are almost always an accident and cannot be heard, so they are dropped. */
    fun clean(typed: String) = typed.trim()

    fun check(name: String): Check {
        if (name.isBlank()) return Check(Bad.EMPTY)
        if (name == "." || name == "..") return Check(Bad.DOTS)
        name.firstOrNull { it in FORBIDDEN || it.code < 32 || it.code == 127 }?.let { return Check(Bad.CHARACTER, it) }
        if (name.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return Check(Bad.TOO_LONG)
        return Check(null)
    }

    /** Extension without the dot, in lower case; empty when there is none (".nomedia" has none). */
    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    /** "photo.jpg" -> "photo (1).jpg", the first number that [taken] does not know. */
    fun unique(name: String, isDirectory: Boolean, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val ext = if (isDirectory) "" else extension(name).let { if (it.isEmpty()) "" else name.takeLast(it.length + 1) }
        val base = name.removeSuffix(ext)
        var n = 1
        while (true) {
            val tail = " ($n)$ext"
            var head = base
            while (head.isNotEmpty() && (head + tail).toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
                head = head.substring(0, head.offsetByCodePoints(head.length, -1))
            }
            val candidate = head + tail
            if (!taken(candidate)) return candidate
            n++
        }
    }

    /** One spelling for searching: width, case and hiragana/katakana do not matter. */
    fun fold(s: String): String {
        val nf = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val sb = StringBuilder(nf.length)
        for (c in nf) sb.append(if (c in '\u30A1'..'\u30F6') c - 0x60 else c)
        return sb.toString()
    }

    /** Whether [name] holds every word of [query]. */
    fun matches(name: String, words: List<String>): Boolean {
        val f = fold(name)
        return words.all { it in f }
    }

    fun words(query: String): List<String> = fold(query).split(' ', '\t').filter { it.isNotEmpty() }

    private class Part(val text: String, val digits: Boolean)

    private fun parts(s: String): List<Part> {
        val out = ArrayList<Part>()
        var i = 0
        while (i < s.length) {
            val d = s[i] in '0'..'9'
            var j = i
            while (j < s.length && (s[j] in '0'..'9') == d) j++
            out.add(Part(s.substring(i, j), d))
            i = j
        }
        return out
    }

    /** Name order as a person expects it: "2.jpg" before "10.jpg", and the phone's language rules for letters. */
    fun nameOrder(locale: Locale): Comparator<String> {
        val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        return Comparator { a, b ->
            val pa = parts(Normalizer.normalize(a, Normalizer.Form.NFKC))
            val pb = parts(Normalizer.normalize(b, Normalizer.Form.NFKC))
            for (i in 0 until minOf(pa.size, pb.size)) {
                val x = pa[i]; val y = pb[i]
                val c = when {
                    x.digits && y.digits -> {
                        val tx = x.text.trimStart('0'); val ty = y.text.trimStart('0')
                        if (tx.length != ty.length) tx.length.compareTo(ty.length) else tx.compareTo(ty)
                    }
                    x.digits != y.digits -> if (x.digits) -1 else 1
                    else -> collator.compare(x.text, y.text)
                }
                if (c != 0) return@Comparator c
            }
            if (pa.size != pb.size) pa.size.compareTo(pb.size) else a.compareTo(b)
        }
    }

    enum class Group { DIGIT, LETTER, KANJI, OTHER }

    /** Heading used to jump inside a long list sorted by name. [text] is set for letters and kana. */
    data class Initial(val group: Group, val text: String = "")

    fun initial(name: String): Initial {
        val nf = Normalizer.normalize(fold(name.trimStart('.', ' ', '_')), Normalizer.Form.NFD)
        if (nf.isEmpty()) return Initial(Group.OTHER)
        val cp = nf.codePointAt(0)
        return when {
            cp in 0x30..0x39 -> Initial(Group.DIGIT)
            Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN -> Initial(Group.KANJI)
            Character.isLetter(cp) -> Initial(Group.LETTER, String(Character.toChars(cp)).uppercase(Locale.ROOT))
            else -> Initial(Group.OTHER)
        }
    }
}

/** What a file is, judged by its extension. Used for the spoken kind and for the picture in the row. */
enum class Kind {
    FOLDER, IMAGE, VIDEO, AUDIO, PDF, TEXT, DOCUMENT, SHEET, SLIDES, ARCHIVE, APP, OTHER;

    companion object {
        private val map = HashMap<String, Kind>().apply {
            fun add(k: Kind, s: String) = s.split(' ').forEach { put(it, k) }
            add(IMAGE, "jpg jpeg png gif webp heic heif bmp svg tif tiff avif dng ico")
            add(VIDEO, "mp4 mkv webm mov avi 3gp m4v mpg mpeg ts wmv flv")
            add(AUDIO, "mp3 m4a wav flac ogg opus aac wma mid midi amr aiff aif oga")
            add(PDF, "pdf")
            add(TEXT, "txt md log csv tsv json xml html htm ini srt vtt kt java py js css sh yml yaml lrc")
            add(DOCUMENT, "doc docx odt rtf epub pages")
            add(SHEET, "xls xlsx ods numbers")
            add(SLIDES, "ppt pptx odp key")
            add(ARCHIVE, "zip 7z rar tar gz tgz bz2 xz zst")
            add(APP, "apk apks xapk aab")
        }

        fun of(name: String, isDirectory: Boolean): Kind = if (isDirectory) FOLDER else map[FileNames.extension(name)] ?: OTHER
    }
}

enum class SortOrder { NAME, NEWEST, LARGEST }

object Sorting {
    fun sort(items: List<Entry>, order: SortOrder, locale: Locale): List<Entry> {
        val byName = FileNames.nameOrder(locale)
        val names = Comparator<Entry> { a, b -> byName.compare(a.name, b.name) }
        val inner: Comparator<Entry> = when (order) {
            SortOrder.NAME -> names
            SortOrder.NEWEST -> Comparator<Entry> { a, b -> b.modified.compareTo(a.modified) }.then(names)
            SortOrder.LARGEST -> Comparator<Entry> { a, b -> b.size.compareTo(a.size) }.then(names)
        }
        return items.sortedWith(Comparator<Entry> { a, b -> b.isDirectory.compareTo(a.isDirectory) }.then(inner))
    }
}
