package com.kapamilya.serena.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.util.concurrent.ConcurrentHashMap

/**
 * KapamilyaKokoroSynthesizer
 *
 * Real on-device Kokoro-82M synthesis, run by the sherpa-onnx runtime
 * (Apache-2.0). Until now the "Kokoro" engine modes in Kapamilya Serena were
 * a routing / persona layer over the system TTS; this synthesizer runs the
 * actual Kokoro-82M model (kokoro-int8-multi-lang-v1_0, int8), so the
 * high-quality voice itself speaks — fully offline, no system TTS involved.
 *
 * Model location: the model is an on-demand download (see
 * [KapamilyaKokoroModelManager]) living in the app-private files
 * directory; builds that still bundle it under `assets/kokoro/` are
 * honoured as a fallback. With neither present, every entry point here
 * returns "not handled" and the caller degrades to the next engine.
 *
 * Speaker profiles follow the personas already defined in
 * KapamilyaStudioNeuralEngine (KOKORO_SPEAKER_*):
 * - Japanese: jf_alpha (sid 37)
 * - English:  af_heart (sid 3)
 * - Spanish:  ef_dora  (sid 28)
 *
 * Behaviour contract (mirrors KapamilyaMmsSynthesizer):
 * - Synthesis + playback happen on the caller's thread (the voice bridge's
 *   background executor); audio streams into an [AudioTrack] chunk by chunk.
 * - [speakDirectAudioTrack] returns false when the language is not covered
 *   by Kokoro (tl/ceb belong to the MMS / studio routes) or when the bundled
 *   model assets are absent, so the caller can fall back and speech never
 *   dies silently. A build without the model assets therefore degrades
 *   gracefully to the previous behaviour.
 * - Kokoro consumes RAW orthography. Callers must pass the original segment
 *   text, never the G2P / phonetic respelling prepared for system TTS.
 * - Kokoro synthesises at 24 kHz.
 *
 * Model licence: Kokoro-82M is Apache-2.0, so bundling the weights in the
 * APK is permitted (unlike the CC-BY-NC MMS weights, which stay
 * download-on-demand in KapamilyaMmsModelManager).
 *
 * Author: Shinji Sakiyama <shinjisakiyama@gmail.com>
 * Three Core Pillars: Bayanihan • Magna Carta • Kapamilya
 */
object KapamilyaKokoroSynthesizer {

    private const val TAG = "KapamilyaKokoroSynth"

    /** Asset directory (relative to the APK assets root) holding the model. */
    private const val ASSET_DIR = "kokoro"
    private const val MODEL_FILE = "$ASSET_DIR/model.int8.onnx"
    private const val VOICES_FILE = "$ASSET_DIR/voices.bin"
    private const val TOKENS_FILE = "$ASSET_DIR/tokens.txt"
    private const val DATA_DIR = "$ASSET_DIR/espeak-ng-data"
    private const val LEXICONS =
        "$ASSET_DIR/lexicon-us-en.txt,$ASSET_DIR/lexicon-gb-en.txt,$ASSET_DIR/lexicon-zh.txt"

    /** Per-language Kokoro configuration: sherpa lang code + speaker id. */
    private data class KokoroLang(val lang: String, val sid: Int)

    private val LANGS: Map<String, KokoroLang> = mapOf(
        "ja" to KokoroLang("ja", 37),    // jf_alpha
        "en" to KokoroLang("en-us", 3),  // af_heart
        "es" to KokoroLang("es", 28)     // ef_dora
    )

    private val engines = ConcurrentHashMap<String, OfflineTts>()

    /** Where each live engine loaded its model from: "files" or "assets". */
    private val engineSources = ConcurrentHashMap<String, String>()

    /**
     * Drop every live engine. Called when the downloaded model appears
     * or is deleted, so the next request re-resolves the model source.
     */
    fun onModelDataChanged() {
        for ((langKey, tts) in engines) {
            try {
                tts.free()
            } catch (_: Throwable) {
            }
            engines.remove(langKey)
            engineSources.remove(langKey)
        }
    }

    @Volatile
    private var currentTrack: AudioTrack? = null

    /** Incremented on every stop/flush; stale synthesis callbacks see a mismatch and abort. */
    @Volatile
    private var playbackGeneration = 0

    /**
     * Map a bridge segment language (`ja`, `en`, `en-us`, `es`, `ceb`, ...)
     * to a Kokoro language key, or null when Kokoro does not cover it.
     */
    fun langKeyForSegment(segLang: String?): String? {
        val l = segLang?.lowercase()?.trim().orEmpty()
        return when {
            l.startsWith("ja") -> "ja"
            l.startsWith("en") -> "en"
            l.startsWith("es") -> "es"
            else -> null
        }
    }

    fun isPlaying(): Boolean {
        return try {
            currentTrack?.playState == AudioTrack.PLAYSTATE_PLAYING
        } catch (_: Exception) {
            false
        }
    }

    fun stopAudioTrack() {
        playbackGeneration++
        val track = currentTrack
        currentTrack = null
        if (track != null) {
            try {
                track.stop()
            } catch (_: Exception) {
            }
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    /** True when the bundled model assets are present in this build. */
    private fun assetsBundled(context: Context): Boolean {
        return try {
            context.assets.open(MODEL_FILE).close()
            context.assets.open(VOICES_FILE).close()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateEngine(context: Context, langKey: String): OfflineTts? {
        val spec = LANGS[langKey] ?: return null
        // Model source resolution: a verified on-demand download in the
        // files directory wins; bundled assets are the fallback for
        // builds that still ship them; with neither, Kokoro stays
        // silent and the caller degrades to the next engine.
        val fromFiles = KapamilyaKokoroModelManager.isInstalled(context)
        val source = if (fromFiles) "files" else "assets"
        engines[langKey]?.let { existing ->
            if (engineSources[langKey] == source) return existing
            // The model source changed under a live engine (a download
            // finished, or the model was deleted): rebuild it.
            try {
                existing.free()
            } catch (_: Throwable) {
            }
            engines.remove(langKey)
            engineSources.remove(langKey)
        }
        if (!fromFiles && !assetsBundled(context)) {
            Log.w(TAG, "Kokoro model is neither downloaded nor bundled in this build")
            return null
        }
        return try {
            val kokoroConfig = if (fromFiles) {
                val base = KapamilyaKokoroModelManager.modelDir(context).absolutePath
                OfflineTtsKokoroModelConfig(
                    model = "$base/model.int8.onnx",
                    voices = "$base/voices.bin",
                    tokens = "$base/tokens.txt",
                    dataDir = "$base/espeak-ng-data",
                    lexicon = "$base/lexicon-us-en.txt,$base/lexicon-gb-en.txt,$base/lexicon-zh.txt",
                    lang = spec.lang,
                    dictDir = "",
                    lengthScale = 1.0f
                )
            } else {
                OfflineTtsKokoroModelConfig(
                    model = MODEL_FILE,
                    voices = VOICES_FILE,
                    tokens = TOKENS_FILE,
                    dataDir = DATA_DIR,
                    lexicon = LEXICONS,
                    lang = spec.lang,
                    dictDir = "",
                    lengthScale = 1.0f
                )
            }
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = kokoroConfig,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                maxNumSentences = 1
            )
            // A null AssetManager makes sherpa-onnx read the config
            // paths from the filesystem (the downloaded model); with an
            // AssetManager the same paths resolve inside the APK assets.
            val tts = if (fromFiles) OfflineTts(null, config)
            else OfflineTts(context.assets, config)
            engines[langKey] = tts
            engineSources[langKey] = source
            Log.i(TAG, "Kokoro engine ready for $langKey from $source (sampleRate=${tts.sampleRate()})")
            tts
        } catch (e: Throwable) {
            // Throwable, not just Exception: a failed native library load
            // surfaces as UnsatisfiedLinkError (an Error) and must degrade
            // to the fallback route, never crash the host process.
            Log.w(TAG, "Kokoro engine init failed for $langKey: ${e.message}")
            null
        }
    }

    /**
     * Synthesise [text] to PCM16 mono (no playback). Used by the Android
     * TTS-service path ([KapamilyaTtsDispatcher]), where the framework —
     * not an AudioTrack — consumes the audio. Returns null when Kokoro
     * cannot handle the request, so the caller can fall back.
     */
    fun synthesizePcm(
        context: Context,
        text: String,
        langKey: String,
        speedMultiplier: Float = 1.0f
    ): KapamilyaPcmResult? {
        val spec = LANGS[langKey] ?: return null
        if (text.isBlank()) return KapamilyaPcmResult(ByteArray(0), 24000)
        val tts = getOrCreateEngine(context, langKey) ?: return null
        return try {
            val audio = tts.generate(text, spec.sid, speedMultiplier.coerceIn(0.5f, 2.0f))
            KapamilyaPcmResult(floatToPcm16(audio.samples), tts.sampleRate())
        } catch (e: Throwable) {
            Log.w(TAG, "Kokoro PCM synthesis failed for $langKey: ${e.message}")
            null
        }
    }

    internal fun floatToPcm16(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1.0f, 1.0f) * 32767.0f).toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    /**
     * Synthesise [text] with the bundled Kokoro-82M model for [langKey] and
     * play it directly.
     *
     * @return true when the utterance was handled by Kokoro; false when the
     * caller should fall back to another engine (language not covered, model
     * assets absent, or synthesis failed).
     */
    fun speakDirectAudioTrack(
        context: Context,
        text: String,
        langKey: String,
        speedMultiplier: Float = 1.0f,
        flush: Boolean = true
    ): Boolean {
        if (text.isBlank()) return true
        val spec = LANGS[langKey] ?: return false
        val tts = getOrCreateEngine(context, langKey) ?: return false
        if (flush) stopAudioTrack()
        val myGeneration = playbackGeneration
        val sampleRate = tts.sampleRate()

        val track = try {
            createTrack(sampleRate)
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack creation failed: ${e.message}")
            return false
        }
        currentTrack = track
        return try {
            track.play()
            val speed = speedMultiplier.coerceIn(0.5f, 2.0f)
            tts.generateWithCallback(text, spec.sid, speed) { samples ->
                if (myGeneration != playbackGeneration) {
                    0 // stopped or flushed: abort synthesis
                } else {
                    writeAll(track, samples)
                    1
                }
            }
            // Wait until the buffered audio has actually been played out.
            while (myGeneration == playbackGeneration && isPlaying()) {
                Thread.sleep(30)
            }
            true
        } catch (e: Throwable) {
            Log.w(TAG, "Kokoro synthesis failed for $langKey: ${e.message}")
            false
        } finally {
            if (currentTrack === track) {
                currentTrack = null
                try {
                    track.stop()
                } catch (_: Exception) {
                }
                try {
                    track.release()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun createTrack(sampleRate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        )
        val bufferSize = maxOf(minBuf, sampleRate) // at least ~1 second of float audio
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .build()
        return AudioTrack(
            attrs,
            format,
            bufferSize,
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE
        )
    }

    private fun writeAll(track: AudioTrack, samples: FloatArray) {
        var offset = 0
        while (offset < samples.size) {
            val written = track.write(samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
    }
}
