package com.kapamilya.serena

import android.app.Activity
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * KapamilyaKrisSoundEngine
 * フィリピンの伝統的な波刃の刀剣・短剣「クリス（カリス / Kris / Kalis）」物理モデリング音響合成エンジン
 *
 * v2 (2026-12): フリックとダブルタップだけ、本物の刃物らしい res/raw の WAV（tools/sounds/kris_sound_synth.py で
 * 鋼の刃の固有振動・風切りをモデル化して生成）を優先して鳴らす。ほかの音は v1 のまま。
 * WAV が読めないとき、または USE_LEGACY_SYNTH = true のときは、従来の正弦波合成（v1）を使う。
 * v1 の WAV は tools/sounds/kris_v1_legacy/ に保管している。
 */
object KapamilyaKrisSoundEngine {

    private const val SAMPLE_RATE = 48000

    /** true にすると v1（Antigravity 版）の合成音に戻る。 */
    const val USE_LEGACY_SYNTH = false

    @Volatile private var appContext: Context? = null

    /** SoundAndHapticHelper / MainActivity から呼ぶ。res/raw の刃物音を読めるようにする。 */
    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }
    private val soundExecutor = Executors.newCachedThreadPool()
    @Volatile private var lastClickSoundMs = 0L
    @Volatile private var lastFlickSoundMs = 0L
    @Volatile private var lastEdgeSoundMs = 0L

    private class PcmSlot(private val resId: Int?, private val synth: () -> ShortArray) {
        @Volatile private var cached: ShortArray? = null
        @Volatile private var triedSample = false

        fun get(): ShortArray {
            if (resId != null && !USE_LEGACY_SYNTH && !triedSample && KapamilyaKrisSoundEngine.appContext != null) {
                triedSample = true
                KapamilyaKrisSoundEngine.loadRawPcm(resId)?.let { cached = it; return it }
            }
            cached?.let { return it }
            val s = synth()
            cached = s
            return s
        }
    }

    // 新しいカリスの音にするのはフリック（serena_focus）とダブルタップ（serena_click）だけ。
    // 起動・終了・端の音は従来どおり v1 の合成音（resId = null）。
    private val pcmDrawStartup = PcmSlot(null) { synthesizeKrisDrawStartup() }
    private val pcmDrawClick = PcmSlot(R.raw.serena_click) { synthesizeKrisDrawClick() }
    private val pcmSheatheShutdown = PcmSlot(null) { synthesizeKrisSheatheShutdown() }
    private val pcmSlashEdge = PcmSlot(null) { synthesizeKrisSlashEdge() }
    private val pcmSwingFlick = PcmSlot(R.raw.serena_focus) { synthesizeKrisSwingFlick() }

    /** 48 kHz / mono / 16-bit の PCM WAV を読む。形式が違えば null（v1 合成に戻る）。 */
    private fun loadRawPcm(resId: Int): ShortArray? {
        val ctx = appContext ?: return null
        return try {
            val bytes = ctx.resources.openRawResource(resId).use { it.readBytes() }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
            var pos = 12
            var rate = 0
            var channels = 0
            var bits = 0
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = bb.getInt(pos + 4)
                val body = pos + 8
                if (size < 0) return null
                if (id == "fmt " && body + 16 <= bytes.size) {
                    channels = bb.getShort(body + 2).toInt()
                    rate = bb.getInt(body + 4)
                    bits = bb.getShort(body + 14).toInt()
                } else if (id == "data") {
                    if (rate != SAMPLE_RATE || channels != 1 || bits != 16) return null
                    val n = min(size, bytes.size - body) / 2
                    val out = ShortArray(n)
                    for (i in 0 until n) out[i] = bb.getShort(body + i * 2)
                    return out
                }
                pos = body + size + (size and 1)
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun pseudoNoise(idx: Int): Double {
        var n = (idx.toLong() * 747796405L + 2891336453L) and 0xFFFFFFFFL
        val shift = ((n ushr 28) + 4).toInt()
        n = ((n ushr shift) xor n) * 277803737L and 0xFFFFFFFFL
        n = (n ushr 22) xor n
        return ((n and 0xFFFFL).toDouble() / 32768.0) - 1.0
    }

    private fun synthesizeKrisDrawStartup(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.38).toInt()
        val buf = ShortArray(totalSamples)
        var phase1 = 0.0
        var phase2 = 0.0
        var phase3 = 0.0
        var lpNoise = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0

            if (t < 0.032) {
                val env = exp(-t * 140.0)
                sample += env * (0.55 * sin(2.0 * Math.PI * 1920.0 * t) +
                        0.35 * sin(2.0 * Math.PI * 3840.0 * t) +
                        0.25 * pseudoNoise(i))
            }

            if (t >= 0.020 && t < 0.260) {
                val progress = (t - 0.020) / 0.240
                val waveMod = sin(2.0 * Math.PI * 7.0 * progress)
                val amEnv = sin(Math.PI * progress) * (0.72 + 0.28 * waveMod)
                val scrapeFreq = 980.0 + 1650.0 * progress.pow(1.15) + 195.0 * waveMod
                phase1 += 2.0 * Math.PI * scrapeFreq / SAMPLE_RATE

                val rawN = pseudoNoise(i + 1000)
                lpNoise = 0.82 * lpNoise + 0.18 * rawN
                val hpMetalNoise = rawN - lpNoise

                sample += amEnv * (0.48 * sin(phase1) + 0.28 * sin(phase1 * 2.41) + 0.32 * hpMetalNoise)
            }

            if (t >= 0.170) {
                val ringT = t - 0.170
                val ringEnv = exp(-ringT * 14.5) * min(1.0, ringT / 0.012)
                phase2 += 2.0 * Math.PI * 2637.02 / SAMPLE_RATE
                phase3 += 2.0 * Math.PI * 3951.07 / SAMPLE_RATE
                val e8 = sin(2.0 * Math.PI * 5274.04 * ringT)
                sample += ringEnv * (0.52 * sin(phase2) + 0.30 * sin(phase3) + 0.18 * e8)
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 28000.0).toInt().toShort()
        }
        return buf
    }

    private fun synthesizeKrisDrawClick(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.155).toInt()
        val buf = ShortArray(totalSamples)
        var phase1 = 0.0
        var phase2 = 0.0
        var lpNoise = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0

            if (t < 0.018) {
                val env = exp(-t * 190.0)
                sample += env * (0.60 * sin(2.0 * Math.PI * 2150.0 * t) +
                        0.35 * sin(2.0 * Math.PI * 4300.0 * t))
            }

            if (t >= 0.010 && t < 0.105) {
                val progress = (t - 0.010) / 0.095
                val waveMod = sin(2.0 * Math.PI * 5.0 * progress)
                val amEnv = sin(Math.PI * progress) * (0.75 + 0.25 * waveMod)
                val freq = 1220.0 + 1850.0 * progress + 170.0 * waveMod
                phase1 += 2.0 * Math.PI * freq / SAMPLE_RATE

                val rawN = pseudoNoise(i + 5000)
                lpNoise = 0.80 * lpNoise + 0.20 * rawN
                val hpNoise = rawN - lpNoise

                sample += amEnv * (0.50 * sin(phase1) + 0.25 * sin(phase1 * 2.3) + 0.28 * hpNoise)
            }

            if (t >= 0.068) {
                val ringT = t - 0.068
                val ringEnv = exp(-ringT * 28.0) * min(1.0, ringT / 0.006)
                phase2 += 2.0 * Math.PI * 2960.0 / SAMPLE_RATE
                sample += ringEnv * (0.55 * sin(phase2) + 0.30 * sin(phase2 * 1.5))
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 28000.0).toInt().toShort()
        }
        return buf
    }

    private fun synthesizeKrisSheatheShutdown(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.35).toInt()
        val buf = ShortArray(totalSamples)
        var phase1 = 0.0
        var lpNoise = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0

            if (t < 0.240) {
                val progress = t / 0.240
                val waveMod = sin(2.0 * Math.PI * 6.0 * progress)
                val amEnv = sin(Math.PI * progress) * (0.74 + 0.26 * waveMod)
                val freq = 2350.0 - 1580.0 * progress.pow(0.9) + 150.0 * waveMod
                phase1 += 2.0 * Math.PI * freq / SAMPLE_RATE

                val rawN = pseudoNoise(i + 9000)
                lpNoise = 0.78 * lpNoise + 0.22 * rawN

                sample += amEnv * (0.42 * sin(phase1) + 0.22 * sin(phase1 * 1.85) + 0.32 * lpNoise)
            }

            if (t >= 0.235) {
                val lockT = t - 0.235
                val woodEnv = exp(-lockT * 58.0)
                val brassEnv = exp(-lockT * 95.0)
                val woodRes = woodEnv * (0.62 * sin(2.0 * Math.PI * 390.0 * lockT) +
                        0.35 * sin(2.0 * Math.PI * 780.0 * lockT))
                val brassSnap = brassEnv * (0.50 * sin(2.0 * Math.PI * 1680.0 * lockT) +
                        0.30 * pseudoNoise(i + 15000))
                sample += woodRes + brassSnap
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 28000.0).toInt().toShort()
        }
        return buf
    }

    private fun synthesizeKrisSlashEdge(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.130).toInt()
        val buf = ShortArray(totalSamples)
        var phase1 = 0.0
        var lpNoise = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0

            if (t < 0.075) {
                val progress = t / 0.075
                val env = sin(Math.PI * progress)
                val swoopFreq = 1850.0 * exp(-progress * 1.75) + 220.0
                phase1 += 2.0 * Math.PI * swoopFreq / SAMPLE_RATE

                val rawN = pseudoNoise(i + 20000)
                lpNoise = 0.72 * lpNoise + 0.28 * rawN
                val cleaveNoise = rawN - lpNoise * 0.5

                sample += env * (0.48 * sin(phase1) + 0.45 * cleaveNoise)
            }

            if (t >= 0.052) {
                val cutT = t - 0.052
                val cutEnv = exp(-cutT * 52.0)
                val steelSnap = 0.55 * sin(2.0 * Math.PI * 1420.0 * cutT) +
                        0.35 * sin(2.0 * Math.PI * 2840.0 * cutT) +
                        0.40 * sin(2.0 * Math.PI * 260.0 * cutT)
                sample += cutEnv * steelSnap
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 28000.0).toInt().toShort()
        }
        return buf
    }

    private fun synthesizeKrisSwingFlick(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.056).toInt()
        val buf = ShortArray(totalSamples)
        var phase1 = 0.0
        var lp1 = 0.0
        var lp2 = 0.0

        for (i in 0 until totalSamples) {
            val progress = i.toDouble() / totalSamples
            val env = sin(Math.PI * progress).pow(1.45)
            val waveMod = 0.82 + 0.18 * sin(2.0 * Math.PI * 3.0 * progress)

            val whistleFreq = 580.0 + 640.0 * sin(Math.PI * progress)
            phase1 += 2.0 * Math.PI * whistleFreq / SAMPLE_RATE

            val rawN = pseudoNoise(i + 30000)
            lp1 = 0.76 * lp1 + 0.24 * rawN
            lp2 = 0.88 * lp2 + 0.12 * lp1
            val bandWhoosh = lp1 - lp2

            val sample = env * waveMod * (0.42 * sin(phase1) + 0.18 * sin(phase1 * 2.0) + 0.58 * bandWhoosh)
            val clamped = max(-0.95, min(0.95, sample))
            buf[i] = (clamped * 25000.0).toInt().toShort()
        }
        return buf
    }

    private fun playPcmAsync(samples: ShortArray, leftVol: Float = 1.0f, rightVol: Float = 1.0f) {
        soundExecutor.execute {
            var track: AudioTrack? = null
            try {
                val byteSize = samples.size * 2
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(byteSize, AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(samples, 0, samples.size)
                track.setStereoVolume(leftVol.coerceIn(0f, 1f), rightVol.coerceIn(0f, 1f))
                track.play()
                val sleepMs = ((samples.size * 1000L) / SAMPLE_RATE) + 45L
                Thread.sleep(sleepMs)
            } catch (_: Throwable) {
            } finally {
                try {
                    track?.stop()
                } catch (_: Throwable) {}
                try {
                    track?.release()
                } catch (_: Throwable) {}
            }
        }
    }

    fun playKrisDrawStartup() = playPcmAsync(pcmDrawStartup.get(), 1.0f, 1.0f)

    fun playKrisDrawClick(leftVol: Float = 1.0f, rightVol: Float = 1.0f) {
        val now = SystemClock.uptimeMillis()
        if (now - lastClickSoundMs < 70L) return
        lastClickSoundMs = now
        playPcmAsync(pcmDrawClick.get(), leftVol, rightVol)
    }

    fun playKrisSheatheShutdown() = playPcmAsync(pcmSheatheShutdown.get(), 1.0f, 1.0f)

    fun playKrisSlashEdge() {
        val now = SystemClock.uptimeMillis()
        if (now - lastEdgeSoundMs < 140L) return
        lastEdgeSoundMs = now
        playPcmAsync(pcmSlashEdge.get(), 1.0f, 1.0f)
    }

    fun playKrisSwingFlick(leftVol: Float = 0.9f, rightVol: Float = 0.9f) {
        val now = SystemClock.uptimeMillis()
        if (now - lastFlickSoundMs < 40L) return
        lastFlickSoundMs = now
        playPcmAsync(pcmSwingFlick.get(), leftVol, rightVol)
    }

    fun attachToActivity(activity: Activity) {
        init(activity)
        if (!SerenaScreenReaderService.isServiceRunning()) {
            playKrisDrawStartup()
        }
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onRequestSendAccessibilityEvent(
                host: ViewGroup,
                child: View,
                event: AccessibilityEvent
            ): Boolean {
                if (!SerenaScreenReaderService.isServiceRunning()) {
                    when (event.eventType) {
                        AccessibilityEvent.TYPE_VIEW_CLICKED -> playKrisDrawClick()
                        AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED,
                        AccessibilityEvent.TYPE_VIEW_FOCUSED -> playKrisSwingFlick()
                        AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                            if (!child.canScrollVertically(-1) || !child.canScrollVertically(1)) {
                                playKrisSlashEdge()
                            }
                        }
                    }
                }
                return super.onRequestSendAccessibilityEvent(host, child, event)
            }
        }
    }
}
