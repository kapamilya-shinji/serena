package com.kapamilya.serena.filemanager.ui

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.TrashItem

object Look {
    const val BACK = 0xFF0B1020.toInt()
    const val PANEL = 0xFF18213A.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val SOFT = 0xFFC9D4EA.toInt()
    const val GOLD = 0xFFFFDE73.toInt()
}

fun Context.dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

/** Something the person can do with a row. The same list feeds the screen reader's actions and the menu. */
class RowAction(val id: Int, val label: String, val run: () -> Unit)

class Row(
    val key: String,
    val title: String,
    val detail: String,
    val icon: Int,
    /** Said for "double tap to ...". */
    val openLabel: String,
    val entry: Entry? = null,
    val trash: TrashItem? = null,
    val actions: () -> List<RowAction> = { emptyList() },
    val open: () -> Unit
)

/**
 * A result ("Copied 3 items") and the item the focus moves to are said as one sentence, because two separate
 * announcements cut each other off. The extra words are given only to whoever asks right after the focus moved.
 */
class Opening {
    private var words = ""
    private var until = 0L
    fun set(text: String) { words = text; until = SystemClock.elapsedRealtime() + 2500 }
    fun before(text: CharSequence?): CharSequence? =
        if (words.isEmpty() || SystemClock.elapsedRealtime() > until) text
        else if (text.isNullOrEmpty()) words else "$words $text"
}

interface Opens { val opening: Opening }

class HeadingView(c: Context) : TextView(c), Opens {
    override val opening = Opening()
    init {
        setTextColor(Look.GOLD)
        textSize = 21f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(8))
        isFocusable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = opening.before(info.text)
    }
}

class RowView(c: Context) : LinearLayout(c), Opens {
    override val opening = Opening()
    private val icon = ImageView(c)
    private val title = TextView(c)
    private val detail = TextView(c)
    private var row: Row? = null
    /** Null outside choosing mode. */
    private var chosen: Boolean? = null
    private var actions: List<RowAction> = emptyList()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = c.dp(64)
        setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(8))
        background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), ColorDrawable(Look.BACK), null)
        icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(icon, LayoutParams(c.dp(36), c.dp(36)).apply { marginEnd = c.dp(16) })
        val column = LinearLayout(c).apply { orientation = VERTICAL }
        title.setTextColor(Look.TEXT); title.textSize = 18f
        detail.setTextColor(Look.SOFT); detail.textSize = 15f
        for (t in listOf(title, detail)) {
            t.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            column.addView(t)
        }
        addView(column, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun show(r: Row, chosen: Boolean?, separator: String, chosenIcon: Int, notChosenIcon: Int) {
        row = r
        this.chosen = chosen
        title.text = r.title
        detail.text = r.detail
        detail.visibility = if (r.detail.isEmpty()) View.GONE else View.VISIBLE
        icon.setImageResource(when (chosen) { null -> r.icon; true -> chosenIcon; false -> notChosenIcon })
        val spoken = if (r.detail.isEmpty()) r.title else r.title + separator + r.detail
        if (contentDescription != spoken) contentDescription = spoken
        setBackgroundColorKeepingRipple(if (chosen == true) Look.PANEL else Look.BACK)
    }

    /** Changes the tick in place, so a screen reader that asks right after the tap already gets the new state. */
    fun setChosen(on: Boolean, chosenIcon: Int, notChosenIcon: Int) {
        chosen = on
        icon.setImageResource(if (on) chosenIcon else notChosenIcon)
        setBackgroundColorKeepingRipple(if (on) Look.PANEL else Look.BACK)
        if (context.getSystemService(AccessibilityManager::class.java).isEnabled) {
            @Suppress("DEPRECATION")
            val e = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            sendAccessibilityEventUnchecked(e)
        }
    }

    companion object { var trace = "" }
    override fun sendAccessibilityEvent(eventType: Int) {
        if (eventType == 65536) trace += " TRACE " + Throwable().stackTrace.take(24).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
        super.sendAccessibilityEvent(eventType)
    }
    private fun setBackgroundColorKeepingRipple(color: Int) {
        ((background as? RippleDrawable)?.getDrawable(0) as? ColorDrawable)?.color = color
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val r = row ?: return
        info.contentDescription = opening.before(contentDescription)
        val c = chosen
        if (c != null) {
            info.className = CheckBox::class.java.name
            info.isCheckable = true
            @Suppress("DEPRECATION")
            info.isChecked = c
            return
        }
        info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, r.openLabel))
        actions = r.actions()
        for (a in actions) info.addAction(AccessibilityAction(a.id, a.label))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (chosen == null) (actions.ifEmpty { row?.actions?.invoke().orEmpty() }).firstOrNull { it.id == action }?.let {
            // The screen reader waits for the answer, so the dialog is opened right after it.
            post { it.run() }
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }
}

class RowAdapter(private val c: Context, private val separator: String, private val chosenIcon: Int, private val notChosenIcon: Int) : BaseAdapter() {
    var rows: List<Row> = emptyList()
        private set
    private var ids = HashMap<String, Long>()
    /** Keys of the chosen rows, or null outside choosing mode. */
    var chosen: Set<String>? = null

    fun set(next: List<Row>) {
        rows = next
        for (r in next) if (r.key !in ids) ids[r.key] = ids.size + 1L
        notifyDataSetChanged()
    }

    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun getItemId(position: Int) = ids[rows[position].key] ?: position.toLong()
    override fun hasStableIds() = true
    override fun getView(position: Int, old: View?, parent: ViewGroup): View {
        val v = old as? RowView ?: RowView(c)
        val r = rows[position]
        v.show(r, chosen?.contains(r.key), separator, chosenIcon, notChosenIcon)
        return v
    }
}

/** Speech and focus. Works with TalkBack, Kapamilya Serena and other screen readers; silent without one. */
class Talk(private val activity: Activity, private val fallback: View) {
    private val main = Handler(Looper.getMainLooper())
    private var waiting: (() -> Unit)? = null
    private var turn = 0

    private val on: Boolean
        get() = activity.getSystemService(AccessibilityManager::class.java).isEnabled

    @Suppress("DEPRECATION") // Still the one call that every screen reader speaks, on every Android version.
    fun say(text: String) { if (on && text.isNotEmpty()) (activity.window.decorView).announceForAccessibility(text) }

    /** Moves the focus to what [target] finds and says [words] just before it. */
    fun moveTo(words: String, delay: Long = 120, target: () -> View?) {
        val mine = ++turn
        val go = { main.postDelayed({ if (mine == turn && !activity.isDestroyed) land(words, target, 0, mine) }, delay); Unit }
        // While a dialog is closing, its window still has the focus and the screen reader would jump back.
        if (activity.hasWindowFocus()) go() else waiting = go
    }

    fun windowFocused() {
        val w = waiting ?: return
        waiting = null
        main.postDelayed(w, 250)
    }

    fun hasPendingMove() = waiting != null

    private fun land(words: String, target: () -> View?, tries: Int, mine: Int) {
        val v = target()
        if (v == null && tries < 6) {
            main.postDelayed({ if (mine == turn && !activity.isDestroyed) land(words, target, tries + 1, mine) }, 80)
            return
        }
        val view = v ?: fallback
        if (words.isNotEmpty()) (view as? Opens)?.opening?.set(words)
        // Clearing first makes the reader speak even when the focus is already there.
        view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
        if (!view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)) say(words)
    }
}

/** The view of a row that is on the screen, or null. */
fun ListView.rowViewAt(position: Int): View? =
    if (position < 0 || position >= count) null else getChildAt(position - firstVisiblePosition)
