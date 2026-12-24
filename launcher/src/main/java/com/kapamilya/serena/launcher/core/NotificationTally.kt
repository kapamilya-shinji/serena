package com.kapamilya.serena.launcher.core

/** Counts notifications per app. It gets only what it needs to count, never a title or a text. */
object NotificationTally {
    data class Item(
        val packageName: String,
        val isGroupSummary: Boolean,
        val groupKey: String?,
        val isOngoing: Boolean
    )

    /** Ongoing ones (music, calls) do not count. A group's summary counts only when it stands alone. */
    fun count(items: List<Item>, ownPackage: String): Map<String, Int> {
        val shown = items.filter { !it.isOngoing && it.packageName != ownPackage }
        val groupsWithChildren = shown.filter { !it.isGroupSummary }.mapNotNull { it.groupKey }.toSet()
        return shown
            .filter { !it.isGroupSummary || it.groupKey == null || it.groupKey !in groupsWithChildren }
            .groupingBy { it.packageName }
            .eachCount()
    }
}
