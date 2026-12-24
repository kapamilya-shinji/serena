package com.kapamilya.serena.launcher.home

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.kapamilya.serena.launcher.quietly

/** Small pieces shared by every screen. Built in code: there is no layout file that could fail to load. */
internal object Screens {

    fun column(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    /** Keeps everything clear of the status bar, navigation bar, camera hole and keyboard. */
    fun keepClearOfBars(root: View) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            quietly {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val i = insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                    )
                    v.setPadding(i.left, i.top, i.right, i.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(
                        insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                    )
                }
            }
            insets
        }
    }

    fun list(context: Context) = ListView(context).apply {
        divider = null
        dividerHeight = 0
        itemsCanFocus = true
        setSelector(android.R.color.transparent)
        cacheColorHint = Color.TRANSPARENT
    }

    fun button(context: Context, id: Int, text: CharSequence, click: () -> Unit) = Button(context).apply {
        this.id = id
        this.text = text
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        minHeight = context.dp(64)
        setOnClickListener { quietly { click() } }
    }

    /** A line of text that is also a button, for the status area. */
    fun statusLine(context: Context, id: Int, clickLabelRes: Int, click: () -> Unit) = object : TextView(context) {
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.addAction(
                AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_CLICK, context.getString(clickLabelRes)
                )
            )
        }
    }.apply {
        this.id = id
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setTextColor(context.themeColor(android.R.attr.textColorPrimary, currentTextColor))
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        minHeight = context.dp(52)
        setPaddingRelative(context.dp(20), context.dp(4), context.dp(20), context.dp(4))
        isFocusable = true
        setOnClickListener { quietly { click() } }
    }

    fun text(context: Context, content: CharSequence, heading: Boolean = false) = TextView(context).apply {
        text = content
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (heading) 22f else 18f)
        setTextColor(context.themeColor(android.R.attr.textColorPrimary, currentTextColor))
        if (heading) {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
        }
        setPaddingRelative(context.dp(20), context.dp(12), context.dp(20), context.dp(12))
    }

    fun say(context: Context, text: String) {
        quietly { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }

    fun sayRes(context: Context, res: Int, vararg args: Any) = say(context, context.getString(res, *args))

    /** Puts screen-reader focus on the row with [key], scrolling to it first. */
    fun focusRow(list: ListView, adapter: RowAdapter, key: String, delayMs: Long = 0L) {
        val go = Runnable {
            quietly {
                val position = adapter.positionOf(key)
                if (position < 0) return@quietly
                val first = list.firstVisiblePosition
                val last = list.lastVisiblePosition
                if (position <= first || position >= last) list.setSelection(position)
                list.post {
                    quietly {
                        list.getChildAt(position - list.firstVisiblePosition)
                            ?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                    }
                }
            }
        }
        if (delayMs > 0) list.postDelayed(go, delayMs) else go.run()
    }

    fun focusedRowKey(list: ListView): String? = quietly {
        (0 until list.childCount).map { list.getChildAt(it) }
            .firstOrNull { it.isAccessibilityFocused }?.let { (it as? RowView)?.row?.key }
    }

    fun Activity.titleRes(res: Int) {
        title = getString(res)
    }
}
