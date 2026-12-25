package com.kapamilya.serena.ai.local

import java.util.Locale

/**
 * 5.15.48 (Shinji's five extras: 2. calendar). "今日の予定は？", "明日の予定", "what's on my calendar today",
 * "ano ang schedule ko bukas", "qué tengo mañana". Reads only; adding or changing events is not done here.
 * Pure, for tests: which day (0 = today, 1 = tomorrow), or null when it isn't a calendar question.
 */
object AssistantCalendar {
    private val WORDS = listOf("予定", "スケジュール", "カレンダー", "calendar", "schedule", "agenda", "appointments", "meetings",
        "iskedyul", "lakad", "kalendaryo", "calendario", "citas", "qué tengo", "que tengo")
    private val TOMORROW = listOf("明日", "あした", "tomorrow", "bukas", "ugma", "mañana", "manana")
    private val NOT = listOf("入れて", "追加", "作って", "消して", "削除", "add ", "create", "delete", "remove", "idagdag", "añade", "borra")

    fun parse(request: String): Int? {
        val r = request.lowercase(Locale.ROOT)
        if (WORDS.none { r.contains(it) }) return null
        if (NOT.any { r.contains(it) }) return null
        return if (TOMORROW.any { r.contains(it) }) 1 else 0
    }
}
