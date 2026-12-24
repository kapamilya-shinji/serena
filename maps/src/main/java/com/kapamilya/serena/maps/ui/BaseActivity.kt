package com.kapamilya.serena.maps.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.kapamilya.serena.maps.Lang
import com.kapamilya.serena.maps.Phrases
import com.kapamilya.serena.maps.nav.Speaker
import com.kapamilya.serena.maps.net.MapServices
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Plain vertical screens: a title, texts and large buttons, read from top to bottom.
 * Everything is a real control with a text, so TalkBack and Kapamilya Serena need nothing special.
 */
abstract class BaseActivity : Activity() {
    protected val main = Handler(Looper.getMainLooper())
    protected val worker: ExecutorService = Executors.newSingleThreadExecutor()
    protected lateinit var column: LinearLayout
    protected lateinit var phrases: Phrases
    protected val services by lazy { MapServices(this) }
    private var speaker: Speaker? = null
    private var languageAtStart = ""

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        languageAtStart = Lang.code(this)
        phrases = Phrases(this)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            // The scroll view itself is no stop for the screen reader.
            isFocusable = false
            addView(column, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        // Since Android 15 apps draw under the system bars; keep the controls clear of them and of the keyboard.
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        if (Lang.code(this) != languageAtStart) recreate()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        speaker?.shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------ building blocks

    protected fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    /** Screen title: read when the screen opens and reachable by heading navigation. */
    protected fun heading(text: String, isTitle: Boolean = true): TextView {
        if (isTitle) title = text
        return text(text, if (isTitle) 26f else 21f, GOLD).also {
            if (Build.VERSION.SDK_INT >= 28) it.isAccessibilityHeading = true
        }
    }

    protected fun text(text: String, size: Float = 19f, color: Int = Color.WHITE): TextView {
        val v = TextView(this)
        v.text = text
        v.textSize = size
        v.setTextColor(color)
        v.setPadding(dp(4), dp(10), dp(4), dp(10))
        column.addView(v, params())
        return v
    }

    protected fun button(text: String, primary: Boolean = false, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.textSize = 19f
        b.minHeight = dp(60)
        b.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        b.setPadding(dp(18), dp(12), dp(18), dp(12))
        b.setTextColor(if (primary) BG else GOLD)
        val shape = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (primary) GOLD else CARD)
            setStroke(dp(2), GOLD)
        }
        b.background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape, null)
        b.stateListAnimator = null
        b.setOnClickListener { onClick() }
        column.addView(b, params())
        return b
    }

    protected fun switch(text: String, on: Boolean, onChange: (Boolean) -> Unit): Switch {
        @Suppress("UseSwitchCompatOrMaterialCode")
        val s = Switch(this)
        s.text = text
        s.textSize = 19f
        s.setTextColor(Color.WHITE)
        s.minHeight = dp(60)
        s.setPadding(dp(4), dp(8), dp(4), dp(8))
        s.isChecked = on
        s.setOnCheckedChangeListener { _, v -> onChange(v) }
        column.addView(s, params())
        return s
    }

    protected fun params() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(8) }

    // ------------------------------------------------------------ telling results

    protected fun screenReaderOn(): Boolean {
        val m = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        return m.isEnabled && m.isTouchExplorationEnabled
    }

    /**
     * Puts [text] into [view] and makes sure it is heard: with a screen reader by moving to it,
     * which every reader speaks; without one by the app's own voice.
     */
    protected fun tell(view: TextView, text: String) {
        view.text = text
        view.visibility = View.VISIBLE
        if (screenReaderOn()) focusOn(view) else voice().say(text, true)
    }

    protected fun focusOn(view: View) {
        view.postDelayed({
            if (view.isAccessibilityFocused) {
                // Same place, new words: leave and come back so that they are read.
                view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
            }
            view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), true)
            view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }, 150)
    }

    protected fun voice(): Speaker = speaker ?: Speaker(this).also { speaker = it }

    /** Runs [work] in the background and [done] on the screen, unless the screen is gone by then. */
    protected fun <T> background(work: () -> T, done: (Result<T>) -> Unit) {
        worker.execute {
            val r = try {
                Result.success(work())
            } catch (e: Exception) {
                Result.failure(e)
            }
            main.post { if (!isDestroyed && !isFinishing) done(r) }
        }
    }

    companion object {
        val BG = Color.parseColor("#050811")
        val CARD = Color.parseColor("#132242")
        val GOLD = Color.parseColor("#FFD700")
    }
}
