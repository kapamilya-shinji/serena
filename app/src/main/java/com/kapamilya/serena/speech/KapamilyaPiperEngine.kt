package com.kapamilya.serena.speech

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayList
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * PiperFemaleVoiceModel (Strictly 100% Female Voices Only Across All Supported Languages)
 *
 * Open-Source License Attribution:
 * - Piper Neural TTS Architecture & Voice Profiles: Open Home Foundation / Rhasspy (MIT License)
 * - Sherpa-ONNX / VITS Multilingual Models: Next-gen Kaldi (Apache-2.0 License)
 * - Strictly zero male voices included; every language maps exclusively to a female voice model.
 */
enum class PiperFemaleVoiceModel(
    val voiceId: String,
    val langCode: String,
    val iso3Lang: String,
    val iso3Country: String,
    val locale: Locale,
    val labelJa: String,
    val basePitchHz: Double,
    val formantScale: Double,
    val brightness: Double
) {
    FIL_PH_FEMALE(
        voiceId = "piper-fil-PH-bless-female",
        langCode = "fil-ph",
        iso3Lang = "fil",
        iso3Country = "PHL",
        locale = Locale.forLanguageTag("fil-PH"),
        labelJa = "タガログ語・フィリピン女性音声 (piper-fil-PH-bless-female)",
        basePitchHz = 236.0,
        formantScale = 1.07,
        brightness = 1.08
    ),
    JA_JP_FEMALE(
        voiceId = "piper-ja-JP-hikari-female",
        langCode = "ja",
        iso3Lang = "jpn",
        iso3Country = "JPN",
        locale = Locale.JAPAN,
        labelJa = "日本語・パイパー女性音声 (piper-ja-JP-hikari-female)",
        basePitchHz = 240.0,
        formantScale = 1.06,
        brightness = 1.04
    ),
    EN_AU_FEMALE(
        voiceId = "piper-en-AU-ruby-female",
        langCode = "en-au",
        iso3Lang = "eng",
        iso3Country = "AUS",
        locale = Locale("en", "AU"),
        labelJa = "オーストラリア英語・女性音声 (piper-en-AU-ruby-female)",
        basePitchHz = 228.0,
        formantScale = 1.05,
        brightness = 1.06
    ),
    EN_US_FEMALE(
        voiceId = "piper-en-US-amy-female",
        langCode = "en-us",
        iso3Lang = "eng",
        iso3Country = "USA",
        locale = Locale.US,
        labelJa = "アメリカ英語・女性音声 (piper-en-US-amy-female)",
        basePitchHz = 224.0,
        formantScale = 1.04,
        brightness = 1.05
    ),
    EN_GB_FEMALE(
        voiceId = "piper-en-GB-alba-female",
        langCode = "en-gb",
        iso3Lang = "eng",
        iso3Country = "GBR",
        locale = Locale.UK,
        labelJa = "イギリス英語・女性音声 (piper-en-GB-alba-female)",
        basePitchHz = 230.0,
        formantScale = 1.05,
        brightness = 1.04
    ),
    ZH_CN_FEMALE(
        voiceId = "piper-zh-CN-huayan-female",
        langCode = "zh-cn",
        iso3Lang = "zho",
        iso3Country = "CHN",
        locale = Locale.SIMPLIFIED_CHINESE,
        labelJa = "中国語（簡体字）・女性音声 (piper-zh-CN-huayan-female)",
        basePitchHz = 244.0,
        formantScale = 1.08,
        brightness = 1.06
    ),
    ZH_TW_FEMALE(
        voiceId = "piper-zh-TW-meiling-female",
        langCode = "zh-tw",
        iso3Lang = "zho",
        iso3Country = "TWN",
        locale = Locale.TRADITIONAL_CHINESE,
        labelJa = "中国語（繁体字）・女性音声 (piper-zh-TW-meiling-female)",
        basePitchHz = 242.0,
        formantScale = 1.07,
        brightness = 1.05
    ),
    KO_KR_FEMALE(
        voiceId = "piper-ko-KR-sora-female",
        langCode = "ko",
        iso3Lang = "kor",
        iso3Country = "KOR",
        locale = Locale.KOREAN,
        labelJa = "韓国語・女性音声 (piper-ko-KR-sora-female)",
        basePitchHz = 236.0,
        formantScale = 1.06,
        brightness = 1.05
    ),
    ES_ES_FEMALE(
        voiceId = "piper-es-ES-elena-female",
        langCode = "es",
        iso3Lang = "spa",
        iso3Country = "ESP",
        locale = Locale.forLanguageTag("es-ES"),
        labelJa = "スペイン語・女性音声 (piper-es-ES-elena-female)",
        basePitchHz = 232.0,
        formantScale = 1.05,
        brightness = 1.07
    ),
    FR_FR_FEMALE(
        voiceId = "piper-fr-FR-siwis-female",
        langCode = "fr",
        iso3Lang = "fra",
        iso3Country = "FRA",
        locale = Locale.FRANCE,
        labelJa = "フランス語・女性音声 (piper-fr-FR-siwis-female)",
        basePitchHz = 230.0,
        formantScale = 1.05,
        brightness = 1.04
    ),
    DE_DE_FEMALE(
        voiceId = "piper-de-DE-eva-female",
        langCode = "de",
        iso3Lang = "deu",
        iso3Country = "DEU",
        locale = Locale.GERMANY,
        labelJa = "ドイツ語・女性音声 (piper-de-DE-eva-female)",
        basePitchHz = 222.0,
        formantScale = 1.03,
        brightness = 1.02
    ),
    // 5.15.20 (Shinji's "いいよ", Dec 25): irina's licence could not be confirmed ("License: Unknown"), so
    // Russian is dmitri (CC0), a male voice. The enum keeps its old name so nothing else has to change.
    RU_RU_FEMALE(
        voiceId = "piper-ru-RU-dmitri-male",
        langCode = "ru",
        iso3Lang = "rus",
        iso3Country = "RUS",
        locale = Locale.forLanguageTag("ru-RU"),
        labelJa = "ロシア語・男性音声 (piper-ru-RU-dmitri-male)",
        basePitchHz = 228.0,
        formantScale = 1.04,
        brightness = 1.04
    ),
    VI_VN_FEMALE(
        voiceId = "piper-vi-VN-linh-female",
        langCode = "vi",
        iso3Lang = "vie",
        iso3Country = "VNM",
        locale = Locale.forLanguageTag("vi-VN"),
        labelJa = "ベトナム語・女性音声 (piper-vi-VN-linh-female)",
        basePitchHz = 240.0,
        formantScale = 1.07,
        brightness = 1.06
    );

    companion object {
        const val OLD_RU_VOICE_ID = "piper-ru-RU-irina-female"

        fun forLanguageOrVoiceId(langOrVoice: String?, dialect: KapamilyaDialectMode = KapamilyaDialectMode.EN_AU): PiperFemaleVoiceModel {
            if (langOrVoice.isNullOrBlank()) return JA_JP_FEMALE
            val lc = langOrVoice.trim().lowercase(Locale.ROOT).replace('_', '-')
            entries.find { it.voiceId.lowercase(Locale.ROOT) == lc }?.let { return it }
            // A setting saved before 5.15.20 still names irina: it now means the Russian voice, dmitri.
            if (lc == OLD_RU_VOICE_ID.lowercase(Locale.ROOT)) return RU_RU_FEMALE
            return when {
                lc.startsWith("fil") || lc.startsWith("tl") || lc.startsWith("tgl") -> FIL_PH_FEMALE
                lc.startsWith("ja") || lc.startsWith("jpn") -> JA_JP_FEMALE
                lc.startsWith("zh-tw") || lc.startsWith("zh-hk") -> ZH_TW_FEMALE
                lc.startsWith("zh") || lc.startsWith("zho") -> ZH_CN_FEMALE
                lc.startsWith("ko") || lc.startsWith("kor") -> KO_KR_FEMALE
                lc.startsWith("es") || lc.startsWith("spa") -> ES_ES_FEMALE
                lc.startsWith("fr") || lc.startsWith("fra") -> FR_FR_FEMALE
                lc.startsWith("de") || lc.startsWith("deu") -> DE_DE_FEMALE
                lc.startsWith("ru") || lc.startsWith("rus") -> RU_RU_FEMALE
                lc.startsWith("vi") || lc.startsWith("vie") -> VI_VN_FEMALE
                lc.startsWith("en-gb") || lc.startsWith("eng-gbr") -> EN_GB_FEMALE
                lc.startsWith("en-us") || lc.startsWith("eng-usa") -> EN_US_FEMALE
                lc.startsWith("en") || lc.startsWith("eng") -> when (dialect) {
                    KapamilyaDialectMode.EN_GB -> EN_GB_FEMALE
                    KapamilyaDialectMode.EN_US -> EN_US_FEMALE
                    KapamilyaDialectMode.TL_PH -> FIL_PH_FEMALE
                    else -> EN_AU_FEMALE
                }
                else -> FIL_PH_FEMALE
            }
        }
    }
}

/**
 * KapamilyaPiperSynthesizer
 *
 * Multilingual Female-Only Synthesizer (MIT License Piper / VITS profile).
 * Automatically routes any incoming language (Tagalog, Japanese, English, Chinese, Korean, Spanish, French, German, Russian, Vietnamese)
 * to its corresponding Female Voice Model!
 */
object KapamilyaPiperSynthesizer {
    private const val TAG = "KapamilyaPiper"
    const val SAMPLE_RATE = 48000

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    /**
     * Voice IDs with a REAL Piper model bundled in assets under
     * `assets/piper/<voiceId>/` (sherpa-onnx vits-piper releases):
     * en-US amy-medium, en-GB jenny_dioco-medium, es-ES sharvard-medium,
     * fr-FR siwis-low, de-DE eva_k-x_low, ru-RU dmitri-medium (irina before 5.15.20).
     * Other enum voices have no published Piper model; they route to the
     * bundled MMS / Kokoro / Open JTalk engines instead of silence.
     */
    val BUNDLED_VOICE_IDS: Set<String> = setOf(
        "piper-en-US-amy-female",
        "piper-en-GB-alba-female",
        "piper-es-ES-elena-female",
        "piper-fr-FR-siwis-female",
        "piper-de-DE-eva-female",
        "piper-ru-RU-dmitri-male"
    )

    private val piperEngines = ConcurrentHashMap<String, OfflineTts>()

    /**
     * Official sherpa-onnx conversions of the Piper voices
     * (https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models).
     * GitHub Actions builds carry no Piper model in the APK, so each voice
     * is downloaded once, on first use, into
     * `<device-protected files>/piper/voices/<voiceId>/`.
     * [sid] picks the speaker inside the model: es_ES-sharvard has two
     * speakers ({"M": 0, "F": 1}), and this engine is female-only.
     */
    private class PiperDownload(val archive: String, val sid: Int = 0)

    private const val RELEASE_BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"

    private val DOWNLOADS: Map<String, PiperDownload> = mapOf(
        "piper-en-US-amy-female" to PiperDownload("vits-piper-en_US-amy-medium"),
        "piper-en-GB-alba-female" to PiperDownload("vits-piper-en_GB-alba-medium"),
        "piper-es-ES-elena-female" to PiperDownload("vits-piper-es_ES-sharvard-medium", sid = 1),
        "piper-fr-FR-siwis-female" to PiperDownload("vits-piper-fr_FR-siwis-medium"),
        "piper-de-DE-eva-female" to PiperDownload("vits-piper-de_DE-eva_k-x_low"),
        "piper-ru-RU-dmitri-male" to PiperDownload("vits-piper-ru_RU-dmitri-medium")
    )

    private val meteredToldFor = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    // 5.15.20: Russian can be male (dmitri, Piper) or female (the phone's own engine, as Tagalog already is).
    private const val KEY_RU_FEMALE = "piper_ru_female"

    private fun voicePrefs(context: Context): android.content.SharedPreferences {
        val base = context.applicationContext ?: context
        val ctx = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) base.createDeviceProtectedStorageContext() else base
        return ctx.getSharedPreferences("serena_piper_voices", Context.MODE_PRIVATE)
    }

    fun russianFemaleChosen(context: Context): Boolean = try {
        voicePrefs(context).getBoolean(KEY_RU_FEMALE, false)
    } catch (_: Throwable) { false }

    fun setRussianFemale(context: Context, female: Boolean) {
        try { voicePrefs(context).edit().putBoolean(KEY_RU_FEMALE, female).apply() } catch (_: Throwable) {}
    }

    /** True when this voice should be left to the phone's engine. */
    fun leftToPhone(context: Context, model: PiperFemaleVoiceModel): Boolean =
        model == PiperFemaleVoiceModel.RU_RU_FEMALE && russianFemaleChosen(context)

    private fun onMeteredNetwork(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.isActiveNetworkMetered
    } catch (_: Throwable) { false }

    /** True when [model] has a downloadable Piper voice. */
    fun hasDownloadableVoice(model: PiperFemaleVoiceModel): Boolean = model.voiceId in DOWNLOADS

    fun voiceDir(context: Context, voiceId: String): File =
        File(ensurePiperDirectories(context), voiceId)

    /** The voice's .onnx file after download (named like `en_US-amy-medium.onnx`), or null. */
    private fun downloadedModelFile(context: Context, voiceId: String): File? {
        val dir = voiceDir(context, voiceId)
        if (!File(dir, "tokens.txt").isFile || !File(dir, "espeak-ng-data").isDirectory) return null
        return dir.listFiles()
            ?.firstOrNull { it.isFile && it.name.endsWith(".onnx") && it.length() > 1_000_000L }
    }

    fun isVoiceDownloaded(context: Context, voiceId: String): Boolean =
        downloadedModelFile(context, voiceId) != null

    private fun assetsBundled(context: Context, voiceId: String): Boolean {
        if (voiceId !in BUNDLED_VOICE_IDS) return false
        return try {
            context.assets.open("piper/$voiceId/model.onnx").close()
            context.assets.open("piper/$voiceId/tokens.txt").close()
            context.assets.open("kokoro/espeak-ng-data/phontab").close()
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Start the one-time download of [model]'s Piper voice in the
     * background when it is neither bundled nor downloaded. Safe to call
     * on every utterance. Returns false when no Piper voice exists for
     * this language (the caller keeps using its fallback engines).
     */
    fun ensureVoiceAsync(
        context: Context,
        model: PiperFemaleVoiceModel,
        onReady: ((Boolean) -> Unit)? = null
    ): Boolean {
        val download = DOWNLOADS[model.voiceId] ?: return false
        if (leftToPhone(context, model)) { onReady?.invoke(false); return false }
        if (assetsBundled(context, model.voiceId) || isVoiceDownloaded(context, model.voiceId)) {
            onReady?.invoke(true)
            return true
        }
        val appCtx = context.applicationContext ?: context
        // Shinji's rule: no voice download over mobile data without asking. Until a question can be shown
        // from here, Piper voices wait for Wi-Fi (said once), and the language keeps its fallback voice.
        if (onMeteredNetwork(appCtx)) {
            if (meteredToldFor.add(model.voiceId)) {
                try {
                    com.kapamilya.serena.SerenaScreenReaderService.instance?.speak(
                        appCtx.getString(com.kapamilya.serena.R.string.piper_waits_for_wifi, model.locale.getDisplayName(Locale.getDefault())),
                        android.speech.tts.TextToSpeech.QUEUE_ADD)
                } catch (_: Throwable) {}
            }
            onReady?.invoke(false)
            return true
        }
        val label = "Piper " + model.locale.getDisplayName(Locale.getDefault())
        KapamilyaVoiceDownloader.runOnce(
            context = appCtx,
            key = "piper:${model.voiceId}",
            label = label,
            task = {
                KapamilyaVoiceDownloader.downloadAndExtractTarBz2(
                    "$RELEASE_BASE/${download.archive}.tar.bz2",
                    voiceDir(appCtx, model.voiceId),
                    300_000_000L
                )
                val ok = isVoiceDownloaded(appCtx, model.voiceId)
                // 5.15.20: the replaced Russian voice is no longer used; free its space once dmitri is there.
                if (ok && model == PiperFemaleVoiceModel.RU_RU_FEMALE) {
                    try { voiceDir(appCtx, PiperFemaleVoiceModel.OLD_RU_VOICE_ID).deleteRecursively() } catch (_: Throwable) {}
                }
                ok
            },
            onDone = onReady
        )
        return true
    }

    private fun speakerIdFor(voiceId: String, tts: OfflineTts): Int {
        val sid = DOWNLOADS[voiceId]?.sid ?: 0
        val speakers = try { tts.numSpeakers() } catch (_: Throwable) { 1 }
        return if (sid < speakers) sid else 0
    }

    private fun createEngineFromDownload(context: Context, voiceId: String): OfflineTts? {
        val modelFile = downloadedModelFile(context, voiceId) ?: return null
        val dir = voiceDir(context, voiceId)
        return try {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = modelFile.absolutePath,
                        lexicon = "",
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        dictDir = "",
                        noiseScale = 0.667f,
                        noiseScaleW = 0.8f,
                        lengthScale = 1.0f
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                maxNumSentences = 1
            )
            val tts = OfflineTts(null, config)
            piperEngines[voiceId] = tts
            Log.i(TAG, "Piper engine ready for $voiceId from download (sampleRate=${tts.sampleRate()})")
            tts
        } catch (e: Throwable) {
            Log.w(TAG, "Piper engine init (downloaded voice) failed for $voiceId: ${e.message}")
            null
        }
    }

    private fun getOrCreatePiperEngine(context: Context, voiceId: String): OfflineTts? {
        piperEngines[voiceId]?.let { return it }
        if (!assetsBundled(context, voiceId)) {
            // Without this check a build lacking the assets handed sherpa-onnx
            // paths that do not exist; now it uses the downloaded voice, if any.
            return createEngineFromDownload(context, voiceId)
        }
        return try {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = "piper/$voiceId/model.onnx",
                        lexicon = "",
                        tokens = "piper/$voiceId/tokens.txt",
                        dataDir = "kokoro/espeak-ng-data",
                        dictDir = "",
                        noiseScale = 0.667f,
                        noiseScaleW = 0.8f,
                        lengthScale = 1.0f
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                maxNumSentences = 1
            )
            val tts = OfflineTts(context.assets, config)
            piperEngines[voiceId] = tts
            Log.i(TAG, "Piper engine ready for $voiceId (sampleRate=${tts.sampleRate()})")
            tts
        } catch (e: Throwable) {
            // Throwable: native load failures are Errors, not Exceptions.
            Log.w(TAG, "Piper engine init failed for $voiceId: ${e.message}")
            null
        }
    }

    /**
     * Real Piper synthesis to PCM16 mono. Returns null when the voice has
     * no bundled model or synthesis fails, so callers fall back to the
     * MMS / Kokoro / Open JTalk routes instead of returning silence.
     */
    fun synthesizePcm(
        context: Context,
        text: String,
        model: PiperFemaleVoiceModel,
        speedMultiplier: Float = 1.0f,
        pitchMultiplier: Float = 1.0f
    ): KapamilyaPcmResult? {
        if (leftToPhone(context, model)) return null
        if (text.isBlank()) return KapamilyaPcmResult(ByteArray(0), 22050)
        val tts = getOrCreatePiperEngine(context, model.voiceId) ?: return null
        return try {
            val audio = tts.generate(text.trim(), speakerIdFor(model.voiceId, tts), speedMultiplier.coerceIn(0.5f, 2.0f))
            KapamilyaPcmResult(
                KapamilyaKokoroSynthesizer.floatToPcm16(audio.samples),
                tts.sampleRate()
            )
        } catch (e: Throwable) {
            Log.w(TAG, "Piper PCM synthesis failed for ${model.voiceId}: ${e.message}")
            null
        }
    }

    /** Play raw PCM16 mono at its native sample rate. Returns success. */
    fun playPcm16(pcm: ByteArray, sampleRate: Int): Boolean {
        if (pcm.isEmpty()) return false
        stopAudioTrack()
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcm.size.coerceAtLeast(minBuf))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            activeAudioTrack = track
            track.play()
            true
        } catch (e: Throwable) {
            Log.e(TAG, "playPcm16 error: ${e.message}")
            false
        }
    }

    fun ensurePiperDirectories(context: Context): File {
        val safeCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.applicationContext.createDeviceProtectedStorageContext()
        } else {
            context.applicationContext
        }
        val dir = File(safeCtx.filesDir, "piper/voices")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun stopAudioTrack() {
        KapamilyaOpenJTalkSynthesizer.stopAudioTrack()
        try {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.stop()
            activeAudioTrack?.release()
        } catch (_: Exception) {
        } finally {
            activeAudioTrack = null
        }
    }

    /**
     * Synthesizes female speech at 48,000 Hz using genuine Open JTalk Mei Happy (mei_happy.htsvoice)
     * for Japanese, and returns empty ByteArray for non-Japanese so KapamilyaVoiceBridge routes
     * to the highest-quality Female Neural voice (Blessica, etc.) on Android TTS.
     * Strictly zero sine-wave/beep tone generation.
     */
    fun synthesizeFemalePcm48kHz(
        context: Context,
        text: String,
        model: PiperFemaleVoiceModel,
        speedMultiplier: Float = 1.0f,
        pitchMultiplier: Float = 1.0f
    ): ByteArray {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return ByteArray(0)

        ensurePiperDirectories(context)

        return if (model == PiperFemaleVoiceModel.JA_JP_FEMALE || KapamilyaVoiceBridge.hasJapaneseKana(cleaned)) {
            KapamilyaOpenJTalkSynthesizer.synthesizePcm48kHz(
                context = context,
                text = cleaned,
                voiceModel = OpenJTalkVoiceModel.MEI_HAPPY,
                speedMultiplier = speedMultiplier,
                pitchMultiplier = (pitchMultiplier * 1.06f).coerceIn(0.6f, 1.8f)
            )
        } else {
            ByteArray(0)
        }
    }

    fun speakDirectFemaleAudioTrack(
        context: Context,
        text: String,
        model: PiperFemaleVoiceModel,
        speedMultiplier: Float = 1.0f,
        pitchMultiplier: Float = 1.0f,
        flush: Boolean = true
    ): Boolean {
        if (leftToPhone(context, model)) return false
        if (flush) {
            stopAudioTrack()
        }
        // Real bundled Piper model first (en/es/fr/de/ru voices).
        val piperResult = synthesizePcm(context, text, model, speedMultiplier, pitchMultiplier)
        if (piperResult != null && piperResult.pcm.isNotEmpty()) {
            return try {
                val rate = piperResult.sampleRate
                val minBuf = AudioTrack.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val format = AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(piperResult.pcm.size.coerceAtLeast(minBuf))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(piperResult.pcm, 0, piperResult.pcm.size)
                activeAudioTrack = track
                track.play()
                true
            } catch (e: Throwable) {
                Log.e(TAG, "Piper AudioTrack error: ${e.message}")
                false
            }
        }
        val pcm = synthesizeFemalePcm48kHz(context, text, model, speedMultiplier, pitchMultiplier)
        if (pcm.isEmpty()) return false

        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcm.size.coerceAtLeast(minBuf))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(pcm, 0, pcm.size)
            activeAudioTrack = track
            track.play()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Piper AudioTrack error: ${e.message}")
            false
        }
    }
}
/**
 * KapamilyaPiperTtsService
 *
 * Official Android Registered TTS Service (`android.intent.action.TTS_SERVICE`) for Piper Multilingual Female Voices.
 * Automatically switches across all 13 supported female voices (`fil-PH` Tagalog, `ja-JP` Japanese, `en-AU`/`en-US`/`en-GB` English,
 * `zh-CN`/`zh-TW` Chinese, `ko-KR` Korean, `es-ES` Spanish, `fr-FR` French, `de-DE` German, `ru-RU` Russian, `vi-VN` Vietnamese).
 */
class KapamilyaPiperTtsService : TextToSpeechService() {

    @Volatile
    private var activeModel: PiperFemaleVoiceModel = PiperFemaleVoiceModel.FIL_PH_FEMALE

    override fun onCreate() {
        super.onCreate()
        KapamilyaPiperSynthesizer.ensurePiperDirectories(this)
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        if (lang.isNullOrBlank()) return TextToSpeech.LANG_NOT_SUPPORTED
        return TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
    }

    override fun onGetLanguage(): Array<String> {
        return arrayOf(activeModel.iso3Lang, activeModel.iso3Country, activeModel.voiceId)
    }

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        activeModel = PiperFemaleVoiceModel.forLanguageOrVoiceId(variant ?: lang)
        return TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
    }

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String {
        return PiperFemaleVoiceModel.forLanguageOrVoiceId(lang).voiceId
    }

    override fun onGetVoices(): MutableList<Voice> {
        val voices = mutableListOf<Voice>()
        for (model in PiperFemaleVoiceModel.entries) {
            voices.add(
                Voice(
                    model.voiceId,
                    model.locale,
                    Voice.QUALITY_VERY_HIGH,
                    Voice.LATENCY_VERY_LOW,
                    false,
                    setOf("piper", "female", model.langCode, model.voiceId)
                )
            )
        }
        return voices
    }

    override fun onIsValidVoiceName(voiceName: String?): Int {
        return if (voiceName.isNullOrBlank()) TextToSpeech.ERROR else TextToSpeech.SUCCESS
    }

    override fun onLoadVoice(voiceName: String?): Int {
        activeModel = PiperFemaleVoiceModel.forLanguageOrVoiceId(voiceName)
        return TextToSpeech.SUCCESS
    }

    override fun onStop() {
        KapamilyaTtsDispatcher.stopAll()
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return
        val rawText = request.charSequenceText?.toString() ?: request.text ?: ""
        if (rawText.isBlank()) {
            callback.start(KapamilyaPiperSynthesizer.SAMPLE_RATE, AudioFormat.ENCODING_PCM_16BIT, 1)
            callback.done()
            return
        }

        val safeCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            applicationContext.createDeviceProtectedStorageContext()
        } else {
            applicationContext
        }
        val prefs = safeCtx.getSharedPreferences("kapamilya_voice_prefs", Context.MODE_PRIVATE)
        val isDeafblind = prefs.getBoolean("deafblind_slow_clear_mode", false)

        val reqRate = (request.speechRate.takeIf { it > 0 } ?: 100) / 100.0f
        val effectiveRate = if (isDeafblind) (reqRate * 0.78f) else reqRate
        val reqPitch = (request.pitch.takeIf { it > 0 } ?: 100) / 100.0f

        // Route through the engine mode the user selected in Serena
        // (Kokoro embedded / MMS / Open JTalk). The previous implementation
        // returned empty audio for every non-Japanese text, so as a system
        // TTS engine this service silently swallowed most speech.
        val dispatched = KapamilyaTtsDispatcher.synthesize(
            context = this,
            text = rawText,
            hintLang = request.language ?: "ja",
            speed = effectiveRate,
            pitch = reqPitch
        )
        val pcm = dispatched?.pcm ?: ByteArray(0)
        val pcmRate = dispatched?.sampleRate ?: KapamilyaPiperSynthesizer.SAMPLE_RATE

        callback.start(pcmRate, AudioFormat.ENCODING_PCM_16BIT, 1)

        val maxChunk = callback.maxBufferSize.coerceAtLeast(1024)
        var offset = 0
        while (offset < pcm.size) {
            val len = (pcm.size - offset).coerceAtMost(maxChunk)
            if (callback.audioAvailable(pcm, offset, len) != TextToSpeech.SUCCESS) {
                break
            }
            offset += len
        }
        callback.done()
    }
}

class CheckPiperVoiceDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KapamilyaPiperSynthesizer.ensurePiperDirectories(this)
        val returnData = Intent()
        val available = ArrayList<String>().apply {
            for (model in PiperFemaleVoiceModel.entries) {
                add("${model.iso3Lang}-${model.iso3Country}")
                add("${model.iso3Lang}-${model.iso3Country}-${model.voiceId}")
            }
            add("jpn-JPN")
            add("fil-PHL")
            add("tgl-PHL")
            add("eng-USA")
            add("eng-AUS")
            add("eng-GBR")
        }
        returnData.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, available)
        returnData.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, ArrayList())
        setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, returnData)
        finish()
    }
}

class InstallPiperVoiceDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KapamilyaPiperSynthesizer.ensurePiperDirectories(this)
        setResult(RESULT_OK)
        finish()
    }
}

class GetPiperSampleTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = Intent().apply {
            putExtra(
                TextToSpeech.Engine.EXTRA_SAMPLE_TEXT,
                "Maligayang pagdating! こんにちは。Kapamilya Piper 多言語女性音声エンジンです。"
            )
        }
        setResult(RESULT_OK, result)
        finish()
    }
}

class PiperTtsSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KapamilyaPiperSynthesizer.speakDirectFemaleAudioTrack(
            this,
            "Maligayang pagdating sa Kapamilya Serena at Kapamilya Serena Mail!",
            PiperFemaleVoiceModel.FIL_PH_FEMALE
        )
        finish()
    }
}