package com.kapamilya.serena.ai.local

import java.util.Locale

/**
 * 5.15.47 (Shinji's five extras, Dec 24, "まとめて足しちゃえ": 1. alarms and timers). Understands "5分のタイマー",
 * "7時半に起こして", "set a timer for 10 minutes", "alarm at 6:45 pm" and the like in five languages.
 * Pure, for tests; Serena sets them through the phone's own clock app.
 */
object AssistantAlarm {
    sealed class Ask {
        data class Timer(val seconds: Int) : Ask()
        data class Alarm(val hour: Int, val minute: Int) : Ask()
    }

    private val TIMER_WORDS = listOf("タイマー", "timer", "temporizador", "temporisador")
    private val ALARM_WORDS = listOf("アラーム", "目覚まし", "起こして", "alarm", "wake me", "gisingin", "pukawa", "alarma", "despiértame", "despiertame")

    private fun num(r: String, unit: String): Int? = Regex("(\\d+)\\s*$unit").find(r)?.groupValues?.get(1)?.toIntOrNull()

    fun parse(request: String): Ask? {
        val r = request.lowercase(Locale.ROOT).replace('　', ' ').trim()
        if (TIMER_WORDS.any { r.contains(it) }) {
            val h = num(r, "(?:時間|hours?|hrs?|oras|ka oras|horas?)") ?: 0
            val m = num(r, "(?:分|minutes?|mins?|minuto|minutos)") ?: 0
            val s = num(r, "(?:秒|seconds?|secs?|segundo|segundos)") ?: 0
            val total = h * 3600 + m * 60 + s
            return if (total in 1..86399) Ask.Timer(total) else null
        }
        if (ALARM_WORDS.any { r.contains(it) }) {
            // "7:30", "7時30分", "7時半", "alas 7", "a las 7", "at 7 pm"
            var hour: Int? = null; var minute = 0
            Regex("(\\d{1,2})[:：](\\d{2})").find(r)?.let { hour = it.groupValues[1].toInt(); minute = it.groupValues[2].toInt() }
            if (hour == null) Regex("(\\d{1,2})\\s*時\\s*(?:(\\d{1,2})\\s*分|(半))?").find(r)?.let {
                hour = it.groupValues[1].toInt()
                minute = when { it.groupValues[2].isNotEmpty() -> it.groupValues[2].toInt(); it.groupValues[3].isNotEmpty() -> 30; else -> 0 }
            }
            if (hour == null) Regex("(?:at|alas|a las|a la|sa)\\s+(\\d{1,2})(?:\\s*(?:y media|y treinta|thirty))?").find(r)?.let {
                hour = it.groupValues[1].toInt()
                if (it.value.contains("media") || it.value.contains("treinta") || it.value.contains("thirty")) minute = 30
            }
            var h = hour ?: return null
            val pm = Regex("午後|夜|夕方|\\bpm\\b|p\\.m\\.|ng gabi|ng hapon|sa gabii|sa hapon|de la tarde|de la noche").containsMatchIn(r)
            val am = Regex("午前|朝|\\bam\\b|a\\.m\\.|ng umaga|sa buntag|de la mañana").containsMatchIn(r)
            if (pm && h in 1..11) h += 12
            if (am && h == 12) h = 0
            return if (h in 0..23 && minute in 0..59) Ask.Alarm(h, minute) else null
        }
        return null
    }
}
