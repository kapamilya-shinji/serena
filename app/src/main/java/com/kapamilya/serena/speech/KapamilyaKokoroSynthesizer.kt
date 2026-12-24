package com.kapamilya.serena.speech

import com.kapamilya.serena.getSafeSharedPreferences
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
 * - Japanese: sherpa-onnx can't read Japanese text for Kokoro, so [KokoroJapanese] turns it into
 *   Kokoro's phonemes (readings by Open JTalk, already in the app) and only those are passed on.
 *   Nothing more is downloaded: the Japanese voices are in the same model as the English ones.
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

    /**
     * 5.15.14 (Shinji couldn't pick a Japanese voice in the Kokoro mode): the Kokoro voices Serena offers in
     * "Choose a voice". Speaker ids are the order of kokoro-multi-lang-v1_0's voices (jf_alpha 37 and ef_dora 28
     * match the ones above). Japanese has four women and one man; English lists the women first.
     */
    data class KokoroVoice(val sid: Int, val name: String, val female: Boolean)

    val VOICES: Map<String, List<KokoroVoice>> = mapOf(
        "ja" to listOf(
            KokoroVoice(37, "jf_alpha", true), KokoroVoice(38, "jf_gongitsune", true),
            KokoroVoice(39, "jf_nezumi", true), KokoroVoice(40, "jf_tebukuro", true),
            KokoroVoice(41, "jm_kumo", false)
        ),
        "en" to listOf(
            KokoroVoice(3, "af_heart", true), KokoroVoice(2, "af_bella", true), KokoroVoice(6, "af_nicole", true),
            KokoroVoice(9, "af_sarah", true), KokoroVoice(10, "af_sky", true), KokoroVoice(7, "af_nova", true),
            KokoroVoice(21, "bf_emma", true), KokoroVoice(22, "bf_isabella", true),
            KokoroVoice(16, "am_michael", false), KokoroVoice(26, "bm_george", false)
        )
    )

    private const val VOICE_PREFS = "kokoro_voice_choice"
    @Volatile private var chosenSid: Map<String, Int> = emptyMap()
    @Volatile private var chosenLoaded = false

    private fun loadChosen(context: Context) {
        if (chosenLoaded) return
        chosenSid = try {
            val p = context.getSafeSharedPreferences(VOICE_PREFS)
            VOICES.keys.mapNotNull { k -> p.getInt(k, -1).takeIf { it >= 0 }?.let { k to it } }.toMap()
        } catch (_: Throwable) { emptyMap() }
        chosenLoaded = true
    }

    /** The voice picked for [langKey] in "Choose a voice", or -1 for Serena's default. */
    fun chosenVoice(context: Context, langKey: String): Int { loadChosen(context); return chosenSid[langKey] ?: -1 }

    /** Keeps the picked voice; -1 goes back to the default. Takes effect from the next sentence. */
    fun setChosenVoice(context: Context, langKey: String, sid: Int) {
        try {
            val e = context.getSafeSharedPreferences(VOICE_PREFS).edit()
            if (sid < 0) e.remove(langKey) else e.putInt(langKey, sid)
            e.apply()
        } catch (_: Throwable) {}
        chosenSid = if (sid < 0) chosenSid - langKey else chosenSid + (langKey to sid)
        chosenLoaded = true
    }

    private fun sidFor(langKey: String): Int {
        val picked = chosenSid[langKey]
        if (picked != null && VOICES[langKey]?.any { it.sid == picked } == true) return picked
        return LANGS.getValue(langKey).sid
    }

    /** One loaded model speaks every language; only the voice (sid) and the input differ. */
    @Volatile private var engine: OfflineTts? = null

    /** The English words the model's word list has; see [KokoroEnglish]. Loaded together with the engine. */
    @Volatile private var lexicon: KokoroEnglish.Lexicon? = null

    /** Set when Open JTalk can't be used on this phone, so Japanese goes to Google without waiting. */
    @Volatile private var japaneseUnavailable = false
    @Volatile private var japaneseFailureAnnounced = false
    @Volatile private var timingsLogged = 0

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
            // sherpa-onnx reads text for Kokoro in English and Chinese only. Japanese is turned into
            // Kokoro's phonemes by Serena (KokoroJapanese); Spanish and the rest still go to the
            // normal (Google) voice.
            l.startsWith("en") -> "en"
            l == "ja" || l.startsWith("ja-") -> "ja"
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
        if (engine != null || preloading || !isModelDownloaded(appCtx)) return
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
            try {
                getOrCreateEngine(appCtx, "en")?.let { warmUpJapanese(appCtx, it) }
            } catch (t: Throwable) {
                SerenaDiagnostics.record(appCtx, "Kokoro preload", t)
            } finally {
                EngineCrashGuard.end(appCtx)
                p.edit().remove("loading_version").commit()
                preloading = false
            }
        }, "kokoro-preload").start()
    }

    /** Unpacks and loads Open JTalk's dictionary and makes one short sound, so the first item isn't slow. */
    private fun warmUpJapanese(context: Context, tts: OfflineTts) {
        val chunks = try { japaneseChunks(context, "はい", first = true) } catch (t: Throwable) {
            SerenaDiagnostics.record(context, "Kokoro Japanese", t); null
        }
        if (chunks.isNullOrEmpty()) {
            japaneseUnavailable = true
            SerenaDiagnostics.record(context, "Kokoro Japanese", null, "Open JTalk gave no reading")
            announceJapaneseFailureOnce(context)
            return
        }
        generatePhonemes(tts, chunks, "ja", 1.0f) { true }
    }

    /** Phonemes of one sentence; empty when it has nothing to say aloud, null when Open JTalk failed. */
    private fun japaneseChunks(context: Context, sentence: String, first: Boolean): List<String>? {
        // 5.15.14 (Shinji: Discord was read D-I-S-C-O-R-D, ColombianCupid letter by letter): English words in
        // Japanese text get Kokoro's English phonemes, said by the same Japanese voice, instead of going
        // through Open JTalk, which spells them. The Japanese around them is read as before.
        val lex = lexicon
        if (lex == null || LATIN_RUN.find(sentence) == null) {
            val analysed = SbvJTalkFrontend.analyze(context, sentence) ?: return null
            return KokoroJapanese.phonemeChunks(analysed.words, first)
        }
        val out = ArrayList<String>()
        var from = 0
        fun japanese(part: String): Boolean {
            if (part.none { it.isLetterOrDigit() }) return true
            val analysed = SbvJTalkFrontend.analyze(context, part) ?: return false
            out.addAll(KokoroJapanese.phonemeChunks(analysed.words, first && out.isEmpty()))
            return true
        }
        for (m in LATIN_RUN.findAll(sentence)) {
            if (!japanese(sentence.substring(from, m.range.first))) return null
            val english = KokoroEnglish.wordsInJapanese(m.value, lex)
            if (english != null) out.addAll(english)
            else if (!japanese(m.value)) return null
            from = m.range.last + 1
        }
        if (!japanese(sentence.substring(from))) return null
        return out
    }

    /** English words, with the dots, apostrophes and joins inside them (Dating.com, Wi-Fi, don't). */
    private val LATIN_RUN = Regex("[A-Za-z](?:[A-Za-z0-9'’&+\\-]|\\.(?=[A-Za-z]))*(?:\\s+[A-Za-z](?:[A-Za-z0-9'’&+\\-]|\\.(?=[A-Za-z]))*)*")

    private fun generatePhonemes(tts: OfflineTts, chunks: List<String>, langKey: String, speed: Float, onSamples: (FloatArray) -> Boolean) {
        val config = GenerationConfig(
            speed = speed,
            sid = sidFor(langKey),
            phonemeCodepoints = KokoroJapanese.codepoints(chunks)
        )
        tts.generateWithConfigAndCallback("", config, SherpaSamplesCallback(onSamples))
    }

    /**
     * Makes [text] sentence by sentence and hands each piece of sound to [onSamples] (false = stop).
     * Returns false when Japanese could not be turned into phonemes.
     */
    private fun generateJapanese(
        context: Context, tts: OfflineTts, text: String, speed: Float, onSamples: (FloatArray) -> Boolean
    ): Boolean {
        var first = true
        var goOn = true
        for (sentence in KokoroJapanese.sentences(KokoroJapanese.normalize(text))) {
            if (!goOn) break
            val chunks = japaneseChunks(context, sentence, first) ?: return false
            if (chunks.isEmpty()) continue
            first = false
            generatePhonemes(tts, chunks, "ja", speed) { samples -> onSamples(samples).also { goOn = it } }
        }
        return true
    }

    /** Reads the word list from the downloaded model (memory-mapped) or from the APK. */
    private fun loadLexicon(context: Context) {
        if (lexicon != null) return
        try {
            val file = File(downloadedModelDir(context), "lexicon-us-en.txt")
            val data = if (assetsBundled(context)) {
                java.nio.ByteBuffer.wrap(context.assets.open("$ASSET_DIR/lexicon-us-en.txt").use { it.readBytes() })
            } else {
                java.io.RandomAccessFile(file, "r").use { it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, file.length()) }
            }
            lexicon = KokoroEnglish.Lexicon(data)
        } catch (t: Throwable) {
            // Without it English is read as before, only without a check for missing words.
            SerenaDiagnostics.record(context, "Kokoro word list", t)
        }
    }

    /**
     * Which parts of a text Kokoro reads and which need another voice, in order. One Kokoro part with
     * the whole text while the model isn't loaded.
     */
    fun plan(text: String, langKey: String): List<KokoroEnglish.Part> {
        if (engine == null) return listOf(KokoroEnglish.Part(text, true))
        if (langKey == "ja") return KokoroJapanese.plan(text)
        val words = lexicon ?: return listOf(KokoroEnglish.Part(text, true))
        return KokoroJapanese.splitEmoji(text).flatMap { if (it.byKokoro) KokoroEnglish.plan(it.text, words) else listOf(it) }
    }

    /** Says once that Japanese is read by Google's voice because Kokoro could not make it. */
    private fun announceJapaneseFailureOnce(context: Context) {
        if (japaneseFailureAnnounced) return
        japaneseFailureAnnounced = true
        val ctx = context.applicationContext ?: context
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                com.kapamilya.serena.SerenaScreenReaderService.instance?.speak(
                    ctx.getString(com.kapamilya.serena.R.string.kokoro_japanese_failed),
                    android.speech.tts.TextToSpeech.QUEUE_ADD
                )
            } catch (_: Throwable) {}
        }
    }

    /** True when Kokoro is loaded and can speak right away. */
    fun isLoaded(): Boolean = engine != null

    private fun getOrCreateEngine(context: Context, langKey: String): OfflineTts? = synchronized(engineLock) {
        getOrCreateEngineLocked(context, langKey)
    }

    private fun getOrCreateEngineLocked(context: Context, langKey: String): OfflineTts? {
        engine?.let { return it }
        loadLexicon(context)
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
            engine = tts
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
            engine = tts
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
        loadChosen(context)
        if (text.isBlank()) return KapamilyaPcmResult(ByteArray(0), 24000)
        // 5.15.1: never load the model while the speech service waits; load it on its own thread.
        val tts = engine ?: run { preloadAsync(context); return null }
        if (langKey == "ja" && japaneseUnavailable) return null
        return try {
            if (langKey == "ja") {
                val parts = ArrayList<FloatArray>()
                val ok = generateJapanese(context, tts, text, speedMultiplier.coerceIn(0.5f, 2.0f)) { parts.add(it); true }
                if (!ok || parts.isEmpty()) return null
                return KapamilyaPcmResult(floatToPcm16(join(parts)), tts.sampleRate())
            }
            // Nobody else reads this text, so English words Kokoro lacks are spelled out here.
            val phonemes = lexicon?.takeIf { langKey == "en" }?.let { KokoroEnglish.phonemesWithSpelling(text, it) }
            if (phonemes != null) {
                val parts = ArrayList<FloatArray>()
                generatePhonemes(tts, phonemes, "en", speedMultiplier.coerceIn(0.5f, 2.0f)) { parts.add(it); true }
                return KapamilyaPcmResult(floatToPcm16(join(parts)), tts.sampleRate())
            }
            val audio = tts.generate(text, sidFor(langKey), speedMultiplier.coerceIn(0.5f, 2.0f))
            KapamilyaPcmResult(floatToPcm16(audio.samples), tts.sampleRate())
        } catch (e: Throwable) {
            Log.w(TAG, "Kokoro PCM synthesis failed for $langKey: ${e.message}")
            null
        }
    }

    private fun join(parts: List<FloatArray>): FloatArray {
        val all = FloatArray(parts.sumOf { it.size })
        var at = 0
        for (part in parts) { part.copyInto(all, at); at += part.size }
        return all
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

    /** Makes the sound. Two threads, so a new item never waits for the rest of the one it replaced. */
    private val synthPool = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "kokoro-synth").apply { isDaemon = true }
    }
    private val END = FloatArray(0)
    private const val FIRST_SOUND_LIMIT_MS = 8000L

    /**
     * Synthesise [text] with the Kokoro-82M model for [langKey] and play it. Blocking: returns when
     * the speech has been played to its end, or at once when it is stopped.
     *
     * The sound is made on its own thread while the pieces before it play, so long text has no gaps.
     * [isStale] tells whether newer speech has replaced this one while it waited for its turn.
     *
     * @return true when the utterance was handled by Kokoro (or is no longer wanted); false when the
     * caller should fall back to another engine (language not covered, model absent, nothing Kokoro
     * can pronounce, or synthesis failed).
     */
    fun speakDirectAudioTrack(
        context: Context,
        text: String,
        langKey: String,
        speedMultiplier: Float = 1.0f,
        flush: Boolean = true,
        isStale: () -> Boolean = { false }
    ): Boolean {
        if (text.isBlank() || isStale()) return true
        val spec = LANGS[langKey] ?: return false
        loadChosen(context)
        if (langKey == "ja" && japaneseUnavailable) return false
        // 5.15.1: never load the 330 MB model while a sentence waits; another voice reads this one.
        val tts = engine ?: run { preloadAsync(context); return false }
        // The voice bridge has already given what Kokoro can't say to the other voice. Should such text
        // still get here, the other voice reads all of it instead of losing the word.
        val plan = plan(text, langKey)
        if (plan.any { !it.byKokoro }) return false
        val phonemes = plan.singleOrNull()?.phonemes
        if (flush) stopAudioTrack()
        val myGeneration = playbackGeneration
        val gaveUp = java.util.concurrent.atomic.AtomicBoolean(false)
        val wanted = { myGeneration == playbackGeneration && !gaveUp.get() && !isStale() }
        if (!wanted()) return true

        val speed = speedMultiplier.coerceIn(0.5f, 2.0f)
        val queue = ArrayBlockingQueue<FloatArray>(3)
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        fun hand(samples: FloatArray): Boolean {
            while (wanted()) if (queue.offer(samples, 20, TimeUnit.MILLISECONDS)) return true
            return false
        }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        synthPool.execute {
            try {
                if (!wanted()) return@execute
                if (langKey == "ja") {
                    if (!generateJapanese(context, tts, text, speed) { hand(it) }) failed.set(true)
                } else if (phonemes != null) {
                    generatePhonemes(tts, phonemes, langKey, speed) { hand(it) }
                } else {
                    // 5.15.3: a real callback class; a plain lambda made sherpa-onnx's native code stop Serena.
                    tts.generateWithCallback(text, sidFor(langKey), speed, SherpaSamplesCallback { hand(it) })
                }
            } catch (t: Throwable) {
                failed.set(true)
                Log.w(TAG, "Kokoro synthesis failed for $langKey: ${t.message}")
                SerenaDiagnostics.record(context, "Kokoro speak ($langKey)", t)
            } finally {
                hand(END)
            }
        }

        var track: AudioTrack? = null
        var framesWritten = 0
        try {
            while (wanted()) {
                val samples = queue.poll(20, TimeUnit.MILLISECONDS)
                if (samples == null) {
                    if (track == null && android.os.SystemClock.elapsedRealtime() - startedAt > FIRST_SOUND_LIMIT_MS) {
                        gaveUp.set(true)
                        failed.set(true)
                        SerenaDiagnostics.record(context, "Kokoro speak ($langKey)", null, "no sound after $FIRST_SOUND_LIMIT_MS ms")
                    }
                    continue
                }
                if (samples === END) break
                if (samples.isEmpty()) continue
                val t = track ?: createTrack(tts.sampleRate()).also {
                    track = it
                    currentTrack = it
                    it.play()
                    logFirstSound(context, langKey, android.os.SystemClock.elapsedRealtime() - startedAt, samples.size, tts.sampleRate())
                }
                writeWhile(t, samples, wanted)
                framesWritten += samples.size
            }
            // Wait until the end has been heard. Earlier versions waited for the track to leave the
            // "playing" state, which a streaming track never does by itself, so whatever came after an
            // English word in the same sentence was not read. (The position can't be asked after stop().)
            val t = track
            if (t != null && wanted()) {
                // A track starts only once its buffer has been filled; very short speech needs the rest filled up.
                if (framesWritten < t.bufferSizeInFrames) writeWhile(t, FloatArray(t.bufferSizeInFrames - framesWritten), wanted)
                val left = (framesWritten - t.playbackHeadPosition).coerceAtLeast(0) * 1000L / tts.sampleRate()
                val deadline = android.os.SystemClock.elapsedRealtime() + left + 1000L
                while (wanted() && t.playbackHeadPosition < framesWritten &&
                    android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(10)
            }
        } catch (e: Throwable) {
            // A track released by stop() while it was being written to ends up here; that is not a failure.
            if (wanted()) {
                failed.set(true)
                Log.w(TAG, "Kokoro playback failed for $langKey: ${e.message}")
                SerenaDiagnostics.record(context, "Kokoro play ($langKey)", e)
            }
        } finally {
            gaveUp.set(true) // whatever is still being made has no listener any more
            val t = track
            if (t != null && currentTrack === t) {
                currentTrack = null
                try { t.stop() } catch (_: Exception) {}
                try { t.release() } catch (_: Exception) {}
            }
        }
        if (track != null || myGeneration != playbackGeneration || isStale()) return true
        // Nothing was heard: Google reads it. Text with nothing to pronounce (only marks) is not a failure.
        if (failed.get() && langKey == "ja") announceJapaneseFailureOnce(context)
        return false
    }

    /** The first few waits until sound go into the bug report: this is what decides if Kokoro feels fast enough. */
    private fun logFirstSound(context: Context, langKey: String, waitedMs: Long, samples: Int, sampleRate: Int) {
        if (timingsLogged >= 5) return
        timingsLogged++
        SerenaDiagnostics.record(
            context, "Kokoro speed", null, "$langKey: first sound after $waitedMs ms, first piece ${samples * 1000L / sampleRate} ms long"
        )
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

    /** Writes about 0.1 s at a time, so a stop is noticed even when it comes just as the track is made. */
    private fun writeWhile(track: AudioTrack, samples: FloatArray, wanted: () -> Boolean) {
        var offset = 0
        while (offset < samples.size && wanted()) {
            val written = track.write(samples, offset, minOf(2400, samples.size - offset), AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
    }
}
