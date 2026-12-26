package com.kapamilya.serena.browser.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LocaleSpan
import android.view.accessibility.AccessibilityManager
import java.util.Locale

object Spoken {
    /** Marks a text with its language, so the screen reader can take the right voice. */
    fun inLanguage(text: String, tag: String): CharSequence {
        val l = Locale.forLanguageTag(tag.replace('_', '-'))
        if (l.language.isEmpty()) return text
        return SpannableString(text).apply { setSpan(LocaleSpan(l), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
}

/** Speech and focus. Works with TalkBack, Kapamilya Serena and other screen readers; silent without one. */
class Talk(private val activity: Activity) {
    private val main = Handler(Looper.getMainLooper())
    private var waiting: (() -> Unit)? = null

    val on: Boolean get() = activity.getSystemService(AccessibilityManager::class.java).isEnabled

    @Suppress("DEPRECATION") // Still the one call that every screen reader speaks, on every Android version.
    fun say(text: String) { if (on && text.isNotEmpty() && !activity.isDestroyed) activity.window.decorView.announceForAccessibility(text) }

    /**
     * Runs [move] once this screen has the focus again. While a list is closing, its window still has it, and a screen
     * reader would jump back.
     */
    fun whenFront(move: () -> Unit) {
        if (activity.hasWindowFocus()) later(move) else waiting = move
    }
    fun windowFocused() { waiting?.let { waiting = null; later(it) } }
    private fun later(move: () -> Unit) { main.postDelayed({ if (!activity.isDestroyed) move() }, 250) }
}
