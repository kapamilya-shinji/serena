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
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * KapamilyaKokoroSynthesizer
 *
 * Real on-device Kokoro-82M synthesis, run by the sherpa-onnx runtime
 * (Apache-2.0). Until now the "Kokoro" engine modes in Kapamilya Serena were
 * a routing / persona layer over the system TTS; this synthesizer embeds the
 * actual Kokoro-82M model (kokoro-int8-multi-lang-v1_0, int8) in the APK
 * assets under `assets/kokoro/`, so the high-quality voice itself speaks —
 * fully offline, no system TTS involved.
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

    /**
     * Official sherpa-onnx release of Kokoro-82M v1.0 (multi-lang, 53
     * speakers; the speaker ids below are from this version's map).
     * GitHub Actions builds do not carry the model in the APK (it was only
     * ever on the old local build machine), so it is downloaded once,
     * on first use of the Kokoro engine, and unpacked into
     * device-protected storage.
     */
    private const val DOWNLOAD_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_0.tar.bz2"
    private const val DOWNLOAD_KEY = "kokoro:multi-lang-v1_0"

    /** Download + unpacked model need roughly 700 MB at the same time. */
    private const val DOWNLOAD_FREE_BYTES = 800_000_000L

    /** Folder holding the downloaded model (model.onnx, voices.bin, tokens.txt, espeak-ng-data/, ...). */
    fun downloadedModelDir(context: Context): File =
        File(KapamilyaVoiceDownloader.storageContext(context).filesDir, "kokoro-multi-lang-v1_0")

    /** True when the downloaded model is complete on the device. */
    fun isModelDownloaded(context: Context): Boolean {
        val dir = downloadedModelDir(context)
        val model = File(dir, "model.onnx")
        return model.isFile && model.length() > 100_000_000L &&
            File(dir, "voices.bin").length() > 1_000_000L &&
            File(dir, "tokens.txt").length() > 100L &&
            File(dir, "lexicon-us-en.txt").length() > 1000L &&
            File(dir, "espeak-ng-data/phontab").isFile &&
            File(dir, "dict").isDirectory
    }

    /**
     * True when Kokoro can speak in this build: bundled in the APK assets
     * or already downloaded.
     */
    fun isAvailable(context: Context): Boolean = assetsBundled(context) || isModelDownloaded(context)

    /**
     * Start the one-time Kokoro model download in the background when the
     * model is neither bundled nor downloaded. Safe to call on every
     * utterance: a running or recently failed download is not restarted.
     * The user hears when it starts, finishes or fails.
     */
    fun ensureModelAsync(context: Context, onReady: ((Boolean) -> Unit)? = null) {
        if (isAvailable(context)) {
            preloadAsync(context)
            onReady?.invoke(true)
            return
        }

        val appCtx = context.applicationContext ?: context
        KapamilyaVoiceDownloader.runOnce(
            context = appCtx,
            key = DOWNLOAD_KEY,
            label = "Kokoro",
            task = {
                // 5.15.1: an incomplete earlier download is removed so it is fetched again cleanly.
                try {
                    val dir = downloadedModelDir(appCtx)
                    if (dir.exists()) {
                        SerenaDiagnostics.record(appCtx, "Kokoro", null, "model folder incomplete, downloading again")
                        dir.deleteRecursively()
                    }
                } catch (_: Throwable) {}
                KapamilyaVoiceDownloader.downloadAndExtractTarBz2(
                    DOWNLOAD_URL,
                    downloadedModelDir(appCtx),
                    DOWNLOAD_FREE_BYTES
                )
                isModelDownloaded(appCtx)
            },
            onDone = { ok -> if (ok) preloadAsync(appCtx); onReady?.invoke(ok) }
        )
    }

    @Volatile private var failureAnnounced = false

    /** Says once, aloud, that Kokoro could not be loaded, instead of staying silent. */
    private fun announceFailureOnce(context: Context, reason: String?) {
        if (failureAnnounced) return
        failureAnnounced = true
        val ctx = context.applicationContext ?: context
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                com.kapamilya.serena.SerenaScreenReaderService.instance?.speak(
                    ctx.getString(com.kapamilya.serena.R.string.kokoro_load_failed),
                    android.speech.tts.TextToSpeech.QUEUE_ADD
                )
            } catch (_: Throwable) {}
        }
        Log.w(TAG, "Kokoro could not be loaded: $reason")
    }

    /** Per-language Kokoro configuration: sherpa lang code + speaker id. */
    private data class KokoroLang(val lang: String, val sid: Int)

    private val LANGS: Map<String, KokoroLang> = mapOf(
        "ja" to KokoroLang("ja", 37),    // jf_alpha
        "en" to KokoroLang("en-us", 3),  // af_heart
        "es" to KokoroLang("es", 28)     // ef_dora
    )

    private val engines = ConcurrentHashMap<String, OfflineTts>()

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
            // 5.14.8: sherpa-onnx reads text for Kokoro in English and Chinese only. Japanese and
            // Spanish text gave no sound at all, which is why Kokoro "downloaded but never spoke".
            // Those languages now go to the normal (Google) voice instead.
            l.startsWith("en") -> "en"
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

    private val engineLock = Any()
    @Volatile private var preloading = false

    /**
     * 5.15.1: load Kokoro on its own thread, never while a sentence is waiting to be spoken.
     * The crash guard is set around the load, so if Kokoro's native code ever brings Serena down
     * while loading, the next start goes back to Google's voice and says so.
     */
    fun preloadAsync(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (engines.isNotEmpty() || preloading || !isModelDownloaded(appCtx)) return
        if (EngineCrashGuard.isDisabled(appCtx, "kokoro_embedded")) return
        // 5.15.2: if loading Kokoro brought Serena down before in this version, don't try again on its own
        // (each try would close Serena again, also while just moving through the modes). Say so once.
        val p = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(appCtx, "serena_kokoro_load")
        val version = try {
            val pi = appCtx.packageManager.getPackageInfo(appCtx.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        } catch (_: Throwable) { 0L }
        if (p.getLong("loading_version", -1L) == version) {
            SerenaDiagnostics.record(appCtx, "Kokoro", null, "an earlier load in this version closed Serena; not loading again")
            announceFailureOnce(appCtx, "earlier load crashed")
            return
        }
        preloading = true
        Thread({
            p.edit().putLong("loading_version", version).commit()
            EngineCrashGuard.begin(appCtx, "kokoro_embedded")
            try { getOrCreateEngine(appCtx, "en") } catch (t: Throwable) {
                SerenaDiagnostics.record(appCtx, "Kokoro preload", t)
            } finally {
                EngineCrashGuard.end(appCtx)
                p.edit().remove("loading_version").commit()
                preloading = false
            }
        }, "kokoro-preload").start()
    }

    /** True when Kokoro is loaded and can speak right away. */
    fun isLoaded(): Boolean = engines.isNotEmpty()

    private fun getOrCreateEngine(context: Context, langKey: String): OfflineTts? = synchronized(engineLock) {
        getOrCreateEngineLocked(context, langKey)
    }

    private fun getOrCreateEngineLocked(context: Context, langKey: String): OfflineTts? {
        engines[langKey]?.let { return it }
        val spec = LANGS[langKey] ?: return null
        if (!assetsBundled(context)) {
            if (isModelDownloaded(context)) return createEngineFromDownload(context, langKey, spec)
            Log.w(TAG, "Kokoro model is neither bundled nor downloaded yet")
            return null
        }
        return try {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = MODEL_FILE,
                        voices = VOICES_FILE,
                        tokens = TOKENS_FILE,
                        dataDir = DATA_DIR,
                        lexicon = LEXICONS,
                        lang = spec.lang,
                        dictDir = "",
                        lengthScale = 1.0f
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                maxNumSentences = 1
            )
            val tts = OfflineTts(context.assets, config)
            engines[langKey] = tts
            Log.i(TAG, "Kokoro engine ready for $langKey (sampleRate=${tts.sampleRate()})")
            tts
        } catch (e: Throwable) {
            // Throwable, not just Exception: a failed native library load
            // surfaces as UnsatisfiedLinkError (an Error) and must degrade
            // to the fallback route, never crash the host process.
            Log.w(TAG, "Kokoro engine init failed for $langKey: ${e.message}")
            null
        }
    }

    /** Same engine as the asset route, loaded from the downloaded files by absolute path. */
    private fun createEngineFromDownload(context: Context, langKey: String, spec: KokoroLang): OfflineTts? {
        val dir = downloadedModelDir(context)
        // 5.15.1: the same files sherpa-onnx's own examples use for this model (US English + Chinese).
        val lexicons = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
            .map { File(dir, it) }
            .filter { it.isFile }
            .joinToString(",") { it.absolutePath }
        return try {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = File(dir, "model.onnx").absolutePath,
                        voices = File(dir, "voices.bin").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        lexicon = lexicons,
                        // 5.15.1: leave the language empty, as sherpa-onnx's own examples for this model do.
                        lang = "",
                        // 5.15.2: this model's Chinese word list needs its dictionary folder ("dict" in the
                        // download). Without it, Kokoro's native code most likely stopped the whole app the
                        // moment it loaded.
                        dictDir = File(dir, "dict").takeIf { it.isDirectory }?.absolutePath ?: "",
                        lengthScale = 1.0f
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                maxNumSentences = 1
            )
            val tts = OfflineTts(null, config)
            engines[langKey] = tts
            Log.i(TAG, "Kokoro engine ready for $langKey from download (sampleRate=${tts.sampleRate()})")
            tts
        } catch (e: Throwable) {
            Log.w(TAG, "Kokoro engine init (downloaded model) failed for $langKey: ${e.message}")
            SerenaDiagnostics.record(context, "Kokoro load", e)
            announceFailureOnce(context, e.message)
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
        // 5.15.1: never load the model while the speech service waits; load it on its own thread.
        val tts = engines[langKey] ?: run { preloadAsync(context); return null }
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
        // 5.15.1: never load the 330 MB model while a sentence waits; another voice reads this one.
        if (engines[langKey] == null) { preloadAsync(context); return false }
        val tts = engines[langKey] ?: return false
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
            // 5.15.3: a real callback class; a plain lambda made sherpa-onnx's native code stop Serena.
            tts.generateWithCallback(text, spec.sid, speed, SherpaSamplesCallback { samples ->
                if (myGeneration != playbackGeneration) {
                    false // stopped or flushed: abort synthesis
                } else {
                    writeAll(track, samples)
                    true
                }
            })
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
