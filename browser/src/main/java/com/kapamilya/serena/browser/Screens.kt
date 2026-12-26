package com.kapamilya.serena.browser

import android.app.Dialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import com.kapamilya.serena.browser.core.Address
import com.kapamilya.serena.browser.core.Page
import com.kapamilya.serena.browser.core.PageAnswers
import com.kapamilya.serena.browser.core.PageAnswers.Kind
import com.kapamilya.serena.browser.core.SearchPlace
import com.kapamilya.serena.browser.core.SiteName
import com.kapamilya.serena.browser.ui.ListScreen
import com.kapamilya.serena.browser.ui.Look
import com.kapamilya.serena.browser.ui.Row
import com.kapamilya.serena.browser.ui.RowAction
import com.kapamilya.serena.browser.ui.RowAdapter
import com.kapamilya.serena.browser.ui.button
import com.kapamilya.serena.browser.ui.dp
import com.kapamilya.serena.browser.ui.heading
import com.kapamilya.serena.browser.ui.keepClear
import org.json.JSONObject

/** The lists that open over the page. All of them are native, so they work the same on every site. */
class Screens(private val a: BrowserActivity) {
    private fun text(id: Int, vararg v: Any) = a.getString(id, *v)
    private fun many(id: Int, n: Int) = a.resources.getQuantityString(id, n, n)
    private fun say(id: Int, vararg v: Any) { val t = text(id, *v); a.talk.whenFront { a.talk.say(t) } }
    private val shelf get() = a.app.shelf
    private val prefs get() = a.app.prefs
    /** False, with a word about it, when there is no page to work with. */
    private fun hasPage(): Boolean = (a.tab.web != null && a.tab.notice == null && a.tab.url.isNotEmpty()).also { if (!it) a.talk.say(text(R.string.no_page)) }

    private fun copy(t: String) {
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", t))
        say(R.string.copied)
    }
    private fun share(url: String, title: String) = try {
        a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title), null))
    } catch (_: Exception) { say(R.string.no_app) }
    private fun openPrivate(url: String) = a.startActivity(Intent(a, PrivateActivity::class.java).putExtra(BrowserActivity.EXTRA_URL, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    private fun openBehind(url: String) { a.addTab(url, from = a.tab, front = false); a.display(); say(R.string.opened_behind) }

    private fun linkActions(url: String, title: String, extra: List<RowAction> = emptyList()): List<RowAction> = extra + listOfNotNull(
        RowAction(text(R.string.open_new_tab)) { openBehind(url) },
        if (BrowserApp.canBePrivate && !a.isPrivate) RowAction(text(R.string.open_private)) { openPrivate(url) } else null,
        RowAction(text(R.string.copy_address)) { copy(url) },
        RowAction(text(R.string.share)) { share(url, title) }
    )
    /** Where a link leads: only worth words when it leaves the site. */
    private fun leads(url: String): String {
        val h = Address.hostOf(url)
        return if (h.isEmpty() || SiteName.sameOwner(h, Address.hostOf(a.tab.url))) "" else text(R.string.to_site, SiteName.shown(h))
    }

    // ---- The address box ---------------------------------------------------------------------------------

    fun address() {
        val d = Dialog(a, R.style.Screen)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Look.BACK); keepClear() }
        box.addView(a.heading(text(R.string.type_address)))
        val rows = RowAdapter(a)
        val field = EditText(a).apply {
            hint = text(R.string.address_hint)
            setTextColor(Look.TEXT); setHintTextColor(Look.SOFT); textSize = 20f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or (if (a.isPrivate) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
        }
        fun go(words: String) { val u = a.target(words) ?: return; d.dismiss(); a.open(u) }
        fun fill() {
            val typed = field.text.toString()
            val now = a.tab.shownUrl
            rows.rows = if (typed.isBlank()) listOfNotNull(
                if (now.isNotEmpty()) Row(text(R.string.edit_address), now, text(R.string.edit_address)) { field.setText(now); field.setSelection(now.length); field.requestFocus() } else null,
                Row(text(R.string.paste_go), text(R.string.paste_go_text), text(R.string.open)) {
                    val t = a.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)?.toString()
                    if (t.isNullOrBlank()) a.talk.say(text(R.string.nothing_copied)) else go(t)
                }
            ) else shelf.suggest(typed).map { p -> Row(p.title.ifEmpty { p.url }, SiteName.shown(Address.hostOf(p.url)), text(R.string.open)) { d.dismiss(); a.open(p.url) } }
        }
        field.setOnEditorActionListener { _, id, e ->
            if (id == EditorInfo.IME_ACTION_GO || (e?.keyCode == KeyEvent.KEYCODE_ENTER && e.action == KeyEvent.ACTION_DOWN)) { go(field.text.toString()); true } else false
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, n: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = fill()
        })
        box.addView(field)
        box.addView(a.button(text(R.string.open)) { go(field.text.toString()) })
        box.addView(ListView(a).apply { adapter = rows; divider = ColorDrawable(Look.PANEL); dividerHeight = a.dp(1); setOnItemClickListener { _, _, i, _ -> rows.rows.getOrNull(i)?.open?.invoke() } },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        box.addView(a.button(text(R.string.close)) { d.dismiss() })
        fill()
        d.setTitle(text(R.string.type_address))
        d.setContentView(box)
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        field.requestFocus()
    }

    // ---- The contents of a page --------------------------------------------------------------------------

    fun contents() {
        if (!hasPage()) return
        val web = a.tab.web; val url = a.tab.url
        val ask = { a.script.ask(web, "collect") { raw -> a.script.ask(web, "windows") { w -> if (a.tab.url == url) contents(PageAnswers.items(raw), PageAnswers.windows(w).orEmpty()) } } }
        if (prefs.guessNames) a.script.ask(web, "names", a.script.nameWords()) { ask() } else ask()
    }

    private val kinds = listOf(Kind.HEADING to R.plurals.headings, Kind.LINK to R.plurals.links, Kind.FIELD to R.plurals.fields, Kind.BUTTON to R.plurals.buttons, Kind.PART to R.plurals.parts, Kind.TABLE to R.plurals.tables, Kind.IMAGE to R.plurals.images, Kind.MEDIA to R.plurals.media, Kind.FRAME to R.plurals.frames)

    private fun contents(got: PageAnswers.Items?, windows: List<PageAnswers.Window>) {
        if (got == null) { a.talk.say(text(R.string.page_silent)); return }
        val rows = ArrayList<Row>()
        for (w in windows) rows.add(Row(if (w.cookies) text(R.string.window_cookies) else text(R.string.window_over, w.name), if (w.cookies) w.name else "", text(R.string.choose)) { window(w) })
        rows.add(Row(text(R.string.to_main), "", text(R.string.jump)) { a.intoPage("main", failed = R.string.no_main) })
        rows.add(Row(text(R.string.find), "", text(R.string.open)) { find() })
        for ((kind, label) in kinds) {
            val list = got.list.filter { it.kind == kind }
            if (list.isNotEmpty()) rows.add(Row(many(label, list.size), if (kind == Kind.HEADING) list.take(3).joinToString(text(R.string.separator)) { it.name } else "", text(R.string.show_list)) { items(list, many(label, list.size)) })
        }
        ListScreen(a, text(R.string.contents_title), rows, note = if (got.whole) "" else text(R.string.not_whole)).show()
    }

    private fun window(w: PageAnswers.Window) = ListScreen(a, w.name.ifEmpty { text(R.string.window_over, "") }, listOf(
        Row(text(R.string.window_go), "", text(R.string.jump)) { a.intoPage("toWindow", JSONObject().put("r", w.ref)) },
        Row(text(R.string.window_hide), text(R.string.window_hide_text), text(R.string.window_hide)) {
            a.script.ask(a.tab.web, "hide", JSONObject().put("r", w.ref)) { say(if (PageAnswers.landing(it).ok) R.string.window_hidden else R.string.gone) }
        })).show()

    private fun items(list: List<PageAnswers.Item>, title: String) {
        val rows = list.map { i ->
            val jump = { a.intoPage("jump", JSONObject().put("r", i.ref)) }
            val name = i.name.ifEmpty { text(R.string.no_name) }
            when {
                i.kind == Kind.LINK && i.url.isNotEmpty() && "here" !in i.state ->
                    Row(name, leads(i.url), text(R.string.open), actions = linkActions(i.url, name, listOf(RowAction(text(R.string.jump_there)) { last?.close(); jump() }))) { a.open(i.url, a.tab.url) }
                else -> Row(name, about(i), text(R.string.jump)) { jump() }
            }
        }
        last = ListScreen(a, title, rows, note = if (list.first().kind == Kind.BUTTON) text(R.string.buttons_note) else "", canFilter = rows.size > 12).show()
    }
    private var last: ListScreen? = null

    private fun about(i: PageAnswers.Item): String {
        val out = ArrayList<String>()
        when (i.kind) {
            Kind.HEADING -> out.add(text(R.string.level, i.level))
            Kind.PART -> out.add(text(when (i.type) { "main" -> R.string.part_main; "navigation" -> R.string.part_nav; "banner" -> R.string.part_top; "contentinfo" -> R.string.part_bottom; "complementary" -> R.string.part_side; "search" -> R.string.part_search; "form" -> R.string.part_form; else -> R.string.part_other }))
            Kind.FIELD -> out.add(text(when (i.type) { "password" -> R.string.f_password; "check" -> R.string.f_check; "radio" -> R.string.f_radio; "switch" -> R.string.f_switch; "choice" -> R.string.f_choice; "search" -> R.string.f_search; "email" -> R.string.f_email; "tel" -> R.string.f_tel; "number" -> R.string.f_number; "date" -> R.string.f_date; "file" -> R.string.f_file; "slider" -> R.string.f_slider; else -> R.string.f_text }))
            Kind.TABLE -> i.type.toIntOrNull()?.let { out.add(many(R.plurals.rows, it)) }
            Kind.MEDIA -> out.add(text(if (i.type == "audio") R.string.m_audio else R.string.m_video))
            else -> Unit
        }
        for ((s, w) in states) if (s in i.state) out.add(text(w))
        if (i.problem.isNotEmpty()) out.add(i.problem)
        return a.join(out)
    }
    private val states = listOf("required" to R.string.s_required, "invalid" to R.string.s_invalid, "on" to R.string.s_on, "unticked" to R.string.s_off, "filled" to R.string.s_filled, "empty" to R.string.s_empty, "off" to R.string.s_disabled, "open" to R.string.s_open, "shut" to R.string.s_shut)

    // ---- Find --------------------------------------------------------------------------------------------

    fun find() {
        if (!hasPage()) return
        val f = EditText(a).apply { hint = text(R.string.find_hint); isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        val run = { val q = f.text.toString(); if (q.isNotBlank()) search(q) }
        val d = android.app.AlertDialog.Builder(a).setTitle(R.string.find).setView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), 0, a.dp(20), 0); addView(f) })
            .setPositiveButton(R.string.find_go) { _, _ -> run() }.setNegativeButton(R.string.cancel, null).create()
        f.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEARCH) { d.dismiss(); run(); true } else false }
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); f.requestFocus()
    }
    private fun search(q: String) = a.script.ask(a.tab.web, "find", JSONObject().put("q", q)) { raw ->
        val hits = PageAnswers.hits(raw)
        if (hits.isNullOrEmpty()) say(R.string.not_on_page, q)
        else ListScreen(a, many(R.plurals.hits, hits.size), hits.map { h -> Row(h.text, "", text(R.string.jump)) { a.intoPage("jump", JSONObject().put("r", h.ref)) } }).show()
    }

    // ---- Reading -----------------------------------------------------------------------------------------

    /** The page as plain text in a list: no adverts, no windows, nothing that moves. */
    fun read(all: Boolean) {
        if (!hasPage()) return
        val url = a.tab.url
        a.script.ask(a.tab.web, "read", JSONObject().put("all", all).put("sep", text(R.string.separator))) { raw ->
            if (a.tab.url != url) return@ask
            val r = PageAnswers.reading(raw)
            if (r == null || r.blocks.isEmpty()) { a.talk.say(text(R.string.nothing_to_read)); return@ask }
            val rows = ArrayList<Row>()
            for (b in r.blocks) {
                val links = b.links.map { l -> RowAction(text(R.string.open_link, l.text)) { last?.close(); a.open(l.url, url) } }
                val detail = when (b.kind) { "i" -> text(R.string.picture); "q" -> text(R.string.quote); else -> "" }
                rows.add(Row(b.text, a.join(listOf(detail, if (links.isEmpty()) "" else many(R.plurals.links, links.size))), if (links.size == 1) text(R.string.open_the_link) else "", heading = b.kind == "h", actions = links, language = r.language,
                    open = if (links.size == 1) ({ a.open(b.links[0].url, url) }) else null))
            }
            val note = a.join(listOf(r.by, if (r.whole) "" else text(R.string.not_whole)))
            val other = if (r.article) listOf<Pair<String, (ListScreen) -> Unit>>(text(R.string.read_all) to { s -> s.close(); read(true) }) else emptyList()
            last = ListScreen(a, r.title.ifEmpty { text(R.string.read_title) }, rows, note = note, buttons = other).show()
        }
    }

    // ---- Tabs, bookmarks, history ------------------------------------------------------------------------

    fun tabs() {
        fun rows(s: ListScreen?): List<Row> = a.tabs.mapIndexed { i, t ->
            Row(t.title.ifEmpty { if (t.isEmpty) text(R.string.empty_tab) else SiteName.shown(Address.hostOf(t.shownUrl)) },
                a.join(listOf(if (i == a.current) text(R.string.this_tab) else "", SiteName.shown(Address.hostOf(t.shownUrl)))), text(R.string.open),
                actions = listOf(RowAction(text(R.string.close_tab)) { a.closeTab(t); (s ?: last)?.set(rows(s), many(R.plurals.tabs_open, a.tabs.size)) })) { a.select(t) }
        }
        val buttons = listOfNotNull<Pair<String, (ListScreen) -> Unit>>(
            text(R.string.new_tab) to { s -> s.close(); a.addTab(""); a.display(); address() },
            if (BrowserApp.canBePrivate && !a.isPrivate) text(R.string.new_private) to { s -> s.close(); openPrivate("") } else null)
        last = ListScreen(a, many(R.plurals.tabs_open, a.tabs.size), rows(null), buttons = buttons).show()
    }

    fun pageRow(p: Page, extra: List<RowAction> = emptyList(), time: Boolean = false) = Row(p.title.ifEmpty { p.url },
        a.join(listOf(SiteName.shown(Address.hostOf(p.url)), if (time) DateUtils.getRelativeDateTimeString(a, p.time, DateUtils.MINUTE_IN_MILLIS, DateUtils.WEEK_IN_MILLIS, 0).toString() else "")), text(R.string.open),
        actions = extra + linkActions(p.url, p.title)) { a.open(p.url) }

    fun toggleMark() {
        if (!hasPage()) return
        if (a.isPrivate) { say(R.string.not_private); return }
        val t = a.tab
        if (shelf.isMarked(t.url)) { shelf.unmark(t.url); say(R.string.unmarked) } else { shelf.mark(t.url, t.title); say(R.string.marked) }
    }

    fun bookmarks() {
        fun rows(): List<Row> = shelf.bookmarks.asReversed().map { p ->
            val own = if (a.isPrivate) emptyList() else listOf(
                RowAction(text(R.string.remove_mark)) { a.confirm(text(R.string.remove_mark), p.title.ifEmpty { p.url }, text(R.string.remove)) { shelf.unmark(p.url); last?.set(rows()); a.talk.say(text(R.string.unmarked)) } },
                RowAction(text(R.string.rename)) { rename(p) { last?.set(rows()) } })
            pageRow(p, own)
        }
        val l = rows()
        last = ListScreen(a, text(R.string.bookmarks), l, canFilter = l.size > 12, empty = text(R.string.no_bookmarks)).show()
    }
    private fun rename(p: Page, done: () -> Unit) {
        val f = EditText(a).apply { setText(p.title); setSelection(p.title.length); isSingleLine = true; hint = text(R.string.rename) }
        android.app.AlertDialog.Builder(a).setTitle(R.string.rename).setView(f).setPositiveButton(R.string.ok) { _, _ -> if (f.text.isNotBlank()) { shelf.rename(p.url, f.text.toString().trim()); done() } }.setNegativeButton(R.string.cancel, null).show()
    }

    fun history() {
        if (a.isPrivate) { say(R.string.not_private); return }
        fun rows(): List<Row> = shelf.history.map { p ->
            pageRow(p, listOf(
                RowAction(text(R.string.forget_page)) { shelf.forget(p.url); last?.set(rows()); a.talk.say(text(R.string.forgotten)) },
                RowAction(text(R.string.forget_site, SiteName.owner(Address.hostOf(p.url)))) { shelf.forgetSite(Address.hostOf(p.url)); last?.set(rows()); a.talk.say(text(R.string.forgotten)) }), time = true)
        }
        val l = rows()
        val clear = if (l.isEmpty()) emptyList() else listOf<Pair<String, (ListScreen) -> Unit>>(text(R.string.clear_history) to { s -> a.confirm(text(R.string.clear_history), text(R.string.clear_history_text), text(R.string.remove)) { shelf.forgetAll(); s.set(emptyList()); a.talk.say(text(R.string.forgotten)) } })
        last = ListScreen(a, text(R.string.history), l, note = if (prefs.history == Prefs.Keep.NO) text(R.string.history_is_off) else "", canFilter = l.size > 12, buttons = clear, empty = text(R.string.no_history)).show()
    }

    // ---- This site ---------------------------------------------------------------------------------------

    private fun site() {
        val t = a.tab; val host = Address.hostOf(t.shownUrl)
        val rows = arrayListOf(
            Row(text(R.string.site_owner, SiteName.owner(host)), text(R.string.site_owner_text)),
            Row(text(if (Address.isPlain(t.shownUrl)) R.string.site_plain else R.string.site_secure), text(if (Address.isPlain(t.shownUrl)) R.string.site_plain_text else R.string.site_secure_text)))
        t.web?.certificate?.takeIf { !Address.isPlain(t.shownUrl) && t.notice == null }?.let { c ->
            rows.add(Row(text(R.string.site_cert, c.issuedBy?.oName?.ifEmpty { null } ?: c.issuedBy?.cName ?: "?"), c.validNotAfterDate?.let { text(R.string.site_cert_until, DateUtils.formatDateTime(a, it.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)) }.orEmpty()))
        }
        rows.add(Row(text(R.string.site_address), t.shownUrl, text(R.string.copy_address)) { copy(t.shownUrl) })
        ListScreen(a, SiteName.shown(host), rows).show()
    }

    // ---- The menu ----------------------------------------------------------------------------------------

    fun menu() {
        val t = a.tab; val page = t.web != null && t.notice == null && t.url.isNotEmpty()
        val r = ArrayList<Row>()
        fun add(label: Int, detail: String = "", run: () -> Unit) { r.add(Row(text(label), detail, text(R.string.choose), open = run)) }
        if (page) for (w in a.windows) r.add(Row(if (w.cookies) text(R.string.window_cookies) else text(R.string.window_over, w.name), "", text(R.string.choose)) { again(w) })
        if (page) {
            add(R.string.to_main) { a.intoPage("main", failed = R.string.no_main) }
            add(R.string.find) { find() }
            if (t.loading) add(R.string.stop) { t.stop(); say(R.string.stopped) } else add(R.string.reload) { t.reload(); a.display() }
            if (t.canGoForward()) add(R.string.forward) { t.forward(); a.display() }
            add(R.string.quiet) { a.script.ask(t.web, "quiet") { say(if (PageAnswers.number(it) > 0) R.string.quiet_done else R.string.quiet_none) } }
            if (!a.isPrivate) add(if (shelf.isMarked(t.url)) R.string.remove_mark else R.string.add_mark) { toggleMark() }
        }
        add(R.string.bookmarks) { bookmarks() }
        if (!a.isPrivate) add(R.string.history) { history() }
        add(R.string.downloads) { a.asking.showDownloads() }
        add(R.string.new_tab) { a.addTab(""); a.display(); address() }
        if (BrowserApp.canBePrivate && !a.isPrivate) add(R.string.new_private, text(R.string.private_short)) { openPrivate("") }
        if (t.shownUrl.isNotEmpty()) {
            add(R.string.about_site, SiteName.shown(Address.hostOf(t.shownUrl))) { site() }
            add(R.string.copy_address) { copy(t.shownUrl) }
            add(R.string.share) { share(t.shownUrl, t.title) }
            add(R.string.other_browser) { a.asking.openElsewhere(t.shownUrl) }
        }
        if (page && prefs.blockAds) {
            val o = SiteName.owner(Address.hostOf(t.url)); val off = o in prefs.adSites
            add(if (off) R.string.ads_site_on else R.string.ads_site_off, o) { prefs.adSites = if (off) prefs.adSites - o else prefs.adSites + o; t.adSettingsChanged(); t.reload() }
        }
        if (a.isPrivate) add(R.string.private_leave) { a.asking.leavePrivate { a.finish() } }
        add(R.string.settings) { settings() }
        add(R.string.help) { help() }
        ListScreen(a, text(R.string.menu), r).show()
    }
    /** The page may have changed since loading, so it is asked again before anything is moved or hidden. */
    private fun again(w: PageAnswers.Window) = a.script.ask(a.tab.web, "windows") { raw ->
        val now = PageAnswers.windows(raw).orEmpty()
        val same = now.firstOrNull { it.name == w.name } ?: now.firstOrNull()
        if (same == null) say(R.string.gone) else window(same)
    }

    private fun help() = ListScreen(a, text(R.string.help), a.resources.getStringArray(R.array.help).map { val (t, d) = it.split('|', limit = 2).let { p -> p[0] to p.getOrElse(1) { "" } }; Row(t, d) }).show()

    // ---- Settings ----------------------------------------------------------------------------------------

    private var settingsScreen: ListScreen? = null
    private fun settings() { settingsScreen = ListScreen(a, text(R.string.settings), settingRows(), closes = false).show() }
    private fun refresh() { settingsScreen?.set(settingRows()) }

    private fun <T> choose(title: Int, all: List<T>, now: T, name: (T) -> String, set: (T) -> Unit) {
        android.app.AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(all.map(name).toTypedArray(), all.indexOf(now)) { d, i -> set(all[i]); d.dismiss(); refresh() }.setNegativeButton(R.string.cancel, null).show()
    }
    private fun keepName(k: Prefs.Keep) = text(when (k) { Prefs.Keep.YES -> R.string.keep_yes; Prefs.Keep.UNTIL_CLOSED -> R.string.keep_until; Prefs.Keep.NO -> R.string.keep_no })
    private fun tellName(k: Prefs.Tell) = text(when (k) { Prefs.Tell.SHORT -> R.string.tell_short; Prefs.Tell.NORMAL -> R.string.tell_normal; Prefs.Tell.FULL -> R.string.tell_full })

    private fun settingRows(): List<Row> {
        val c = text(R.string.change); val r = ArrayList<Row>()
        fun switch(label: Int, detail: Int, on: Boolean, set: (Boolean) -> Unit) { r.add(Row(text(label), text(detail), text(R.string.change), on = on) { set(!on); refresh() }) }
        r.add(Row(text(R.string.set_search), prefs.search.title, c) { choose(R.string.set_search, SearchPlace.entries, prefs.search, { it.title }) { prefs.search = it } })
        r.add(Row(text(R.string.set_tell), tellName(prefs.tell), c) { choose(R.string.set_tell, Prefs.Tell.entries, prefs.tell, ::tellName) { prefs.tell = it } })
        r.add(Row(text(R.string.set_text), text(R.string.percent, prefs.textSize), c) { choose(R.string.set_text, listOf(80, 100, 125, 150, 200, 300), prefs.textSize, { text(R.string.percent, it) }) { s -> prefs.textSize = s; a.tabs.forEach { it.web?.settings?.textZoom = s } } })
        switch(R.string.set_ads, R.string.set_ads_text, prefs.blockAds) { v -> prefs.blockAds = v; a.tabs.forEach { it.adSettingsChanged() } }
        switch(R.string.set_names, R.string.set_names_text, prefs.guessNames) { prefs.guessNames = it }
        if (!a.isPrivate) {
            switch(R.string.set_reopen, R.string.set_reopen_text, prefs.reopenTabs) { prefs.reopenTabs = it }
            r.add(Row(text(R.string.set_history), keepName(prefs.history), c) { choose(R.string.set_history, Prefs.Keep.entries, prefs.history, ::keepName) { k -> prefs.history = k; if (k == Prefs.Keep.NO) a.confirm(text(R.string.clear_history), text(R.string.clear_history_text), text(R.string.remove)) { shelf.forgetAll() } } })
            r.add(Row(text(R.string.clear_history), "", text(R.string.remove)) { a.confirm(text(R.string.clear_history), text(R.string.clear_history_text), text(R.string.remove)) { shelf.forgetAll(); say(R.string.forgotten) } })
            r.add(Row(text(R.string.clear_sites), text(R.string.clear_sites_text), text(R.string.remove)) { a.confirm(text(R.string.clear_sites), text(R.string.clear_sites_text), text(R.string.remove)) { clearSites() } })
            r.add(Row(text(R.string.set_default), text(R.string.set_default_text), text(R.string.open)) { makeDefault() })
        }
        val e = a.asking.engine()
        r.add(Row(text(R.string.set_engine), if (e == null) text(R.string.n_no_engine) else text(R.string.set_engine_text, e.second, DateUtils.formatDateTime(a, e.third, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)), text(R.string.engine_open_store)) { a.asking.openStore() })
        val version = try { a.packageManager.getPackageInfo(a.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
        r.add(Row(text(R.string.app_name), text(R.string.about_text, version)))
        return r
    }

    private fun clearSites() {
        CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        a.tabs.forEach { it.web?.clearCache(true); it.web?.clearSslPreferences() }
        say(R.string.sites_cleared)
    }

    @Suppress("DEPRECATION")
    private fun makeDefault() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val m = a.getSystemService(RoleManager::class.java)
                if (m.isRoleHeld(RoleManager.ROLE_BROWSER)) { a.talk.say(text(R.string.is_default)); return }
                if (m.isRoleAvailable(RoleManager.ROLE_BROWSER)) { a.startActivityForResult(m.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 43); return }
            }
            a.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (_: Exception) { a.talk.say(text(R.string.no_app)) }
    }
}
