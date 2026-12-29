package com.kapamilya.serena.timer

/**
 * 5.15.63 (Shinji: "足しとこう" to 「タイマー、残り1分です」): which running clock timers there are and when
 * one should be announced. Timers are read from the clock app's own notification, so a timer started in the
 * clock app counts too, and a timer that is cancelled, paused or reset is dropped at once and never announced.
 * Pure, for tests. Keeps nothing on disk.
 */
class TimerWatch {
    data class Running(val key: String, val endAtMs: Long, val announcedOneMinute: Boolean)

    private val timers = LinkedHashMap<String, Running>()

    /** The clock app shows a counting-down timer that ends at [endAtMs]. */
    @Synchronized fun running(key: String, endAtMs: Long, nowMs: Long) {
        val old = timers[key]
        // A new end time (the timer was reset, given +1 minute, or restarted) may be announced again;
        // one that is already well under a minute when first seen is not (it would come too late).
        val said = (old != null && old.endAtMs == endAtMs && old.announcedOneMinute) || endAtMs - nowMs <= ONE_MINUTE_MS - SLACK_MS
        timers[key] = Running(key, endAtMs, said)
    }

    /** The timer's notification went away, or it stopped counting (paused, ringing, cancelled). */
    @Synchronized fun gone(key: String) { timers.remove(key) }

    @Synchronized fun clear() = timers.clear()

    /** Timers that should say "one minute left" now; each is marked so it is said once. */
    @Synchronized fun dueOneMinute(nowMs: Long): List<Running> {
        val due = timers.values.filter { !it.announcedOneMinute && it.endAtMs - nowMs in 1L..ONE_MINUTE_MS + SLACK_MS }
        for (t in due) timers[t.key] = t.copy(announcedOneMinute = true)
        return due
    }

    /** When the next "one minute left" falls, or null when none is waiting. Only timers longer than a minute and a bit. */
    @Synchronized fun nextCheckAtMs(nowMs: Long): Long? =
        timers.values.filter { !it.announcedOneMinute && it.endAtMs - nowMs > ONE_MINUTE_MS + SLACK_MS }
            .minOfOrNull { it.endAtMs - ONE_MINUTE_MS }

    /** Seconds left on each running timer, soonest first. */
    @Synchronized fun secondsLeft(nowMs: Long): List<Long> =
        timers.values.map { (it.endAtMs - nowMs + 999) / 1000 }.filter { it > 0 }.sorted()

    companion object {
        const val ONE_MINUTE_MS = 60_000L
        const val SLACK_MS = 2_000L
    }
}
