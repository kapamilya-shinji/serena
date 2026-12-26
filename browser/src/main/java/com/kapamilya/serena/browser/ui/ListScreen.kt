package com.kapamilya.serena.browser.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.kapamilya.serena.browser.R

/** Keeps content clear of the system bars and the keyboard. */
fun View.keepClear() = setOnApplyWindowInsetsListener { v, insets ->
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        v.setPadding(i.left, i.top, i.right, i.bottom)
    } else @Suppress("DEPRECATION") {
        v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
    }
    insets
}

/**
 * A whole-screen list: the menu, the contents of a page, bookmarks, tabs, settings. From top to bottom: heading,
 * a line about it, a filter for long lists, buttons, the list, and "close" at the end.
 *
 * What a row can do besides opening is reachable in three ways: the screen reader's actions, a long press, and the
 * button "More about a row", after which a double tap shows the choices.
 */
class ListScreen(
    private val activity: Activity,
    private val title: String,
    rows: List<Row>,
    private val note: String = "",
    private val canFilter: Boolean = false,
    private val buttons: List<Pair<String, (ListScreen) -> Unit>> = emptyList(),
    private val empty: String = "",
    /** Rows close the list when they are opened. Settings stay. */
    private val closes: Boolean = true
) {
    private val dialog = Dialog(activity, R.style.Screen)
    private val adapter = RowAdapter(activity)
    private val list = ListView(activity)
    private val nothing = TextView(activity)
    private val head = activity.heading(title)
    private var all = rows
    private var words = ""
    private var choosing = false
    private var chooseButton: TextView? = null
    var onClosed: (() -> Unit)? = null

    fun show(): ListScreen {
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Look.BACK); keepClear() }
        root.addView(head)
        if (note.isNotEmpty()) root.addView(TextView(activity).apply { text = note; setTextColor(Look.SOFT); textSize = 16f; setPadding(activity.dp(16), 0, activity.dp(16), activity.dp(8)) })
        if (canFilter) root.addView(filterBox())
        for ((label, run) in buttons) root.addView(activity.button(label) { run(this) })
        if (all.any { it.actions.isNotEmpty() }) root.addView(activity.button(activity.getString(R.string.more_about_row)) { toggleChoosing() }.also { chooseButton = it })
        nothing.apply { text = empty; setTextColor(Look.TEXT); textSize = 18f; setPadding(activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(16)) }
        root.addView(nothing)
        list.apply {
            adapter = this@ListScreen.adapter
            divider = ColorDrawable(Look.PANEL)
            dividerHeight = activity.dp(1)
            setOnItemClickListener { _, _, i, _ -> this@ListScreen.adapter.rows.getOrNull(i)?.let { clicked(it) } }
            setOnItemLongClickListener { _, _, i, _ -> this@ListScreen.adapter.rows.getOrNull(i)?.takeIf { it.actions.isNotEmpty() }?.let { choices(it); true } ?: false }
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(activity.button(activity.getString(R.string.close)) { dialog.dismiss() })
        // The window title is what a screen reader says first when the list opens.
        dialog.setTitle(title)
        dialog.setContentView(root)
        dialog.setOnDismissListener { onClosed?.invoke() }
        fill()
        if (!activity.isFinishing && !activity.isDestroyed) dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        return this
    }

    val isShowing get() = dialog.isShowing
    fun close() { if (dialog.isShowing) dialog.dismiss() }

    /** New content in the same place, for a switch that was turned or a row that was removed. */
    fun set(rows: List<Row>, newTitle: String? = null) {
        all = rows
        newTitle?.let { head.text = it }
        fill()
    }
    fun scrollTo(position: Int) { list.setSelection(position) }

    private fun fill() {
        val q = fold(words)
        adapter.rows = if (q.isEmpty()) all else all.filter { fold(it.title + " " + it.detail).contains(q) }
        nothing.visibility = if (adapter.count == 0) View.VISIBLE else View.GONE
        if (q.isNotEmpty()) nothing.text = activity.getString(R.string.nothing_found) else nothing.text = empty
    }

    private fun clicked(r: Row) {
        if (choosing && r.actions.isNotEmpty()) { choices(r); return }
        val open = r.open ?: return
        if (closes) dialog.dismiss()
        open()
    }

    private fun choices(r: Row) {
        val open = r.open
        val labels = (if (open != null && r.openLabel.isNotEmpty()) listOf(r.openLabel) else emptyList()) + r.actions.map { it.label }
        AlertDialog.Builder(activity).setTitle(r.title)
            .setItems(labels.toTypedArray()) { _, i ->
                val shift = labels.size - r.actions.size
                if (i < shift) { if (closes) dialog.dismiss(); open?.invoke() } else r.actions[i - shift].run()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun toggleChoosing() {
        choosing = !choosing
        chooseButton?.text = activity.getString(if (choosing) R.string.more_about_row_off else R.string.more_about_row)
    }

    private fun filterBox() = EditText(activity).apply {
        hint = activity.getString(R.string.filter_hint)
        setTextColor(Look.TEXT); setHintTextColor(Look.SOFT)
        inputType = InputType.TYPE_CLASS_TEXT
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) { words = s?.toString().orEmpty(); fill() }
        })
    }

    companion object {
        /** Finds リンゴ for りんご, and ABC for ａｂｃ. */
        fun fold(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).lowercase()
            .map { if (it in '\u30A1'..'\u30F6') it - 0x60 else it }.joinToString("").trim()
    }
}
