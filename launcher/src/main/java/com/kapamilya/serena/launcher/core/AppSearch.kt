package com.kapamilya.serena.launcher.core

/** Finds apps by name; the best match is always first and ties keep the order of the full list. */
object AppSearch {
    fun search(appsInOrder: List<AppEntry>, query: String): List<AppEntry> {
        val q = LabelText.normalize(query)
        if (q.isEmpty()) return appsInOrder
        return appsInOrder
            .mapNotNull { app -> score(app, q)?.let { it to app } }
            .sortedBy { it.first }
            .map { it.second }
    }

    private fun score(app: AppEntry, q: String): Int? {
        val label = LabelText.normalize(app.label)
        if (label == q) return 0
        if (label.startsWith(q)) return 1
        if (app.label.split(' ', '　', '-', '・', '(', '（').any { LabelText.normalize(it).startsWith(q) }) return 2
        if (label.contains(q)) return 3
        // "chrome" also finds an app whose shown name is in another language.
        if (q.length >= 3 && app.packageName.lowercase().contains(q)) return 4
        return null
    }
}
