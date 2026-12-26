package com.kapamilya.serena.browser

import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import com.kapamilya.serena.browser.core.Shelf
import com.kapamilya.serena.browser.ui.RowView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.time.Duration

/** Drives the real screen by names and actions, as a screen reader does. The engine itself is a stand-in here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w400dp-h900dp")
class ScreenTest {
    private lateinit var control: ActivityController<BrowserActivity>
    private val a: BrowserActivity get() = control.get()
    private val app: BrowserApp get() = RuntimeEnvironment.getApplication() as BrowserApp
    private val web: WebView get() = a.tab.web!!
    private val client: WebViewClient get() = shadowOf(web).webViewClient
    private val chrome get() = shadowOf(web).webChromeClient

    @Before fun setUp() {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).apply { setEnabled(true); setTouchExplorationEnabled(true) }
        network(true)
        control = Robolectric.buildActivity(BrowserActivity::class.java)
    }
    private fun network(on: Boolean) {
        val c = app.getSystemService(ConnectivityManager::class.java)
        val n = ShadowNetworkCapabilities.newInstance(); if (on) shadowOf(n).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) else shadowOf(n).removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(c).setNetworkCapabilities(c.activeNetwork, n)
    }

    // ---- Tools -------------------------------------------------------------------------------------------

    private fun start(intent: Intent? = null) {
        control = if (intent == null) Robolectric.buildActivity(BrowserActivity::class.java) else Robolectric.buildActivity(BrowserActivity::class.java, intent)
        control.setup().windowFocusChanged(true); idle()
    }
    private fun idle(ms: Long = 400) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun <T : View> all(type: Class<T>, v: View): List<T> {
        val out = ArrayList<T>()
        if (v.visibility != View.VISIBLE) return out
        if (type.isInstance(v)) out.add(type.cast(v)!!)
        if (v is ViewGroup) for (i in 0 until v.childCount) out.addAll(all(type, v.getChildAt(i)))
        return out
    }
    private val top: View get() = dialog()?.window?.decorView ?: a.window.decorView
    private fun dialog(): Dialog? = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }
    private fun alert() = dialog() as? AlertDialog ?: throw AssertionError("no question, but ${dialog()}")
    private fun alertText() = shadowOf(alert()).let { "${it.title}\n${it.message}" }
    private fun layOut(v: View) { v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(9000, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1080, 9000) }
    private fun rows(): List<RowView> { layOut(top); return all(RowView::class.java, top) }
    private fun names() = rows().map { it.contentDescription.toString() }
    private fun row(start: String) = rows().firstOrNull { it.contentDescription.toString() == start } ?: rows().firstOrNull { it.contentDescription.toString().startsWith(start) } ?: throw AssertionError("no row $start in ${names()}")
    private fun tap(start: String) {
        val v = row(start); val list = v.parent as android.widget.ListView; val i = list.getPositionForView(v)
        assertTrue(list.performItemClick(v, i, i.toLong())); idle()
        control.windowFocusChanged(true); idle()
    }
    private fun node(v: View): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain(v).also { v.onInitializeAccessibilityNodeInfo(it) }
    private fun buttons(v: View = top) = all(Button::class.java, v)
    private fun press(label: String) { val b = buttons().firstOrNull { it.text.toString() == label || it.contentDescription?.toString() == label } ?: throw AssertionError("no button $label in ${buttons().map { it.text }}"); b.performClick(); idle() }
    private fun yes() { alert().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle() }
    private fun no() { alert().getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); idle() }
    private fun notice(): String = a.findViewById<View>(R.id.notice)?.contentDescription?.toString().orEmpty()

    private class Ask(val url: String, val main: Boolean = true, val redirect: Boolean = false, val gesture: Boolean = true) : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = main
        override fun isRedirect() = redirect
        override fun hasGesture() = gesture
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    /** The page answers what page.js would. */
    private fun answer(command: String, json: String) {
        val s = shadowOf(web); val js = s.lastEvaluatedJavascript ?: throw AssertionError("nothing was asked")
        assertTrue("asked ${js.takeLast(80)} and not $command", js.takeLast(3000).contains(")(\"$command\","))
        s.lastEvaluatedJavascriptCallback!!.onReceiveValue(JSONObject.quote(json)); idle()
    }
    private fun load(url: String, title: String = "題", summary: String = """{"h":3,"a":9,"f":1,"windows":[]}""") {
        client.onPageStarted(web, url, null); chrome.onReceivedTitle(web, title); client.doUpdateVisitedHistory(web, url, false); client.onPageFinished(web, url)
        idle(700)
        answer("names", """{"n":0}"""); answer("summary", summary); idle(1000)
    }
    private fun open(url: String) { a.open(url); idle() }
    private fun history() = Shelf(File(app.filesDir, "shelf")).also { idle(50); Thread.sleep(150) }.let { Shelf(File(app.filesDir, "shelf")).history.map { p -> p.url } }

    // ---- Starting and going ------------------------------------------------------------------------------

    @Test fun `starts with something to do and no page`() {
        start()
        assertTrue(names().first().startsWith("アドレスか、調べたい言葉を入れる"))
        assertEquals(listOf("戻る", "中身", "読む", "開いているタブ 1", "メニュー"), buttons().takeLast(5).map { (it.contentDescription ?: it.text).toString() })
        for (b in buttons()) assertTrue(b.text.isNotEmpty() || !b.contentDescription.isNullOrEmpty())
        assertNull(a.tab.web)
    }

    @Test fun `typed words and addresses go where they should`() {
        start(); tap("アドレスか")
        all(EditText::class.java, top).single().setText("example.com"); press("開く")
        assertNull(dialog()); assertEquals("https://example.com", shadowOf(web).lastLoadedUrl)
        a.dispatchKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_L, 0, android.view.KeyEvent.META_CTRL_ON)); idle()
        all(EditText::class.java, top).single().setText("大垣 天気"); press("開く")
        assertTrue(shadowOf(web).lastLoadedUrl.startsWith("https://www.google.com/search?q=%E5%A4%A7"))
        assertEquals("the same tab", 1, a.tabs.size)
    }

    @Test fun `the engine is set up safely`() {
        start(); open("https://a.example/")
        val s = web.settings
        assertTrue(s.javaScriptEnabled); assertFalse(s.allowFileAccess); assertFalse(s.allowContentAccess); assertTrue(s.mediaPlaybackRequiresUserGesture)
        assertEquals(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW, s.mixedContentMode)
        assertNull("no way in for a page", shadowOf(web).getJavascriptInterface("android"))
    }

    @Test fun `tells the title and counts, and keeps the page in the history`() {
        start(); open("https://a.example/"); load("https://a.example/", "天気")
        assertEquals("天気、a.example。アドレスを入れる", buttons()[0].contentDescription.toString())
        assertEquals(listOf("https://a.example/"), history())
        assertTrue(a.app.shelf.history.single().title == "天気")
    }

    @Test fun `another app can open a page and nothing else`() {
        start(Intent(Intent.ACTION_VIEW, Uri.parse("https://b.example/x"))); assertEquals("https://b.example/x", shadowOf(web).lastLoadedUrl)
        start(Intent(Intent.ACTION_VIEW, Uri.parse("file:///data/data/x"))); assertTrue(a.tabs.none { it.shownUrl.startsWith("file") })
        start(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "見て https://c.example/y")); assertEquals("https://c.example/y", shadowOf(web).lastLoadedUrl)
    }

    // ---- Safety ------------------------------------------------------------------------------------------

    @Test fun `a plain link is opened encrypted, and without encryption only after a yes`() {
        start(); open("https://a.example/"); load("https://a.example/")
        assertTrue(client.shouldOverrideUrlLoading(web, Ask("http://old.example/x")))
        assertEquals("https://old.example/x", shadowOf(web).lastLoadedUrl)
        a.tab.loadFailed("https://old.example/x", WebViewClient.ERROR_CONNECT, ""); idle()
        assertTrue(notice(), notice().contains("old.example") && notice().contains("暗号化"))
        press("暗号化なしで開く"); assertEquals("http://old.example/x", shadowOf(web).lastLoadedUrl)
    }

    @Test fun `a wrong certificate is never let through`() {
        start(); open("https://bank.example/")
        val h = Shadow.newInstanceOf(SslErrorHandler::class.java)
        client.onReceivedSslError(web, h, SslError(SslError.SSL_IDMISMATCH, SslCertificate("a", "b", "2026/01/01", "2027/01/01"), "https://bank.example/")); idle()
        assertTrue(shadowOf(h).wasCancelCalled()); assertFalse(shadowOf(h).wasProceedCalled())
        assertTrue(notice(), notice().startsWith("止めました。本物のサイトだと確かめられません") && notice().contains("bank.example"))
        assertEquals("no way around it", listOf("戻る"), buttons().map { it.text.toString() }.filter { it in setOf("戻る", "それでも開く", "暗号化なしで開く") }.distinct())
        press("戻る"); assertEquals("", notice()); assertTrue(a.tab.isEmpty)
    }

    @Test fun `a picture with a wrong certificate does not stop the page`() {
        start(); open("https://a.example"); client.onPageStarted(web, "https://a.example/", null)
        val h = Shadow.newInstanceOf(SslErrorHandler::class.java)
        client.onReceivedSslError(web, h, SslError(SslError.SSL_EXPIRED, SslCertificate("a", "b", "2026/01/01", "2027/01/01"), "https://cdn.example/p.png")); idle()
        assertTrue(shadowOf(h).wasCancelCalled()); assertEquals("", notice())
    }

    @Test fun `a borrowed name is stopped, and opened only on purpose`() {
        start(); open("https://a.example/"); load("https://a.example/")
        val u = "https://google.com.sign-in.example.net/x"
        assertTrue(client.shouldOverrideUrlLoading(web, Ask(u))); idle()
        assertTrue(notice(), notice().contains("google.com") && notice().contains("example.net"))
        press("それでも開く"); assertEquals(u, shadowOf(web).lastLoadedUrl); assertEquals("", notice())
        assertFalse(client.shouldOverrideUrlLoading(web, Ask(u)))
    }

    @Test fun `a page that fails says why and can be tried again`() {
        start(); open("https://a.example/")
        a.tab.loadFailed("https://a.example/", WebViewClient.ERROR_REDIRECT_LOOP, "")
        client.onPageStarted(web, "https://a.example/", null); client.onPageFinished(web, "https://a.example/"); idle(900)
        assertTrue(notice().isNotEmpty())
        press("もう一度試す"); assertEquals("", notice())
    }

    @Test fun `without a network it says so`() {
        network(false); start(); open("https://a.example/")
        a.tab.loadFailed("https://a.example/", WebViewClient.ERROR_HOST_LOOKUP, ""); idle()
        assertTrue(notice(), notice().startsWith("インターネットにつながっていません"))
    }

    @Test fun `a typed old site can be opened plain, a wrong certificate on it cannot`() {
        start(); open(a.target("old.example")!!)
        a.tab.loadFailed("https://old.example/", WebViewClient.ERROR_CONNECT, ""); idle()
        press("暗号化なしで開く"); assertEquals("http://old.example/", shadowOf(web).lastLoadedUrl)
        start(); open(a.target("bank.example")!!)
        client.onReceivedSslError(web, Shadow.newInstanceOf(SslErrorHandler::class.java), SslError(SslError.SSL_UNTRUSTED, SslCertificate("a", "b", "2026/01/01", "2027/01/01"), "https://bank.example/")); idle()
        assertTrue(notice(), notice().startsWith("止めました")); assertTrue(buttons().none { it.text.toString() == "暗号化なしで開く" })
    }

    @Test fun `a page that never answers is not waited for in silence`() {
        start(); open("https://a.example/"); load("https://a.example/")
        press("読む"); idle(11_000); assertNull(dialog())
    }

    @Test fun `the focus is not moved when a page has loaded`() {
        start(); open("https://a.example/")
        load("https://a.example/")
        assertTrue("only questions about the page, no jump", !shadowOf(web).lastEvaluatedJavascript.takeLast(60).contains("jump") && !web.isFocused)
    }

    @Test fun `a crashed page does not take the browser with it`() {
        start(); open("https://a.example/"); load("https://a.example/")
        a.tab.crashed(); idle()
        assertNull(a.tab.web); assertTrue(notice().contains("a.example"))
        press("もう一度試す"); assertEquals("https://a.example/", shadowOf(web).lastLoadedUrl)
    }

    @Test fun `windows that open by themselves are stopped`() {
        start(); open("https://a.example/")
        assertFalse(chrome.onCreateWindow(web, false, false, android.os.Message())); assertEquals(1, a.tabs.size)
    }

    // ---- Questions ---------------------------------------------------------------------------------------

    private class Wish(private vararg val what: String) : PermissionRequest() {
        var given: List<String>? = null; var denied = false
        override fun getOrigin(): Uri = Uri.parse("https://call.example/")
        override fun getResources(): Array<String> = arrayOf(*what)
        override fun grant(r: Array<String>) { given = r.toList() }
        override fun deny() { denied = true }
    }

    @Test fun `the microphone needs a yes for the site and one from Android`() {
        start(); open("https://call.example/")
        val r = Wish(PermissionRequest.RESOURCE_AUDIO_CAPTURE, PermissionRequest.RESOURCE_MIDI_SYSEX)
        chrome.onPermissionRequest(r); idle()
        assertTrue(alertText(), alertText().contains("call.example") && alertText().contains("マイク"))
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO); yes()
        assertEquals("only what was asked in words", listOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE), r.given)
        val s = Wish(PermissionRequest.RESOURCE_VIDEO_CAPTURE); chrome.onPermissionRequest(s); idle(); dialog()!!.dismiss(); idle()
        assertTrue("closing the question is a no", s.denied && s.given == null)
        val m = Wish(PermissionRequest.RESOURCE_MIDI_SYSEX); chrome.onPermissionRequest(m); assertTrue(m.denied); assertNull(dialog())
    }

    @Test fun `the place is not given without a yes and never remembered`() {
        start(); open("https://map.example/")
        val got = ArrayList<Pair<Boolean, Boolean>>()
        val c = GeolocationPermissions.Callback { _, allow, keep -> got.add(allow to keep) }
        chrome.onGeolocationPermissionsShowPrompt("https://map.example/", c); idle(); no()
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
        chrome.onGeolocationPermissionsShowPrompt("https://map.example/", c); idle(); yes()
        assertEquals(listOf(false to false, true to false), got)
    }

    @Test fun `a page's question is answered as the person says, and can be silenced`() {
        start(); open("https://a.example/")
        val got = ArrayList<Boolean>()
        fun ask() { a.tab.messages++; a.jsAsk(a.tab, "a.example", "消しますか", JsKind.CONFIRM, "") { yes, _ -> got.add(yes) }; idle() }
        ask(); assertTrue(alertText().contains("a.example") && alertText().contains("消しますか")); no()
        ask(); yes()
        ask(); assertFalse(a.tab.silenced); alert().getButton(AlertDialog.BUTTON_NEUTRAL).performClick(); idle()
        assertTrue(a.tab.silenced); assertEquals(listOf(false, true, false), got)
    }

    @Test fun `a download is asked first, with a warning for apps`() {
        start(); open("https://a.example/"); load("https://a.example/")
        a.download(a.tab, "https://a.example/get.apk", "ua", null, "application/vnd.android.package-archive", 5_000_000); idle()
        assertTrue(alertText(), alertText().contains("get.apk") && alertText().contains("これはアプリです") && alertText().contains("a.example")); no()
        val m = shadowOf(a.getSystemService(DownloadManager::class.java)); assertEquals(0, m.requestCount)
        a.download(a.tab, "https://a.example/本.pdf", "ua", null, "application/pdf", 0); idle(); yes()
        assertEquals(1, m.requestCount)
    }

    @Test fun `a link to another app asks, and only fills in a call`() {
        start(); open("https://a.example/")
        assertTrue(client.shouldOverrideUrlLoading(web, Ask("tel:0584123456"))); idle()
        assertTrue(alertText().contains("0584123456")); assertNull(shadowOf(a).peekNextStartedActivity()); yes()
        val i = shadowOf(a).nextStartedActivity; assertEquals(Intent.ACTION_DIAL, i.action)
        client.shouldOverrideUrlLoading(web, Ask("intent://x#Intent;scheme=zz;component=com.kapamilya.serena.browser/.PrivateActivity;end")); idle(); yes()
        val j = shadowOf(a).nextStartedActivity; assertNull("a page never names a part of an app", j?.component)
        client.shouldOverrideUrlLoading(web, Ask("file:///data/x")); idle(); assertNull(dialog())
    }

    // ---- Contents, reading, finding ----------------------------------------------------------------------

    private fun contents(items: String, windows: String = "[]") {
        press("中身"); answer("names", """{"n":0}"""); answer("collect", """{"items":$items,"whole":true}"""); answer("windows", """{"windows":$windows}""")
    }

    @Test fun `the contents list opens links and only goes to buttons`() {
        start(); open("https://a.example/"); load("https://a.example/")
        contents("""[{"k":"h","v":"1","n":"題","r":0},{"k":"a","n":"外","u":"https://b.example/","r":1},{"k":"b","n":"購入する","r":2},{"k":"f","v":"password","n":"","s":["required"],"r":3}]""", """[{"r":0,"n":"同意","c":true}]""")
        assertEquals(listOf("クッキーについての窓が、ページの上に出ています、同意", "本文へ飛ぶ", "このページの中で言葉を探す", "見出し 1、題", "リンク 1", "入力欄 1", "ボタン 1"), names())
        tap("ボタン 1"); assertEquals(listOf("購入する"), names())
        assertEquals("そこへ飛ぶ", node(row("購入する")).actionList.first { it.id == AccessibilityNodeInfo.ACTION_CLICK }.label)
        tap("購入する"); assertNull(dialog()); answer("jump", """{"ok":true,"n":"購入する"}""")
        contents("""[{"k":"a","n":"外","u":"https://b.example/","r":1}]"""); tap("リンク 1")
        assertEquals("外、b.example へ行きます", names().single())
        assertTrue(node(row("外")).actionList.mapNotNull { it.label?.toString() }.containsAll(listOf("ページの中の、その場所へ飛ぶ", "新しいタブで開く", "アドレスをコピーする")))
        tap("外"); assertEquals("https://b.example/", shadowOf(web).lastLoadedUrl)
    }

    @Test fun `everything a row can do is reachable without a long press`() {
        start(); open("https://a.example/"); load("https://a.example/")
        contents("""[{"k":"a","n":"外","u":"https://b.example/","r":1}]"""); tap("リンク 1")
        press("行ごとの操作を選べるようにする"); tap("外")
        val s = shadowOf(alert()); assertEquals("開く", s.items[0].toString()); assertTrue(s.items.map { it.toString() }.contains("共有する"))
    }

    @Test fun `reads a page as a list`() {
        start(); open("https://a.example/"); load("https://a.example/")
        press("読む"); answer("read", """{"title":"記事","lang":"ja","article":true,"whole":true,"blocks":[{"k":"h","v":"2","t":"章"},{"k":"p","t":"文です。","l":[{"t":"続き","u":"https://a.example/2"}]}]}""")
        assertEquals(listOf("章", "文です。、リンク 1"), names()); assertTrue(node(row("章")).isHeading)
        tap("文です"); assertEquals("https://a.example/2", shadowOf(web).lastLoadedUrl)
    }

    private fun pressBack() {
        start(); open("https://a.example/"); load("https://a.example/")
        assertFalse(client.shouldOverrideUrlLoading(web, Ask("https://a.example/2"))); load("https://a.example/2", "二")
        shadowOf(web).pushEntryToHistory("https://a.example/"); shadowOf(web).pushEntryToHistory("https://a.example/2")
        press("戻る")
        client.onPageStarted(web, "https://a.example/", null); chrome.onReceivedTitle(web, "題")
    }
    private fun lastAsked() = shadowOf(web).lastEvaluatedJavascript.takeLast(200).replace("\\/", "/")

    @Test fun `going back returns to the link at once, before the page has finished`() {
        pressBack(); client.onPageCommitVisible(web, "https://a.example/"); idle(150)
        assertTrue(lastAsked().contains("https://a.example/2")); answer("back", """{"ok":true}""")
        client.onPageFinished(web, "https://a.example/"); idle(500)
        answer("names", """{"n":0}"""); answer("summary", """{"h":1}"""); idle(1000)
        assertTrue("the focus is moved once only", lastAsked().contains("summary"))
    }

    @Test fun `a link that comes late is looked for once more`() {
        pressBack(); client.onPageCommitVisible(web, "https://a.example/"); idle(150); answer("back", """{"ok":false}""")
        client.onPageFinished(web, "https://a.example/"); idle(200)
        assertTrue(lastAsked().contains("https://a.example/2")); answer("back", """{"ok":true}"""); answer("names", """{"n":0}"""); answer("summary", """{"h":1}""")
    }

    @Test fun `after a slow way back the focus stays where the person is`() {
        pressBack(); idle(5000); client.onPageCommitVisible(web, "https://a.example/"); client.onPageFinished(web, "https://a.example/"); idle(300)
        answer("names", """{"n":0}""")
    }

    // ---- Tabs, bookmarks, settings -----------------------------------------------------------------------

    @Test fun `tabs can be listed and closed`() {
        start(); open("https://a.example/"); load("https://a.example/", "一")
        a.addTab("https://b.example/"); a.display(); idle()
        press("開いているタブ 2"); assertEquals(2, names().size); assertTrue(names()[1].contains("今のタブ"))
        val close = node(row("一")).actionList.first { it.label == "このタブを閉じる" }
        assertTrue(row("一").performAccessibilityAction(close.id, null)); idle()
        assertEquals(1, a.tabs.size); assertEquals(1, names().size)
    }

    @Test fun `tabs come back after a restart`() {
        start(); open("https://a.example/"); load("https://a.example/", "一"); control.pause(); idle(); Thread.sleep(200)
        start(); assertEquals("https://a.example/", a.tab.shownUrl)
    }

    @Test fun `a bookmark can be added, used and removed`() {
        start(); open("https://a.example/"); load("https://a.example/", "天気")
        press("メニュー"); tap("このページをブックマークに入れる"); assertTrue(app.shelf.isMarked("https://a.example/"))
        press("メニュー"); tap("ブックマーク"); assertEquals(listOf("天気、a.example"), names())
        val r = node(row("天気")).actionList.first { it.label == "ブックマークから消す" }
        row("天気").performAccessibilityAction(r.id, null); idle(); yes(); assertFalse(app.shelf.isMarked("https://a.example/"))
    }

    @Test fun `a setting is a switch that says its state`() {
        start(); press("メニュー"); tap("設定")
        val r = row("広告を省く"); val n = node(r); assertTrue(n.isCheckable && n.isChecked); assertEquals(android.widget.Switch::class.java.name, n.className)
        tap("広告を省く"); assertFalse(app.prefs.blockAds); assertFalse(node(row("広告を省く")).isChecked)
    }

    @Test fun `history can be switched off`() {
        app.prefs.history = Prefs.Keep.NO
        start(); open("https://a.example/"); load("https://a.example/"); assertEquals(0, app.shelf.history.size)
    }

    @Test fun `private tabs leave nothing in the history`() {
        val c = Robolectric.buildActivity(PrivateActivity::class.java, Intent().putExtra(BrowserActivity.EXTRA_URL, "https://p.example/")).setup().windowFocusChanged(true); idle()
        val p = c.get(); val w = p.tab.web!!; val cl = shadowOf(w).webViewClient
        cl.onPageStarted(w, "https://p.example/", null); cl.onPageFinished(w, "https://p.example/"); idle(700)
        assertEquals(0, app.shelf.history.size); c.pause(); idle(); Thread.sleep(150)
        assertEquals(0, Shelf(File(app.filesDir, "shelf")).openTabs().first.size)
    }

    @Test fun `every screen speaks each language`() {
        val base = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) })
        for (l in listOf("ja", "fil", "ceb", "es")) {
            val c: Context = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(l)) })
            assertNotEquals(l, base.getString(R.string.n_danger), c.getString(R.string.n_danger))
            assertEquals(l, base.resources.getStringArray(R.array.icon_words).map { it.substringBefore('=') }, c.resources.getStringArray(R.array.icon_words).map { it.substringBefore('=') })
            for (k in Notice.Kind.entries) assertTrue(c.getString(k.text, "SITE", "OTHER").length > 20)
            for (n in listOf(1, 2, 100)) c.resources.getQuantityString(R.plurals.links, n, n)
        }
        val tl = app.createConfigurationContext(android.content.res.Configuration().apply { setLocale(java.util.Locale.forLanguageTag("fil")) }).getString(R.string.no_bookmarks)
        val ceb = app.createConfigurationContext(android.content.res.Configuration().apply { setLocale(java.util.Locale.forLanguageTag("ceb")) }).getString(R.string.no_bookmarks)
        assertNotEquals(tl, ceb)
    }
}
