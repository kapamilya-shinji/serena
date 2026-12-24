package com.kapamilya.serena.launcher.core

/**
 * The user's own order of favorite apps. Only the user changes it; it never re-sorts itself.
 * Moving works on what is visible, so a favorite whose app is missing right now does not cause a
 * "moved, but nothing changed" step.
 */
object FavoriteKeys {
    fun decode(stored: String?): List<String> =
        stored.orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun encode(keys: List<String>): String = keys.distinct().joinToString("\n")

    fun add(keys: List<String>, key: String): List<String> = if (key in keys) keys else keys + key

    fun remove(keys: List<String>, key: String): List<String> = keys - key

    fun moveUp(keys: List<String>, key: String, visible: Set<String>): List<String> = move(keys, key, visible, -1)

    fun moveDown(keys: List<String>, key: String, visible: Set<String>): List<String> = move(keys, key, visible, 1)

    fun moveToTop(keys: List<String>, key: String): List<String> =
        if (key in keys) listOf(key) + (keys - key) else keys

    private fun move(keys: List<String>, key: String, visible: Set<String>, step: Int): List<String> {
        val from = keys.indexOf(key)
        if (from < 0) return keys
        var to = from + step
        while (to in keys.indices && keys[to] !in visible) to += step
        if (to !in keys.indices) return keys
        return keys.toMutableList().apply {
            removeAt(from)
            add(to, key)
        }
    }
}
