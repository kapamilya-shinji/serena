package com.kapamilya.serena.navigation

/**
 * 5.15.60: Serena Browser moves its own input focus when Shinji jumps to a heading or a link from its menus.
 * The reading focus follows that one move, so the next flick goes on from there and not from the old place.
 *
 * Shinji's rule stays: focus moves only by his fingers or when a new screen opens; it must never start running.
 * So this follows only Serena Browser, only an input-focus event that comes within [WINDOW_MS] of his own action,
 * and only once for each action of his. Pure, for tests.
 */
object BrowserFocusSync {
    const val BROWSER_PACKAGE = "com.kapamilya.serena.browser"
    const val WINDOW_MS = 1500L

    /**
     * @param userActionAtMs when his last own action (flick, tap, double tap, touch) happened.
     * @param lastSyncedActionAtMs the action that the last follow was for (0 = none yet).
     */
    fun shouldFollow(pkg: CharSequence?, isInputFocusEvent: Boolean, userActionAtMs: Long, nowMs: Long, lastSyncedActionAtMs: Long): Boolean {
        if (!isInputFocusEvent) return false
        if (pkg?.toString() != BROWSER_PACKAGE) return false
        if (userActionAtMs <= 0L) return false
        val age = nowMs - userActionAtMs
        if (age < 0L || age > WINDOW_MS) return false
        return userActionAtMs > lastSyncedActionAtMs
    }
}
