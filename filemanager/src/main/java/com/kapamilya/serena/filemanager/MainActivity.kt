package com.kapamilya.serena.filemanager

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.kapamilya.serena.filemanager.core.Clash
import com.kapamilya.serena.filemanager.core.Control
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.FileBackend
import com.kapamilya.serena.filemanager.core.FileNames
import com.kapamilya.serena.filemanager.core.FileWork
import com.kapamilya.serena.filemanager.core.Kind
import com.kapamilya.serena.filemanager.core.Search
import com.kapamilya.serena.filemanager.core.SortOrder
import com.kapamilya.serena.filemanager.core.Sorting
import com.kapamilya.serena.filemanager.core.TrashItem
import com.kapamilya.serena.filemanager.core.WorkResult
import com.kapamilya.serena.filemanager.ui.HeadingView
import com.kapamilya.serena.filemanager.ui.Look
import com.kapamilya.serena.filemanager.ui.Row
import com.kapamilya.serena.filemanager.ui.RowAction
import com.kapamilya.serena.filemanager.ui.RowAdapter
import com.kapamilya.serena.filemanager.ui.RowView
import com.kapamilya.serena.filemanager.ui.Talk
import com.kapamilya.serena.filemanager.ui.dp
import com.kapamilya.serena.filemanager.ui.rowViewAt
import java.util.concurrent.Executors

/**
 * The only screen. From top to bottom: buttons, the path, the last result, the heading (name and number of
 * items), then the list. After every step the focus goes to the heading or to the right row, so the list is
 * one swipe to the right and the buttons are one swipe to the left.
 */
class MainActivity : Activity() {

    // ---- Where we are ------------------------------------------------------------------------------------

    private sealed class Place {
        object Home : Place()
        class Folder(val dir: Entry) : Place()
        class Found(val from: List<Entry>, val query: String) : Place() {
            var items: List<Entry> = emptyList()
            var more = false
            var stopped = false
            var control: Control? = null
        }
        object Trash : Place()
    }

    /** One step on the way here, and the row to return to. */
    private class Step(val place: Place, var row: String? = null)

    private val trail = ArrayDeque(listOf(Step(Place.Home)))
    private val here: Place get() = trail.last().place

    /** What the list shows now. */
    private var entries: List<Entry> = emptyList()
    private var trashed: List<TrashItem> = emptyList()

    /** Chosen entries (or trash items) by row key; null outside choosing mode. */
    private var chosen: LinkedHashSet<String>? = null

    private lateinit var texts: Texts
    private lateinit var talk: Talk
    private lateinit var bar: LinearLayout
    private lateinit var pathView: TextView
    private lateinit var statusView: TextView
    private lateinit var heading: HeadingView
    private lateinit var list: ListView
    private lateinit var adapter: RowAdapter

    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private var loadTurn = 0
    private var afterAccess: (() -> Unit)? = null
    private var resumedOnce = false
    private var backCallback: Any? = null

    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var order: SortOrder
        get() = SortOrder.entries.getOrElse(prefs.getInt("order", 0)) { SortOrder.NAME }
        set(v) = prefs.edit().putInt("order", v.ordinal).apply()
    private var showHidden: Boolean
        get() = prefs.getBoolean("hidden", false)
        set(v) = prefs.edit().putBoolean("hidden", v).apply()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        texts = Texts(this)
        setContentView(buildScreen())
        talk = Talk(this, heading)
        OperationRunner.cleanLeftovers(this)
        go(Place.Home, words = "")
    }

    private fun buildScreen(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Look.BACK) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
            } else @Suppress("DEPRECATION") {
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(bar)
        fun line(color: Int) = TextView(this).apply {
            setTextColor(color); textSize = 15f
            setPadding(dp(16), dp(6), dp(16), dp(6))
            visibility = View.GONE
            root.addView(this)
        }
        pathView = line(Look.SOFT)
        statusView = line(Look.TEXT)
        heading = HeadingView(this)
        root.addView(heading)
        adapter = RowAdapter(this, getString(R.string.separator), R.drawable.ic_checked, R.drawable.ic_unchecked)
        list = (object : ListView(this) {
            override fun onRequestSendAccessibilityEvent(child: View?, event: android.view.accessibility.AccessibilityEvent?): Boolean {
                if (event?.eventType == 65536 || event?.eventType == 32768) RowView.trace += " TRACE ${event.eventType} " + Throwable().stackTrace.drop(1).take(26).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
                return super.onRequestSendAccessibilityEvent(child, event)
            }
        }).apply {
            adapter = this@MainActivity.adapter
            divider = ColorDrawable(Look.PANEL)
            dividerHeight = dp(1)
            setOnItemClickListener { _, _, i, _ -> this@MainActivity.adapter.rows.getOrNull(i)?.let { rowClicked(it) } }
            setOnItemLongClickListener { _, _, i, _ ->
                val r = this@MainActivity.adapter.rows.getOrNull(i)
                if (r == null || chosen != null || r.actions().isEmpty()) false else { rowMenu(r); true }
            }
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    override fun onResume() {
        super.onResume()
        OperationRunner.onFinished = { finished(it) }
        ticker.run()
        val after = afterAccess
        if (after != null) {
            // Back from the settings screen.
            afterAccess = null
            if (Places.hasAccess(this)) after() else tell(getString(R.string.access_refused))
        } else {
            OperationRunner.untold?.let { OperationRunner.untold = null; finished(it) }
                // Other apps may have added or removed files in the meantime.
                ?: if (resumedOnce && here !is Place.Found && chosen == null) refresh(null) else Unit
        }
        resumedOnce = true
    }

    override fun onPause() {
        OperationRunner.onFinished = null
        main.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        (here as? Place.Found)?.control?.stopRequested = true
        progressDialog?.dismiss()
        loader.shutdown()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) talk.windowFocused()
    }

    // ---- Moving around -----------------------------------------------------------------------------------

    /** Opens a place. The screen changes only once its content is there, so a folder that cannot be opened changes nothing. */
    private fun go(place: Place, words: String = "", replace: Int = 0, focusRow: String? = null) {
        load(place, { error -> tell(getString(R.string.cannot_open, texts.reason(error))) }) {
            repeat(replace) { if (trail.size > 1) trail.removeLast() }
            chosen = null
            statusView.visibility = View.GONE
            trail.addLast(Step(place))
            if (place is Place.Home && trail.size > 1) { trail.clear(); trail.addLast(Step(place)) }
            show(words, focusRow, quiet = false)
        }
    }

    /** Reads the current place again. [words] null: quietly, without moving the focus. */
    private fun refresh(words: String?, focusRow: String? = null) {
        val place = here
        load(place, { error -> goBack(getString(R.string.cannot_open, texts.reason(error))) }) {
            if (here === place) show(words.orEmpty(), focusRow, quiet = words == null)
        }
    }

    private fun load(place: Place, failed: (Throwable) -> Unit, done: () -> Unit) {
        val turn = ++loadTurn
        val order = order; val hidden = showHidden
        val locale = resources.configuration.locales[0]
        val slow = Runnable { if (turn == loadTurn) talk.say(getString(R.string.loading)) }
        main.postDelayed(slow, 1200)
        loader.execute {
            var e: List<Entry> = emptyList(); var t: List<TrashItem> = emptyList(); var h: List<Row> = emptyList()
            var error: Throwable? = null
            try {
                when (place) {
                    is Place.Home -> h = homeRows()
                    is Place.Folder -> e = Sorting.sort(place.dir.backend.list(place.dir).filter { visible(it, hidden) }, order, locale)
                    is Place.Found -> e = place.items
                    is Place.Trash -> t = FileWork(Control()).trashItems(trashRoots())
                }
            } catch (x: Exception) { error = x }
            main.post {
                main.removeCallbacks(slow)
                if (turn != loadTurn || isDestroyed) return@post
                if (error != null) { failed(error); return@post }
                entries = e; trashed = t; home = h
                done()
            }
        }
    }

    private var home: List<Row> = emptyList()

    private fun visible(e: Entry, hidden: Boolean) =
        !FileWork.isTrash(e) && !FileNames.isTemp(e.name) && (hidden || !e.name.startsWith("."))

    private fun trashRoots(): List<Entry> =
        (if (Places.hasAccess(this)) Places.storages(this).map { it.root } else emptyList()) + Places.picked(this).map { it.root }

    private fun rowsHere(): List<Row> = when (val p = here) {
        is Place.Home -> home
        is Place.Folder -> entries.map { row(it, texts.detail(it)) }
        is Place.Found -> entries.map { e ->
            row(e, texts.join(listOf(texts.detail(e), getString(R.string.found_in, e.parent?.let { texts.path(it) }.orEmpty()))))
        }
        is Place.Trash -> trashed.map { trashRow(it) }
    }

    private fun show(words: String, focusRow: String?, quiet: Boolean) {
        val rows = rowsHere()
        chosen?.retainAll(rows.mapTo(HashSet()) { it.key })
        adapter.chosen = chosen
        adapter.set(rows)
        drawFrame()
        if (quiet) return
        val at = focusRow?.let { k -> rows.indexOfFirst { it.key == k } } ?: -1
        if (at >= 0) {
            if (list.rowViewAt(at) == null || at <= list.firstVisiblePosition || at >= list.lastVisiblePosition) list.setSelection(maxOf(at - 1, 0))
            talk.moveTo(words) { list.rowViewAt(at) }
        } else {
            list.setSelection(0)
            talk.moveTo(words) { heading }
        }
    }

    private fun placeName(p: Place): String = when (p) {
        is Place.Home -> getString(R.string.home)
        is Place.Folder -> p.dir.name
        is Place.Found -> getString(R.string.search_results, p.query)
        is Place.Trash -> getString(R.string.trash)
    }

    /** Heading, path and buttons for the current place and mode. */
    private fun drawFrame() {
        val p = here
        val c = chosen
        val text = if (c != null) getString(R.string.chosen_count, texts.items(c.size)) else when (p) {
            is Place.Home -> getString(R.string.home)
            is Place.Folder -> texts.join(listOf(p.dir.name, texts.counts(entries)))
            is Place.Found -> texts.join(listOf(getString(R.string.search_results, p.query), when {
                p.control != null -> getString(R.string.searching)
                entries.isEmpty() -> getString(R.string.nothing_found)
                p.more -> getString(R.string.first_found, texts.items(entries.size))
                else -> texts.items(entries.size)
            }, if (p.stopped) getString(R.string.done_stopped) else ""))
            is Place.Trash -> texts.join(listOf(getString(R.string.trash), if (trashed.isEmpty()) getString(R.string.trash_is_empty) else texts.items(trashed.size)))
        }
        if (heading.text.toString() != text) heading.text = text
        val path = when (p) {
            is Place.Folder -> if (p.dir.isRoot) "" else getString(R.string.path_is, texts.path(p.dir))
            is Place.Found -> getString(R.string.search_place, p.from.joinToString(getString(R.string.separator)) { it.name })
            else -> ""
        }
        pathView.text = path
        pathView.visibility = if (path.isEmpty()) View.GONE else View.VISIBLE
        drawButtons()
        updateBack()
    }

    private fun drawButtons() {
        val p = here
        val lines = ArrayList<List<Pair<String, () -> Unit>>>()
        if (chosen != null) {
            lines.add(listOf(
                getString(R.string.stop_choosing) to { stopChoosing() },
                getString(R.string.choose_all) to { chooseAll() },
                getString(R.string.do_with_chosen) to { chosenMenu() }
            ))
        } else {
            val first = ArrayList<Pair<String, () -> Unit>>()
            when (p) {
                is Place.Folder -> first.add(getString(R.string.up) to { up() })
                is Place.Found, is Place.Trash -> first.add(getString(R.string.back) to { goBack() })
                else -> {}
            }
            if (p is Place.Found && p.control != null) first.add(getString(R.string.stop_search) to { p.control?.stopRequested = true })
            else if (p !is Place.Trash) first.add(getString(R.string.search) to { askSearch() })
            if (p !is Place.Home && adapter.count > 0) first.add(getString(R.string.choose) to { startChoosing(null) })
            first.add(getString(R.string.menu) to { mainMenu() })
            lines.add(first)
            OperationRunner.carried?.let { c ->
                val what = texts.what(c.items.map { it.name })
                lines.add(listOf(
                    getString(if (c.move) R.string.move_here else R.string.copy_here, what) to { putHere() },
                    getString(if (c.move) R.string.cancel_move else R.string.cancel_copy) to { dropCarried() }
                ))
            }
        }
        // Buttons are made again only when they change, so the focus is not thrown off them for nothing.
        val labels = lines.map { l -> l.map { it.first } }
        if (bar.tag == labels) {
            lines.forEachIndexed { i, l -> l.forEachIndexed { j, b -> ((bar.getChildAt(i) as LinearLayout).getChildAt(j)).setOnClickListener { b.second() } } }
            return
        }
        bar.tag = labels
        bar.removeAllViews()
        for (l in lines) {
            val line = LinearLayout(this)
            for ((label, work) in l) line.addView(Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 16f
                minHeight = dp(56)
                setOnClickListener { work() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            bar.addView(line)
        }
    }

    private fun up() {
        val dir = (here as? Place.Folder)?.dir ?: return goBack()
        val parent = dir.parent ?: return go(Place.Home, focusRow = homeKey(dir))
        val before = trail.getOrNull(trail.size - 2)?.place
        if (before is Place.Folder && before.dir.key == parent.key) goBack()
        else go(Place.Folder(parent), words = parent.name, replace = 1, focusRow = dir.key)
    }

    private fun goBack(words: String? = null) {
        if (trail.size <= 1) { words?.let { tell(it) }; return }
        (here as? Place.Found)?.control?.stopRequested = true
        val left = here
        trail.removeLast()
        chosen = null
        statusView.visibility = View.GONE
        val row = trail.last().row ?: (left as? Place.Folder)?.dir?.key
        val name = placeName(here)
        refresh(words ?: name, row)
        if (words != null) status(words)
    }

    private fun backPressed(): Boolean = when {
        chosen != null -> { stopChoosing(); true }
        trail.size > 1 -> { goBack(); true }
        else -> false
    }

    private fun updateBack() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val need = chosen != null || trail.size > 1
        val now = backCallback as OnBackInvokedCallback?
        if (need && now == null) {
            val cb = OnBackInvokedCallback { backPressed() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        } else if (!need && now != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(now)
            backCallback = null
        }
    }

    @SuppressLint("GestureBackNavigation") // Android 13 and later use the callback of updateBack().
    @Deprecated("Used up to Android 12; later versions call the back callback.")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (!backPressed()) super.onBackPressed()
    }

    /** Shows a sentence above the list and says it, without moving the focus. */
    private fun tell(words: String) { status(words); talk.say(words) }

    private fun status(words: String) {
        statusView.text = words
        statusView.visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
    }

    // ---- Rows --------------------------------------------------------------------------------------------

    private fun homeKey(root: Entry) = "place:" + root.key

    private fun homeRows(): List<Row> {
        val access = Places.hasAccess(this)
        val rows = ArrayList<Row>()
        val storages = Places.storages(this)
        for (s in storages) rows.add(Row(homeKey(s.root), s.root.name,
            if (access) s.freeSpace(s.root).let { if (it < 0) "" else getString(R.string.free_space, texts.size(it)) } else getString(R.string.needs_access),
            R.drawable.ic_storage, getString(R.string.open)) { openPlace(homeKey(s.root), s.root) })
        if (access) storages.firstOrNull()?.let { phone ->
            for ((label, dir) in Places.shortcuts(this, phone)) rows.add(Row("place:" + dir.key, label, getString(R.string.kind_folder),
                R.drawable.ic_folder, getString(R.string.open)) { openPlace("place:" + dir.key, dir) })
        }
        for (p in Places.picked(this)) rows.add(Row(homeKey(p.root), p.root.name, getString(R.string.picked_folder), R.drawable.ic_folder,
            getString(R.string.open), actions = { listOf(RowAction(R.id.action_forget, getString(R.string.forget_place)) { forget(p) }) }
        ) { openPlace(homeKey(p.root), p.root) })
        val thrown = try { FileWork(Control()).trashItems(trashRoots()).size } catch (_: Exception) { 0 }
        rows.add(Row("trash", getString(R.string.trash), if (thrown == 0) getString(R.string.trash_is_empty) else texts.items(thrown),
            R.drawable.ic_trash, getString(R.string.open)) { trail.last().row = "trash"; go(Place.Trash) })
        rows.add(Row("pick", getString(R.string.pick_folder), getString(R.string.pick_folder_detail), R.drawable.ic_folder,
            getString(R.string.open)) { pickFolder() })
        return rows
    }

    private fun openPlace(rowKey: String, dir: Entry) {
        trail.last().row = rowKey
        if (dir.backend is FileBackend && !Places.hasAccess(this)) askAccess { go(Place.Folder(dir)) }
        else go(Place.Folder(dir))
    }

    private fun iconOf(e: Entry) = if (e.isDirectory) R.drawable.ic_folder else R.drawable.ic_file

    private fun row(e: Entry, detail: String) = Row(e.key, e.name, detail, iconOf(e), getString(R.string.open), entry = e,
        actions = { actionsFor(listOf(e), single = true) }) {
        trail.last().row = e.key
        if (e.isDirectory) go(Place.Folder(e)) else open(e, choose = false)
    }

    private fun trashRow(t: TrashItem): Row {
        val from = if (t.knowsOrigin) getString(R.string.trash_from, (listOf(t.holder.backend.root.name) + t.originalFolder).last()) else ""
        return Row("trash:" + t.holder.key, t.name,
            texts.join(listOf(getString(if (t.payload.isDirectory) R.string.kind_folder else R.string.kind_file), from, getString(R.string.trash_date, texts.date(t.deletedAt)))),
            iconOf(t.payload), getString(R.string.choose_action), trash = t,
            actions = {
                listOf(RowAction(R.id.action_restore, getString(R.string.restore)) { restore(listOf(t)) },
                    RowAction(R.id.action_purge, getString(R.string.purge)) { askPurge(listOf(t), all = false) },
                    RowAction(R.id.action_details, getString(R.string.details)) { trashDetails(t) })
            }) { rowMenu(trashRow(t)) }
    }

    private fun rowClicked(r: Row) {
        val c = chosen
        if (c == null) { r.open(); return }
        val now = if (c.remove(r.key)) false else c.add(r.key)
        adapter.chosen = c
        (list.rowViewAt(adapter.rows.indexOf(r)) as? RowView)?.setChosen(now, R.drawable.ic_checked, R.drawable.ic_unchecked)
        drawFrame()
        talk.say(getString(if (now) R.string.now_chosen else R.string.now_not_chosen, texts.items(c.size)))
    }

    private fun rowMenu(r: Row) = pickAction(r.title, r.actions())

    private fun pickAction(title: String, actions: List<RowAction>) {
        if (actions.isEmpty()) return
        AlertDialog.Builder(this).setTitle(title)
            .setItems(actions.map { it.label }.toTypedArray()) { _, i -> actions[i].run() }
            .setNegativeButton(R.string.close, null).show()
    }

    /** Everything that can be done with the given files and folders. */
    private fun actionsFor(items: List<Entry>, single: Boolean): List<RowAction> {
        val out = ArrayList<RowAction>()
        val one = items.singleOrNull()
        if (one != null) {
            out.add(RowAction(R.id.action_open, getString(R.string.open)) { rowsHere().firstOrNull { it.key == one.key }?.open?.invoke() })
            if (!one.isDirectory) out.add(RowAction(R.id.action_open_with, getString(R.string.open_with)) { open(one, choose = true) })
        }
        if (items.none { it.isDirectory }) out.add(RowAction(R.id.action_share, getString(R.string.share)) { share(items) })
        out.add(RowAction(R.id.action_copy, getString(R.string.copy)) { carry(items, move = false) })
        if (items.none { Places.isAndroidFolder(it) }) {
            out.add(RowAction(R.id.action_move, getString(R.string.move)) { carry(items, move = true) })
            if (one != null) out.add(RowAction(R.id.action_rename, getString(R.string.rename)) { askRename(one) })
            out.add(RowAction(R.id.action_trash, getString(R.string.put_in_trash)) { askTrash(items) })
        }
        if (here is Place.Found && one?.parent != null) out.add(RowAction(R.id.action_show_folder, getString(R.string.open_its_folder)) {
            trail.last().row = one.key
            go(Place.Folder(one.parent), focusRow = one.key)
        })
        out.add(RowAction(R.id.action_details, getString(R.string.details)) { details(items) })
        if (single && one != null) out.add(RowAction(R.id.action_choose, getString(R.string.choose_from_here)) { startChoosing(one.key) })
        return out
    }

    // ---- Choosing several --------------------------------------------------------------------------------

    private fun startChoosing(first: String?) {
        chosen = LinkedHashSet<String>().apply { first?.let { add(it) } }
        redrawRows()
        val i = first?.let { k -> adapter.rows.indexOfFirst { it.key == k } } ?: -1
        talk.moveTo(getString(R.string.choosing_started)) { if (i >= 0) list.rowViewAt(i) else heading }
    }

    private fun stopChoosing() {
        chosen = null
        redrawRows()
        talk.moveTo(getString(R.string.choosing_stopped)) { heading }
    }

    private fun chooseAll() {
        val all = adapter.rows.mapTo(LinkedHashSet()) { it.key }
        chosen = all
        redrawRows()
        tell(getString(R.string.chosen_count, texts.items(all.size)))
    }

    private fun redrawRows() { adapter.chosen = chosen; adapter.notifyDataSetChanged(); drawFrame() }

    private fun chosenMenu() {
        val keys = chosen ?: return
        if (keys.isEmpty()) { tell(getString(R.string.nothing_chosen)); return }
        val rows = adapter.rows.filter { it.key in keys }
        val items = rows.mapNotNull { it.entry }
        val thrown = rows.mapNotNull { it.trash }
        if (thrown.isNotEmpty()) pickAction(getString(R.string.chosen_count, texts.items(thrown.size)), listOf(
            RowAction(0, getString(R.string.restore)) { restore(thrown) },
            RowAction(0, getString(R.string.purge)) { askPurge(thrown, all = false) }))
        else pickAction(getString(R.string.chosen_count, texts.items(items.size)), actionsFor(items, single = false))
    }

    // ---- The menu ----------------------------------------------------------------------------------------

    private fun mainMenu() {
        val p = here
        val m = ArrayList<RowAction>()
        fun add(label: Int, run: () -> Unit) { m.add(RowAction(0, getString(label), run)) }
        if (p is Place.Folder) {
            add(R.string.new_folder) { askNewFolder(p.dir) }
            add(R.string.sort) { askSort() }
        }
        if ((p is Place.Folder || p is Place.Found) && adapter.count > 5) add(R.string.jump) { askJump() }
        if (p is Place.Folder) {
            add(if (showHidden) R.string.hide_hidden else R.string.show_hidden) {
                showHidden = !showHidden
                refresh(getString(if (showHidden) R.string.hidden_shown else R.string.hidden_not_shown))
            }
            add(R.string.folder_details) { details(listOf(p.dir)) }
            (p.dir.backend as? SafBackend)?.let { s -> add(R.string.forget_place) { forget(s) } }
        }
        if (p is Place.Trash && trashed.isNotEmpty()) add(R.string.empty_trash) { askPurge(trashed, all = true) }
        if (p !is Place.Trash) add(R.string.open_trash) { go(Place.Trash) }
        if (p !is Place.Found) add(R.string.read_again) { refresh(getString(R.string.was_read_again)) }
        if (p !is Place.Home) add(R.string.go_home) { go(Place.Home) }
        else {
            add(R.string.pick_folder) { pickFolder() }
            if (!Places.hasAccess(this)) add(R.string.allow_access) { askAccess { go(Place.Home) } }
        }
        add(R.string.help) { AlertDialog.Builder(this).setTitle(R.string.help).setMessage(R.string.help_text).setPositiveButton(R.string.close, null).show() }
        pickAction(getString(R.string.menu), m)
    }

    private fun askSort() {
        val names = arrayOf(getString(R.string.sort_name), getString(R.string.sort_newest), getString(R.string.sort_largest))
        AlertDialog.Builder(this).setTitle(R.string.sort).setSingleChoiceItems(names, order.ordinal) { d, i ->
            order = SortOrder.entries[i]
            d.dismiss()
            refresh(getString(R.string.sorted_by, names[i]))
        }.setNegativeButton(R.string.close, null).show()
    }

    /** Jump inside a long list: to the start, the end, or a first letter, a month, the first file. */
    private fun askJump() {
        val stops = ArrayList<Pair<String, Int>>()
        stops.add(getString(R.string.jump_first) to 0)
        val files = entries.indexOfFirst { !it.isDirectory }
        if (files > 0) stops.add(getString(R.string.jump_first_file) to files)
        val byMonth = here is Place.Folder && order == SortOrder.NEWEST
        if (here is Place.Folder && order != SortOrder.LARGEST) {
            val month = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(resources.configuration.locales[0], "yMMMM"), resources.configuration.locales[0])
            var last = ""
            entries.forEachIndexed { i, e ->
                val label = if (byMonth) (if (e.isDirectory) "" else month.format(java.util.Date(e.modified))) else FileNames.initial(e.name).let {
                    when (it.group) {
                        FileNames.Group.DIGIT -> getString(R.string.jump_digits)
                        FileNames.Group.KANJI -> getString(R.string.jump_kanji)
                        FileNames.Group.OTHER -> getString(R.string.jump_other)
                        FileNames.Group.LETTER -> it.text
                    }
                }
                val key = "${e.isDirectory}$label"
                if (label.isNotEmpty() && key != last) stops.add(texts.join(listOf(label, getString(if (e.isDirectory) R.string.kind_folder else R.string.kind_file))) to i)
                last = key
            }
        }
        stops.add(getString(R.string.jump_last) to adapter.count - 1)
        AlertDialog.Builder(this).setTitle(R.string.jump).setItems(stops.map { it.first }.toTypedArray()) { _, i ->
            val at = stops[i].second
            list.setSelection(maxOf(at - 1, 0))
            talk.moveTo("") { list.rowViewAt(at) }
        }.setNegativeButton(R.string.close, null).show()
    }

    // ---- Permission and picked folders -------------------------------------------------------------------

    private fun askAccess(then: () -> Unit) {
        AlertDialog.Builder(this).setTitle(R.string.access_title)
            .setMessage(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) R.string.access_why else R.string.access_why_old)
            .setPositiveButton(R.string.access_yes) { _, _ ->
                afterAccess = then
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) openAccessSettings()
                else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), ASK_STORAGE)
            }
            .setNeutralButton(R.string.access_one_folder) { _, _ -> pickFolder() }
            .setNegativeButton(R.string.not_now, null).show()
    }

    private fun openAccessSettings() {
        for (i in Places.accessSettings(this)) try { startActivity(i); return } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}
        tell(getString(R.string.no_settings_screen))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // When it was granted, onResume goes on.
        if (requestCode == ASK_STORAGE && !Places.hasAccess(this)) {
            afterAccess = null
            tell(getString(R.string.access_refused))
        }
    }

    private fun pickFolder() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(PICK_FLAGS or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PICK_TREE)
        } catch (_: ActivityNotFoundException) { tell(getString(R.string.no_app)) }
    }

    @SuppressLint("WrongConstant") // Only the read and write flags are left after the mask.
    @Deprecated("The replacement needs a library this app does not use.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != PICK_TREE) return
        val tree: Uri = data?.data?.takeIf { resultCode == RESULT_OK } ?: return
        try {
            contentResolver.takePersistableUriPermission(tree, data.flags and PICK_FLAGS)
        } catch (_: SecurityException) { tell(getString(R.string.why_denied)); return }
        Places.picked(this).firstOrNull { it.tree == tree }?.let {
            trail.last().row = homeKey(it.root)
            go(Place.Folder(it.root), words = getString(R.string.place_added))
        }
    }

    private fun forget(p: SafBackend) {
        AlertDialog.Builder(this).setTitle(R.string.forget_place).setMessage(getString(R.string.forget_why, p.root.name))
            .setPositiveButton(R.string.forget_yes) { _, _ ->
                Places.forget(this, p)
                go(Place.Home, words = getString(R.string.place_forgotten, p.root.name))
            }.setNegativeButton(R.string.cancel, null).show()
    }

    // ---- Open and share ----------------------------------------------------------------------------------

    private fun open(e: Entry, choose: Boolean) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(SharedFileProvider.uriOf(this, e), SharedFileProvider.typeOf(e.name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        launch(if (choose) Intent.createChooser(view, getString(R.string.open_with)) else view, R.string.no_app)
    }

    private fun share(items: List<Entry>) {
        val uris = items.map { SharedFileProvider.uriOf(this, it) }
        val types = items.map { SharedFileProvider.typeOf(it.name) }.distinct()
        val majors = types.map { it.substringBefore('/') }.distinct()
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = types.singleOrNull() ?: majors.singleOrNull()?.let { "$it/*" } ?: "*/*"
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        launch(Intent.createChooser(send, getString(R.string.share_title, texts.what(items.map { it.name }))), R.string.no_app)
    }

    private fun launch(i: Intent, problem: Int) = try { startActivity(i) } catch (_: Exception) { tell(getString(problem)) }

    // ---- Copy, move, trash -------------------------------------------------------------------------------

    private fun carry(items: List<Entry>, move: Boolean) {
        if (busy()) return
        OperationRunner.carried = OperationRunner.Carried(move, items)
        chosen = null
        redrawRows()
        val words = getString(if (move) R.string.carrying_move else R.string.carrying_copy, texts.what(items.map { it.name }))
        status(words)
        talk.moveTo(words) { heading }
    }

    private fun dropCarried() {
        OperationRunner.carried = null
        drawFrame()
        status("")
        talk.moveTo(getString(R.string.carrying_stopped)) { heading }
    }

    private fun busy(): Boolean {
        if (OperationRunner.job == null) return false
        tell(getString(R.string.still_working))
        return true
    }

    private fun putHere() {
        val c = OperationRunner.carried ?: return
        val dest = (here as? Place.Folder)?.dir
        if (dest == null) { tell(getString(R.string.open_target_first)); return }
        if (busy()) return
        loader.execute {
            val same = try { FileWork(Control()).clashes(c.items, dest) } catch (_: Exception) { emptyList() }
            main.post { if (!isDestroyed) if (same.isEmpty()) put(c, dest, Clash.KEEP_BOTH) else askClash(c, dest, same) }
        }
    }

    private fun askClash(c: OperationRunner.Carried, dest: Entry, same: List<Entry>) {
        val clashes = listOf(Clash.KEEP_BOTH, Clash.SKIP, Clash.REPLACE)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.clash_title, texts.what(same.map { it.name })))
            .setItems(arrayOf(getString(R.string.clash_both), getString(R.string.clash_skip), getString(R.string.clash_replace))) { _, i -> put(c, dest, clashes[i]) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun put(c: OperationRunner.Carried, dest: Entry, clash: Clash) {
        val job = Job(if (c.move) WorkKind.MOVE else WorkKind.COPY, c.items.map { it.name }, dest, null)
        if (start(job) { if (c.move) it.move(c.items, dest, clash) else it.copy(c.items, dest, clash) }) {
            OperationRunner.carried = null
            drawFrame()
        }
    }

    private fun start(job: Job, work: (FileWork) -> WorkResult): Boolean {
        if (busy() || !OperationRunner.start(this, job, work)) return false
        toldPercent = 0
        main.removeCallbacks(ticker)
        ticker.run()
        return true
    }

    private fun askTrash(items: List<Entry>) {
        val what = texts.what(items.map { it.name })
        val warning = if (items.any { Places.isStandardFolder(it) }) "\n" + getString(R.string.standard_folder_warning) else ""
        AlertDialog.Builder(this).setTitle(getString(R.string.trash_question, what))
            .setMessage(getString(R.string.trash_can_restore) + warning + namesOf(items.map { it.name }))
            .setPositiveButton(R.string.put_in_trash) { _, _ ->
                val gone = items.mapTo(HashSet()) { it.key }
                val rows = adapter.rows
                val at = rows.indexOfFirst { it.key in gone }
                val next = (rows.drop(at + 1) + rows.take(maxOf(at, 0)).asReversed()).firstOrNull { it.key !in gone }?.key
                start(Job(WorkKind.TRASH, items.map { it.name }, null, next)) { it.trash(items) }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    /** The names, when several things are meant, so nobody has to guess what "12 items" are. */
    private fun namesOf(names: List<String>): String = if (names.size < 2) "" else
        "\n" + names.take(20).joinToString("\n") + if (names.size > 20) "\n" + getString(R.string.and_more, texts.items(names.size - 20)) else ""

    private fun nextTrashRow(items: List<TrashItem>): String? {
        val gone = items.mapTo(HashSet()) { "trash:" + it.holder.key }
        val rows = adapter.rows
        val at = rows.indexOfFirst { it.key in gone }
        return (rows.drop(at + 1) + rows.take(maxOf(at, 0)).asReversed()).firstOrNull { it.key !in gone }?.key
    }

    private fun restore(items: List<TrashItem>) {
        start(Job(WorkKind.RESTORE, items.map { it.name }, null, nextTrashRow(items))) { it.restore(items) }
    }

    private fun askPurge(items: List<TrashItem>, all: Boolean) {
        val what = texts.what(items.map { it.name })
        AlertDialog.Builder(this)
            .setTitle(if (all) getString(R.string.empty_trash_question, texts.items(items.size)) else getString(R.string.purge_question, what))
            .setMessage(getString(R.string.purge_warning) + namesOf(items.map { it.name }))
            .setPositiveButton(R.string.purge) { _, _ -> start(Job(WorkKind.PURGE, items.map { it.name }, null, nextTrashRow(items))) { it.purge(items) } }
            .setNegativeButton(R.string.cancel, null).show()
    }

    // ---- Following the work ------------------------------------------------------------------------------

    private var progressDialog: AlertDialog? = null
    private var progressText: TextView? = null
    private var progressBar: ProgressBar? = null
    private var toldPercent = 0

    /** Looks at the running job twice a second while the screen is in front. */
    private val ticker = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            val job = OperationRunner.job ?: return
            if (progressDialog == null && SystemClock.elapsedRealtime() - job.startedAt > 700) showProgress(job)
            val percent = job.progress.percent
            progressBar?.progress = percent
            val quarter = percent / 25 * 25
            if (progressDialog != null && quarter > toldPercent && quarter < 100) {
                toldPercent = quarter
                val words = progressWords(job)
                progressText?.text = words
                talk.say(words)
            }
            main.postDelayed(this, 500)
        }
    }

    private fun progressWords(job: Job): String {
        val p = job.progress
        return texts.join(listOf(getString(R.string.percent, p.percent), if (p.count > 1) getString(R.string.item_of, p.index + 1, p.count) else ""))
    }

    private fun showProgress(job: Job) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(16), dp(24), dp(8)) }
        progressText = TextView(this).apply { textSize = 18f; text = progressWords(job) }.also { box.addView(it) }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            contentDescription = texts.working(job)
        }.also { box.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32))) }
        progressDialog = AlertDialog.Builder(this).setTitle(texts.working(job)).setView(box).setCancelable(false)
            .setNegativeButton(R.string.stop, null).show().also { d ->
                d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                    job.control.stopRequested = true
                    talk.say(getString(R.string.stopping))
                }
            }
    }

    private fun finished(job: Job) {
        main.removeCallbacks(ticker)
        progressDialog?.dismiss()
        progressDialog = null; progressText = null; progressBar = null
        chosen = null
        val (words, problems) = texts.result(job)
        val made = job.result?.made?.lastOrNull()
        val focus = when (job.kind) {
            WorkKind.COPY, WorkKind.MOVE -> if (made != null && (here as? Place.Folder)?.dir?.key == made.parent?.key) job.result?.made?.first()?.key else null
            else -> job.focusAfter
        }
        // Search results are a list from the past: take out what is gone now.
        (here as? Place.Found)?.let { f ->
            if (job.kind == WorkKind.MOVE || job.kind == WorkKind.TRASH) {
                val done = job.result?.doneNames.orEmpty().toHashSet()
                f.items = f.items.filterNot { e -> e.name in done && try { e.parent?.backend?.find(e.parent, e.name) == null } catch (_: Exception) { false } }
            }
        }
        val tellAndGo = { refresh(words, focus); status(words) }
        if (problems.isEmpty()) tellAndGo()
        else AlertDialog.Builder(this).setTitle(words).setMessage(problems.take(50).joinToString("\n"))
            .setPositiveButton(R.string.close, null).setOnDismissListener { if (!isDestroyed) tellAndGo() }.show()
    }

    // ---- Names -------------------------------------------------------------------------------------------

    /** Asks for one line of text. [accept] returns a sentence when the text will not do, and the dialog stays open. */
    private fun askText(title: String, hint: Int, start: String, select: Int, button: Int, accept: (String) -> String?) {
        val field = EditText(this).apply {
            setHint(hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(start)
            setSelection(0, select.coerceIn(0, start.length))
        }
        val box = LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        val d = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton(button, null).setNegativeButton(R.string.cancel, null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        val ok = {
            val problem = accept(FileNames.clean(field.text.toString()))
            if (problem == null) d.dismiss() else { field.error = problem; field.requestFocus(); talk.say(problem) }
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { ok() }
        field.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { ok(); true } else false }
        field.requestFocus()
    }

    private fun askNewFolder(dir: Entry) = askText(getString(R.string.new_folder), R.string.new_folder_name, "", 0, R.string.make_folder) { name ->
        texts.badName(FileNames.check(name)) ?: run {
            inBackground({ it.newFolder(dir, name) }) { made -> refresh(getString(R.string.folder_made), made.key); status(getString(R.string.folder_made)) }
            null
        }
    }

    private fun askRename(e: Entry) {
        val ext = if (e.isDirectory) "" else FileNames.extension(e.name)
        askText(getString(R.string.rename_title, e.name), R.string.new_name, e.name,
            if (ext.isEmpty()) e.name.length else e.name.length - ext.length - 1, R.string.rename_yes) { name ->
            texts.badName(FileNames.check(name)) ?: run {
                val nextExt = if (e.isDirectory) "" else FileNames.extension(name)
                when {
                    name == e.name -> talk.moveTo(getString(R.string.name_unchanged)) { list.rowViewAt(adapter.rows.indexOfFirst { it.key == e.key }) }
                    nextExt != ext -> AlertDialog.Builder(this).setTitle(R.string.extension_title)
                        .setMessage(getString(R.string.extension_why, ext.ifEmpty { getString(R.string.extension_none) }, nextExt.ifEmpty { getString(R.string.extension_none) }))
                        .setPositiveButton(R.string.rename_yes) { _, _ -> rename(e, name) }.setNegativeButton(R.string.cancel, null).show()
                    Places.isStandardFolder(e) -> AlertDialog.Builder(this).setTitle(getString(R.string.rename_title, e.name))
                        .setMessage(R.string.standard_folder_warning)
                        .setPositiveButton(R.string.rename_yes) { _, _ -> rename(e, name) }.setNegativeButton(R.string.cancel, null).show()
                    else -> rename(e, name)
                }
                null
            }
        }
    }

    private fun rename(e: Entry, name: String) = inBackground({ it.rename(e, name) }) { now ->
        chosen = null
        (here as? Place.Found)?.let { f -> f.items = f.items.map { if (it.key == e.key) now else it } }
        val words = getString(R.string.renamed, e.name, now.name) +
            if (now.name.startsWith(".") && !showHidden) " " + getString(R.string.renamed_is_hidden) else ""
        refresh(words, now.key)
        status(words)
    }

    private fun inBackground(work: (FileWork) -> Entry, done: (Entry) -> Unit) {
        if (busy()) return
        loader.execute {
            val r = try { Result.success(work(FileWork(Control()))) } catch (e: Exception) { Result.failure(e) }
            main.post {
                if (isDestroyed) return@post
                r.onSuccess(done).onFailure { problem ->
                    val words = getString(R.string.not_done, texts.reason(problem))
                    AlertDialog.Builder(this).setMessage(words).setPositiveButton(R.string.close, null).show()
                }
            }
        }
    }

    // ---- Search ------------------------------------------------------------------------------------------

    private fun askSearch() {
        val from = when (val p = here) {
            is Place.Folder -> listOf(p.dir)
            is Place.Found -> p.from
            else -> trashRoots()
        }
        if (from.isEmpty()) { askAccess { askSearch() }; return }
        val where = from.joinToString(getString(R.string.separator)) { it.name }
        askText(getString(R.string.search_in, where), R.string.search_hint, (here as? Place.Found)?.query.orEmpty(), Int.MAX_VALUE, R.string.search) { q ->
            if (FileNames.words(q).isEmpty()) getString(R.string.search_empty) else { search(from, q); null }
        }
    }

    private fun search(from: List<Entry>, query: String) {
        val control = Control()
        val place = Place.Found(from, query).apply { this.control = control }
        val again = here is Place.Found
        (here as? Place.Found)?.control?.stopRequested = true
        go(place, words = getString(R.string.search_started), replace = if (again) 1 else 0)
        val hidden = showHidden
        var count = 0
        val still = object : Runnable {
            override fun run() {
                if (place.control == null || isDestroyed || here !== place) return
                talk.say(getString(R.string.search_goes_on, texts.items(count)))
                main.postDelayed(this, 8000)
            }
        }
        main.postDelayed(still, 8000)
        Thread({
            val found = Search(control).run(from, query, hidden, LIMIT) { count = it }
            main.post {
                main.removeCallbacks(still)
                place.control = null
                place.items = Sorting.sort(found.items, SortOrder.NAME, resources.configuration.locales[0])
                place.more = found.more
                place.stopped = found.stopped
                if (!isDestroyed && here === place) refresh("")
            }
        }, "files-search").start()
    }

    // ---- Details -----------------------------------------------------------------------------------------

    private fun details(items: List<Entry>) {
        val one = items.singleOrNull()
        val lines = ArrayList<String>()
        if (one != null) {
            lines.add(getString(R.string.detail_kind, texts.kind(one).let { k ->
                if (one.isDirectory || Kind.of(one.name, false) == Kind.OTHER && FileNames.extension(one.name).isEmpty()) k
                else texts.join(listOf(k, FileNames.extension(one.name))) }))
            if (!one.isDirectory) lines.add(getString(R.string.detail_size, texts.size(one.size)))
            if (one.modified > 0) lines.add(getString(R.string.detail_changed, texts.date(one.modified)))
            lines.add(getString(R.string.detail_place, texts.path(one.parent ?: one)))
        }
        val title = one?.name ?: texts.items(items.size)
        val showNow = { AlertDialog.Builder(this).setTitle(title).setMessage(lines.joinToString("\n")).setPositiveButton(R.string.close, null).show(); Unit }
        if (one != null && !one.isDirectory) { showNow(); return }
        talk.say(getString(R.string.counting))
        Thread({
            val m = FileWork(Control()).measure(items, 6000)
            main.post {
                if (isDestroyed) return@post
                lines.add(getString(R.string.detail_inside, texts.measured(m, if (one != null) 1 else 0)))
                showNow()
            }
        }, "files-measure").start()
    }

    private fun trashDetails(t: TrashItem) {
        val lines = ArrayList<String>()
        lines.add(getString(R.string.trash_date, texts.date(t.deletedAt)))
        if (t.knowsOrigin) lines.add(getString(R.string.trash_from, texts.join(listOf(t.holder.backend.root.name) + t.originalFolder)))
        if (!t.payload.isDirectory) lines.add(getString(R.string.detail_size, texts.size(t.payload.size)))
        AlertDialog.Builder(this).setTitle(t.name).setMessage(lines.joinToString("\n")).setPositiveButton(R.string.close, null).show()
    }

    private companion object {
        const val ASK_STORAGE = 1
        const val PICK_TREE = 2
        const val LIMIT = 1000
        const val PICK_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
