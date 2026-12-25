package com.kapamilya.serena.ai.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * 5.15.29 (Shinji: an on-device memory for the assistant, for things like his name, what he likes, his
 * disability and how he wants to be spoken to). Kept only on the phone, in the app's no-backup folder, so it is
 * never copied to a backup or sent anywhere. Serena says each time it saves something, says what it remembers
 * when asked, and forgets on request. Passwords, codes and card numbers are never kept.
 */
object AssistantMemory {
    private const val FILE = "assistant_memory.json"
    private const val MAX_FACTS = 50

    data class Memory(val name: String?, val facts: List<String>)

    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, FILE)

    @Synchronized fun load(ctx: Context): Memory = try {
        val f = file(ctx)
        if (!f.isFile) Memory(null, emptyList()) else {
            val o = JSONObject(f.readText())
            val arr = o.optJSONArray("facts") ?: JSONArray()
            Memory(o.optString("name").ifBlank { null }, (0 until arr.length()).map { arr.getString(it) })
        }
    } catch (_: Exception) { Memory(null, emptyList()) }

    @Synchronized private fun save(ctx: Context, m: Memory) {
        val o = JSONObject()
        if (!m.name.isNullOrBlank()) o.put("name", m.name)
        o.put("facts", JSONArray(m.facts.takeLast(MAX_FACTS)))
        file(ctx).writeText(o.toString())
    }

    fun setName(ctx: Context, name: String) = save(ctx, load(ctx).copy(name = name.trim()))
    fun addFact(ctx: Context, fact: String) { val m = load(ctx); if (m.facts.none { it.equals(fact, true) }) save(ctx, m.copy(facts = m.facts + fact.trim())) }
    /** Removes the facts that mention [what] (and the name if it is the name); returns how many went. */
    fun forget(ctx: Context, what: String): Int {
        val m = load(ctx); val w = what.lowercase(Locale.ROOT).trim()
        if (w.isEmpty()) return 0
        val kept = m.facts.filterNot { it.lowercase(Locale.ROOT).contains(w) }
        val nameGoes = m.name != null && (m.name.lowercase(Locale.ROOT).contains(w) || w.contains("名前") || w.contains("name") || w.contains("pangalan") || w.contains("ngalan") || w.contains("nombre"))
        save(ctx, Memory(if (nameGoes) null else m.name, kept))
        return (m.facts.size - kept.size) + if (nameGoes) 1 else 0
    }
    fun forgetAll(ctx: Context) { file(ctx).delete() }

    /** Lines for the AI's prompt, so its answers fit the user. Empty when nothing is kept. */
    fun promptLines(ctx: Context): List<String> {
        val m = load(ctx)
        val out = mutableListOf<String>()
        m.name?.let { out.add("The user's name (as they asked to be called): $it") }
        if (m.facts.isNotEmpty()) out.add("What the user asked you to remember about them: " + m.facts.joinToString("; "))
        return out
    }

    // ---- understanding what was said (pure, for tests) ----

    sealed class Ask {
        data class Name(val name: String) : Ask()
        data class Remember(val fact: String) : Ask()
        object Recall : Ask()
        object ForgetAll : Ask()
        data class Forget(val what: String) : Ask()
    }

    private val NAME_PATTERNS = listOf(
        Regex("^(?:私|僕|俺|わたし|ぼく|おれ)の名前は\\s*(.+?)(?:です|だよ|や|やで|だ)?[。！!]*$"),
        Regex("^(.+?)(?:って|と)呼んで(?:ください|くれ|ね)?[。！!]*$"),
        Regex("^my name is\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^call me\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^ang pangalan ko ay\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^tawagin mo akong\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^ang akong ngalan kay\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^tawga ko og\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^me llamo\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^ll[aá]mame\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE)
    )
    private val RECALL = listOf("何覚えとる", "何を覚えて", "何覚えてる", "覚えてること", "覚えとること", "what do you remember", "what do you know about me",
        "ano ang natatandaan mo", "unsa imong nahinumduman", "qué recuerdas", "que recuerdas")
    private val FORGET_ALL = listOf("全部忘れて", "すべて忘れて", "全て忘れて", "forget everything", "forget all", "kalimutan mo lahat", "kalimti tanan", "olvida todo")
    private val FORGET = listOf(Regex("^(.+?)(?:を|は)?忘れて"), Regex("^forget\\s+(?:about\\s+)?(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^kalimutan mo (?:ang\\s+)?(.+?)[.!]*$", RegexOption.IGNORE_CASE), Regex("^kalimti (?:ang\\s+)?(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^olvida\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE))
    private val REMEMBER = listOf(Regex("^(.+?)(?:って|と|を|、)?\\s*覚え(?:て|といて|ておいて|とって|てね|てください|てくれ|とけ)(?:ね|な|や)?[。！!]*$"),
        Regex("^remember(?: that)?\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE), Regex("^tandaan mo(?: na)?\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE),
        Regex("^hinumdumi(?: nga)?\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE), Regex("^recuerda(?: que)?\\s+(.+?)[.!]*$", RegexOption.IGNORE_CASE))

    fun understand(request: String): Ask? {
        val r = request.trim().trimEnd('？', '?')
        val l = r.lowercase(Locale.ROOT)
        if (RECALL.any { l.contains(it) }) return Ask.Recall
        if (FORGET_ALL.any { l.contains(it) }) return Ask.ForgetAll
        val isQuestion = request.trim().let { it.endsWith("?") || it.endsWith("？") }
        if (!isQuestion) NAME_PATTERNS.forEach { p ->
            p.find(r)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() && it.length <= 30 &&
                listOf("覚え", "知って", "何", "なに", "だれ", "誰").none { w -> it.contains(w) } }?.let { return Ask.Name(it) }
        }
        FORGET.forEach { p -> p.find(r)?.groupValues?.get(1)?.trim()?.removeSuffix("のこと")?.removeSuffix("の事")?.trim()?.takeIf { it.isNotBlank() }?.let { return Ask.Forget(it) } }
        REMEMBER.forEach { p -> p.find(r)?.groupValues?.get(1)?.trim()?.takeIf { it.length >= 2 }?.let { return Ask.Remember(it) } }
        return null
    }

    private val SECRET_WORDS = listOf("パスワード", "暗証", "pin", "カード番号", "クレジットカード", "口座番号", "マイナンバー", "password", "passcode", "card number",
        "account number", "social security", "cvv", "security code", "verification code", "認証コード", "コード番号")

    /** True when [fact] looks like a secret that must never be kept. */
    fun isSecret(fact: String): Boolean {
        val l = fact.lowercase(Locale.ROOT)
        if (SECRET_WORDS.any { l.contains(it) }) return true
        val digits = fact.count { it.isDigit() }
        return digits >= 6
    }
}
