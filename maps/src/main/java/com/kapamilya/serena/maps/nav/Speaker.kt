package com.kapamilya.serena.maps.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.kapamilya.serena.maps.Lang
import java.util.Locale

/**
 * The app's own voice for guidance, so it works with the screen off and without any screen reader.
 * Uses the speech engine chosen in the phone's settings. Music is turned down while it speaks.
 */
class Speaker(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener { }.build()
    /** Something is being said or waits to be said. */
    val busy: Boolean get() = open > 0 || waiting.isNotEmpty()

    private var ready = false
    private var failed = false
    private val waiting = ArrayList<Pair<String, Boolean>>()
    private var open = 0
    private var counter = 0
    private var tts: TextToSpeech? = null

    /** Called when the phone has no working speech engine. */
    var onFailure: (() -> Unit)? = null

    init {
        tts = TextToSpeech(app) { status -> main.post { onInit(status) } }
    }

    private fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            failed = true
            onFailure?.invoke()
            return
        }
        t.setAudioAttributes(attributes)
        applyLanguage()
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finished()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished()
            override fun onError(utteranceId: String?, errorCode: Int) = finished()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished()
        })
        ready = true
        val list = ArrayList(waiting)
        waiting.clear()
        list.forEach { say(it.first, it.second) }
    }

    /** Cebuano voices are rare. A Filipino voice pronounces it best; the words stay Cebuano. */
    fun applyLanguage() {
        val t = tts ?: return
        val code = Lang.code(app)
        val tries = when (code) {
            "ceb" -> listOf(Lang.locale("ceb"), Lang.locale("tl"), Locale.forLanguageTag("id-ID"), Locale.US)
            "tl" -> listOf(Lang.locale("tl"), Locale.forLanguageTag("tl-PH"), Locale.US)
            else -> listOf(Lang.locale(code))
        }
        for (l in tries) if (t.setLanguage(l) >= TextToSpeech.LANG_AVAILABLE) return
    }

    /** [urgent] cuts off what is being said, for example "turn right here". */
    fun say(text: String, urgent: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { say(text, urgent) }
            return
        }
        if (text.isBlank() || failed) return
        val t = tts ?: return
        if (!ready) {
            if (urgent) waiting.clear()
            waiting.add(text to urgent)
            return
        }
        audio.requestAudioFocus(focus)
        open++
        val r = t.speak(text, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "maps${counter++}")
        if (r != TextToSpeech.SUCCESS) finished()
    }

    private fun finished() {
        main.post {
            open = (open - 1).coerceAtLeast(0)
            if (open == 0 || tts?.isSpeaking != true) {
                open = 0
                audio.abandonAudioFocusRequest(focus)
            }
        }
    }

    fun stop() {
        waiting.clear()
        tts?.stop()
        open = 0
        audio.abandonAudioFocusRequest(focus)
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }

    /** Lets the last sentence finish before the voice is closed. */
    fun shutdownWhenDone() {
        val until = System.currentTimeMillis() + 20_000
        main.postDelayed(object : Runnable {
            override fun run() {
                if (tts?.isSpeaking == true && System.currentTimeMillis() < until) main.postDelayed(this, 500) else shutdown()
            }
        }, 1_500)
    }
}
