/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 * Licensed under the Apache License, Version 2.0
 */

package com.kapamilya.serena.speech

import android.content.Context
import android.os.Build
import android.util.Log

/** PCM16 mono synthesis result plus the sample rate the PCM was rendered at. */
class KapamilyaPcmResult(val pcm: ByteArray, val sampleRate: Int)

/**
 * KapamilyaTtsDispatcher
 *
 * Single PCM-producing entry point behind Serena's Android TTS services.
 *
 * Why this exists: the engine modes selected in Serena (Kokoro embedded,
 * MMS multilingual, Open JTalk, ...) were previously reachable only from
 * the in-app voice bridge. The registered system TTS services never
 * consulted the selected mode — the "Piper" service silently returned
 * empty audio for every non-Japanese text, and the Open JTalk service
 * could only ever speak Japanese — so system-wide speech ignored the
 * chosen engine entirely. This dispatcher routes a system TTS request
 * through the SAME engine selection the user picked in Serena:
 *
 * - Kokoro embedded (Kokoro-82M) covers en, and ja when the user chose a Kokoro mode.
 * - MMS covers tl / ceb / en / es (and more) once its model is downloaded;
 *   a missing model is requested for next time and the request falls
 *   through to the next engine instead of going silent.
 * - Open JTalk covers Japanese (and any text containing kana).
 *
 * Every route degrades to the next engine on failure; null is returned
 * only when no offline engine can speak the text at all.
 */
object KapamilyaTtsDispatcher {

    private const val TAG = "KapamilyaTtsDispatch"
    // 未展開の書式プレースホルダ（%1$s 等）の検出用（音声への生漏れ防止）。
    private val RAW_FORMAT_SPECIFIER = Regex("%\\d+\\$[a-zA-Z]")
    private const val PREFS_NAME = "kapamilya_voice_prefs"

    fun synthesize(
        context: Context,
        text: String,
        hintLang: String = "ja",
        speed: Float = 1.0f,
        pitch: Float = 1.0f
    ): KapamilyaPcmResult? {
        if (text.isBlank()) return KapamilyaPcmResult(ByteArray(0), 24000)
        // 書式テンプレート生読み防止シールド: 未展開の %1$s 等は記号だけ除去して合成し直す。
        if (RAW_FORMAT_SPECIFIER.containsMatchIn(text)) {
            android.util.Log.w(TAG, "Speech shield: stripped raw format specifiers: $text")
            val cleaned = RAW_FORMAT_SPECIFIER.replace(text, "").replace(Regex("\\s{2,}"), " ").trim()
            if (cleaned.isBlank()) return KapamilyaPcmResult(ByteArray(0), 24000)
            return synthesize(context, cleaned, hintLang, speed, pitch)
        }
        val safeCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.applicationContext.createDeviceProtectedStorageContext()
        } else {
            context.applicationContext
        }
        val lang = KapamilyaVoiceBridge.detectSegmentLanguage(text, hintLang)
        val prefs = safeCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = KapamilyaEngineMode.fromId(
            prefs.getString(KapamilyaVoiceBridge.KEY_ENGINE_MODE, null)
        )

        fun kokoro(): KapamilyaPcmResult? {
            val key = KapamilyaKokoroSynthesizer.langKeyForSegment(lang) ?: return null
            val chosen = mode == KapamilyaEngineMode.KOKORO_EMBEDDED || mode == KapamilyaEngineMode.KOKORO_STUDIO
            // Japanese is Kokoro's only when the user chose Kokoro; the other modes keep their Japanese voice.
            if (key == "ja" && !chosen) return null
            if (chosen) {
                // The user picked Kokoro: fetch its model once if this build lacks it.
                KapamilyaKokoroSynthesizer.ensureModelAsync(safeCtx)
            }
            if (key == "ja") return kokoroJapaneseMixed(safeCtx, text, speed)
            return KapamilyaKokoroSynthesizer.synthesizePcm(safeCtx, text, key, speed)
        }

        fun mms(): KapamilyaPcmResult? {
            val code3 = KapamilyaMmsModelManager.code3ForLanguage(lang) ?: return null
            if (!KapamilyaMmsModelManager.isInstalled(safeCtx, code3)) {
                KapamilyaMmsModelManager.extractBundledIfPresent(safeCtx, code3)
            }
            if (!KapamilyaMmsModelManager.isInstalled(safeCtx, code3)) {
                KapamilyaMmsModelManager.ensureModelAsync(safeCtx, code3)
                return null
            }
            return KapamilyaMmsSynthesizer.synthesizePcm(safeCtx, text, code3, speed)
        }

        fun piper(): KapamilyaPcmResult? {
            val model = PiperFemaleVoiceModel.forLanguageOrVoiceId(lang)
            // Only reached in Piper mode: fetch this language's voice once if missing.
            KapamilyaPiperSynthesizer.ensureVoiceAsync(safeCtx, model)
            return KapamilyaPiperSynthesizer.synthesizePcm(safeCtx, text, model, speed, pitch)
        }

        fun jtalk(): KapamilyaPcmResult? {
            if (!lang.startsWith("ja") && !KapamilyaVoiceBridge.hasJapaneseKana(text)) return null
            val pcm = KapamilyaOpenJTalkSynthesizer.synthesizePcm48kHz(
                context = safeCtx,
                text = text,
                voiceModel = KapamilyaOpenJTalkSynthesizer.getSelectedVoiceModel(safeCtx),
                speedMultiplier = speed,
                pitchMultiplier = pitch
            )
            return if (pcm.isNotEmpty()) KapamilyaPcmResult(pcm, 48000) else null
        }

        // 5.14.2: an engine that throws must never take the app down; it is skipped instead,
        // and the caller falls back to the system voice. A native crash is caught at the next
        // start by EngineCrashGuard.
        fun safe(engine: String, block: () -> KapamilyaPcmResult?): KapamilyaPcmResult? {
            if (EngineCrashGuard.isDisabled(safeCtx, engine)) return null
            EngineCrashGuard.begin(safeCtx, engine)
            return try {
                block()
            } catch (t: Throwable) {
                Log.e(TAG, "Engine $engine failed: ${t.message}", t)
                null
            } finally {
                EngineCrashGuard.end(safeCtx)
            }
        }
        val k = { safe("kokoro_embedded") { kokoro() } }
        // 5.14.8: Tagalog never goes to Meta MMS (it has only a male Tagalog voice); returning
        // nothing here lets the caller use the system's (Google's female) Filipino voice.
        val isTagalog = lang.lowercase().let { it.startsWith("fil") || it.startsWith("tl") || it == "tgl" }
        // 5.15.20: Russian with the female voice chosen goes to the phone's engine too, not to MMS.
        val isRussianFemale = mode == KapamilyaEngineMode.PIPER_FEMALE && lang.lowercase().startsWith("ru") &&
            KapamilyaPiperSynthesizer.russianFemaleChosen(safeCtx)
        val m = { if (isTagalog || isRussianFemale) null else safe("mms") { mms() } }
        val j = { safe("open_jtalk") { jtalk() } }
        val pi = { safe("piper_female") { piper() } }
        val result = when (mode) {
            KapamilyaEngineMode.KOKORO_EMBEDDED, KapamilyaEngineMode.KOKORO_STUDIO -> k() ?: m() ?: j()
            KapamilyaEngineMode.MMS_MULTILINGUAL -> m() ?: k() ?: j()
            KapamilyaEngineMode.OPEN_JTALK -> j() ?: k() ?: m()
            KapamilyaEngineMode.PIPER_FEMALE -> pi() ?: j() ?: k() ?: m()
            else -> k() ?: m() ?: j()
        }
        if (result == null) {
            Log.w(TAG, "No offline engine could synthesise lang=$lang mode=$mode")
        }
        return result
    }

    /**
     * Japanese text with English words in it: each part with Kokoro's own voice for that language,
     * as the voice bridge does. Null when a part is in a language Kokoro doesn't read here.
     */
    private fun kokoroJapaneseMixed(context: Context, text: String, speed: Float): KapamilyaPcmResult? {
        val segments = KapamilyaVoiceBridge.splitMultilingualSegments(text, hintLang = "ja")
        if (segments.size <= 1) return KapamilyaKokoroSynthesizer.synthesizePcm(context, text, "ja", speed)
        val pcm = java.io.ByteArrayOutputStream()
        var rate = 24000
        for (seg in segments) {
            val key = KapamilyaKokoroSynthesizer.langKeyForSegment(seg.langCode) ?: return null
            val part = KapamilyaKokoroSynthesizer.synthesizePcm(context, seg.text, key, speed) ?: return null
            // English words Kokoro doesn't know are spelled out; if a part still has no sound, don't leave it out silently.
            if (part.pcm.isEmpty() && seg.text.any { it.isLetterOrDigit() }) return null
            rate = part.sampleRate
            pcm.write(part.pcm)
        }
        return KapamilyaPcmResult(pcm.toByteArray(), rate)
    }

    /** Stop every direct-audio synthesizer (TTS service onStop). */
    fun stopAll() {
        try { KapamilyaKokoroSynthesizer.stopAudioTrack() } catch (_: Throwable) {}
        try { KapamilyaMmsSynthesizer.stopAudioTrack() } catch (_: Throwable) {}
        try { KapamilyaOpenJTalkSynthesizer.stopAudioTrack() } catch (_: Throwable) {}
        try { KapamilyaPiperSynthesizer.stopAudioTrack() } catch (_: Throwable) {}
    }
}
