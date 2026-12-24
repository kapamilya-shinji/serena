package com.kapamilya.serena.launcher.core

/**
 * Text form of the last good app list. It is shown at once at start, and it is what the user still
 * gets if the phone cannot give the list. A broken line is skipped, never fatal.
 */
object AppListCache {
    private const val HEADER = "serena-launcher-apps-1"

    fun encode(apps: List<AppEntry>): String = buildString {
        append(HEADER).append('\n')
        for (a in apps) {
            append(a.component).append('\t').append(a.userSerial).append('\t')
                .append(if (a.isMainUser) '1' else '0').append('\t')
                .append(a.label.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')).append('\n')
        }
    }

    fun decode(text: String): List<AppEntry> {
        val lines = text.split('\n')
        if (lines.firstOrNull() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 4 || '/' !in p[0] || p[3].isBlank()) return@mapNotNull null
            val serial = p[1].toLongOrNull() ?: return@mapNotNull null
            AppEntry(p[0], serial, p[3], p[2] == "1")
        }.distinctBy { it.key }
    }
}
