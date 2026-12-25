package com.kapamilya.serena.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.ConcurrentHashMap

/**
 * KapamilyaMmsSynthesizer
 *
 * On-device speech synthesis with Meta MMS (Massively Multilingual Speech)
 * VITS models, run by the sherpa-onnx runtime (Apache-2.0). MMS covers
 * 1,100+ languages as Meta publishes them (Serena maps 8 of them, see KapamilyaMmsModelManager.VERIFIED_CODES;
 * Tagalog goes to Google) — including a native Cebuano (`ceb`) model — which makes
 * it the coverage layer of the hybrid engine: the Kokoro-82M studio route
 * stays the high-quality default, and MMS speaks the languages nothing else
 * on the device can.
 *
 * Behaviour contract (mirrors KapamilyaPiperSynthesizer):
 * - Synthesis + playback happen on the caller's thread (the voice bridge's
 *   background executor); audio streams into an [AudioTrack] chunk by chunk
 *   so long utterances start speaking immediately.
 * - [speakDirectAudioTrack] returns false when the language model is not
 *   installed or fails to load, so the caller can fall back to another
 *   engine and speech never dies silently.
 * - MMS consumes RAW orthography. Callers must pass the original segment
 *   text, never the G2P / phonetic respelling prepared for system TTS.
 * - MMS models are single-speaker (sid 0) and synthesise at 16 kHz.
 *
 * Author: Shinji Sakiyama <shinjisakiyama@gmail.com>
 * Three Core Pillars: Bayanihan • Magna Carta • Kapamilya
 */
object KapamilyaMmsSynthesizer {

    private const val TAG = "KapamilyaMmsSynth"

    private val engines = ConcurrentHashMap<String, OfflineTts>()

    @Volatile
    private var currentTrack: AudioTrack? = null

    /** Incremented on every stop/flush; stale synthesis callbacks see a mismatch and abort. */
    @Volatile
    private var playbackGeneration = 0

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

    private fun getOrCreateEngine(context: Context, code3: String): OfflineTts? {
        engines[code3]?.let { return it }
        val mgr = KapamilyaMmsModelManager
        if (!mgr.isInstalled(context, code3)) {
            // Test builds bundle every model in assets: extract on first
            // use so speech works immediately after install.
            mgr.extractBundledIfPresent(context, code3)
        }
        if (!mgr.isInstalled(context, code3)) return null
        if (!mgr.verifyIntegrity(context, code3)) {
            Log.w(TAG, "MMS model integrity check failed for $code3; refusing to load")
            return null
        }
        return try {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = mgr.modelFile(context, code3).absolutePath,
                        tokens = mgr.tokensFile(context, code3).absolutePath,
                        lexicon = "",
                        dataDir = ""
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                maxNumSentences = 1
            )
            val tts = OfflineTts(null, config)
            engines[code3] = tts
            Log.i(TAG, "MMS engine ready for $code3 (sampleRate=${tts.sampleRate()})")
            tts
        } catch (e: Throwable) {
            // Throwable, not just Exception: a failed native library load
            // surfaces as UnsatisfiedLinkError (an Error) and must degrade
            // to the fallback route, never crash the host process.
            Log.w(TAG, "MMS engine init failed for $code3: ${e.message}")
            null
        }
    }

    /**
     * Synthesise [text] to PCM16 mono (no playback) for the Android
     * TTS-service path ([KapamilyaTtsDispatcher]). Returns null when the
     * model is missing or synthesis fails, so the caller can fall back.
     */
    fun synthesizePcm(
        context: Context,
        text: String,
        code3: String,
        speedMultiplier: Float = 1.0f
    ): KapamilyaPcmResult? {
        if (text.isBlank()) return KapamilyaPcmResult(ByteArray(0), 16000)
        val tts = getOrCreateEngine(context, code3) ?: return null
        return try {
            val audio = tts.generate(text, 0, speedMultiplier.coerceIn(0.5f, 2.0f))
            KapamilyaPcmResult(
                KapamilyaKokoroSynthesizer.floatToPcm16(audio.samples),
                tts.sampleRate()
            )
        } catch (e: Throwable) {
            Log.w(TAG, "MMS PCM synthesis failed for $code3: ${e.message}")
            null
        }
    }

    /**
     * Synthesise [text] with the MMS model for [code3] and play it directly.
     *
     * @return true when the utterance was handled by MMS; false when the
     * caller should fall back to another engine (model missing/unloadable).
     */
    fun speakDirectAudioTrack(
        context: Context,
        text: String,
        code3: String,
        speedMultiplier: Float = 1.0f,
        flush: Boolean = true
    ): Boolean {
        if (text.isBlank()) return true
        val tts = getOrCreateEngine(context, code3) ?: return false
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
        var framesWritten = 0
        return try {
            track.play()
            val speed = speedMultiplier.coerceIn(0.5f, 2.0f)
            // 5.15.3: a real callback class; a plain lambda made sherpa-onnx's native code stop Serena.
            tts.generateWithCallback(text, 0, speed, SherpaSamplesCallback { samples ->
                if (myGeneration != playbackGeneration) {
                    false // stopped or flushed: abort synthesis
                } else {
                    writeAll(track, samples)
                    framesWritten += samples.size
                    true
                }
            })
            // 5.15.10: wait until the end has been heard. A streaming track never leaves the "playing" state
            // by itself, so waiting for that kept Serena waiting after MMS had finished reading (the same
            // hole Kokoro had). Now wait for the play position to reach what was written, with a time limit.
            if (myGeneration == playbackGeneration && framesWritten > 0) {
                // A track starts only once its buffer has been filled; very short speech needs the rest filled up.
                val bufFrames = try { track.bufferSizeInFrames } catch (_: Exception) { 0 }
                if (framesWritten < bufFrames) {
                    writeAll(track, FloatArray(bufFrames - framesWritten))
                }
                val left = (framesWritten - track.playbackHeadPosition).coerceAtLeast(0) * 1000L / sampleRate
                val deadline = android.os.SystemClock.elapsedRealtime() + left + 1000L
                while (myGeneration == playbackGeneration && track.playbackHeadPosition < framesWritten &&
                    android.os.SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(10)
                }
            }
            true
        } catch (e: Throwable) {
            Log.w(TAG, "MMS synthesis failed for $code3: ${e.message}")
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
