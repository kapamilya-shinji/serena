package com.kapamilya.serena.browser

import android.Manifest
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Message
import android.provider.MediaStore
import android.text.InputType
import android.text.format.Formatter
import android.util.Base64
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import com.kapamilya.serena.browser.core.Address
import com.kapamilya.serena.browser.core.FileNames
import com.kapamilya.serena.browser.core.SiteName
import com.kapamilya.serena.browser.ui.dp
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Every question of a page or a site to the person. Nothing is given, saved or opened without an answer, "no" is what
 * happens when a question is closed, and only one question is open at a time.
 */
class Asking(private val a: BrowserActivity) {
    private var open: AlertDialog? = null
    private var fileAnswer: ValueCallback<Array<Uri>>? = null
    private var waitingForAndroid: ((Boolean) -> Unit)? = null
    private var askedBy: PermissionRequest? = null
    private val downloads = HashMap<Long, String>()
    private var receiver: BroadcastReceiver? = null

    private fun text(id: Int, vararg v: Any) = a.getString(id, *v)
    /** Said once the question is gone, or its closing would cut the words off. */
    private fun tell(id: Int, vararg v: Any) { val t = text(id, *v); a.talk.whenFront { a.talk.say(t) } }
    private val busy get() = open?.isShowing == true || waitingForAndroid != null

    /** Asks once and answers once. */
    private fun ask(title: String, words: String, yes: String, no: String?, view: View? = null, third: Pair<String, () -> Unit>? = null, answer: (Boolean) -> Unit) {
        if (a.isFinishing || a.isDestroyed) { answer(false); return }
        var said = false
        open = AlertDialog.Builder(a).setTitle(title).apply {
            if (words.isNotEmpty()) setMessage(words)
            if (view != null) setView(view)
            setPositiveButton(yes) { _, _ -> said = true; answer(true) }
            if (no != null) setNegativeButton(no, null)
            if (third != null) setNeutralButton(third.first) { _, _ -> said = true; third.second(); answer(false) }
            setOnDismissListener { open = null; if (!said) { said = true; answer(false) } }
        }.show()
    }

    fun dropAll() {
        open?.setOnDismissListener(null); open?.dismiss(); open = null
        fileAnswer?.onReceiveValue(null); fileAnswer = null
        waitingForAndroid = null
        receiver?.let { try { a.unregisterReceiver(it) } catch (_: Exception) { /* was not there */ } }; receiver = null
    }

    // ---- Messages of a page ------------------------------------------------------------------------------

    fun js(tab: Tab, site: String, words: String, kind: JsKind, initial: String, answer: (Boolean, String?) -> Unit) {
        if (busy || a.tab !== tab) { answer(false, null); return }
        val from = text(R.string.js_from, SiteName.shown(site).ifEmpty { text(R.string.this_page) })
        val quiet = if (tab.messages > 2) text(R.string.js_quiet) to { tab.silenced = true } else null
        when (kind) {
            JsKind.ALERT -> ask(from, words, text(R.string.ok), null, third = quiet) { answer(true, null) }
            JsKind.CONFIRM -> ask(from, words, text(R.string.ok), text(R.string.cancel), third = quiet) { answer(it, null) }
            JsKind.PROMPT -> { val f = field(words, initial, InputType.TYPE_CLASS_TEXT); ask(from, words, text(R.string.ok), text(R.string.cancel), box(f), quiet) { answer(it, f.text.toString()) } }
            // Staying loses nothing that was typed, so that is what closing the question means.
            JsKind.LEAVE -> ask(text(R.string.leave_title), text(R.string.leave_text), text(R.string.leave_go), text(R.string.leave_stay)) { answer(it, null) }
        }
    }

    private fun field(label: String, initial: String, type: Int) = EditText(a).apply {
        hint = label; setText(initial); inputType = type; isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    }
    private fun box(vararg v: View) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), 0, a.dp(20), 0); v.forEach { addView(it) } }

    fun signIn(handler: HttpAuthHandler, host: String, realm: String) {
        if (busy) { handler.cancel(); return }
        val name = field(text(R.string.auth_name), "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val pass = field(text(R.string.auth_pass), "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val plain = if (Address.isPlain(a.tab.shownUrl)) text(R.string.plain_password) + "\n" else ""
        ask(text(R.string.auth_title, SiteName.shown(host)), plain + realm.take(200), text(R.string.auth_go), text(R.string.cancel), box(name, pass)) {
            if (it) handler.proceed(name.text.toString(), pass.text.toString()) else handler.cancel()
            pass.setText("")
        }
    }

    fun sendAgain(yes: Message, no: Message) = ask(text(R.string.again_title), text(R.string.again_text), text(R.string.again_yes), text(R.string.cancel)) { (if (it) yes else no).sendToTarget() }

    fun leavePrivate(run: () -> Unit) {
        if (a.tabs.all { it.isEmpty }) run() else ask(text(R.string.private_leave), text(R.string.private_leave_text), text(R.string.private_leave_yes), text(R.string.cancel)) { if (it) run() }
    }

    // ---- Camera, microphone, place -----------------------------------------------------------------------

    fun permission(tab: Tab, r: PermissionRequest) {
        val names = LinkedHashMap<String, Pair<Int, String?>>()
        for (x in r.resources) when (x) {
            PermissionRequest.RESOURCE_VIDEO_CAPTURE -> names[x] = R.string.use_camera to Manifest.permission.CAMERA
            PermissionRequest.RESOURCE_AUDIO_CAPTURE -> names[x] = R.string.use_microphone to Manifest.permission.RECORD_AUDIO
            PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> names[x] = R.string.use_protected to null
        }
        if (names.isEmpty() || busy || a.tab !== tab) { r.deny(); return }
        askedBy = r
        val what = names.values.joinToString(text(R.string.separator)) { text(it.first) }
        ask(text(R.string.allow_title, SiteName.shown(Address.hostOf(r.origin.toString()))), text(R.string.allow_text, what), text(R.string.allow_once), text(R.string.allow_no)) { yes ->
            if (!yes) { r.deny(); askedBy = null }
            else android(names.values.mapNotNull { it.second }) { ok ->
                if (askedBy === r) { if (ok) r.grant(names.keys.toTypedArray()) else r.deny() }
                askedBy = null
            }
        }
    }
    fun permissionGone(r: PermissionRequest) { if (askedBy === r) { askedBy = null; open?.dismiss() } }

    fun place(tab: Tab, origin: String, answer: GeolocationPermissions.Callback) {
        if (busy || a.tab !== tab) { answer.invoke(origin, false, false); return }
        ask(text(R.string.allow_title, SiteName.shown(Address.hostOf(origin))), text(R.string.allow_text, text(R.string.use_place)), text(R.string.allow_once), text(R.string.allow_no)) { yes ->
            if (!yes) answer.invoke(origin, false, false)
            // Remembered nowhere: the next visit asks again.
            else android(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), any = true) { answer.invoke(origin, it, false) }
        }
    }

    private var anyIsEnough = false
    /** Android's own question, only when it is needed. */
    private fun android(need: List<String>, any: Boolean = false, then: (Boolean) -> Unit) {
        val missing = need.filter { a.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty() || (any && missing.size < need.size)) { then(true); return }
        waitingForAndroid = then; anyIsEnough = any
        a.requestPermissions(missing.toTypedArray(), CODE_ANDROID)
    }
    fun permissionResult(code: Int, results: IntArray) {
        if (code != CODE_ANDROID) return
        val then = waitingForAndroid ?: return
        waitingForAndroid = null
        val ok = results.isNotEmpty() && if (anyIsEnough) results.any { it == PackageManager.PERMISSION_GRANTED } else results.all { it == PackageManager.PERMISSION_GRANTED }
        if (!ok) tell(R.string.android_refused)
        then(ok)
    }

    // ---- Files for a page --------------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    fun file(answer: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileAnswer?.onReceiveValue(null)
        fileAnswer = answer
        return try { a.startActivityForResult(params.createIntent(), CODE_FILE); true } catch (_: Exception) {
            fileAnswer = null; tell(R.string.no_app); answer.onReceiveValue(null); true
        }
    }
    fun result(code: Int, result: Int, data: Intent?) {
        if (code != CODE_FILE) return
        val got = data?.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } } ?: WebChromeClient.FileChooserParams.parseResult(result, data)
        // Only what a picker hands over; a path into this app would give away its own files.
        fileAnswer?.onReceiveValue(got?.filter { it.scheme == "content" && it.authority?.startsWith(a.packageName) != true }?.toTypedArray()?.takeIf { it.isNotEmpty() })
        fileAnswer = null
    }

    // ---- Other apps --------------------------------------------------------------------------------------

    fun openOutside(tab: Tab, url: String) {
        if (busy || a.tab !== tab) return
        var fallback: String? = null
        val i: Intent = try {
            if (url.startsWith("intent:", true)) Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
                fallback = getStringExtra("browser_fallback_url")?.takeIf { Address.isWeb(it) }
                // A page may name an app, but never reach into one.
                component = null; selector = null
                flags = 0
            } else Intent(Intent.ACTION_VIEW, Uri.parse(url))
        } catch (_: Exception) { return }
        val scheme = i.data?.scheme?.lowercase().orEmpty()
        when (scheme) {
            // These only fill something in. The call or the message is still the person's to start.
            "tel" -> i.action = Intent.ACTION_DIAL
            "mailto", "sms", "smsto", "mms", "mmsto" -> i.action = Intent.ACTION_SENDTO
            "javascript", "file", "content", "data", "about", "blob" -> { tell(R.string.refused_address); return }
            else -> i.action = i.action ?: Intent.ACTION_VIEW
        }
        i.addCategory(Intent.CATEGORY_BROWSABLE)
        if (scheme in setOf("tel", "mailto", "sms", "smsto", "mms", "mmsto")) i.removeCategory(Intent.CATEGORY_BROWSABLE)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = i.resolveActivity(a.packageManager)?.let { c -> try { a.packageManager.getApplicationLabel(a.packageManager.getApplicationInfo(c.packageName, 0)).toString() } catch (_: Exception) { null } }
        val number = if (scheme in setOf("tel", "mailto", "sms", "smsto")) Uri.decode(i.data?.schemeSpecificPart.orEmpty().substringBefore('?')).take(100) else ""
        val words = when (scheme) {
            "tel" -> text(R.string.out_call, number)
            "mailto", "sms", "smsto" -> text(R.string.out_write, number)
            else -> text(R.string.out_app, SiteName.shown(Address.hostOf(tab.shownUrl)).ifEmpty { text(R.string.this_page) }, app ?: text(R.string.another_app))
        }
        ask(text(R.string.out_title), words, text(R.string.open), text(R.string.cancel)) { yes ->
            if (yes) try { a.startActivity(i) } catch (_: Exception) {
                val f = fallback
                if (f != null) a.open(f) else tell(R.string.no_app)
            }
        }
    }

    /** Browsers on this phone other than this one. */
    fun otherBrowsers(): List<Pair<String, String>> {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        return a.packageManager.queryIntentActivities(i, PackageManager.MATCH_ALL).filter { it.activityInfo.packageName != a.packageName && it.activityInfo.exported }
            .map { it.loadLabel(a.packageManager).toString() to it.activityInfo.packageName }.distinctBy { it.second }
    }
    fun openIn(url: String, pkg: String) = try {
        a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) { tell(R.string.no_app) }
    fun openElsewhere(url: String) {
        val b = otherBrowsers()
        when (b.size) {
            0 -> tell(R.string.no_other_browser)
            1 -> openIn(url, b[0].second)
            else -> AlertDialog.Builder(a).setTitle(R.string.other_browser).setItems(b.map { it.first }.toTypedArray()) { _, i -> openIn(url, b[i].second) }.setNegativeButton(R.string.cancel, null).show()
        }
    }
    fun googleRefused(tab: Tab) {
        val back = tab.beforeSignIn()
        ask(text(R.string.google_title), text(R.string.google_text), text(R.string.other_browser), text(R.string.close)) { if (it) openElsewhere(back ?: "https://accounts.google.com/") }
    }

    // ---- Downloads ---------------------------------------------------------------------------------------

    fun download(tab: Tab, url: String, agent: String?, disposition: String?, mime: String?, size: Long) {
        if (busy || a.tab !== tab) return
        val name = FileNames.of(url, disposition, mime) { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        if (!Address.isWeb(url) && !url.startsWith("data:", true)) { ask(text(R.string.dl_title), text(R.string.dl_cannot, name), text(R.string.ok), null) { }; return }
        val lines = arrayListOf(text(R.string.dl_name, name))
        if (size > 0) lines.add(text(R.string.dl_size, Formatter.formatShortFileSize(a, size)))
        lines.add(text(R.string.dl_from, SiteName.shown(Address.hostOf(if (Address.isWeb(url)) url else tab.url))))
        if (Address.isPlain(url)) lines.add(text(R.string.dl_plain))
        if (FileNames.isApp(name)) lines.add(text(R.string.dl_app)) else if (FileNames.canHarm(name)) lines.add(text(R.string.dl_harm))
        ask(text(R.string.dl_title), lines.joinToString("\n"), text(R.string.dl_yes), text(R.string.cancel)) { yes ->
            if (!yes) { if (tab.isEmpty || tab.awaited && tab.url.isEmpty()) a.closeTab(tab) }
            else android(if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) listOf(Manifest.permission.WRITE_EXTERNAL_STORAGE) else emptyList()) { ok ->
                if (ok) if (Address.isWeb(url)) fetch(url, agent, mime, name, tab.url) else keep(url, name)
                if (tab.awaited && tab.url.isEmpty()) a.closeTab(tab)
            }
        }
    }

    private fun fetch(url: String, agent: String?, mime: String?, name: String, page: String) {
        try {
            val r = DownloadManager.Request(Uri.parse(url)).setTitle(name).setMimeType(mime?.takeIf { it.isNotEmpty() && it != "application/octet-stream" } ?: typeOf(name))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
            agent?.let { r.addRequestHeader("User-Agent", it) }
            if (Address.isWeb(page) && Address.hostOf(page) == Address.hostOf(url)) r.addRequestHeader("Referer", Address.withoutFragment(page))
            listen()
            downloads[a.getSystemService(DownloadManager::class.java).enqueue(r)] = name
            tell(R.string.dl_started, name)
        } catch (_: Exception) { tell(R.string.dl_failed, name) }
    }
    private fun typeOf(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())

    /** A small file that a page carries inside its own text. */
    private fun keep(url: String, name: String) {
        Thread {
            val ok = try {
                val head = url.substringBefore(','); val body = url.substringAfter(',')
                val bytes = if (head.endsWith(";base64", true)) Base64.decode(Uri.decode(body), Base64.DEFAULT) else Uri.decode(body).toByteArray()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); typeOf(name)?.let { put(MediaStore.Downloads.MIME_TYPE, it) } }
                    val u = a.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                    a.contentResolver.openOutputStream(u)!!.use { it.write(bytes) }
                } else {
                    @Suppress("DEPRECATION")
                    val d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
                    var f = File(d, name); var n = 1
                    while (f.exists()) f = File(d, name.substringBeforeLast('.') + " (${n++})" + name.substringAfterLast('.', "").let { if (it.isEmpty() || !name.contains('.')) "" else ".$it" })
                    f.writeBytes(bytes)
                }
                true
            } catch (_: Exception) { false }
            a.runOnUiThread { tell(if (ok) R.string.dl_done else R.string.dl_failed, name) }
        }.start()
    }

    private fun listen() {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
                val name = downloads.remove(id) ?: return
                val ok = try {
                    a.getSystemService(DownloadManager::class.java).query(DownloadManager.Query().setFilterById(id)).use { it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL }
                } catch (_: Exception) { false }
                tell(if (ok) R.string.dl_done else R.string.dl_failed, name)
            }
        }
        // Sent by Android's download service, which is another app. Only our own download numbers are listened to.
        val f = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) a.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(r, f)
        receiver = r
    }
    fun showDownloads() = try { a.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { tell(R.string.no_app) }

    // ---- The engine --------------------------------------------------------------------------------------

    /** Version of the web engine and the day it last changed, or null when there is none. */
    fun engine(): Triple<String, String, Long>? = try {
        WebView.getCurrentWebViewPackage()?.let { Triple(it.packageName, it.versionName.orEmpty(), it.lastUpdateTime) }
    } catch (_: Exception) { null }

    /** The engine's updates are what keeps the person safe, so an old one is worth a word. At most once a week. */
    fun oldEngine() {
        val (_, version, changed) = engine() ?: return
        val now = System.currentTimeMillis()
        if (now - changed < TimeUnit.DAYS.toMillis(OLD_DAYS) || now - a.app.prefs.engineAsked < TimeUnit.DAYS.toMillis(7)) return
        a.app.prefs.engineAsked = now
        ask(text(R.string.engine_old), text(R.string.engine_old_text, version), text(R.string.engine_open_store), text(R.string.not_now)) { if (it) openStore() }
    }
    fun openStore() {
        val pkg = engine()?.first ?: "com.google.android.webview"
        try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { tell(R.string.no_app) }
    }

    companion object { private const val CODE_ANDROID = 41; private const val CODE_FILE = 42; const val OLD_DAYS = 90L }
}
