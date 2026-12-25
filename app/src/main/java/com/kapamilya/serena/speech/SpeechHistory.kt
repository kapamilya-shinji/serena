package com.kapamilya.serena.speech

/**
 * 5.15.52 (聞き逃し帳, one of the additions picked on Dec 24): the last things Serena said, kept only in memory
 * (never saved, gone when Serena stops), so "さっき何て言った？" can read them again. Nothing said while the
 * focus is in a password or other secure field is kept, and the assistant's own prompts are left out.
 */
object SpeechHistory {
    private const val MAX = 30
    private val items = ArrayDeque<Pair<Long, String>>()

    @Synchronized fun add(text: String, at: Long = System.currentTimeMillis()) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (items.lastOrNull()?.second == t) return
        items.addLast(at to t)
        while (items.size > MAX) items.removeFirst()
    }

    /** The last [n] things said before [before], newest first. */
    @Synchronized fun lastBefore(before: Long, n: Int = 5): List<String> =
        items.filter { it.first < before }.takeLast(n).map { it.second }.reversed()

    @Synchronized fun clear() = items.clear()
}
