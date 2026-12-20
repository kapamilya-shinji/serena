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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * KapamilyaKrisSoundEngine
 * フィリピンの伝統的な波刃の刀剣「クリス（カリス / Kris / Kalis）」
 * 本物の鍛造鋼・木鞘・真鍮ハバキ・風切り渦流（Vortex Shedding）物理モデリング音響合成エンジン (48kHz)
 *
 * v2 (2026-12): フリックとダブルタップだけ、res/raw の WAV（tools/sounds/kris_sound_synth.py で生成）を優先して鳴らす。
 * ほかの音は上の合成音のまま。WAV が読めないとき、または USE_LEGACY_SYNTH = true のときは合成音を使う。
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

    // 新しいカリスの音：フリック（serena_focus）、ダブルタップ（serena_click）、
    // 起動（serena_kris_draw）、終了（serena_kris_sheathe）、端（serena_edge）。
    // スクロールと戻るは v5.14.0 の音のまま。
    private val pcmDrawStartup = PcmSlot(R.raw.serena_kris_draw) { synthesizeKrisDrawStartup() }
    private val pcmDrawClick = PcmSlot(R.raw.serena_click) { synthesizeKrisDrawClick() }
    private val pcmSheatheShutdown = PcmSlot(R.raw.serena_kris_sheathe) { synthesizeKrisSheatheShutdown() }
    private val pcmSlashEdge = PcmSlot(R.raw.serena_edge) { synthesizeKrisSlashEdge() }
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

    /**
     * 1. 起動音（抜刀音 / Authentic Forged Steel Kris Unsheathing）
     * 鯉口を切る重低音 → 波刃（7つのうねり）が木鞘と真鍮の呑口を擦るリアルな金属摩擦音 → 切っ先が抜ける重厚な鋼の余韻
     */
    private fun synthesizeKrisDrawStartup(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.46).toInt()
        val buf = ShortArray(totalSamples)

        // State-variable resonant bandpass filters for realistic steel-on-wood/brass friction
        var bpLow1 = 0.0
        var bpBand1 = 0.0
        var bpLow2 = 0.0
        var bpBand2 = 0.0

        var modalPhase1 = 0.0
        var modalPhase2 = 0.0
        var modalPhase3 = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0
            val rawN = pseudoNoise(i + 1024)

            // (A) 0.000s - 0.048s: 鯉口を切る音 (Thumb breaking the seal of hardwood scabbard & brass collar)
            if (t < 0.048) {
                val woodEnv = exp(-t * 92.0)
                val brassEnv = exp(-t * 165.0)
                val woodThud = woodEnv * (
                    0.58 * sin(2.0 * Math.PI * 138.0 * t) +
                    0.36 * sin(2.0 * Math.PI * 276.0 * t) +
                    0.22 * sin(2.0 * Math.PI * 485.0 * t)
                )
                val collarRelease = brassEnv * (
                    0.35 * sin(2.0 * Math.PI * 790.0 * t) +
                    0.24 * sin(2.0 * Math.PI * 1260.0 * t) +
                    0.30 * rawN
                )
                sample += woodThud + collarRelease
            }

            // (B) 0.024s - 0.345s: 波刃の刀身が鞘を滑るリアルな金属擦過音 (Wavy Kris blade sliding scrape)
            if (t >= 0.024 && t < 0.345) {
                val progress = (t - 0.024) / 0.321
                // 7 waves of the traditional Moro Kris blade modulating friction pressure
                val krisWave = sin(2.0 * Math.PI * 6.5 * progress)
                val scrapeEnv = sin(Math.PI * progress).pow(0.85) * (0.76 + 0.24 * krisWave)

                // Low-mid steel body scrape frequency (340 Hz -> 1120 Hz)
                val cutoff1 = (340.0 + 780.0 * progress.pow(1.2) + 95.0 * krisWave).coerceIn(180.0, 2400.0)
                val f1 = 2.0 * sin(Math.PI * cutoff1 / SAMPLE_RATE)
                val q1 = 0.18
                bpLow1 += f1 * bpBand1
                val bpHigh1 = rawN - bpLow1 - q1 * bpBand1
                bpBand1 += f1 * bpHigh1

                // Upper steel edge hiss/scrape (920 Hz -> 2480 Hz)
                val cutoff2 = (920.0 + 1560.0 * progress.pow(1.3) + 180.0 * krisWave).coerceIn(400.0, 4800.0)
                val f2 = 2.0 * sin(Math.PI * cutoff2 / SAMPLE_RATE)
                val q2 = 0.14
                bpLow2 += f2 * bpBand2
                val bpHigh2 = pseudoNoise(i + 65536) - bpLow2 - q2 * bpBand2
                bpBand2 += f2 * bpHigh2

                // Subtle inharmonic forged-steel waveguide resonance excited by friction
                val bodyFreq = 510.0 + 340.0 * progress + 35.0 * krisWave
                modalPhase1 += 2.0 * Math.PI * bodyFreq / SAMPLE_RATE

                sample += scrapeEnv * (
                    0.56 * bpBand1 +
                    0.38 * bpBand2 +
                    0.18 * sin(modalPhase1) +
                    0.10 * sin(modalPhase1 * 2.14)
                )
            }

            // (C) 0.310s - 0.460s: 切っ先が鞘から抜け切る瞬間の重厚な鋼の響き (Blade tip clearing scabbard)
            if (t >= 0.310) {
                val ringT = t - 0.310
                val attack = min(1.0, ringT / 0.006)
                val bodyDecay = exp(-ringT * 19.0) * attack
                val edgeDecay = exp(-ringT * 28.0) * attack

                // Inharmonic forged steel bar modes (deep & authoritative, not high-pitched)
                modalPhase2 += 2.0 * Math.PI * 685.0 / SAMPLE_RATE
                modalPhase3 += 2.0 * Math.PI * 1418.0 / SAMPLE_RATE
                val lowWarmth = sin(2.0 * Math.PI * 292.0 * ringT)
                val highEdge = sin(2.0 * Math.PI * 2240.0 * ringT)

                sample += bodyDecay * (0.42 * lowWarmth + 0.38 * sin(modalPhase2)) +
                    edgeDecay * (0.24 * sin(modalPhase3) + 0.12 * highEdge)
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 29000.0).toInt().toShort()
        }
        return buf
    }

    /**
     * 2. 終了音（納刀音 / Authentic Forged Steel Kris Sheathing & Heavy Scabbard Lock）
     * 刀身が木鞘へ滑り込む摩擦音 → 鍔とハバキが鯉口に「カチン・コトン」と重厚に収まる本物の納刀音
     */
    private fun synthesizeKrisSheatheShutdown(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.44).toInt()
        val buf = ShortArray(totalSamples)

        var bpLow1 = 0.0
        var bpBand1 = 0.0
        var bpLow2 = 0.0
        var bpBand2 = 0.0
        var slidePhase = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0
            val rawN = pseudoNoise(i + 12000)

            // (A) 0.000s - 0.270s: 刀身を鞘へ滑り込ませる低中域の金属・木鞘摩擦音
            if (t < 0.270) {
                val progress = t / 0.270
                val krisWave = sin(2.0 * Math.PI * 5.5 * progress)
                val slideEnv = sin(Math.PI * progress).pow(0.8) * (0.78 + 0.22 * krisWave)

                val cutoff1 = (1060.0 - 720.0 * progress.pow(0.95) + 75.0 * krisWave).coerceIn(180.0, 2200.0)
                val f1 = 2.0 * sin(Math.PI * cutoff1 / SAMPLE_RATE)
                bpLow1 += f1 * bpBand1
                val bpHigh1 = rawN - bpLow1 - 0.22 * bpBand1
                bpBand1 += f1 * bpHigh1

                val cutoff2 = (1950.0 - 1250.0 * progress + 110.0 * krisWave).coerceIn(350.0, 3600.0)
                val f2 = 2.0 * sin(Math.PI * cutoff2 / SAMPLE_RATE)
                bpLow2 += f2 * bpBand2
                val bpHigh2 = pseudoNoise(i + 80000) - bpLow2 - 0.18 * bpBand2
                bpBand2 += f2 * bpHigh2

                val woodCavityFreq = 420.0 - 190.0 * progress
                slidePhase += 2.0 * Math.PI * woodCavityFreq / SAMPLE_RATE

                sample += slideEnv * (0.58 * bpBand1 + 0.30 * bpBand2 + 0.20 * sin(slidePhase))
            }

            // (B) 0.262s - 0.440s: 鍔とハバキが木鞘の呑口にガチッと収まる重厚なロック音
            if (t >= 0.262) {
                val lockT = t - 0.262
                val impactClick = exp(-lockT * 240.0) * pseudoNoise(i + 25000)
                val woodEnv = exp(-lockT * 48.0)
                val metalCollarEnv = exp(-lockT * 96.0)

                // Deep hardwood scabbard body thud (118 Hz, 238 Hz, 395 Hz)
                val woodBody = woodEnv * (
                    0.64 * sin(2.0 * Math.PI * 118.0 * lockT) +
                    0.42 * sin(2.0 * Math.PI * 238.0 * lockT) +
                    0.26 * sin(2.0 * Math.PI * 395.0 * lockT)
                )
                // Crisp brass/iron collar lock clack (740 Hz, 1190 Hz, 1760 Hz)
                val collarClack = metalCollarEnv * (
                    0.44 * sin(2.0 * Math.PI * 740.0 * lockT) +
                    0.28 * sin(2.0 * Math.PI * 1190.0 * lockT) +
                    0.18 * sin(2.0 * Math.PI * 1760.0 * lockT)
                )
                sample += 0.45 * impactClick + woodBody + collarClack
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 29000.0).toInt().toShort()
        }
        return buf
    }

    /**
     * 3. フリック音（剣を振る重厚な風切り音 / Authentic Heavy Blade Air-Swing Whoosh）
     * ピーという高い正弦波を完全排除し、重みのある刀身が空気を切り裂く乱流（Vortex Shedding）を合成
     */
    private fun synthesizeKrisSwingFlick(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.086).toInt()
        val buf = ShortArray(totalSamples)

        var low1 = 0.0
        var band1 = 0.0
        var low2 = 0.0
        var band2 = 0.0
        var subPhase = 0.0

        for (i in 0 until totalSamples) {
            val progress = i.toDouble() / totalSamples
            // Fast acceleration, heavy mid-swing peak, natural follow-through
            val swingCurve = sin(Math.PI * progress.pow(0.78)).pow(1.35)
            val krisFlutter = 0.86 + 0.14 * cos(2.0 * Math.PI * 3.0 * progress)

            val n1 = pseudoNoise(i + 30000)
            val n2 = pseudoNoise(i + 95000)

            // Heavy low-mid air displacement ("ブォンッ / シュッ": 140 Hz -> 460 Hz -> 150 Hz)
            val airCutoff1 = 140.0 + 320.0 * swingCurve
            val f1 = 2.0 * sin(Math.PI * airCutoff1 / SAMPLE_RATE)
            low1 += f1 * band1
            val high1 = n1 - low1 - 0.32 * band1
            band1 += f1 * high1

            // Sharp blade-edge air shear ("シュッ": 580 Hz -> 1380 Hz -> 480 Hz)
            val edgeCutoff2 = 520.0 + 860.0 * swingCurve
            val f2 = 2.0 * sin(Math.PI * edgeCutoff2 / SAMPLE_RATE)
            low2 += f2 * band2
            val high2 = n2 - low2 - 0.25 * band2
            band2 += f2 * high2

            // Sub-bass kinetic blade weight (90 Hz -> 165 Hz)
            val subFreq = 90.0 + 75.0 * swingCurve
            subPhase += 2.0 * Math.PI * subFreq / SAMPLE_RATE

            val sample = swingCurve * krisFlutter * (
                0.68 * band1 +
                0.36 * band2 +
                0.28 * sin(subPhase)
            )
            val clamped = max(-0.96, min(0.96, sample))
            buf[i] = (clamped * 27000.0).toInt().toShort()
        }
        return buf
    }

    /**
     * 4. タップ・選択実行音（鋭い斬撃音 / Authentic Blade Cut & Forged Steel Impact）
     * 高い電子音を廃し、鋭い風切りから重みのある刃の斬撃・手応えを表現
     */
    private fun synthesizeKrisDrawClick(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.118).toInt()
        val buf = ShortArray(totalSamples)

        var bpLow = 0.0
        var bpBand = 0.0
        var steelPhase1 = 0.0
        var steelPhase2 = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0
            val rawN = pseudoNoise(i + 45000)

            // (A) 0.000s - 0.046s: 鋭い踏み込みの風切り (Fast blade acceleration)
            if (t < 0.046) {
                val p = t / 0.046
                val whooshEnv = sin(Math.PI * p)
                val cutoff = 210.0 + 740.0 * p
                val f = 2.0 * sin(Math.PI * cutoff / SAMPLE_RATE)
                bpLow += f * bpBand
                val bpHigh = rawN - bpLow - 0.24 * bpBand
                bpBand += f * bpHigh
                sample += whooshEnv * (0.62 * bpBand + 0.25 * sin(2.0 * Math.PI * (120.0 + 90.0 * p) * t))
            }

            // (B) 0.024s - 0.118s: 刃が対象を断ち切る重厚な斬撃音 (Solid blade cleave & forged steel snap)
            if (t >= 0.024) {
                val cutT = t - 0.024
                val impactBurst = exp(-cutT * 185.0) * rawN
                val bodyEnv = exp(-cutT * 46.0)
                val steelEnv = exp(-cutT * 64.0)

                // Deep cut thud (155 Hz & 310 Hz)
                val bodyPunch = bodyEnv * (
                    0.58 * sin(2.0 * Math.PI * 155.0 * cutT) +
                    0.34 * sin(2.0 * Math.PI * 310.0 * cutT)
                )

                // Forged steel blade tension snap (640 Hz & 1340 Hz, inharmonic)
                steelPhase1 += 2.0 * Math.PI * 640.0 / SAMPLE_RATE
                steelPhase2 += 2.0 * Math.PI * 1340.0 / SAMPLE_RATE
                val steelRes = steelEnv * (0.36 * sin(steelPhase1) + 0.22 * sin(steelPhase2))

                sample += 0.48 * impactBurst + bodyPunch + steelRes
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 28500.0).toInt().toShort()
        }
        return buf
    }

    /**
     * 5. スクロール端・強斬撃音（重厚な大斬撃音 / Heavy Two-Handed Kris Cleave）
     */
    private fun synthesizeKrisSlashEdge(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.165).toInt()
        val buf = ShortArray(totalSamples)

        var bpLow = 0.0
        var bpBand = 0.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            var sample = 0.0
            val rawN = pseudoNoise(i + 60000)

            // (A) 0.000s - 0.085s: 豪快な大振りの風切り音
            if (t < 0.085) {
                val progress = t / 0.085
                val env = sin(Math.PI * progress)
                val cutoff = 150.0 + 580.0 * sin(Math.PI * progress)
                val f = 2.0 * sin(Math.PI * cutoff / SAMPLE_RATE)
                bpLow += f * bpBand
                val bpHigh = rawN - bpLow - 0.22 * bpBand
                bpBand += f * bpHigh

                sample += env * (0.65 * bpBand + 0.32 * sin(2.0 * Math.PI * 110.0 * t))
            }

            // (B) 0.055s - 0.165s: 重厚な一刀両断の斬撃インパクト
            if (t >= 0.055) {
                val cutT = t - 0.055
                val subEnv = exp(-cutT * 38.0)
                val steelEnv = exp(-cutT * 55.0)
                val shearBurst = exp(-cutT * 140.0) * rawN

                val heavyBody = subEnv * (
                    0.62 * sin(2.0 * Math.PI * 125.0 * cutT) +
                    0.40 * sin(2.0 * Math.PI * 260.0 * cutT)
                )
                val steelCleave = steelEnv * (
                    0.38 * sin(2.0 * Math.PI * 590.0 * cutT) +
                    0.24 * sin(2.0 * Math.PI * 1240.0 * cutT)
                )
                sample += 0.45 * shearBurst + heavyBody + steelCleave
            }

            val clamped = max(-0.98, min(0.98, sample))
            buf[i] = (clamped * 29000.0).toInt().toShort()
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
