package com.kapamilya.serena.guide.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/** The voice. Serena passes her own; the Guide app uses [SystemGuideSpeaker]. Called on the main thread. */
interface GuideSpeaker {
    /** @param urgent cut off whatever this speaker is saying. */
    fun speak(text: String, urgent: Boolean)
    /** True while something is being said, here or by the screen reader: the guide then keeps quiet unless urgent. */
    val busy: Boolean
    fun stop()
    fun close()
}

/**
 * Speaks with the phone's own text-to-speech, and keeps out of the screen reader's way: while TalkBack, Serena or
 * another screen reader is talking, ordinary announcements wait. Only urgent ones do not.
 */
class SystemGuideSpeaker(
    context: Context, private val locale: Locale,
    /** Used when the phone's text-to-speech does not start at all, so nothing gets lost in silence. */
    private val fallback: (String) -> Unit = {}
) : GuideSpeaker {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()

    private var ready = false; private var broken = false; private var closed = false
    private var waiting: String? = null
    private var talkingUntil = 0L
    private var current = ""
    private var readerSince = 0L

    /** False when the phone has no voice for the language; the default voice is used then. */
    var hasVoice = true
        private set

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> main.post { onInit(status) } }

    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) { noteReader(configs) }
    }

    init {
        try {
            audio.registerAudioPlaybackCallback(playback, main)
            noteReader(audio.activePlaybackConfigurations)
        } catch (e: Exception) { Log.w(TAG, "playback callback", e) }
    }

    private fun noteReader(configs: List<AudioPlaybackConfiguration>?) {
        val on = configs?.any { it.audioAttributes.usage == AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY } == true
        if (!on) readerSince = 0L else if (readerSince == 0L) readerSince = SystemClock.elapsedRealtime()
    }

    /** Some screen readers keep an empty sound running; after a while that no longer counts as talking. */
    private val readerTalking: Boolean
        get() = readerSince != 0L && SystemClock.elapsedRealtime() - readerSince < 8_000

    private val inCall: Boolean
        get() = try { audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION } catch (_: Exception) { false }

    override val busy: Boolean
        get() = !ready || waiting != null || SystemClock.elapsedRealtime() < talkingUntil || readerTalking || inCall

    private fun onInit(status: Int) {
        if (closed) return
        if (status != TextToSpeech.SUCCESS) {
            broken = true; ready = true; hasVoice = false
            waiting?.let { waiting = null; fallback(it) }
            return
        }
        try {
            tts.setAudioAttributes(attributes)
            hasVoice = choose(locale)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = over(id)
                @Deprecated("Deprecated in Java") override fun onError(id: String?) = over(id)
                override fun onStop(id: String?, interrupted: Boolean) = over(id)
            })
        } catch (e: Exception) { Log.w(TAG, "tts init", e) }
        ready = true
        waiting?.let { waiting = null; speak(it, true) }
    }

    private fun choose(l: Locale): Boolean {
        // Android files Tagalog under "fil"; Cebuano voices are rare, a Filipino voice reads it best.
        val tries = when (l.language) {
            "tl", "fil" -> listOf(Locale("fil", "PH"), Locale("tl", "PH"))
            "ceb" -> listOf(Locale("ceb", "PH"), Locale("fil", "PH"))
            else -> listOf(l, Locale(l.language))
        }
        for (t in tries) if (tts.isLanguageAvailable(t) >= TextToSpeech.LANG_AVAILABLE) { tts.language = t; return true }
        return false
    }

    private fun over(id: String?) { main.post { if (id == current) { talkingUntil = 0L; try { audio.abandonAudioFocusRequest(focus) } catch (_: Exception) {} } } }

    override fun speak(text: String, urgent: Boolean) {
        if (closed || text.isBlank()) return
        if (!ready) { waiting = text; return }
        if (broken) { talkingUntil = SystemClock.elapsedRealtime() + 1_000 + text.length * 120L; fallback(text); return }
        try {
            audio.requestAudioFocus(focus)
            current = "guide" + SystemClock.elapsedRealtimeNanos()
            // If the engine never reports the end, silence must not last for ever.
            talkingUntil = SystemClock.elapsedRealtime() + 2_500 + text.length * 260L
            val r = tts.speak(text, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), current)
            if (r != TextToSpeech.SUCCESS) talkingUntil = 0L
        } catch (e: Exception) { Log.w(TAG, "speak", e); talkingUntil = 0L }
    }

    override fun stop() { waiting = null; talkingUntil = 0L; try { tts.stop() } catch (_: Exception) {} }

    override fun close() {
        closed = true; stop()
        try { audio.unregisterAudioPlaybackCallback(playback) } catch (_: Exception) {}
        try { audio.abandonAudioFocusRequest(focus) } catch (_: Exception) {}
        try { tts.shutdown() } catch (_: Exception) {}
    }

    private companion object { const val TAG = "SerenaGuideVoice" }
}
