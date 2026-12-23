package com.kapamilya.serena.security

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Password and PIN fields: what Serena may say about them.
 *
 * - The field is announced as a secure field ("セキュリティ保護されたフィールド").
 * - Its contents are never spoken: only how many characters it holds, as bullets.
 * - Each typed character is spoken as "黒丸" and plays the safe-keypad sound below.
 * - Keys on the on-screen keyboard are still spoken under the finger (that is the keyboard
 *   window, not the field), so the user can find the key before lifting the finger.
 */
object SecureFieldGuard {

    fun isSecure(node: AccessibilityNodeInfo?): Boolean {
        node ?: return false
        if (node.isPassword) return true
        val cls = node.className?.toString() ?: ""
        if (cls.contains("PasswordTextView", true) || cls.contains("PinView", true) || cls.contains("PinEntry", true)) return true
        val variation = node.inputType and InputType.TYPE_MASK_VARIATION
        val klass = node.inputType and InputType.TYPE_MASK_CLASS
        if (klass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return true
        if (klass == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) return true
        if (!node.isEditable && !cls.contains("EditText", true)) return false
        val id = node.viewIdResourceName?.lowercase() ?: ""
        return id.contains("password") || id.contains("passcode") || id.contains("pin_entry") || id.contains("pinentry") ||
                id.endsWith("/pin") || id.contains("keyguard")
    }

    fun isSecure(event: AccessibilityEvent, source: AccessibilityNodeInfo?): Boolean =
        event.isPassword || isSecure(source)

    /** How many characters the field holds, without reading them. */
    fun charCount(node: AccessibilityNodeInfo): Int {
        val t = node.text ?: return 0
        val hint = node.hintText
        if (hint != null && t.toString() == hint.toString()) return 0
        return t.codePoints().count().toInt()
    }

    /** The field's label: hint, description or the label view, never its text. */
    fun label(node: AccessibilityNodeInfo): String {
        node.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        try {
            val lb = node.labeledBy
            val s = (lb?.contentDescription ?: lb?.text)?.toString()?.trim()
            if (!s.isNullOrEmpty()) return s
        } catch (_: Throwable) {}
        return ""
    }

    // ---- The safe-keypad sound: written here from scratch, not copied from any other project. ----
    private val thread by lazy { HandlerThread("serena-secure-sound").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private const val RATE = 44100
    private val pcm: ShortArray by lazy { buildSound() }
    @Volatile private var lastAt = 0L

    /**
     * A safe's keypad: a hard metal tick, the latch's low "chunk" under it and a faint second
     * tick as the detent settles. About 60 ms, softer than the normal typing sound.
     */
    private fun buildSound(): ShortArray {
        val n = (RATE * 0.060).toInt()
        val out = ShortArray(n)
        val rnd = java.util.Random(7)
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val tick = (rnd.nextDouble() * 2 - 1) * 0.35 * exp(-t / 0.0015) +
                    sin(2 * PI * 3400 * t) * 0.30 * exp(-t / 0.0025) +
                    sin(2 * PI * 2150 * t) * 0.18 * exp(-t / 0.004)
            val chunk = sin(2 * PI * 170 * t + 2.5 * sin(2 * PI * 45 * t)) * 0.45 * exp(-t / 0.012) * (1 - exp(-t / 0.0008))
            val t2 = t - 0.022
            val detent = if (t2 > 0) sin(2 * PI * 2800 * t2) * 0.14 * exp(-t2 / 0.0018) +
                    (rnd.nextDouble() * 2 - 1) * 0.08 * exp(-t2 / 0.001) else 0.0
            val v = (tick + chunk + detent).coerceIn(-1.0, 1.0)
            out[i] = (v * 0.8 * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    fun playKeySound() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastAt < 40) return
        lastAt = now
        handler.post {
            try {
                val data = pcm
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(data.size * 2)
                    .build()
                track.write(data, 0, data.size)
                track.play()
                handler.postDelayed({ try { track.release() } catch (_: Throwable) {} }, 200)
            } catch (_: Throwable) {}
        }
    }
}
