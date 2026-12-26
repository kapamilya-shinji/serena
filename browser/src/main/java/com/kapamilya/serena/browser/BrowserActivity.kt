package com.kapamilya.serena.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.kapamilya.serena.browser.core.Address
import com.kapamilya.serena.browser.core.Page
import com.kapamilya.serena.browser.core.PageAnswers
import com.kapamilya.serena.browser.core.SiteName
import com.kapamilya.serena.browser.core.Typed
import com.kapamilya.serena.browser.ui.Look
import com.kapamilya.serena.browser.ui.Row
import com.kapamilya.serena.browser.ui.RowAdapter
import com.kapamilya.serena.browser.ui.Talk
import com.kapamilya.serena.browser.ui.button
import com.kapamilya.serena.browser.ui.dp
import com.kapamilya.serena.browser.ui.keepClear
import org.json.JSONArray
import org.json.JSONObject

/**
 * The screen. From top to bottom: a button with the title and the site (opens the address box), the page, and five
 * buttons: back, contents, read, tabs, menu. The focus moves only when the person asked for something.
 */
open class BrowserActivity : Activity(), TabHost {
    final override lateinit var app: BrowserApp
        private set
    lateinit var talk: Talk
        private set
    lateinit var script: PageScript
        private set
    lateinit var asking: Asking
        private set
    private lateinit var screens: Screens

    val tabs = ArrayList<Tab>()
    var current = 0
        private set
    val tab: Tab get() = tabs[current]
    open val isPrivate = false

    private lateinit var root: LinearLayout
    private lateinit var addressButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var content: FrameLayout
    private lateinit var bar: LinearLayout
    private lateinit var tabsButton: Button
    private lateinit var backButton: Button
    private var startList: ListView? = null
    private var noticeShown: Notice? = null
    private var movie: View? = null
    private var movieDone: WebChromeClient.CustomViewCallback? = null
    private var backCallback: Any? = null
    private var lastTold = ""
    private var lastHost = ""
    private var slowSaid: Tab? = null
    /** What page.js last said about windows over the page, for the menu. */
    var windows: List<PageAnswers.Window> = emptyList()
        private set

    override val online: Boolean
        get() = getSystemService(ConnectivityManager::class.java).let { c -> c.getNetworkCapabilities(c.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }

    // ---- Life --------------------------------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as BrowserApp
        talk = Talk(this)
        script = PageScript(this)
        asking = Asking(this)
        screens = Screens(this)
        setContentView(build())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val c = OnBackInvokedCallback { goBack() }
            backCallback = c
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, c)
        }
        if (!isPrivate && app.prefs.history == Prefs.Keep.UNTIL_CLOSED && savedInstanceState == null) app.shelf.forgetAll()
        if (!isPrivate && app.prefs.reopenTabs) {
            val (pages, at) = app.shelf.openTabs()
            for (p in pages) tabs.add(Tab(this).apply { remember(p.url, p.title) })
            current = at
        }
        val asked = if (savedInstanceState == null) address(intent) else null
        if (asked != null) addTab(asked, outside = true) else if (tabs.isEmpty()) addTab("")
        display()
        if (savedInstanceState == null && !isPrivate) asking.oldEngine()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        address(intent)?.let { if (tab.isEmpty) { tab.fromOutside = true; open(it) } else { addTab(it, outside = true); display() } }
    }

    /** Only web addresses and plain words are taken from other apps. */
    private fun address(i: Intent?): String? {
        val words = when (i?.action) {
            Intent.ACTION_VIEW -> return i.dataString?.takeIf { Address.isWeb(it) }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(android.app.SearchManager.QUERY)
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.value ?: t }
            else -> return if (isPrivate) i?.getStringExtra(EXTRA_URL)?.takeIf { Address.isWeb(it) } else null
        } ?: return null
        return target(words)
    }

    /** What to open for typed words, or null when there is nothing to open. */
    fun target(words: String): String? = when (val t = Address.read(words)) {
        is Typed.Go -> t.url.also { if (!words.contains("//")) app.httpsFirst.guess(it) }
        is Typed.Search -> app.prefs.search.url(t.words.take(2000), resources.configuration.locales[0].language)
        is Typed.Refused -> { talk.say(getString(R.string.refused_address)); null }
        Typed.Nothing -> null
    }

    override fun onResume() { super.onResume(); tabs.getOrNull(current)?.web?.onResume() }
    override fun onPause() { tabs.getOrNull(current)?.web?.onPause(); save(); super.onPause() }
    override fun onDestroy() {
        asking.dropAll()
        tabs.forEach { it.end() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) (backCallback as? OnBackInvokedCallback)?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        super.onDestroy()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) talk.windowFocused() }

    /** When the phone runs short, sleeping tabs give their memory back and load again when they are opened. */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) tabs.forEachIndexed { i, t -> if (i != current) t.sleep() } }

    private fun save() {
        if (isPrivate) return
        if (!app.prefs.reopenTabs) { app.shelf.forgetTabs(); return }
        val open = tabs.filter { Address.isWeb(it.shownUrl) }
        app.shelf.saveTabs(open.map { Page(it.shownUrl, it.title, 0) }, open.indexOf(tabs.getOrNull(current)).coerceAtLeast(0))
    }

    // ---- The screen --------------------------------------------------------------------------------------

    private fun build(): View {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Look.BACK); keepClear() }
        addressButton = button("") { screens.address() }.apply { isSingleLine = true; textSize = 16f }
        root.addView(addressButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            // The progress is said in words; a bar that changes all the time would only disturb.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; visibility = View.INVISIBLE
        }
        root.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)))
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tool(label: Int, run: () -> Unit) = button(getString(label), run).apply {
            textSize = 14f; setPadding(dp(2), 0, dp(2), 0)
            bar.addView(this, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        backButton = tool(R.string.back) { goBack() }
        tool(R.string.contents) { screens.contents() }
        tool(R.string.read) { screens.read(false) }
        tabsButton = tool(R.string.tabs) { screens.tabs() }
        tool(R.string.menu) { screens.menu() }
        root.addView(bar)
        return root
    }

    /** Shows the current tab: its page, its notice, or the start screen. */
    fun display() {
        val t = tab
        val n = t.notice
        if (n == null && !t.isEmpty && !t.wake(this)) { display(); return }
        val now = t.notice
        val web = t.web
        val wantedView: View? = when {
            now != null -> null
            t.isEmpty -> startList ?: startScreen()
            else -> web
        }
        if (now != null) {
            if (noticeShown !== now) { content.removeAllViews(); content.addView(noticeScreen(now)); noticeShown = now }
        } else {
            noticeShown = null
            if (wantedView != null && (content.childCount != 1 || content.getChildAt(0) !== wantedView)) {
                content.removeAllViews()
                (wantedView.parent as? ViewGroup)?.removeView(wantedView)
                content.addView(wantedView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            if (t.isEmpty) fillStart()
        }
        tabs.forEachIndexed { i, o -> if (i == current) o.web?.onResume() else o.web?.onPause() }
        // Only a few pages stay awake.
        tabs.filterIndexed { i, o -> i != current && o.web != null }.let { awake -> if (awake.size > 4) awake.take(awake.size - 4).forEach { it.sleep() } }
        changed(t)
    }

    override fun changed(tab: Tab) {
        if (tabs.getOrNull(current) !== tab) return
        val site = SiteName.shown(Address.hostOf(tab.shownUrl))
        addressButton.text = when {
            tab.isEmpty -> getString(R.string.type_address)
            tab.title.isEmpty() || tab.notice != null -> site
            else -> tab.title + getString(R.string.separator) + site
        }
        val what = addressButton.text.toString()
        val spoken = if (tab.isEmpty) what else getString(R.string.address_button, what)
        if (addressButton.contentDescription?.toString() != spoken) addressButton.contentDescription = spoken
        progressBar.visibility = if (tab.loading) View.VISIBLE else View.INVISIBLE
        progressBar.progress = tab.progress
        val count = resources.getQuantityString(R.plurals.tabs_open, tabs.size, tabs.size)
        if (tabsButton.contentDescription?.toString() != count) { tabsButton.contentDescription = count; tabsButton.text = getString(R.string.tabs_short, tabs.size) }
        if (content.childCount == 1 && tab.web != null && content.getChildAt(0) === startList && !tab.isEmpty) display()
        if (tab.loading && slowSaid !== tab) {
            slowSaid = tab
            root.postDelayed({ if (slowSaid === tab && tab.loading && tabs.getOrNull(current) === tab) talk.say(getString(R.string.still_loading)) }, 3500)
        } else if (!tab.loading && slowSaid === tab) slowSaid = null
    }

    private fun startScreen() = ListView(this).apply {
        divider = ColorDrawable(Look.PANEL); dividerHeight = dp(1)
        adapter = RowAdapter(this@BrowserActivity)
        setOnItemClickListener { _, _, i, _ -> (adapter as RowAdapter).rows.getOrNull(i)?.open?.invoke() }
        startList = this
    }
    private fun fillStart() {
        val rows = ArrayList<Row>()
        if (isPrivate) rows.add(Row(getString(R.string.private_title), getString(R.string.private_text), heading = true))
        rows.add(Row(getString(R.string.type_address), getString(R.string.search_with, app.prefs.search.title), getString(R.string.open)) { screens.address() })
        val marks = app.shelf.bookmarks.asReversed().take(20)
        if (marks.isNotEmpty()) rows.add(Row(getString(R.string.bookmarks), heading = true))
        for (p in marks) rows.add(screens.pageRow(p))
        val seen = if (isPrivate) emptyList() else app.shelf.history.filter { p -> marks.none { it.url == p.url } }.take(10)
        if (seen.isNotEmpty()) rows.add(Row(getString(R.string.recent), heading = true))
        for (p in seen) rows.add(screens.pageRow(p))
        (startList?.adapter as? RowAdapter)?.rows = rows
    }

    private fun noticeScreen(n: Notice): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val site = SiteName.shown(Address.hostOf(n.url))
        val title = getString(n.kind.title); val text = getString(n.kind.text, site, n.detail)
        // Title and text are one item, so the reason is heard without searching for it.
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            id = R.id.notice
            isFocusable = true
            contentDescription = title + getString(R.string.sentence_gap) + text
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
            setPadding(dp(16), dp(16), dp(16), dp(16))
            for ((s, size, color) in listOf(Triple(title, 22f, Look.GOLD), Triple(text, 18f, Look.TEXT))) addView(TextView(context).apply {
                this.text = s; textSize = size; setTextColor(color); setPadding(0, 0, 0, dp(12)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
        box.addView(words)
        box.addView(button(getString(R.string.go_back)) { leaveNotice() })
        if (n.canRetry) box.addView(button(getString(R.string.try_again)) { tab.reload(); display() })
        if (n.kind == Notice.Kind.NO_ENGINE) box.addView(button(getString(R.string.engine_open_store)) { asking.openStore() })
        if (n.canGoOn) box.addView(button(getString(if (n.kind == Notice.Kind.PLAIN_ONLY) R.string.open_plain else R.string.open_anyway)) { goOn(n) })
        val scroll = ScrollView(this).apply { addView(box) }
        content.postDelayed({
            if (noticeShown === n && !isDestroyed && !words.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)) talk.say(words.contentDescription.toString())
        }, 300)
        return scroll
    }

    private fun leaveNotice() {
        if (tab.back()) { display(); return }
        val t = tab
        if (t.opener != null || t.fromOutside) goBack() else { tabs[current] = Tab(this); t.end(); display() }
    }
    private fun goOn(n: Notice) {
        val host = Address.hostOf(n.url)
        if (n.kind == Notice.Kind.PLAIN_ONLY) { app.httpsFirst.allowPlain(host); open("http" + n.url.substring(5)) }
        else { app.acceptedNames.add(host); open(n.url) }
    }

    // ---- Tabs and going places ---------------------------------------------------------------------------

    fun addTab(url: String, outside: Boolean = false, from: Tab? = null, front: Boolean = true): Tab {
        val t = Tab(this).apply { fromOutside = outside; opener = from }
        val was = tabs.getOrNull(current)
        tabs.add(if (from != null) tabs.indexOf(from) + 1 else tabs.size, t)
        current = tabs.indexOf(if (front || was == null) t else was)
        if (url.isNotEmpty()) { if (t.wake(this)) t.open(url) }
        return t
    }

    fun open(url: String, from: String = "") {
        val t = tab
        if (t.notice?.kind == Notice.Kind.NO_ENGINE) t.notice = null
        if (t.wake(this)) t.open(url, from)
        display()
    }

    fun select(t: Tab) {
        val i = tabs.indexOf(t); if (i < 0) return
        current = i; windows = emptyList(); display()
        lastTold = t.title
        talk.whenFront { talk.say(join(listOf(t.title.ifEmpty { getString(R.string.empty_tab) }, SiteName.shown(Address.hostOf(t.shownUrl))))) }
    }

    override fun closeTab(tab: Tab) {
        val i = tabs.indexOf(tab); if (i < 0) return
        val was = tabs[current]
        tabs.removeAt(i); tab.end()
        for (o in tabs) if (o.opener === tab) o.opener = null
        if (tabs.isEmpty()) { if (isPrivate) { finish(); return }; tabs.add(Tab(this)) }
        current = if (was !== tab) tabs.indexOf(was) else (tab.opener?.let { tabs.indexOf(it) }?.takeIf { it >= 0 } ?: i.coerceAtMost(tabs.size - 1))
        display()
        if (was === tab) talk.whenFront { talk.say(getString(R.string.tab_closed, this.tab.title.ifEmpty { getString(R.string.empty_tab) })) }
    }

    private fun goBack() {
        if (movie != null) { fullScreen(tab, null, null); return }
        val t = tab
        if (t.back()) { display(); return }
        when {
            t.opener != null -> closeTab(t)
            t.fromOutside -> { closeTab(t); if (!isFinishing) moveTaskToBack(true) }
            !t.isEmpty && !isPrivate -> { tabs[current] = Tab(this); t.end(); display(); talk.say(getString(R.string.start_screen)) }
            isPrivate -> asking.leavePrivate { finish() }
            else -> moveTaskToBack(true)
        }
    }
    @Deprecated("Used by Android 12 and older")
    @SuppressLint("GestureBackNavigation", "MissingSuperCall")
    override fun onBackPressed() = goBack()

    /** Moves the screen reader into the page. [what] runs once this window is in front again. */
    fun intoPage(command: String, argument: JSONObject = JSONObject(), failed: Int = R.string.gone) {
        val web = tab.web ?: return
        talk.whenFront {
            // A focus that stays on a button would win over the one in the page.
            currentReaderFocus(root)?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
            web.requestFocus()
            script.ask(web, command, argument) { if (!PageAnswers.landing(it).ok && failed != 0) talk.say(getString(failed)) }
        }
    }
    private fun currentReaderFocus(v: View): View? {
        if (v.isAccessibilityFocused) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) currentReaderFocus(v.getChildAt(i))?.let { return it }
        return null
    }

    // ---- What the page did -------------------------------------------------------------------------------

    override fun arrived(tab: Tab, soft: Boolean) {
        val here = tabs.getOrNull(current) === tab
        if (!isPrivate && tab.httpError == 0 && app.prefs.history != Prefs.Keep.NO) app.shelf.visited(tab.url, tab.title)
        if (!here) return
        if (!soft && googleRefused(tab.url)) { asking.googleRefused(tab); return }
        if (soft && !tab.softNews(lastTold)) { if (tab.goingBack) toLink(tab) { tab.takeGoingBack() }; return }
        if (tab.goingBack) { toLink(tab) { ok -> tab.takeGoingBack(); lookAt(tab, quiet = ok || tab.landedBack) }; return }
        lookAt(tab, quiet = tab.landedBack)
        tab.landedBack = false
    }

    /** Asks the page what is on it, and says so unless the screen reader is already reading the link we came back to. */
    private fun lookAt(tab: Tab, quiet: Boolean) {
        val url = tab.url
        fun tell(s: PageAnswers.Summary?) {
            if (tabs.getOrNull(current) !== tab || tab.url != url) return
            windows = s?.windows.orEmpty()
            lastTold = tab.title
            if (quiet) lastHost = SiteName.owner(Address.hostOf(url)) else talk.say(pageWords(tab, s))
        }
        val go = { script.ask(tab.web, "summary") { tell(PageAnswers.summary(it)) } }
        if (app.prefs.guessNames) script.ask(tab.web, "names", script.nameWords()) { go() } else go()
    }

    override fun backSoon(tab: Tab) {
        if (tabs.getOrNull(current) === tab) toLink(tab) { ok -> if (ok) { tab.landedBack = true; tab.takeGoingBack() } }
    }

    /** Puts the focus on the link that was opened before. Nothing moves when it is too late for that. */
    private fun toLink(tab: Tab, done: (Boolean) -> Unit) {
        val links = tab.backLinks ?: tab.path.backOn(tab.url).also { tab.backLinks = it }
        if (links.isEmpty() || !tab.backIsFresh) { done(false); return }
        tab.web?.requestFocus()
        script.ask(tab.web, "back", JSONObject().put("urls", JSONArray(links))) { done(PageAnswers.landing(it).ok) }
    }
    /** Google does not let people sign in inside an engine like this one. That is Google's decision, so we say it and offer another browser. */
    private fun googleRefused(u: String) = Address.hostOf(u) == "accounts.google.com" && (u.contains("disallowed_useragent") || u.contains("/rejected") || u.contains("/oauth/error"))

    /** The sentence after loading. Warnings always come first, whatever the person chose to hear. */
    private fun pageWords(tab: Tab, s: PageAnswers.Summary?): String {
        val host = Address.hostOf(tab.url); val out = ArrayList<String>()
        if (Address.isPlain(tab.url) && !Address.isLocal(host)) {
            if (s?.password == true) out.add(getString(R.string.plain_password))
            else if (tab.plainNoted != host) out.add(getString(R.string.plain_page))
            tab.plainNoted = host
        }
        if (tab.httpError >= 400) out.add(getString(when (tab.httpError) { 404, 410 -> R.string.http_gone; 401, 403 -> R.string.http_denied; in 500..599 -> R.string.http_server; else -> R.string.http_other }, tab.httpError))
        out.add(tab.title.ifEmpty { getString(R.string.no_title) })
        val site = SiteName.shown(host)
        // A new site is always named: it is how one hears that a link led somewhere else.
        if (SiteName.owner(host) != lastHost || app.prefs.tell == Prefs.Tell.FULL) out.add(site)
        lastHost = SiteName.owner(host)
        if (s != null) {
            if (app.prefs.tell != Prefs.Tell.SHORT) {
                val r = resources
                if (s.headings > 0) out.add(r.getQuantityString(R.plurals.headings, s.headings, s.headings))
                if (s.links > 0 && app.prefs.tell == Prefs.Tell.FULL) out.add(r.getQuantityString(R.plurals.links, s.links, s.links))
                if (s.fields > 0) out.add(r.getQuantityString(R.plurals.fields, s.fields, s.fields))
            }
            s.windows.firstOrNull()?.let { out.add(if (it.cookies) getString(R.string.window_cookies) else getString(R.string.window_over, it.name)) }
        }
        return join(out)
    }
    fun join(l: List<String>) = l.filter { it.isNotEmpty() }.joinToString(getString(R.string.separator))

    override fun showNotice(tab: Tab, notice: Notice) { if (tabs.getOrNull(current) === tab) display() }

    override fun newTabFor(tab: Tab, wanted: Boolean, message: Message): Boolean {
        if (!wanted) { talk.say(getString(R.string.popup_stopped)); return false }
        val t = addTab("", from = tab)
        t.awaited = true
        if (!t.wake(this)) return false
        (message.obj as? WebView.WebViewTransport)?.webView = t.web
        message.sendToTarget()
        display()
        talk.say(getString(R.string.opened_new_tab))
        return true
    }

    override fun fullScreen(tab: Tab, view: View?, done: WebChromeClient.CustomViewCallback?) {
        val old = movie
        if (old != null) { (window.decorView as ViewGroup).removeView(old); movie = null; movieDone?.onCustomViewHidden(); movieDone = null }
        if (view != null) {
            movie = view; movieDone = done
            (window.decorView as ViewGroup).addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        root.visibility = if (view != null) View.INVISIBLE else View.VISIBLE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (view != null) it.hide(WindowInsets.Type.systemBars()) else it.show(WindowInsets.Type.systemBars())
        }
    }

    override fun openOutside(tab: Tab, url: String) = asking.openOutside(tab, url)
    override fun download(tab: Tab, url: String, agent: String?, disposition: String?, mime: String?, size: Long) = asking.download(tab, url, agent, disposition, mime, size)
    override fun jsAsk(tab: Tab, site: String, text: String, kind: JsKind, initial: String, answer: (Boolean, String?) -> Unit) = asking.js(tab, site, text, kind, initial, answer)
    override fun askPermission(tab: Tab, request: PermissionRequest) = asking.permission(tab, request)
    override fun forgetPermission(request: PermissionRequest) = asking.permissionGone(request)
    override fun askPlace(tab: Tab, origin: String, answer: GeolocationPermissions.Callback) = asking.place(tab, origin, answer)
    override fun chooseFile(tab: Tab, answer: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams) = asking.file(answer, params)
    override fun signIn(tab: Tab, handler: HttpAuthHandler, host: String, realm: String) = asking.signIn(handler, host, realm)
    override fun askSendAgain(tab: Tab, yes: Message, no: Message) = asking.sendAgain(yes, no)

    @Deprecated("Kept because the app uses no library")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) { super.onActivityResult(requestCode, resultCode, data); asking.result(requestCode, resultCode, data) }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { super.onRequestPermissionsResult(requestCode, permissions, grantResults); asking.permissionResult(requestCode, grantResults) }

    // ---- Keyboard ----------------------------------------------------------------------------------------

    /** The keys that browsers on computers use. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            val run: (() -> Unit)? = if (e.isCtrlPressed && !e.isAltPressed) when (e.keyCode) {
                KeyEvent.KEYCODE_L -> { { screens.address() } }
                KeyEvent.KEYCODE_T -> { { addTab(""); display(); talk.say(getString(R.string.new_tab)) } }
                KeyEvent.KEYCODE_W -> { { closeTab(tab) } }
                KeyEvent.KEYCODE_R -> { { tab.reload(); display() } }
                KeyEvent.KEYCODE_F -> { { screens.find() } }
                KeyEvent.KEYCODE_D -> { { screens.toggleMark() } }
                KeyEvent.KEYCODE_H -> { { screens.history() } }
                KeyEvent.KEYCODE_TAB -> { { if (tabs.size > 1) select(tabs[(current + (if (e.isShiftPressed) tabs.size - 1 else 1)) % tabs.size]) } }
                else -> null
            } else if (e.isAltPressed) when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { { goBack() } }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { { tab.forward(); display() } }
                else -> null
            } else null
            if (run != null) { run(); return true }
        }
        return super.dispatchKeyEvent(e)
    }

    fun confirm(title: String, text: String, yes: String, run: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton(yes) { _, _ -> run() }.setNegativeButton(R.string.cancel, null).show()
    }

    companion object { const val EXTRA_URL = "com.kapamilya.serena.browser.URL" }
}

/** Private tabs. See BrowserApp for how their traces are kept apart and removed. */
class PrivateActivity : BrowserActivity() {
    override val isPrivate = true
    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            try {
                android.webkit.CookieManager.getInstance().removeAllCookies(null)
                android.webkit.WebStorage.getInstance().deleteAllData()
            } catch (_: Exception) { /* the folder goes anyway */ }
            app.emptyPrivate()
            // Ends the process with everything it still holds in memory.
            if (app.isPrivate) android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}
