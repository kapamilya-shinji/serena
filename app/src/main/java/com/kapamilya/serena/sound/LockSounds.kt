package com.kapamilya.serena.sound

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * 5.15.15 (Shinji: "普通の鍵開ける音と閉める音"): a door key locking and unlocking, for the screen lock.
 *
 * Written here from scratch. Locking: the key turns with a short scrape and the bolt shoots home with
 * one heavy, low "kachunk". Unlocking: the bolt pulls back with two light, rising clicks and a small
 * spring ring. The two are built to be told apart by ear alone: low and final for locking, light and
 * rising for unlocking.
 */
object LockSounds {
    private const val RATE = 44100
    private val thread by lazy { HandlerThread("serena-lock-sound").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }

    private fun click(t: Double, at: Double, pitch: Double, body: Double, loud: Double, r: java.util.Random): Double {
        val d = t - at
        if (d < 0) return 0.0
        return (r.nextDouble() * 2 - 1) * 0.45 * loud * exp(-d / 0.0010) +
            sin(2 * PI * pitch * d) * 0.30 * loud * exp(-d / 0.0030) +
            sin(2 * PI * body * d) * 0.45 * loud * exp(-d / 0.012) * (1 - exp(-d / 0.0008))
    }

    private fun scrape(t: Double, from: Double, to: Double, r: java.util.Random): Double {
        if (t < from || t > to) return 0.0
        val x = (t - from) / (to - from)
        return (r.nextDouble() * 2 - 1) * 0.06 * sin(PI * x) * (0.6 + 0.4 * sin(2 * PI * 90 * t))
    }

    /** Locking: a short turn, then the bolt home: one heavy, low clack with a dull ring. About 0.35 s. */
    private val lock: ShortArray by lazy {
        val n = (RATE * 0.35).toInt()
        val r = java.util.Random(3)
        ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val v = scrape(t, 0.0, 0.12, r) +
                click(t, 0.05, 2600.0, 380.0, 0.35, r) +
                click(t, 0.14, 1700.0, 150.0, 1.0, r) +
                click(t, 0.155, 1200.0, 110.0, 0.55, r) +
                (if (t > 0.14) sin(2 * PI * 620 * (t - 0.14)) * 0.07 * exp(-(t - 0.14) / 0.06) else 0.0)
            (v.coerceIn(-1.0, 1.0) * 0.7 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    /** Unlocking: two light clicks, the second higher, and a small bright spring ring. About 0.35 s. */
    private val unlock: ShortArray by lazy {
        val n = (RATE * 0.35).toInt()
        val r = java.util.Random(5)
        ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val v = scrape(t, 0.0, 0.09, r) +
                click(t, 0.06, 3000.0, 300.0, 0.55, r) +
                click(t, 0.13, 3900.0, 420.0, 0.70, r) +
                (if (t > 0.13) sin(2 * PI * 1850 * (t - 0.13)) * 0.09 * exp(-(t - 0.13) / 0.05) +
                    sin(2 * PI * 2770 * (t - 0.13)) * 0.05 * exp(-(t - 0.13) / 0.04) else 0.0)
            (v.coerceIn(-1.0, 1.0) * 0.7 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    fun playLock() = play(lock)
    fun playUnlock() = play(unlock)

    private fun play(data: ShortArray) {
        handler.post {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(data.size * 2)
                    .build()
                track.write(data, 0, data.size)
                track.play()
                handler.postDelayed({ try { track.release() } catch (_: Throwable) {} }, 800)
            } catch (_: Throwable) {}
        }
    }
}
