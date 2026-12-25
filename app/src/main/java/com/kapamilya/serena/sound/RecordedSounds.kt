package com.kapamilya.serena.sound

import android.content.Context
import com.kapamilya.serena.R

/**
 * 5.15.36 (Shinji: the lock sounds sounded like hitting something soft, and he asked for real mechanical keyboard
 * sounds; "4つとも入れとけ。で、選べるようにしといてくれ"): real recordings he can pick from, next to the sounds
 * made in code, which stay as a choice.
 * - Keys, high and light ("カチャカチャ"): eklee's Mac keyboard recordings; low ("コトコト"): eklee's old keyboard.
 *   "Single Key Press Sounds" by eklee, qubodup, CC BY 3.0 (credits screen and NOTICE).
 * - Lock, heavy ("ガチャッ") and light ("カチッ"): Kenney's RPG Audio "metalClick" and "metalLatch", CC0, each pitched
 *   a little lower to lock and higher to unlock so the two can be told apart.
 * Delete plays the same key a little lower. Which key was pressed never changes the sound (passwords stay private).
 */
object RecordedSounds {
    const val TYPING_HIGH = 0
    const val TYPING_LOW = 1
    const val TYPING_MADE = 2
    const val LOCK_HEAVY = 0
    const val LOCK_LIGHT = 1
    const val LOCK_MADE = 2
    private const val KEY_TYPING_STYLE = "typing_sound_style"
    private const val KEY_LOCK_STYLE = "lock_sound_style"

    private val high = intArrayOf(R.raw.key_high_1, R.raw.key_high_2, R.raw.key_high_3, R.raw.key_high_4, R.raw.key_high_5)
    private val low = intArrayOf(R.raw.key_low_1, R.raw.key_low_2, R.raw.key_low_3, R.raw.key_low_4, R.raw.key_low_5)
    private val rnd = java.util.Random()

    private fun prefs(ctx: Context) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, "serena_sound_styles")
    fun typingStyle(ctx: Context) = prefs(ctx).getInt(KEY_TYPING_STYLE, TYPING_HIGH)
    fun lockStyle(ctx: Context) = prefs(ctx).getInt(KEY_LOCK_STYLE, LOCK_HEAVY)
    fun setTypingStyle(ctx: Context, v: Int) = prefs(ctx).edit().putInt(KEY_TYPING_STYLE, v).apply()
    fun setLockStyle(ctx: Context, v: Int) = prefs(ctx).edit().putInt(KEY_LOCK_STYLE, v).apply()

    fun prepare(ctx: Context) {
        high.forEachIndexed { i, r -> SynthSoundPool.prepareRaw(ctx, "rec_key_high_$i", r) }
        low.forEachIndexed { i, r -> SynthSoundPool.prepareRaw(ctx, "rec_key_low_$i", r) }
        SynthSoundPool.prepareRaw(ctx, "rec_lock_heavy_lock", R.raw.lock_heavy_lock)
        SynthSoundPool.prepareRaw(ctx, "rec_lock_heavy_unlock", R.raw.lock_heavy_unlock)
        SynthSoundPool.prepareRaw(ctx, "rec_lock_light_lock", R.raw.lock_light_lock)
        SynthSoundPool.prepareRaw(ctx, "rec_lock_light_unlock", R.raw.lock_light_unlock)
    }

    /** True when a recorded key sound played; false means "use the made sound". */
    fun playKey(ctx: Context?, isDelete: Boolean): Boolean {
        val c = ctx ?: return false
        val style = typingStyle(c)
        if (style == TYPING_MADE) return false
        val set = if (style == TYPING_LOW) "low" else "high"
        val i = rnd.nextInt(5)
        if (SynthSoundPool.playRaw("rec_key_${set}_$i", if (isDelete) 0.8f else 0.96f + rnd.nextFloat() * 0.08f)) return true
        prepare(c)
        return false
    }

    fun playLock(ctx: Context?, unlock: Boolean): Boolean {
        val c = ctx ?: return false
        val style = lockStyle(c)
        if (style == LOCK_MADE) return false
        val name = "rec_lock_${if (style == LOCK_LIGHT) "light" else "heavy"}_${if (unlock) "unlock" else "lock"}"
        if (SynthSoundPool.playRaw(name)) return true
        prepare(c)
        return false
    }
}
