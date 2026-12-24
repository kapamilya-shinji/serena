package com.kapamilya.serena.launcher.core

/**
 * One app the user can open. [key] is stable across restarts, so favorites and accessibility focus
 * can be kept by it. [userSerial] tells a work-profile copy from the personal one.
 */
data class AppEntry(
    val component: String,
    val userSerial: Long,
    val label: String,
    val isMainUser: Boolean = true
) {
    val key: String get() = "$component#$userSerial"
    val packageName: String get() = component.substringBefore('/')
}
