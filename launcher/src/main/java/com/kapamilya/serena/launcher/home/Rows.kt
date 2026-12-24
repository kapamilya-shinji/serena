package com.kapamilya.serena.launcher.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.ShapeDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.TextView
import com.kapamilya.serena.launcher.AppRepository
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.quietly
import java.util.Collections
import java.util.WeakHashMap

/** One extra action of a row. TalkBack and Serena offer it by name; no dragging or holding needed. */
class RowAction(val id: Int, val label: String, val run: () -> Unit)

sealed class Row(val key: String, val text: String) {
    class Heading(key: String, text: String) : Row(key, text)
    class Note(key: String, text: String) : Row(key, text)
    class Command(key: String, text: String, val run: () -> Unit) : Row(key, text)
    class App(
        key: String,
        text: String,
        val app: AppEntry,
        val open: () -> Unit,
        val menu: () -> Unit,
        val actions: () -> List<RowAction>
    ) : Row(key, text)
}

internal fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

internal fun Context.themeColor(attr: Int, fallback: Int): Int {
    val t = TypedValue()
    if (!theme.resolveAttribute(attr, t, true)) return fallback
    return if (t.resourceId != 0) quietly { getColor(t.resourceId) } ?: fallback else t.data
}

/** A single view per row: the spoken text is exactly the shown text, and nothing inside can take focus. */
class RowView(context: Context) : TextView(context) {
    var row: Row? = null

    init {
        layoutParams = AbsListView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        minHeight = context.dp(64)
        setPaddingRelative(context.dp(20), context.dp(8), context.dp(20), context.dp(8))
        compoundDrawablePadding = context.dp(16)
        setTextColor(context.themeColor(android.R.attr.textColorPrimary, currentTextColor))
    }

    fun show(new: Row) {
        row = new
        text = new.text
        val heading = new is Row.Heading
        typeface = if (heading) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (heading) 22f else 20f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = heading
        if (new is Row.App || new is Row.Command) {
            setOnClickListener {
                quietly {
                    when (val now = row) {
                        is Row.App -> now.open()
                        is Row.Command -> now.run()
                        else -> Unit
                    }
                }
            }
            isFocusable = true
            setBackgroundResource(selectable())
        } else {
            setOnClickListener(null)
            isClickable = false
            isFocusable = false
            background = null
        }
        if (new is Row.App) {
            setOnLongClickListener { quietly { (row as? Row.App)?.menu?.invoke() }; true }
        } else {
            setOnLongClickListener(null)
            isLongClickable = false
        }
        setIcon(null)
    }

    fun setIcon(bitmap: Bitmap?) {
        val size = context.dp(44)
        val d: Drawable? = when {
            bitmap != null -> BitmapDrawable(resources, bitmap)
            row is Row.App -> ShapeDrawable().apply { paint.color = 0 } // keeps names lined up
            else -> null
        }
        d?.setBounds(0, 0, size, size)
        setCompoundDrawablesRelative(d, null, null, null)
    }

    private fun selectable(): Int {
        val t = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, t, true)
        return t.resourceId
    }

    override fun getAccessibilityClassName(): CharSequence =
        if (row is Row.App || row is Row.Command) Button::class.java.name else TextView::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        when (val r = row) {
            is Row.Heading -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                info.setCollectionItemInfo(AccessibilityNodeInfo.CollectionItemInfo.obtain(0, 1, 0, 1, true))
            }
            is Row.App -> {
                info.addAction(
                    AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_CLICK, context.getString(R.string.action_open)
                    )
                )
                info.addAction(
                    AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getString(R.string.action_app_menu)
                    )
                )
                quietly { r.actions() }?.forEach {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(it.id, it.label))
                }
            }
            else -> Unit
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val chosen = quietly { (row as? Row.App)?.actions?.invoke()?.firstOrNull { it.id == action } }
        if (chosen != null) {
            quietly { chosen.run() }
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }
}

class RowAdapter(private val context: Context, private val repo: AppRepository) : BaseAdapter() {
    var rows: List<Row> = emptyList()
        private set
    private var ids = HashMap<String, Long>()

    /** Row views made so far, so that a changed count can be shown without rebuilding the list. */
    private val views = Collections.newSetFromMap(WeakHashMap<RowView, Boolean>())

    /** The list itself is touched only when rows came, went or moved: screen-reader focus then stays put. */
    fun setRows(new: List<Row>) {
        val old = rows
        rows = new
        if (old.size == new.size && old.indices.all { old[it].key == new[it].key }) {
            val byKey = new.associateBy { it.key }
            for (view in views.toList()) {
                val shown = view.row ?: continue
                val now = byKey[shown.key] ?: continue
                if (now.text != shown.text) bind(view, now) else view.row = now
            }
            return
        }
        for (r in new) ids.getOrPut(r.key) { ids.size + 1L }
        notifyDataSetChanged()
    }

    fun positionOf(key: String): Int = rows.indexOfFirst { it.key == key }

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): Any? = rows.getOrNull(position)
    override fun getItemId(position: Int): Long = rows.getOrNull(position)?.let { ids[it.key] } ?: -1L
    override fun hasStableIds(): Boolean = true
    // Every row counts as enabled; otherwise headings and notes would be read as "disabled".
    override fun areAllItemsEnabled(): Boolean = true
    override fun isEnabled(position: Int): Boolean = true

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView as? RowView ?: RowView(context).also { views.add(it) }
        rows.getOrNull(position)?.let { bind(view, it) }
        return view
    }

    private fun bind(view: RowView, row: Row) {
        view.show(row)
        if (row is Row.App) {
            val cached = repo.cachedIcon(row.app)
            if (cached != null) {
                view.setIcon(cached)
            } else {
                repo.icon(row.app, context.dp(44)) { bitmap ->
                    // The view may show another app by now.
                    if ((view.row as? Row.App)?.app?.key == row.app.key) view.setIcon(bitmap)
                }
            }
        }
    }
}
