package com.kapamilya.serena.sticker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityNodeInfo
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService
import com.kapamilya.serena.ai.local.GemmaOnDevice
import com.kapamilya.serena.ai.local.LocalAiSettings
import com.kapamilya.serena.ai.local.ScreenCapture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 5.16.0: says what a chat sticker shows and reads any words on it, on the phone (Gemma, or the text reader
 * when Gemma isn't installed). The picture never leaves the phone; descriptions are kept in memory only.
 */
class StickerReader(private val service: SerenaScreenReaderService) {
    private val memory = StickerRules.Memory()
    @Volatile private var busy = false
    private var lastAllAtMs = 0L
    private var lastScanAtMs = 0L
    private val seenOnScreen = HashSet<String>()
    private var seenWindow = -1

    fun mode(): StickerRules.Mode =
        StickerRules.modeOf(service.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("mode", StickerRules.Mode.TOUCH.ordinal))

    /** His finger (or a flick) put the reading focus on [node]. */
    fun onFocused(node: AccessibilityNodeInfo) {
        if (mode() == StickerRules.Mode.OFF || !isSticker(node)) return
        service.serviceScope.launch {
            delay(450) // after the plain "スタンプ" has started
            val still = try { node.refresh() && node.isAccessibilityFocused } catch (_: Exception) { false }
            if (still) describe(node, TextToSpeech.QUEUE_ADD)
        }
    }

    /** The "all" mode: a sticker that newly appears in a chat app is described once. */
    fun onContentChanged(pkg: String, root: AccessibilityNodeInfo?, userActive: Boolean) {
        if (mode() != StickerRules.Mode.ALL || pkg !in StickerRules.CHAT_APPS || root == null) return
        val now = System.currentTimeMillis()
        if (now - lastScanAtMs < 1000L) return
        lastScanAtMs = now
        if (now - lastAllAtMs < 3000L || busy) return
        val found = ArrayList<AccessibilityNodeInfo>()
        fun visit(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || found.size > 40) return
            if (n.isVisibleToUser && isSticker(n)) found += n
            for (i in 0 until n.childCount) visit(n.getChild(i), depth + 1)
        }
        visit(root, 0)
        val first = root.windowId != seenWindow
        if (first) { seenWindow = root.windowId; seenOnScreen.clear() }
        val fresh = found.filter { seenOnScreen.add(keyOf(it)) }
        // What was already on the screen when the chat opened, or what his own scrolling brings into view,
        // isn't "arriving": only stickers that come in by themselves are read.
        if (first || fresh.isEmpty() || userActive) return
        lastAllAtMs = now
        service.serviceScope.launch { describe(fresh.last(), TextToSpeech.QUEUE_ADD) }
    }

    private fun keyOf(n: AccessibilityNodeInfo): String {
        val r = Rect(); n.getBoundsInScreen(r)
        return "${n.viewIdResourceName}|${r.top / 40}|${n.contentDescription}|${n.drawingOrder}"
    }

    private fun isSticker(n: AccessibilityNodeInfo): Boolean =
        StickerRules.isSticker(n.text, n.contentDescription, n.viewIdResourceName, n.className)

    private suspend fun describe(node: AccessibilityNodeInfo, queue: Int) {
        if (busy) return
        busy = true
        try {
            val shot = ScreenCapture.captureNode(service, node) ?: return
            val hash = withContext(Dispatchers.Default) { hashOf(shot) }
            val known = memory.get(hash)
            val words = known ?: withContext(Dispatchers.Default) { look(shot) }
            shot.recycle()
            if (words.isNullOrBlank()) return
            if (known == null) memory.put(hash, words)
            service.speak(service.getString(R.string.sticker_desc, words), queue)
        } catch (_: Throwable) {
        } finally { busy = false }
    }

    private suspend fun look(shot: Bitmap): String? {
        if (GemmaOnDevice.isModelInstalled(service)) {
            val prompt = "This picture is a sticker sent in a chat app. In one short sentence, say what it shows " +
                "(the character, what it is doing, the feeling it shows), then read any words written on it exactly. " +
                "No greeting, no 'this sticker shows'. " + LocalAiSettings.answerLanguageInstruction()
            GemmaOnDevice.describeImage(service, shot, prompt)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        // Without Gemma: only the words on it, read by the phone's own text reader.
        val text = readText(shot)
        return text?.let { service.getString(R.string.sticker_words_only, it) }
    }

    private suspend fun readText(shot: Bitmap): String? = try {
        val client = com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions.Builder().build())
        val result = kotlinx.coroutines.suspendCancellableCoroutine<String?> { c ->
            client.process(com.google.mlkit.vision.common.InputImage.fromBitmap(shot, 0))
                .addOnSuccessListener { c.resumeWith(Result.success(it.text.replace('\n', ' ').trim().takeIf { t -> t.isNotEmpty() })) }
                .addOnFailureListener { c.resumeWith(Result.success(null)) }
        }
        client.close()
        result
    } catch (_: Throwable) { null }

    private fun hashOf(b: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(b, 9, 8, true)
        val px = IntArray(72); small.getPixels(px, 0, 9, 0, 0, 9, 8)
        if (small !== b) small.recycle()
        val grey = IntArray(72) { val p = px[it]; ((p shr 16 and 255) * 30 + (p shr 8 and 255) * 59 + (p and 255) * 11) / 100 }
        return StickerRules.dHash(grey)
    }

    companion object {
        const val PREFS = "serena_sticker_prefs"
        fun setMode(ctx: Context, m: StickerRules.Mode) =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("mode", m.ordinal).apply()
        fun modeOf(ctx: Context): StickerRules.Mode =
            StickerRules.modeOf(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("mode", StickerRules.Mode.TOUCH.ordinal))
    }
}
