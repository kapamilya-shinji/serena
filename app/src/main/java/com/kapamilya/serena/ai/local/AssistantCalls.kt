package com.kapamilya.serena.ai.local

import android.content.Context
import android.provider.ContactsContract
import java.util.Locale

/**
 * 5.15.12: phone calls from the voice assistant. Pure helpers (parsing, number checks) plus the
 * contacts lookup; the confirmation itself is in SerenaLocalAiFeatures, where the call is placed.
 */
object AssistantCalls {

    sealed class Target {
        data class Number(val digits: String) : Target()
        data class Name(val name: String) : Target()
    }

    data class Choice(val name: String, val label: String, val number: String)

    private val JA_CALL = Regex("^(.+?)(さん|くん|君|ちゃん|様|さま)?(の(携帯|けいたい|自宅|家|会社|仕事))?(に|へ)(電話|でんわ|コール)(して|かけて|を?かけて|お願い|したい|する)?.*$")
    private val EN_CALL = Regex("^(please\\s+)?(call|phone|dial|ring)\\s+(.+?)(\\s+please)?$", RegexOption.IGNORE_CASE)
    private val TL_CALL = Regex("^(tawagan|tawagi)\\s+(mo\\s+)?(si\\s+|ang\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val ES_CALL = Regex("^(llama|llamar)\\s+(a\\s+)?(.+)$", RegexOption.IGNORE_CASE)

    /** The person or number a spoken request asks to call, or null when it isn't a call request. */
    fun parse(request: String): Target? {
        val r = request.trim().trimEnd('。', '.', '!', '！', '?', '？')
        val who = JA_CALL.matchEntire(r)?.groupValues?.get(1)
            ?: EN_CALL.matchEntire(r)?.groupValues?.get(3)
            ?: TL_CALL.matchEntire(r)?.groupValues?.get(4)
            ?: ES_CALL.matchEntire(r)?.groupValues?.get(3)
            ?: return null
        val w = who.trim()
        if (w.isEmpty()) return null
        val digits = toDigits(w)
        if (digits.length >= 3 && digits.length * 2 >= w.count { !it.isWhitespace() && it != '-' }) return Target.Number(digits)
        return Target.Name(w)
    }

    /** Digits in [s], including full-width digits; "+" kept at the start. */
    fun toDigits(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when {
                c in '0'..'9' -> sb.append(c)
                c in '０'..'９' -> sb.append('0' + (c - '０'))
                c == '+' && sb.isEmpty() -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** The number one digit at a time, in groups, so it can be checked by ear. */
    fun spokenDigits(number: String): String =
        number.chunked(4).joinToString(", ") { it.toCharArray().joinToString(" ") }

    private val EMERGENCY = setOf("110", "119", "118", "911", "112", "999", "000", "117", "100", "101", "102", "143")

    /** An emergency number: the call screen is opened with the number, nothing is asked first. */
    fun isEmergency(number: String): Boolean = number in EMERGENCY

    /** Numbers that cost the caller extra in Japan (0570 navi dial, 0990, 0180) or premium lines. */
    fun isPaidNumber(number: String): Boolean =
        number.startsWith("0570") || number.startsWith("0990") || number.startsWith("0180") ||
            number.startsWith("+81570") || number.startsWith("1900") || number.startsWith("+1900")

    /** Phone numbers of contacts whose name contains [name]; at most [limit]. Needs READ_CONTACTS. */
    fun findContacts(ctx: Context, name: String, limit: Int = 5): List<Choice> {
        val out = mutableListOf<Choice>()
        val q = name.trim()
        if (q.isEmpty()) return out
        val cr = ctx.contentResolver
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL
        )
        cr.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )?.use { c ->
            while (c.moveToNext() && out.size < limit * 2) {
                val n = c.getString(0) ?: continue
                val num = toDigits(c.getString(1) ?: continue)
                if (num.isEmpty()) continue
                val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(ctx.resources, c.getInt(2), c.getString(3)).toString()
                if (out.none { it.number == num }) out.add(Choice(n, label, num))
            }
        }
        return out.take(limit)
    }

    /** "1番" / "2" / "二番目" / "first" … → index from 0, or null. */
    fun parseChoice(answer: String?, count: Int): Int? {
        val a = answer?.lowercase(Locale.ROOT)?.trim() ?: return null
        val words = listOf(
            listOf("1", "一", "いち", "ひとつ", "first", "one", "una", "uno", "primero", "primera", "usa"),
            listOf("2", "二", "に番", "ふたつ", "second", "two", "dalawa", "duha", "dos", "segundo", "segunda"),
            listOf("3", "三", "さん番", "みっつ", "third", "three", "tatlo", "tulo", "tres", "tercero", "tercera"),
            listOf("4", "四", "よん", "fourth", "four", "apat", "upat", "cuatro"),
            listOf("5", "五", "ご番", "fifth", "five", "lima", "cinco")
        )
        for ((i, ws) in words.withIndex()) {
            if (i >= count) break
            if (ws.any { a.contains(it) }) return i
        }
        return null
    }
}
