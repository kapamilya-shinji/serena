package com.kapamilya.serena.sound

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * 5.15.15 (Shinji): typing in a text, password or PIN field sounds like a computer keyboard; 5.15.22: a mechanical one.
 *
 * Written here from scratch, not copied from any sound pack. Each key press picks one of a few slightly
 * different "clack" sounds at random, so it doesn't sound like a machine; deleting has its own lower
 * sound. The pick is random and has nothing to do with the character typed, so in a password or PIN
 * field the sound tells nothing about what was typed.
 */
object TypingSounds {
    private const val RATE = 44100
    private val rnd = java.util.Random()
    @Volatile private var lastAt = 0L

    /**
     * 5.15.22 (Shinji: "メカニカルキーボードの型でいいんじゃね？"): a mechanical keyboard. Five key presses,
     * each a little different: (click pitch, spring ping, bottom-out body, when it bottoms out, seed, loudness).
     */
    private val keys: List<ShortArray> by lazy {
        listOf(
            build(4200.0, 6100.0, 240.0, 0.011, 11, 1.00),
            build(3900.0, 5800.0, 225.0, 0.012, 23, 0.96),
            build(4500.0, 6500.0, 255.0, 0.010, 37, 0.93),
            build(4050.0, 6300.0, 235.0, 0.013, 41, 0.98),
            build(4350.0, 5950.0, 248.0, 0.0115, 59, 0.95)
        )
    }
    /** Backspace: a bigger key with a stabiliser, so a lower, heavier "chack" with a short rattle. */
    private val delete: ShortArray by lazy { build(2900.0, 4700.0, 170.0, 0.016, 53, 1.0, big = true) }

    /** A two-pole band-pass on white noise, so a click sits in its own pitch range. */
    private class Band(freq: Double, q: Double) {
        private val w = 2 * PI * freq / RATE
        private val alpha = kotlin.math.sin(w) / (2 * q)
        private val a0 = 1 + alpha
        private val b0 = alpha / a0
        private val b2 = -alpha / a0
        private val a1 = -2 * kotlin.math.cos(w) / a0
        private val a2 = (1 - alpha) / a0
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
        fun next(x: Double): Double {
            val y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    private fun build(click: Double, ping: Double, body: Double, bottom: Double, seed: Int, gain: Double, big: Boolean = false): ShortArray {
        val n = (RATE * if (big) 0.120 else 0.100).toInt()
        val out = ShortArray(n)
        val r = java.util.Random(seed.toLong())
        val clickBand = Band(click, 1.6)
        val clackBand = Band(click * 0.42, 1.2)
        val releaseBand = Band(click * 0.55, 1.4)
        val rattleBand = Band(click * 0.30, 3.0)
        val release = bottom + if (big) 0.072 else 0.062
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val noise = r.nextDouble() * 2 - 1
            // 1. The switch's click: a very short, bright snap and the spring's thin metal ping.
            val snap = clickBand.next(noise) * 2.6 * exp(-t / 0.0007) + sin(2 * PI * ping * t) * 0.10 * exp(-t / 0.0035)
            // 2. The key bottoming out on the plate: a hard plastic clack and the board's low body under it.
            val t2 = t - bottom
            val clack = if (t2 > 0) clackBand.next(noise) * 2.2 * exp(-t2 / 0.0018) +
                sin(2 * PI * body * t2) * 0.42 * exp(-t2 / 0.011) * (1 - exp(-t2 / 0.0005)) +
                sin(2 * PI * body * 3.7 * t2) * 0.10 * exp(-t2 / 0.006) else { clackBand.next(0.0); 0.0 }
            // 3. A bigger key's stabiliser rattles for a moment.
            val rattle = if (big && t2 > 0.002) rattleBand.next(noise) * 0.9 * exp(-(t2 - 0.002) / 0.008) * (0.6 + 0.4 * sin(2 * PI * 170 * t2)) else 0.0
            // 4. The key springing back up: a softer click.
            val t3 = t - release
            val up = if (t3 > 0) releaseBand.next(noise) * 0.9 * exp(-t3 / 0.0012) + sin(2 * PI * body * 1.3 * t3) * 0.12 * exp(-t3 / 0.006) else { releaseBand.next(0.0); 0.0 }
            val v = ((snap + clack + rattle + up) * gain).coerceIn(-1.0, 1.0)
            out[i] = (v * 0.60 * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    fun prepare(ctx: android.content.Context) {
        RecordedSounds.prepare(ctx)
        keys.forEachIndexed { i, k -> SynthSoundPool.prepare(ctx, "key$i", k, RATE) }
        SynthSoundPool.prepare(ctx, "key_delete", delete, RATE)
    }

    /**
     * One key press, or the delete sound. Fast typing is not held back; presses closer than 25 ms merge.
     * 5.15.22: plays with the accessibility usage, like Serena's speech, so silent mode no longer mutes it
     * (Shinji's phone is on silent); the setting still turns it off.
     */
    fun play(isDelete: Boolean, ctx: android.content.Context? = null) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastAt < 25) return
        lastAt = now
        // 5.15.36: the recorded keyboard he picked, when one is chosen; the made sounds otherwise.
        if (RecordedSounds.playKey(ctx, isDelete)) return
        if (isDelete) { SynthSoundPool.play(ctx, "key_delete", delete, RATE); return }
        val i = rnd.nextInt(keys.size)
        SynthSoundPool.play(ctx, "key$i", keys[i], RATE)
    }
}
