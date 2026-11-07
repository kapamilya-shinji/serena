package com.kapamilya.serena.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.kapamilya.serena.speech.KapamilyaVoiceBridge
import java.util.Locale

/**
 * EchoTTSManager (Kapamilya Serena Studio Neural Bridge)
 *
 * Routes speech synthesis through [KapamilyaStudioNeuralEngine] as the default high-definition engine:
 * - **Japanese (`ja-JP`), English (`en-US`), Spanish (`es-ES`)**: Default **`Kokoro-82M`** studio announcer neural voice model.
 * - **Tagalog (`fil-PH` / `tl-PH`), Cebuano (`ceb-PH`)**: Default **Custom Philippine Austronesian G2P & Studio Neural Voice Base**.
 */
class EchoTTSManager(
    private val context: Context,
    private val voiceBridge: KapamilyaVoiceBridge? = null
) : TextToSpeech.OnInitListener {

    companion object {
        private const val TAG = "EchoTTSManager"
    }

    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    @Volatile
    var isReady: Boolean = false
        private set

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isReady = true
            val defaultSeg = KapamilyaStudioNeuralEngine.prepareStudioSegment("", Locale.getDefault())
            KapamilyaStudioNeuralEngine.applyStudioVoiceToSystemTts(tts, defaultSeg)
            Log.i(TAG, "EchoTTSManager initialized with Default KapamilyaStudioNeuralEngine (${defaultSeg.modelId} / ${defaultSeg.speakerId})")
        }
    }

    fun speak(text: String, flushQueue: Boolean = true, explicitLocale: Locale? = null) {
        if (text.isBlank()) return
        val segment = KapamilyaStudioNeuralEngine.prepareStudioSegment(text, explicitLocale)
        if (voiceBridge != null && voiceBridge.isEnabled()) {
            val handled = voiceBridge.speak(
                text = segment.processedPhoneticText,
                queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                rate = segment.rateMultiplier,
                pitch = segment.pitchMultiplier,
                explicitLocale = segment.lang.toLocale()
            )
            if (handled) return
        }
        val engine = tts ?: return
        if (!isReady) return
        val params = KapamilyaStudioNeuralEngine.applyStudioVoiceToSystemTts(engine, segment)
        val mode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        engine.speak(segment.processedPhoneticText, mode, params, "kapamilya_studio_${System.nanoTime()}")
    }

    fun stop() {
        try {
            voiceBridge?.stop()
            tts?.stop()
        } catch (_: Exception) {}
    }

    fun shutdown() {
        try {
            voiceBridge?.shutdown()
            tts?.shutdown()
        } catch (_: Exception) {}
    }
}
