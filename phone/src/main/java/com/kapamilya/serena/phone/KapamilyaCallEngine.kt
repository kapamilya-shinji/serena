/*
 * Copyright (C) 2026 Shinji Sakiyama
 * Bayanihan • Magna Carta • Kapamilya
 */

package com.kapamilya.serena.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Internet calls and the echo test for Kapamilya Serena Phone.
 *
 * The WebRTC work runs in assets/kapamilya_call_engine.html inside a WebView.
 * Firebase (Firestore, free Spark plan) only passes the call setup between the
 * two phones; audio and video go directly between them, or through a TURN
 * relay when one is configured. Settings come from BuildConfig (filled from
 * local.properties or GitHub Actions secrets). With no Firebase settings,
 * internet calls are off but the echo test still works.
 *
 * Incoming internet calls ring while the app is open. Ringing a closed app
 * would need push messages from a server, which this does not include.
 */
class KapamilyaCallEngine(
    private val activity: Activity,
    private val listener: Listener
) {
    interface Listener {
        fun onEngineReady(firebaseConfigured: Boolean)
        fun onListening(myId: String)
        fun onIncoming(fromName: String, isVideo: Boolean)
        fun onOutgoingRinging()
        fun onAnswered()
        fun onConnected(kind: String)
        fun onEnded(reason: String)
        fun onError(where: String, detail: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private val pending = mutableListOf<String>()

    val firebaseConfigured: Boolean
        get() = BuildConfig.FIREBASE_API_KEY.isNotBlank() &&
            BuildConfig.FIREBASE_PROJECT_ID.isNotBlank() &&
            BuildConfig.FIREBASE_APP_ID.isNotBlank()

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    val webView: WebView = WebView(activity).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 330).apply {
            setMargins(0, 8, 0, 8)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                // The app asks for the microphone and camera permissions itself.
                request?.grant(request.resources)
            }
        }
        webViewClient = WebViewClient()
        addJavascriptInterface(Bridge(), "KBridge")
    }

    /** Loads the engine page. Call once; the page keeps running across screen rebuilds. */
    fun load() {
        val html = try {
            activity.assets.open("kapamilya_call_engine.html").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            Log.e(TAG, "engine page missing: ${e.message}")
            return
        }
        webView.loadDataWithBaseURL(
            "https://kapamilya-shinji.github.io/",
            html.replace("__KAPAMILYA_CALL_CONFIG__", buildConfigJson()),
            "text/html", "UTF-8", null
        )
    }

    /** Moves the engine's view into [parent] (the screen is rebuilt when the language changes). */
    fun attachTo(parent: ViewGroup) {
        (webView.parent as? ViewGroup)?.removeView(webView)
        parent.addView(webView)
    }

    fun listen(myId: String) = run("KCall.listen(${JSONObject.quote(myId)})")
    fun call(calleeId: String, myName: String, video: Boolean) =
        run("KCall.call(${JSONObject.quote(calleeId)}, ${JSONObject.quote(myName)}, $video)")
    fun answer(video: Boolean) = run("KCall.answer($video)")
    fun hangUp() = run("KCall.hangUp('local')")
    fun startEchoTest() = run("KCall.echoTest()")

    fun destroy() {
        try {
            webView.destroy()
        } catch (_: Exception) {}
    }

    private fun run(js: String) {
        if (ready) webView.evaluateJavascript(js, null) else pending.add(js)
    }

    private fun buildConfigJson(): String {
        val cfg = JSONObject()
        if (firebaseConfigured) {
            val projectId = BuildConfig.FIREBASE_PROJECT_ID
            cfg.put("firebase", JSONObject().apply {
                put("apiKey", BuildConfig.FIREBASE_API_KEY)
                put("authDomain", BuildConfig.FIREBASE_AUTH_DOMAIN.ifBlank { "$projectId.firebaseapp.com" })
                put("projectId", projectId)
                put("appId", BuildConfig.FIREBASE_APP_ID)
            })
        } else {
            cfg.put("firebase", JSONObject.NULL)
        }
        val turnUrls = BuildConfig.TURN_URLS.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (turnUrls.isNotEmpty()) {
            cfg.put("turn", JSONObject().apply {
                put("urls", JSONArray(turnUrls))
                if (BuildConfig.TURN_USERNAME.isNotBlank()) put("username", BuildConfig.TURN_USERNAME)
                if (BuildConfig.TURN_CREDENTIAL.isNotBlank()) put("credential", BuildConfig.TURN_CREDENTIAL)
            })
        }
        // Keep the JSON safe inside a <script> block.
        return cfg.toString().replace("</", "<\\/")
    }

    private inner class Bridge {
        @JavascriptInterface
        fun event(type: String, a: String, b: String) {
            main.post {
                when (type) {
                    "onReady" -> {
                        ready = true
                        pending.forEach { webView.evaluateJavascript(it, null) }
                        pending.clear()
                        listener.onEngineReady(a == "firebase")
                    }
                    "onListening" -> listener.onListening(a)
                    "onIncoming" -> listener.onIncoming(a, b == "video")
                    "onOutgoingRinging" -> listener.onOutgoingRinging()
                    "onAnswered" -> listener.onAnswered()
                    "onConnected" -> listener.onConnected(a)
                    "onEnded" -> listener.onEnded(a)
                    "onError" -> listener.onError(a, b)
                }
            }
        }
    }

    companion object {
        private const val TAG = "KapamilyaCallEngine"
    }
}
