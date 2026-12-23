package com.kapamilya.serena.speech

/**
 * The official VOICEVOX CORE Java API (MIT), reached by reflection so that Serena also builds
 * when VOICEVOX CORE wasn't fetched (scripts/fetch_voicevox.sh). Calls, in this order:
 * Onnxruntime.loadOnce().filename(..).perform(), new OpenJtalk(dictDir),
 * Synthesizer.builder(ort, oj).cpuNumThreads(2).build(), new VoiceModelFile(path),
 * synthesizer.loadVoiceModel(vvm).perform(), then createAudioQuery(text, style) and
 * synthesis(query, style).perform() for each sentence.
 */
object VoicevoxNative {
    private const val PKG = "jp.hiroshiba.voicevoxcore"

    val BUILT_IN: Boolean = try {
        Class.forName("$PKG.blocking.Synthesizer"); true
    } catch (_: Throwable) { false }

    @Volatile private var synthesizer: Any? = null

    /** Returns null on success, or the reason it failed. */
    @Synchronized
    fun load(vvmPath: String, dictDir: String): String? {
        if (synthesizer != null) return null
        if (!BUILT_IN) return "VOICEVOX CORE is not part of this build"
        return try {
            val ortCls = Class.forName("$PKG.blocking.Onnxruntime")
            val loadOnce = ortCls.getMethod("loadOnce").invoke(null)
            val fileName = ortCls.getField("LIB_RECOMMENDED_UNVERSIONED_FILENAME").get(null) as String
            loadOnce.javaClass.getMethod("filename", String::class.java).invoke(loadOnce, fileName)
            val ort = loadOnce.javaClass.getMethod("perform").invoke(loadOnce)

            val ojCls = Class.forName("$PKG.blocking.OpenJtalk")
            val oj = ojCls.getConstructor(String::class.java).newInstance(dictDir)

            val synCls = Class.forName("$PKG.blocking.Synthesizer")
            val builder = synCls.getMethod("builder", ortCls, ojCls).invoke(null, ort, oj)
            builder.javaClass.getMethod("cpuNumThreads", Int::class.javaPrimitiveType).invoke(builder, 2)
            val syn = builder.javaClass.getMethod("build").invoke(builder)

            val vvmCls = Class.forName("$PKG.blocking.VoiceModelFile")
            val vvm = vvmCls.getConstructor(String::class.java).newInstance(vvmPath)
            try {
                val conf = synCls.getMethod("loadVoiceModel", vvmCls).invoke(syn, vvm)
                conf.javaClass.getMethod("perform").invoke(conf)
            } finally {
                try { vvmCls.getMethod("close").invoke(vvm) } catch (_: Throwable) {}
            }
            synthesizer = syn
            null
        } catch (t: Throwable) {
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            cause.message ?: cause.javaClass.simpleName
        }
    }

    /** A 16-bit mono WAV of [text] (Japanese) in style [styleId], or null. */
    fun synthesizeWav(text: String, styleId: Int, speed: Double): ByteArray? {
        val syn = synthesizer ?: return null
        val synCls = syn.javaClass
        val query = synCls.getMethod("createAudioQuery", String::class.java, Int::class.javaPrimitiveType)
            .invoke(syn, text, styleId)
        query.javaClass.getField("speedScale").setDouble(query, speed.coerceIn(0.5, 2.0))
        val queryCls = Class.forName("$PKG.AudioQuery")
        val conf = synCls.getMethod("synthesis", queryCls, Int::class.javaPrimitiveType).invoke(syn, query, styleId)
        return conf.javaClass.getMethod("perform").invoke(conf) as? ByteArray
    }

    /** Analyses [text] with VOICEVOX's Open JTalk: one entry per accent phrase. */
    fun analyze(text: String): List<Any>? {
        val syn = synthesizer ?: return null
        val oj = syn.javaClass.getMethod("getOpenJtalk").invoke(syn)
        @Suppress("UNCHECKED_CAST")
        return oj.javaClass.getMethod("analyze", String::class.java).invoke(oj, text) as? List<Any>
    }
}
