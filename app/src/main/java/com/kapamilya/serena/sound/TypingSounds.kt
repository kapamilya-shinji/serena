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
 * 5.15.15 (Shinji): typing in a text, password or PIN field sounds like a computer keyboard.
 *
 * Written here from scratch, not copied from any sound pack. Each key press picks one of a few slightly
 * different "clack" sounds at random, so it doesn't sound like a machine; deleting has its own lower
 * sound. The pick is random and has nothing to do with the character typed, so in a password or PIN
 * field the sound tells nothing about what was typed.
 */
object TypingSounds {
    private const val RATE = 44100
    private val thread by lazy { HandlerThread("serena-typing-sound").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private val rnd = java.util.Random()
    @Volatile private var lastAt = 0L

    /** Four key presses: (pitch of the key cap, pitch of the body, when it bottoms out, seed). */
    private val keys: List<ShortArray> by lazy {
        listOf(
            build(3900.0, 210.0, 0.009, 11, 1.00),
            build(3500.0, 190.0, 0.011, 23, 0.95),
            build(4300.0, 230.0, 0.008, 37, 0.92),
            build(3700.0, 200.0, 0.010, 41, 0.97)
        )
    }
    private val delete: ShortArray by lazy { build(2300.0, 130.0, 0.014, 53, 0.95, long = true) }

    private fun build(cap: Double, body: Double, bottom: Double, seed: Int, gain: Double, long: Boolean = false): ShortArray {
        val n = (RATE * if (long) 0.070 else 0.050).toInt()
        val out = ShortArray(n)
        val r = java.util.Random(seed.toLong())
        var lp = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            // The key cap's hard edge: a short burst of noise, softened a little, and a ringing tick.
            val noise = r.nextDouble() * 2 - 1
            lp += (noise - lp) * 0.55
            val strike = (noise - lp) * 0.55 * exp(-t / 0.0012) + sin(2 * PI * cap * t) * 0.22 * exp(-t / 0.0018)
            // The plastic body under it.
            val thump = sin(2 * PI * body * t) * 0.40 * exp(-t / 0.007) * (1 - exp(-t / 0.0006))
            // The key bottoming out a few milliseconds later.
            val t2 = t - bottom
            val clack = if (t2 > 0) (r.nextDouble() * 2 - 1) * 0.30 * exp(-t2 / 0.0015) +
                sin(2 * PI * (cap * 0.62) * t2) * 0.16 * exp(-t2 / 0.0022) +
                sin(2 * PI * (body * 1.5) * t2) * 0.22 * exp(-t2 / 0.006) else 0.0
            val v = ((strike + thump + clack) * gain).coerceIn(-1.0, 1.0)
            out[i] = (v * 0.55 * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    /** One key press, or the delete sound. Fast typing is not held back; presses closer than 25 ms merge. */
    fun play(isDelete: Boolean) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastAt < 25) return
        lastAt = now
        val data = if (isDelete) delete else keys[rnd.nextInt(keys.size)]
        handler.post {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(data.size * 2)
                    .build()
                track.write(data, 0, data.size)
                track.play()
                handler.postDelayed({ try { track.release() } catch (_: Throwable) {} }, 200)
            } catch (_: Throwable) {}
        }
    }
}
