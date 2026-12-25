package com.kapamilya.serena.ai.local

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import java.util.Locale

/**
 * 5.15.51 (Shinji's five extras: 3. voice replies to notifications). Remembers, only in memory and for 30
 * minutes, the last notification that offers a reply box (messages, chats). The assistant then replies by voice:
 * Serena reads back who it goes to and the words, and sends only after a clear yes (his rule for every send).
 */
object NotificationReply {
    data class Pending(val pkg: String, val title: String, val text: String, val action: Notification.Action, val at: Long)

    @Volatile private var last: Pending? = null
    private const val KEEP_MS = 30 * 60 * 1000L

    fun capture(event: AccessibilityEvent) {
        try {
            val n = event.parcelableData as? Notification ?: return
            val action = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true } ?: return
            val ex = n.extras
            val title = (ex?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: ex?.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim().orEmpty()
            val text = ex?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            last = Pending(event.packageName?.toString() ?: "", title, text, action, System.currentTimeMillis())
        } catch (_: Exception) {}
    }

    fun pending(): Pending? = last?.takeIf { System.currentTimeMillis() - it.at < KEEP_MS }
    fun clear() { last = null }

    /** Puts [body] in the reply box and sends it through the app's own reply action. */
    fun send(ctx: Context, p: Pending, body: String): Boolean = try {
        val inputs = p.action.remoteInputs ?: return false
        val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, body) } }
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        RemoteInput.addResultsToIntent(inputs, intent, results)
        p.action.actionIntent.send(ctx, 0, intent)
        clear()
        true
    } catch (_: Exception) { false }

    // ---- understanding what was said (pure, for tests) ----

    private val WANTS = listOf("返信", "返事", "reply", "respond", "sagutin", "replyan", "tubaga", "tubagon", "responde", "contesta")

    /** Null when it isn't a reply request; otherwise the words to send ("" when not said yet). */
    fun parse(request: String): String? {
        val r = request.trim()
        val low = r.lowercase(Locale.ROOT)
        if (WANTS.none { low.contains(it) }) return null
        // "返信を読んで" / "read the replies" asks to read, not to reply.
        if (Regex("読んで|読み上げ|教えて|\\bread\\b|basahin|basaha|lee ").containsMatchIn(low) && !Regex("(?:って|と)\\s*(?:返信|返事)").containsMatchIn(r)) return null
        Regex("^[「『\"]?(.+?)[」』\"]?\\s*(?:って|と)\\s*(?:返信|返事)").find(r)?.let { return it.groupValues[1].trim() }
        Regex("(?:返信|返事)(?:して|で)?[、,]?\\s*[「『\"](.+?)[」』\"]").find(r)?.let { return it.groupValues[1].trim() }
        Regex("reply(?: to (?:it|that|them|the message))?(?: saying|:| with)\\s+(.+)$", RegexOption.IGNORE_CASE).find(r)?.let { return it.groupValues[1].trim().trim('"') }
        Regex("responde(?:le)?(?: diciendo| que)\\s+(.+)$", RegexOption.IGNORE_CASE).find(r)?.let { return it.groupValues[1].trim() }
        return ""
    }
}
