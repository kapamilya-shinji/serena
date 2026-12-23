package com.kapamilya.serena.speech

import jp.hiroshiba.voicevoxcore.blocking.Onnxruntime
import jp.hiroshiba.voicevoxcore.blocking.OpenJtalk
import jp.hiroshiba.voicevoxcore.blocking.Synthesizer
import jp.hiroshiba.voicevoxcore.blocking.VoiceModelFile

/** Thin wrapper over the official VOICEVOX CORE Java API (MIT). */
object VoicevoxNative {
    const val BUILT_IN = true
    @Volatile private var synthesizer: Synthesizer? = null

    /** Loads the runtime, the dictionary and one voice model file. Returns null on success, or the reason. */
    @Synchronized
    fun load(vvmPath: String, dictDir: String): String? {
        if (synthesizer != null) return null
        return try {
            val ort = Onnxruntime.loadOnce().filename(Onnxruntime.LIB_RECOMMENDED_UNVERSIONED_FILENAME).perform()
            val oj = OpenJtalk(dictDir)
            val s = Synthesizer.builder(ort, oj).cpuNumThreads(2).build()
            VoiceModelFile(vvmPath).use { vvm -> s.loadVoiceModel(vvm).perform() }
            synthesizer = s
            null
        } catch (t: Throwable) {
            t.message ?: t.javaClass.simpleName
        }
    }

    /** A 24 kHz 16-bit mono WAV of [text] (Japanese) in style [styleId], or null. */
    fun synthesizeWav(text: String, styleId: Int, speed: Double): ByteArray? {
        val s = synthesizer ?: return null
        val query = s.createAudioQuery(text, styleId)
        query.speedScale = speed.coerceIn(0.5, 2.0)
        return s.synthesis(query, styleId).perform()
    }
}
