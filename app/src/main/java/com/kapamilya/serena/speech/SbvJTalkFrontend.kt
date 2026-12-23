package com.kapamilya.serena.speech

import android.content.Context
import android.util.Log

/** Open JTalk's text analysis (words and full-context labels) for Style-Bert-VITS2. */
object SbvJTalkFrontend {
    private const val TAG = "SbvJTalkFrontend"

    val available: Boolean by lazy {
        try {
            System.loadLibrary("openjtalk_jni")
            System.loadLibrary("serena_jtalk_frontend")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Open JTalk front end not available: ${t.message}")
            false
        }
    }

    @JvmStatic private external fun nativeAnalyze(text: String, dicDir: String): String?

    data class Result(val words: List<String>, val labels: List<String>)

    fun analyze(context: Context, text: String): Result? {
        if (!available) return null
        val dic = KapamilyaOpenJTalkSynthesizer.ensureDicAssetsExtracted(context).absolutePath
        val raw = nativeAnalyze(text, dic) ?: return null
        val sep = raw.indexOf('\u001e')
        if (sep < 0) return null
        val words = raw.substring(0, sep).split('\n').filter { it.isNotEmpty() }
        val labels = raw.substring(sep + 1).split('\n').filter { it.isNotEmpty() }
        return Result(words, labels)
    }
}
