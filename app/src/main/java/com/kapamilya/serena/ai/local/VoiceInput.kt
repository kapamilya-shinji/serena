package com.kapamilya.serena.ai.local

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

/** One-shot speech recognition (the phone's own recognizer). Returns null when nothing was heard. */
object VoiceInput {
    suspend fun listenOnce(ctx: Context, timeoutMs: Long = 9000L): String? = suspendCancellableCoroutine { cont ->
        val main = Handler(Looper.getMainLooper())
        main.post {
            // 5.15.30: if the assistant was stopped before this ran, never open the microphone.
            if (!cont.isActive) return@post
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                if (cont.isActive) cont.resume(null)
                return@post
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(ctx)
            var finished = false
            fun finish(result: String?) {
                if (finished) return
                finished = true
                main.post { try { sr.destroy() } catch (_: Throwable) {} }
                if (cont.isActive) cont.resume(result)
            }
            val timeout = Runnable { try { sr.stopListening() } catch (_: Throwable) {}; finish(null) }
            main.postDelayed(timeout, timeoutMs)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    main.removeCallbacks(timeout)
                    finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.ifEmpty { null })
                }
                override fun onError(error: Int) { main.removeCallbacks(timeout); finish(null) }
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            try { sr.startListening(intent) } catch (_: Throwable) { main.removeCallbacks(timeout); finish(null) }
            cont.invokeOnCancellation { main.removeCallbacks(timeout); main.post { try { sr.cancel() } catch (_: Throwable) {}; try { sr.destroy() } catch (_: Throwable) {} } }
        }
    }

    private val YES = listOf("はい", "うん", "ええ", "いいよ", "お願い", "押して", "yes", "yeah", "ok", "okay", "sure", "oo", "opo", "sige", "oo man", "sí", "si", "claro", "vale")
    private val NO = listOf("いいえ", "いや", "だめ", "やめ", "ストップ", "no", "nope", "stop", "hindi", "huwag", "ayaw", "dili", "no gracias")

    /**
     * 5.15.24: True only for a clear no: the answer starts with a no word, and holds no yes and no doubt
     * ("わからん", "I don't know", "maybe"). Used where a no lets the assistant go on, so anything unclear is not a no.
     */
    fun isNo(answer: String?): Boolean {
        val a = answer?.lowercase(Locale.ROOT)?.trim()?.trimStart('、', ',', ' ') ?: return false
        if (a.isEmpty()) return false
        val doubt = listOf("わから", "分から", "知ら", "たぶん", "多分", "かも", "know", "sure", "maybe", "think", "siguro", "ewan", "basin", "wala ko kahibalo", "quizá", "tal vez", "no sé")
        if (doubt.any { a.contains(it) }) return false
        // "いや、それ買うやつ": a word about buying or paying means it is not a no to "is this a purchase?".
        if (listOf("買", "購入", "払", "課金", "有料", "buy", "pay", "purchase", "bili", "bayad", "palit", "compr", "pag").any { a.contains(it) }) return false
        if (YES.any { it.length > 2 && a.contains(it) }) return false
        val noStarts = listOf("いいえ", "いや", "違う", "ちがう", "ちゃう", "だめ", "no", "nope", "not a", "hindi", "dili", "no es")
        return noStarts.any { w -> a == w || a.startsWith(w) && (a.length == w.length || !a[w.length].isLetterOrDigit() || w.any { it.code > 127 }) }
    }

    /** True only for a clear yes; anything unclear counts as no. */
    fun isYes(answer: String?): Boolean {
        val a = answer?.lowercase(Locale.ROOT)?.trim() ?: return false
        if (NO.any { a.contains(it) }) return false
        return YES.any { a.contains(it) }
    }
}
