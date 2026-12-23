package com.kapamilya.serena.speech

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * chibi-tts (simulacra-inc, Apache-2.0): a tiny Japanese speech model (about 3 MB), run with the
 * official chibi-runtime (Rust compiled to WebAssembly) inside a hidden WebView.
 *
 * The runtime's JS and WebAssembly files ship in assets/chibi/. The model (chibi-tts int4, about
 * 3.1 MB) and its reading dictionary (chibi-yomi int4 and words.tsv, about 7 MB) are downloaded
 * once from the official Hugging Face repositories when the user picks the chibi-tts mode, checked
 * by size and SHA-256, and kept by the WebView. Japanese only: other languages use another voice.
 * Voices: "mio" and "yamato". Serena uses "mio" (a female name; the model card does not say).
 */
object ChibiTtsEngine {
    private const val TAG = "ChibiTts"
    private const val HOST = "appassets.androidplatform.net"
    private const val PAGE = "https://$HOST/chibi/serena.html"
    const val VOICE = "mio"

    enum class State { NOT_LOADED, LOADING, READY, FAILED }
    @Volatile var state = State.NOT_LOADED
        private set

    private var webView: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    private val nextId = AtomicInteger(1)
    private class Pending(val latch: CountDownLatch = CountDownLatch(1)) {
        @Volatile var pcm: ByteArray? = null
        @Volatile var rate: Int = 24000
    }
    private val pending = ConcurrentHashMap<Int, Pending>()
    @Volatile private var announceLoad = false
    @Volatile private var appCtx: Context? = null

    private fun say(resId: Int) {
        val c = appCtx ?: return
        main.post { try { SerenaScreenReaderService.instance?.speak(c.getString(resId), TextToSpeech.QUEUE_ADD) } catch (_: Throwable) {} }
    }

    private object JsBridge {
        @JavascriptInterface fun progress(percent: Int) {
            com.kapamilya.serena.progress.ProgressSounds.onProgress("chibi-tts", "chibi-tts", percent)
        }
        @JavascriptInterface fun ready(voices: String) {
            Log.i(TAG, "chibi-tts ready, voices=$voices")
            state = State.READY
            if (announceLoad) say(R.string.chibi_ready)
            announceLoad = false
        }
        @JavascriptInterface fun failed(message: String) {
            Log.w(TAG, "chibi-tts failed to load: $message")
            state = State.FAILED
            if (announceLoad) say(R.string.chibi_failed)
            announceLoad = false
        }
        @JavascriptInterface fun audio(id: Int, b64: String, rate: Int) {
            val p = pending[id] ?: return
            p.pcm = try { Base64.decode(b64, Base64.NO_WRAP) } catch (_: Throwable) { null }
            p.rate = rate
            p.latch.countDown()
        }
        @JavascriptInterface fun speakFailed(id: Int, message: String) {
            Log.w(TAG, "chibi-tts could not speak: $message")
            pending[id]?.latch?.countDown()
        }
    }

    /** Starts loading (and on first use downloading) the model. [announce] speaks start/finish/failure. */
    @SuppressLint("SetJavaScriptEnabled")
    fun ensureLoaded(context: Context, announce: Boolean) {
        appCtx = context.applicationContext
        if (state == State.READY || state == State.LOADING) return
        state = State.LOADING
        announceLoad = announce
        if (announce) say(R.string.chibi_downloading)
        main.post {
            try {
                val ctx = context.applicationContext
                val wv = webView ?: WebView(ctx).also { webView = it }
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.settings.allowFileAccess = false
                wv.settings.allowContentAccess = false
                wv.addJavascriptInterface(JsBridge, "SerenaChibi")
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url
                        if (url.host != HOST) return null
                        val path = url.path?.removePrefix("/") ?: return null
                        if (!path.startsWith("chibi/") || path.contains("..")) return null
                        val mime = when {
                            path.endsWith(".html") -> "text/html"
                            path.endsWith(".mjs") || path.endsWith(".js") -> "text/javascript"
                            path.endsWith(".wasm") -> "application/wasm"
                            else -> "application/octet-stream"
                        }
                        return try {
                            WebResourceResponse(mime, "utf-8", ctx.assets.open(path)).apply {
                                responseHeaders = mapOf("Access-Control-Allow-Origin" to "*")
                            }
                        } catch (_: Throwable) { null }
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                    override fun onPageFinished(view: WebView, url: String) {
                        if (url == PAGE) view.evaluateJavascript("chibiInit()", null)
                    }
                }
                wv.loadUrl(PAGE)
            } catch (t: Throwable) {
                Log.w(TAG, "WebView failed: ${t.message}")
                state = State.FAILED
                if (announce) say(R.string.chibi_failed)
            }
        }
    }

    /**
     * Synthesizes [text] (Japanese) and plays it. Blocking: never call on the main thread.
     * Returns false when chibi-tts isn't ready or fails, so the caller uses another voice.
     */
    fun speakBlocking(context: Context, text: String, speed: Float): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return false
        if (state != State.READY) {
            if (state == State.NOT_LOADED || state == State.FAILED) ensureLoaded(context, announce = false)
            return false
        }
        val id = nextId.getAndIncrement()
        val p = Pending()
        pending[id] = p
        val js = "chibiSpeak($id, ${org.json.JSONObject.quote(text)}, ${org.json.JSONObject.quote(VOICE)}, ${speed.coerceIn(0.5f, 2.0f)})"
        main.post { try { webView?.evaluateJavascript(js, null) } catch (_: Throwable) { p.latch.countDown() } }
        val done = p.latch.await(20, TimeUnit.SECONDS)
        pending.remove(id)
        val pcm = p.pcm ?: return false
        if (!done || pcm.isEmpty()) return false
        return KapamilyaPiperSynthesizer.playPcm16(pcm, p.rate)
    }
}
