package com.kapamilya.serena.speech

/** Stand-in used when the build was made without VOICEVOX CORE (scripts/fetch_voicevox.sh not run). */
object VoicevoxNative {
    const val BUILT_IN = false
    fun load(vvmPath: String, dictDir: String): String? = "VOICEVOX CORE is not part of this build"
    fun synthesizeWav(text: String, styleId: Int, speed: Double): ByteArray? = null
}
