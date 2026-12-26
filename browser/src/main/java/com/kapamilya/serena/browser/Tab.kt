package com.kapamilya.serena.browser

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.kapamilya.serena.browser.core.Address
import com.kapamilya.serena.browser.core.ReturnPath
import com.kapamilya.serena.browser.core.SiteName
import java.io.ByteArrayInputStream

/** What a tab needs from the screen. */
interface TabHost {
    val app: BrowserApp
    val online: Boolean
    fun changed(tab: Tab)
    /** A new page is there. [soft]: the page changed itself without loading. */
    fun arrived(tab: Tab, soft: Boolean)
    /** After going back: the page can be seen, though it may still be loading. */
    fun backSoon(tab: Tab)
    fun showNotice(tab: Tab, notice: Notice)
    fun openOutside(tab: Tab, url: String)
    fun newTabFor(tab: Tab, wanted: Boolean, message: Message): Boolean
    fun closeTab(tab: Tab)
    fun download(tab: Tab, url: String, agent: String?, disposition: String?, mime: String?, size: Long)
    fun jsAsk(tab: Tab, site: String, text: String, kind: JsKind, initial: String, answer: (Boolean, String?) -> Unit)
    fun askPermission(tab: Tab, request: PermissionRequest)
    fun forgetPermission(request: PermissionRequest)
    fun askPlace(tab: Tab, origin: String, answer: GeolocationPermissions.Callback)
    fun chooseFile(tab: Tab, answer: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    fun signIn(tab: Tab, handler: HttpAuthHandler, host: String, realm: String)
    fun askSendAgain(tab: Tab, yes: Message, no: Message)
    fun fullScreen(tab: Tab, view: View?, done: WebChromeClient.CustomViewCallback?)
}
enum class JsKind { ALERT, CONFIRM, PROMPT, LEAVE }

/** One open page with its own engine view. A tab in the background can lose the view and get it back later. */
class Tab(private val host: TabHost) {
    var web: WebView? = null
        private set
    var url = ""
        private set
    var title = ""
        private set
    var notice: Notice? = null
    var loading = false
        private set
    var progress = 0
        private set
    /** Answer code of the server for the open page, when it was an error. */
    var httpError = 0
        private set
    /** The tab this one was opened from, to go back to. */
    var opener: Tab? = null
    /** Another app sent us here, so going back leads there. */
    var fromOutside = false
    /** Pages can open messages again and again; after some, the person can shut them up. */
    var messages = 0
    var silenced = false
    var plainNoted = ""
    /** Opened by a page that will say itself what goes in here. */
    var awaited = false
    val path = ReturnPath()

    /** Read by the engine's own threads. */
    @Volatile var pageHost = ""
        private set
    @Volatile private var adsOff = false

    /** Not the view's own queue, which stands still while a tab is in the background. */
    private val main = Handler(Looper.getMainLooper())
    private var saved: Bundle? = null
    private var restoreUrl = ""
    private var wanted = ""
    private var startedUrl = ""
    private var failedAt = 0L
    var goingBack = false
        private set
    private var backAt = 0L
    /** Links to look for after going back; null once they were looked up in [path]. */
    var backLinks: List<String>? = null
    /** The focus is on the link again, so the page needs no words of its own. */
    var landedBack = false
    private var told = false
    private var turn = 0

    val isEmpty get() = url.isEmpty() && wanted.isEmpty() && restoreUrl.isEmpty() && notice == null && !awaited
    val shownUrl get() = notice?.url?.takeIf { it.isNotEmpty() } ?: url.ifEmpty { wanted.ifEmpty { restoreUrl } }

    fun remember(u: String, t: String) { restoreUrl = u; url = ""; title = t }

    /** Makes the engine view if there is none. False when the phone has no working engine. */
    fun wake(context: Context): Boolean {
        if (web != null) return true
        val w = try { WebView(context) } catch (_: Exception) {
            // No WebView, one that is being updated right now, or a broken one.
            notice = Notice(Notice.Kind.NO_ENGINE, restoreUrl); return false
        }
        web = w
        setUp(w)
        val b = saved
        if (b != null && w.restoreState(b) != null) { saved = null; return true }
        if (restoreUrl.isNotEmpty()) { val u = restoreUrl; restoreUrl = ""; open(u) }
        return true
    }

    fun sleep() {
        val w = web ?: return
        if (url.isNotEmpty()) { saved = Bundle().also { w.saveState(it) }; restoreUrl = url }
        end()
    }

    fun end() {
        val w = web ?: return
        web = null; turn++
        (w.parent as? android.view.ViewGroup)?.removeView(w)
        w.stopLoading(); w.webChromeClient = null; w.webViewClient = WebViewClient(); w.setDownloadListener(null)
        w.destroy()
    }

    // ---- Going places ------------------------------------------------------------------------------------

    fun open(address: String, from: String = "") {
        val w = web ?: run { restoreUrl = address; return }
        clearNotice(); goingBack = false
        val better = host.app.httpsFirst.better(address)
        val go = better ?: address
        if (from.isNotEmpty()) { path.leaving(from, address, false); if (better != null) path.leaving(from, better, true) }
        wanted = go; httpError = 0
        // The address of the page a link was on goes along only within the same site.
        if (from.isNotEmpty() && Address.isWeb(from) && Address.hostOf(from) == Address.hostOf(go)) w.loadUrl(go, mapOf("Referer" to Address.withoutFragment(from))) else w.loadUrl(go)
        host.changed(this)
    }

    fun reload() {
        val n = notice
        clearNotice(); goingBack = false
        if (n != null && n.url.isNotEmpty() && n.url != web?.url) open(n.url) else web?.reload()
    }
    fun stop() { web?.stopLoading(); loading = false; host.changed(this) }

    /** False when there is nothing to go back to in this tab. */
    fun back(): Boolean {
        val w = web ?: return false
        val n = notice
        // The page behind a notice that never opened is still there.
        if (n != null && w.url != null && w.url != n.url && url.isNotEmpty() && url != n.url) { clearNotice(); wanted = url; host.changed(this); return true }
        if (!w.canGoBack()) return false
        clearNotice(); goingBack = true; backAt = SystemClock.elapsedRealtime(); backLinks = null; landedBack = false; told = false; w.goBack()
        return true
    }
    fun canGoForward() = web?.canGoForward() == true
    fun forward() { clearNotice(); goingBack = false; web?.goForward() }

    private fun clearNotice() { notice = null; failedAt = 0 }
    fun fail(n: Notice) { notice = n; failedAt = SystemClock.elapsedRealtime(); loading = false; turn++; host.showNotice(this, n) }

    fun adSettingsChanged() { val o = SiteName.owner(pageHost); adsOff = !host.app.prefs.blockAds || o in host.app.prefs.adSites }

    // ---- The engine --------------------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUp(w: WebView) {
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // A page never gets at files or other apps' content.
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            // Sound that starts by itself drowns the screen reader.
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)
            setGeolocationEnabled(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            textZoom = host.app.prefs.textSize
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
        // Other apps cannot look into the pages from a computer.
        WebView.setWebContentsDebuggingEnabled(false)
        w.isFocusableInTouchMode = true
        w.setDownloadListener { u, agent, disposition, mime, size -> host.download(this, u, agent, disposition, mime, size) }
        w.webViewClient = Client()
        w.webChromeClient = Chrome()
    }

    /** True: the name of the site may be meant to deceive, and the page was stopped. */
    private fun doubtful(u: String): Boolean {
        val h = Address.hostOf(u)
        if (h.isEmpty() || h in host.app.acceptedNames) return false
        val n = when {
            SiteName.looksForged(h) -> Notice(Notice.Kind.NAME_FORGED, u)
            else -> SiteName.borrowsName(h)?.let { Notice(Notice.Kind.NAME_BORROWED, u, it) }
        } ?: return false
        web?.stopLoading()
        fail(n)
        return true
    }

    private fun failing(u: String?) = notice != null && (u == null || notice?.url == u || SystemClock.elapsedRealtime() - failedAt < 1500)

    private fun same(a: String, b: String) = Address.withoutFragment(a).trimEnd('/') == Address.withoutFragment(b).trimEnd('/')

    private fun arriveSoon(soft: Boolean) {
        val mine = ++turn
        main.postDelayed({
            if (mine == turn && web != null && notice == null && (soft || !told)) { if (!soft) told = true; host.arrived(this, soft) }
        }, if (goingBack) 150 else if (soft) 900 else 500)
    }
    /** The last page of this tab that was not Google's sign-in. */
    fun beforeSignIn(): String? = web?.copyBackForwardList()?.let { l -> (l.currentIndex downTo 0).map { l.getItemAtIndex(it).url }.firstOrNull { Address.isWeb(it) && Address.hostOf(it) != "accounts.google.com" } } ?: opener?.url?.takeIf { Address.isWeb(it) }

    /** True once after going back, so the focus returns to the link that was opened. */
    fun takeGoingBack(): Boolean = goingBack.also { goingBack = false }
    /** Later than this the person may already be somewhere else on the page, and the focus must not jump away from there. */
    val backIsFresh get() = SystemClock.elapsedRealtime() - backAt < 4000

    internal fun loadFailed(u: String, code: Int, description: String) {
        // Stopping a page, or a download that starts from a link, is not a failure.
        if (description.contains("ERR_ABORTED") || (notice != null && failing(u))) return
        val kind = Notice.load(code, host.online)
        fail(Notice(if (kind == Notice.Kind.NO_ANSWER && host.app.httpsFirst.wasOurs(u)) Notice.Kind.PLAIN_ONLY else kind, u))
    }
    internal fun crashed() {
        val u = shownUrl
        loading = false
        end()
        remember(u, title)
        fail(Notice(Notice.Kind.CRASHED, u))
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url.toString()
            if (!request.isForMainFrame) return !(Address.isWeb(u) || u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:"))
            if (!Address.isWeb(u)) {
                if (u.startsWith("about:blank")) return false
                host.openOutside(this@Tab, u)
                return true
            }
            if (doubtful(u)) return true
            path.leaving(url, u, request.isRedirect)
            goingBack = false; httpError = 0
            val better = host.app.httpsFirst.better(u)
            if (better != null && request.method.equals("GET", true)) {
                path.leaving(url, better, true)
                wanted = better; view.loadUrl(better)
                return true
            }
            wanted = u
            return false
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.isForMainFrame || adsOff || !host.app.adBlock.blocks(pageHost, request.url.toString())) return null
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }

        override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) {
            startedUrl = u
            if (failing(u)) return
            if (Address.isWeb(u) && doubtful(u)) return
            clearNotice()
            wanted = u
            loading = true; told = false; progress = 0; messages = 0; silenced = false; turn++
            pageHost = Address.hostOf(u); adSettingsChanged()
            url = if (u == "about:blank") "" else u
            title = ""
            host.changed(this@Tab)
        }

        override fun onPageFinished(view: WebView, u: String) {
            loading = false
            if (failing(null)) return
            host.app.httpsFirst.worked(u)
            host.changed(this@Tab)
            if (u != "about:blank") arriveSoon(soft = false)
        }

        override fun onPageCommitVisible(view: WebView, u: String) {
            // Screen readers follow a move only right after what the person did, so the link is looked for at once.
            if (goingBack && notice == null) main.postDelayed({ if (web === view && startedUrl == u && goingBack) host.backSoon(this@Tab) }, 100)
            // Some pages never finish loading. After a while what is there is good enough to begin with.
            main.postDelayed({ if (web === view && startedUrl == u && loading && !told && notice == null) arriveSoon(soft = false) }, 8000)
        }

        override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) {
            if (failing(u) || u == "about:blank") return
            val before = url
            if (!loading && Address.isWeb(before) && Address.withoutFragment(before) != Address.withoutFragment(u) && Address.hostOf(before) == Address.hostOf(u)) {
                if (!goingBack) path.leaving(before, u, false)
                url = u
                arriveSoon(soft = true)
            }
            url = u
            host.changed(this@Tab)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) loadFailed(request.url.toString(), error.errorCode, error.description?.toString().orEmpty())
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, answer: WebResourceResponse) {
            if (request.isForMainFrame) httpError = answer.statusCode
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // Never let through, for no site and by no setting.
            handler.cancel()
            val u = error.url.orEmpty()
            // The page itself, or only a picture in it? A picture that fails stays silent, a page never does.
            val page = same(u, wanted) || (!same(startedUrl, wanted) && Address.hostOf(u) == Address.hostOf(wanted))
            if (!page) return
            fail(Notice(if (host.app.httpsFirst.wasPlain(u)) Notice.Kind.PLAIN_ONLY else Notice.cert(error), u.ifEmpty { wanted }))
        }

        @TargetApi(Build.VERSION_CODES.O_MR1) // Android 8.0 never calls this.
        override fun onSafeBrowsingHit(view: WebView, request: WebResourceRequest, threat: Int, answer: SafeBrowsingResponse) {
            // No report is sent: the address would tell others where the person was.
            answer.backToSafety(false)
            fail(Notice(Notice.threat(threat), if (request.isForMainFrame) request.url.toString() else url))
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            crashed()
            // Without this answer Android would stop the whole app.
            return true
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, h: String, realm: String) = host.signIn(this@Tab, handler, h, realm)
        override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) = host.askSendAgain(this@Tab, resend, dontResend)
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, p: Int) { progress = p; host.changed(this@Tab) }
        override fun onReceivedTitle(view: WebView, t: String?) {
            // Without a title of its own, a page is given its address as title.
            title = t.orEmpty().takeUnless { it.startsWith("http") || it == "about:blank" }.orEmpty().filter { it >= ' ' }.take(300)
            host.changed(this@Tab)
        }
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message) = host.newTabFor(this@Tab, isUserGesture, resultMsg)
        override fun onCloseWindow(window: WebView) = host.closeTab(this@Tab)

        private fun ask(u: String?, text: String?, kind: JsKind, initial: String, r: JsResult): Boolean {
            if (silenced) { r.cancel(); return true }
            messages++
            host.jsAsk(this@Tab, Address.hostOf(u.orEmpty()), text.orEmpty().take(4000), kind, initial) { yes, words ->
                if (!yes) r.cancel() else if (r is JsPromptResult) r.confirm(words.orEmpty()) else r.confirm()
            }
            return true
        }
        override fun onJsAlert(view: WebView, u: String?, message: String?, result: JsResult) = ask(u, message, JsKind.ALERT, "", result)
        override fun onJsConfirm(view: WebView, u: String?, message: String?, result: JsResult) = ask(u, message, JsKind.CONFIRM, "", result)
        override fun onJsPrompt(view: WebView, u: String?, message: String?, defaultValue: String?, result: JsPromptResult) = ask(u, message, JsKind.PROMPT, defaultValue.orEmpty(), result)
        override fun onJsBeforeUnload(view: WebView, u: String?, message: String?, result: JsResult) = ask(u, "", JsKind.LEAVE, "", result)

        override fun onPermissionRequest(request: PermissionRequest) = host.askPermission(this@Tab, request)
        override fun onPermissionRequestCanceled(request: PermissionRequest) = host.forgetPermission(request)
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) = host.askPlace(this@Tab, origin, callback)
        override fun onShowFileChooser(view: WebView, answer: ValueCallback<Array<Uri>>, params: FileChooserParams) = host.chooseFile(this@Tab, answer, params)
        override fun onShowCustomView(view: View, callback: CustomViewCallback) = host.fullScreen(this@Tab, view, callback)
        override fun onHideCustomView() = host.fullScreen(this@Tab, null, null)
        /** What pages write for their makers would otherwise land in the phone's log, sometimes with private things. */
        override fun onConsoleMessage(message: ConsoleMessage) = true
        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8)
    }

    /** True when a page that changed itself also has a new title, so it is worth saying. */
    fun softNews(lastTold: String) = title.isNotEmpty() && title != lastTold
}
