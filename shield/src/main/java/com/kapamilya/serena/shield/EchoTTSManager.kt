package com.kapamilya.serena.shield

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * EchoTTSManager — Default KapamilyaStudioNeuralEngine Router for Kapamilya Serena Shield
 * - Japanese (`ja-JP`), English (`en-US`), Spanish (`es-ES`): Default `Kokoro-82M` studio announcer neural voice model.
 * - Tagalog (`fil-PH` / `tl-PH`), Cebuano (`ceb-PH`): Default Custom Philippine Austronesian G2P & Studio Neural Voice Base.
 */
class EchoTTSManager(private val context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    @Volatile
    var isReady: Boolean = false
        private set

    @Volatile
    private var pendingUtterance: Triple<String, Boolean, Locale?>? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isReady = true
            val seg = KapamilyaStudioNeuralEngine.prepareStudioSegment("", Locale.getDefault())
            KapamilyaStudioNeuralEngine.applyStudioVoiceToSystemTts(tts, seg)
            Log.i("EchoTTSManager", "Initialized with KapamilyaStudioNeuralEngine: ${seg.modelId} / ${seg.speakerId}")
            pendingUtterance?.let { (text, flush, loc) ->
                pendingUtterance = null
                speak(text, flush, loc)
            }
        }
    }

    fun speak(text: String, flushQueue: Boolean = true, explicitLocale: Locale? = null) {
        if (text.isBlank()) return
        val engine = tts ?: return
        if (!isReady) {
            pendingUtterance = Triple(text, flushQueue, explicitLocale)
            return
        }
        val seg = KapamilyaStudioNeuralEngine.prepareStudioSegment(text, explicitLocale)
        val params = KapamilyaStudioNeuralEngine.applyStudioVoiceToSystemTts(engine, seg)
        val mode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        engine.speak(seg.processedPhoneticText, mode, params, "shield_utt_${System.nanoTime()}")
    }

    fun stop() {
        try { tts?.stop() } catch (_: Exception) {}
    }

    fun shutdown() {
        try { tts?.shutdown() } catch (_: Exception) {}
    }
}
