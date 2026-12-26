package com.kapamilya.serena.browser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.kapamilya.serena.browser.R

object Look {
    const val BACK = 0xFF0B1020.toInt()
    const val PANEL = 0xFF18213A.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val SOFT = 0xFFC9D4EA.toInt()
    const val GOLD = 0xFFFFDE73.toInt()
}

fun Context.dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

/** Something the person can do with a row. The same list feeds the screen reader's actions, the long press and the menu. */
class RowAction(val label: String, val run: () -> Unit)

class Row(
    val title: String,
    val detail: String = "",
    /** Said for "double tap to ...". Empty: the row is only there to be read. */
    val openLabel: String = "",
    val heading: Boolean = false,
    /** Not null makes the row a switch. */
    val on: Boolean? = null,
    val actions: List<RowAction> = emptyList(),
    /** The language of the text, when a page says it. */
    val language: String = "",
    val open: (() -> Unit)? = null
)

private val actionIds = intArrayOf(R.id.row_action_1, R.id.row_action_2, R.id.row_action_3, R.id.row_action_4, R.id.row_action_5, R.id.row_action_6)

fun Context.heading(text: String) = TextView(this).apply {
    this.text = text
    setTextColor(Look.GOLD)
    textSize = 21f
    setTypeface(typeface, Typeface.BOLD)
    setPadding(dp(16), dp(8), dp(16), dp(8))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
}

fun Context.button(label: String, run: () -> Unit) = Button(this).apply {
    text = label
    isAllCaps = false
    textSize = 16f
    minHeight = dp(52)
    setOnClickListener { run() }
}

/** One row: read as one thing, with its actions on it. */
class RowView(c: Context) : LinearLayout(c) {
    private val title = TextView(c)
    private val detail = TextView(c)
    var row: Row? = null
        private set

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = c.dp(56)
        setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(8))
        background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), ColorDrawable(Look.BACK), null)
        title.setTextColor(Look.TEXT)
        detail.setTextColor(Look.SOFT); detail.textSize = 15f
        for (t in listOf(title, detail)) { t.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; addView(t) }
    }

    fun show(r: Row) {
        row = r
        title.text = r.title
        title.textSize = if (r.heading) 21f else 18f
        title.setTypeface(null, if (r.heading) Typeface.BOLD else Typeface.NORMAL)
        title.setTextColor(if (r.heading) Look.GOLD else Look.TEXT)
        detail.text = r.detail
        detail.visibility = if (r.detail.isEmpty()) View.GONE else View.VISIBLE
        val spoken = if (r.detail.isEmpty()) r.title else r.title + context.getString(R.string.separator) + r.detail
        contentDescription = if (r.language.isEmpty()) spoken else Spoken.inLanguage(spoken, r.language)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = r.heading
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val r = row ?: return
        if (r.on != null) {
            info.className = Switch::class.java.name
            info.isCheckable = true
            @Suppress("DEPRECATION")
            info.isChecked = r.on
        }
        if (r.openLabel.isNotEmpty()) info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, r.openLabel))
        r.actions.take(actionIds.size).forEachIndexed { i, a -> info.addAction(AccessibilityAction(actionIds[i], a.label)) }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val i = actionIds.indexOf(action)
        val a = if (i >= 0) row?.actions?.getOrNull(i) else null
        if (a != null) {
            // The screen reader waits for the answer, so whatever opens does so right after it.
            post { a.run() }
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }
}

class RowAdapter(private val c: Context) : BaseAdapter() {
    var rows: List<Row> = emptyList()
        set(v) { field = v; notifyDataSetChanged() }

    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, old: View?, parent: ViewGroup): View = (old as? RowView ?: RowView(c)).also { it.show(rows[position]) }
}
