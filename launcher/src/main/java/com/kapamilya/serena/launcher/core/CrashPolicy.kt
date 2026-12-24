package com.kapamilya.serena.launcher.core

/**
 * What the home screen does after it stopped by itself. A home screen that keeps crashing would lock
 * a blind user out of the phone, so it gets simpler first and then hands the phone back.
 */
object CrashPolicy {
    enum class Mode { NORMAL, SAFE, GIVE_BACK }

    const val WINDOW_MS = 10 * 60 * 1000L
    const val SAFE_AFTER = 2
    const val GIVE_BACK_AFTER = 4

    fun recent(failures: List<Long>, now: Long): List<Long> =
        failures.filter { it <= now && now - it < WINDOW_MS }

    fun mode(failures: List<Long>, now: Long): Mode {
        val n = recent(failures, now).size
        return when {
            n >= GIVE_BACK_AFTER -> Mode.GIVE_BACK
            n >= SAFE_AFTER -> Mode.SAFE
            else -> Mode.NORMAL
        }
    }

    fun decode(stored: String?): List<Long> =
        stored.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }

    fun encode(failures: List<Long>): String = failures.takeLast(10).joinToString(",")
}
