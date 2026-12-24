package com.kapamilya.serena.speech

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android does not say whether a voice is female or male, and voice names such as
 * "fil-ph-x-fid-local" don't either. So Serena listens: it has each installed voice of a
 * language say one short sentence into a file (nothing is played or sent anywhere), measures
 * the voice's pitch, and remembers it. A typical female voice is above about 165 Hz, a
 * male voice below about 150 Hz. The result is kept, so each voice is measured only once.
 */
object SerenaVoiceGenderProbe {
    private const val TAG = "SerenaVoiceProbe"
    private const val PREFS = "serena_voice_probe2"
    private const val FEMALE_HZ = 165f
    private const val MALE_HZ = 150f

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null
    private val running = ConcurrentHashMap<String, Boolean>()
    private val thread by lazy { HandlerThread("serena-voice-probe").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }

    fun init(context: Context) {
        if (prefs != null) return
        appContext = context.applicationContext
        prefs = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(context, PREFS)
    }

    /** Measured pitch of the voice in Hz, or null when not measured yet. */
    fun pitchOf(voiceName: String): Float? = prefs?.getFloat("f0_$voiceName", -1f)?.takeIf { it > 0f }

    /** true = female, false = male, null = not measured or in between. */
    fun measuredFemale(voiceName: String): Boolean? {
        val f0 = pitchOf(voiceName) ?: return null
        return when {
            f0 >= FEMALE_HZ -> true
            f0 < MALE_HZ -> false
            else -> null
        }
    }

    private fun sampleText(lang: String): String = when (lang) {
        "fil", "tl", "tgl" -> "Magandang araw sa iyo. Kumusta ka ngayon?"
        "ja" -> "こんにちは。今日はいい天気ですね。"
        "es" -> "Hola, buenos días. ¿Cómo estás hoy?"
        else -> "Hello, good morning. How are you today?"
    }

    /**
     * Measures, in the background, every installed (offline) voice in [voices] that hasn't been
     * measured yet, using its own TextToSpeech of the engine [enginePackage]. [onDone] runs when
     * at least one new voice was measured.
     */
    fun probeAsync(enginePackage: String?, lang: String, voices: List<Voice>, onDone: (() -> Unit)? = null) {
        val ctx = appContext ?: return
        val installed = voices.filter { !(it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) ?: false) }
        val offline = installed.filter { !it.isNetworkConnectionRequired }
        // Offline voices first. Only when none of them turned out female are the voices that
        // need the internet measured too (a few seconds of data, once).
        val offlineHasFemale = offline.any { measuredFemale(it.name) == true }
        val offlineAllMeasured = offline.all { pitchOf(it.name) != null }
        val todo = (if (offlineAllMeasured && !offlineHasFemale) installed else offline)
            .filter { pitchOf(it.name) == null }.take(8)
        if (todo.isEmpty()) return
        val key = "${enginePackage ?: "default"}:$lang"
        if (running.putIfAbsent(key, true) != null) return
        handler.post {
            var measured = 0
            var tts: TextToSpeech? = null
            try {
                val ready = CountDownLatch(1)
                var ok = false
                tts = TextToSpeech(ctx, { status -> ok = status == TextToSpeech.SUCCESS; ready.countDown() }, enginePackage)
                if (!ready.await(10, TimeUnit.SECONDS) || !ok) return@post
                val t = tts!!
                val done = ConcurrentHashMap<String, CountDownLatch>()
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { utteranceId?.let { done[it]?.countDown() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { utteranceId?.let { done[it]?.countDown() } }
                })
                val dir = File(com.kapamilya.serena.SafeContextUtils.getSafeContext(ctx).cacheDir, "voice-probe").apply { mkdirs() }
                for ((i, v) in todo.withIndex()) {
                    try {
                        // 5.15.1: only measure when the engine really switched to this voice.
                        if (t.setVoice(v) != TextToSpeech.SUCCESS) continue
                        val f = File(dir, "p$i.wav")
                        f.delete()
                        val id = "probe_$i"
                        val latch = CountDownLatch(1)
                        done[id] = latch
                        t.synthesizeToFile(sampleText(lang), Bundle(), f, id)
                        latch.await(15, TimeUnit.SECONDS)
                        val f0 = if (f.length() > 2000) medianPitch(f) else null
                        f.delete()
                        if (f0 != null) {
                            prefs?.edit()?.putFloat("f0_${v.name}", f0)?.apply()
                            measured++
                            Log.i(TAG, "${v.name}: about ${f0.toInt()} Hz")
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG, "Could not measure ${v.name}: ${e.message}")
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Voice probe failed: ${e.message}")
            } finally {
                try { tts?.shutdown() } catch (_: Throwable) {}
                running.remove(key)
            }
            if (measured > 0) try { onDone?.invoke() } catch (_: Throwable) {}
        }
    }

    /** Median fundamental frequency of a 16-bit PCM WAV file, by autocorrelation. */
    private fun medianPitch(file: File): Float? {
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(minOf(raf.length(), 4096L).toInt())
            raf.readFully(header)
            // Find "fmt " and "data" chunks.
            var pos = 12
            var rate = 0
            var bits = 16
            var channels = 1
            var dataStart = -1
            var dataLen = 0
            while (pos + 8 <= header.size) {
                val id = String(header, pos, 4, Charsets.US_ASCII)
                val len = le32(header, pos + 4)
                if (id == "fmt ") {
                    channels = le16(header, pos + 10)
                    rate = le32(header, pos + 12)
                    bits = le16(header, pos + 22)
                } else if (id == "data") {
                    dataStart = pos + 8
                    dataLen = len
                    break
                }
                pos += 8 + len + (len and 1)
            }
            if (rate <= 0 || bits != 16 || dataStart < 0) return null
            val total = ((raf.length() - dataStart).coerceAtMost(if (dataLen > 0) dataLen.toLong() else Long.MAX_VALUE)).toInt()
            val bytes = ByteArray(total.coerceAtMost(rate * 2 * channels * 6))
            raf.seek(dataStart.toLong())
            raf.readFully(bytes)
            val n = bytes.size / (2 * channels)
            val x = FloatArray(n) { i ->
                val o = i * 2 * channels
                ((bytes[o].toInt() and 0xFF) or (bytes[o + 1].toInt() shl 8)).toShort() / 32768f
            }
            val frame = (rate * 0.04).toInt()
            val minLag = rate / 400
            val maxLag = rate / 70
            val pitches = ArrayList<Float>()
            var start = 0
            while (start + frame + maxLag < n) {
                var energy = 0f
                for (i in start until start + frame) energy += x[i] * x[i]
                if (energy / frame > 1e-4f) {
                    var best = 0f
                    var bestLag = 0
                    for (lag in minLag..maxLag) {
                        var s = 0f
                        for (i in start until start + frame) s += x[i] * x[i + lag]
                        if (s > best) { best = s; bestLag = lag }
                    }
                    if (bestLag > 0 && best / energy > 0.5f) pitches.add(rate.toFloat() / bestLag)
                }
                start += frame / 2
            }
            if (pitches.size < 5) return null
            pitches.sort()
            return pitches[pitches.size / 2]
        }
    }

    private fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun le32(b: ByteArray, o: Int) = le16(b, o) or (le16(b, o + 2) shl 16)
}
