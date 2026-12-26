package com.kapamilya.serena.browser.core

/**
 * Remembers which link led away from a page, so that going back lands on that link again and not at the top.
 */
class ReturnPath {
    private class Step(val from: String, val to: LinkedHashSet<String>)
    private val steps = ArrayDeque<Step>()

    /** A link on [from] is being followed to [to]; a redirect on the way adds a second address. */
    fun leaving(from: String, to: String, redirect: Boolean) {
        if (!Address.isWeb(to)) return
        val last = steps.lastOrNull()
        if (redirect && last != null) { last.to.add(to); return }
        if (!Address.isWeb(from) || from == to) return
        if (last != null && last.from == from) steps.removeLast()
        steps.addLast(Step(from, linkedSetOf(to)))
        while (steps.size > 50) steps.removeFirst()
    }

    /** The addresses to look for on [page] after going back to it. */
    fun backOn(page: String): List<String> {
        val i = steps.indexOfLast { Address.withoutFragment(it.from) == Address.withoutFragment(page) }
        if (i < 0) return emptyList()
        val found = steps[i].to.toList()
        while (steps.size > i) steps.removeLast()
        // The link may have been written without encryption.
        return (found + found.filter { it.startsWith("https://") }.map { "http" + it.substring(5) }).distinct()
    }
}
