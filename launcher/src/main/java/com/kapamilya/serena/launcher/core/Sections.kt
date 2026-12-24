package com.kapamilya.serena.launcher.core

/** Groups the app list by first letter, always in the same order. */
object Sections {

    sealed class Id {
        /** A Japanese kana row, named by its first kana: あ, か, さ ... */
        data class Kana(val row: Char) : Id()
        data class Latin(val letter: Char) : Id()
        object Digits : Id()
        object Kanji : Id()
        object Other : Id()
    }

    data class Section(val id: Id, val apps: List<AppEntry>)

    private val KANA_ROWS = listOf(
        "あいうえおゔ", "かきくけこ", "さしすせそ", "たちつてと", "なにぬねの",
        "はひふへほ", "まみむめも", "やゆよ", "らりるれろ", "わゐゑをん"
    )

    fun idFor(label: String): Id {
        val cp = LabelText.firstLetter(LabelText.normalize(label)) ?: return Id.Other
        if (cp < 0x10000) {
            val c = cp.toChar()
            if (c in 'a'..'z') return Id.Latin(c.uppercaseChar())
            if (Character.isDigit(c)) return Id.Digits
            KANA_ROWS.firstOrNull { c in it }?.let { return Id.Kana(it[0]) }
        }
        return if (Character.isIdeographic(cp)) Id.Kanji else Id.Other
    }

    /** @param kanaFirst true on a Japanese phone: kana rows and kanji come before A to Z. */
    fun build(apps: List<AppEntry>, kanaFirst: Boolean): List<Section> {
        val sorted = apps
            .map { Triple(idFor(it.label), LabelText.normalize(it.label), it) }
            .sortedWith(
                compareBy<Triple<Id, String, AppEntry>>({ rank(it.first, kanaFirst) }, { it.second }, { it.third.label }, { it.third.key })
            )
        val out = ArrayList<Section>()
        var currentId: Id? = null
        var current = ArrayList<AppEntry>()
        for ((id, _, app) in sorted) {
            if (id != currentId) {
                currentId?.let { out.add(Section(it, current)) }
                currentId = id
                current = ArrayList()
            }
            current.add(app)
        }
        currentId?.let { out.add(Section(it, current)) }
        return out
    }

    private fun rank(id: Id, kanaFirst: Boolean): Int = when (id) {
        is Id.Kana -> (if (kanaFirst) 0 else 200) + KANA_ROWS.indexOfFirst { it[0] == id.row }
        Id.Kanji -> if (kanaFirst) 50 else 250
        is Id.Latin -> 100 + (id.letter - 'A')
        Id.Digits -> 300
        Id.Other -> 400
    }
}
