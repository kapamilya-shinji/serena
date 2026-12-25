package com.kapamilya.serena.progress

import android.app.Notification
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.PI
import kotlin.math.sin

/**
 * Sounds for progress that runs in the background: a short beep whose pitch rises with the
 * percentage (low at 0 %, high at 100 %), like TalkBack's progress tones. Sources:
 *  - progress bars on screen (ProgressBar sends TYPE_VIEW_SELECTED while it moves),
 *  - progress notifications from other apps (Play Store updates, system updates) when Android
 *    sends their notification event,
 *  - Serena's own downloads (Gemma 4 / EmbeddingGemma models, app updates, voices).
 * Optional: speak the percentage at 25 / 50 / 75 / 100 %.
 */
object ProgressSounds {
    private const val PREFS = "serena_progress_sounds"
    private const val KEY_SOUND = "sound_on"
    private const val KEY_SPEAK = "speak_milestones"
    private const val KEY_HAPTIC = "haptic_on"
    private const val MIN_GAP_MS = 700L

    private class Track(var lastPct: Int = -1, var lastTime: Long = 0L, var lastMilestone: Int = 0, var lastTenth: Int = 0)
    private val tracks = HashMap<String, Track>()
    private val thread by lazy { HandlerThread("SerenaProgressTone").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }

    /** Set by the service so code without a Context (downloaders) can report progress. */
    @Volatile var appContext: Context? = null

    fun onProgress(key: String, label: String, percent: Int) {
        appContext?.let { onProgress(it, key, label, percent) }
    }

    /** Speaks text through Serena; set by the service. */
    @Volatile var speaker: ((String) -> Unit)? = null
    /** Builds the milestone sentence ("Gemma 4: 50 percent"); set by the service. */
    @Volatile var milestoneText: ((String, Int) -> String)? = null

    fun soundOn(ctx: Context) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).getBoolean(KEY_SOUND, true)
    fun speakOn(ctx: Context) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).getBoolean(KEY_SPEAK, false)
    fun setSoundOn(ctx: Context, on: Boolean) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).edit().putBoolean(KEY_SOUND, on).apply()
    fun hapticOn(ctx: Context) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).getBoolean(KEY_HAPTIC, true)
    fun setHapticOn(ctx: Context, on: Boolean) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).edit().putBoolean(KEY_HAPTIC, on).apply()
    fun setSpeakOn(ctx: Context, on: Boolean) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).edit().putBoolean(KEY_SPEAK, on).apply()

    /** Reports progress [percent] (0..100) for something identified by [key], named [label]. */
    fun onProgress(ctx: Context, key: String, label: String, percent: Int) {
        val pct = percent.coerceIn(0, 100)
        val now = System.currentTimeMillis()
        val t = synchronized(tracks) { tracks.getOrPut(key) { Track() } }
        if (pct == t.lastPct) return
        val finished = pct >= 100
        if (!finished && now - t.lastTime < MIN_GAP_MS) return
        t.lastPct = pct
        t.lastTime = now
        if (soundOn(ctx)) beep(pct)
        if (hapticOn(ctx)) {
            val tenth = pct / 10
            val src = key.split(":").getOrNull(1) ?: "?"
            if (finished) vibrate(ctx, done = true, src = src)
            else if (tenth > t.lastTenth) { t.lastTenth = tenth; vibrate(ctx, done = false, strong = tenth % 5 == 0, src = src) }
        }
        if (speakOn(ctx)) {
            val m = when { pct >= 100 -> 100; pct >= 75 -> 75; pct >= 50 -> 50; pct >= 25 -> 25; else -> 0 }
            if (m > t.lastMilestone) {
                t.lastMilestone = m
                milestoneText?.invoke(label, m)?.let { s -> speaker?.invoke(s) }
            }
        }
        if (finished) synchronized(tracks) { tracks.remove(key) }
    }

    /** A moving progress bar on screen: TYPE_VIEW_SELECTED from a ProgressBar that the user can't drag. */
    fun handleViewSelected(ctx: Context, event: AccessibilityEvent, node: AccessibilityNodeInfo?): Boolean {
        val cls = event.className?.toString() ?: node?.className?.toString() ?: return false
        if (!cls.contains("ProgressBar") || cls.contains("SeekBar") || cls.contains("RatingBar")) return false
        val range = node?.rangeInfo
        val pct = when {
            range != null && range.max > range.min -> (((range.current - range.min) * 100f) / (range.max - range.min)).toInt()
            event.itemCount > 0 && event.currentItemIndex >= 0 -> (event.currentItemIndex * 100) / event.itemCount
            else -> return true // an endless spinner: nothing to measure, and nothing to read either
        }
        val key = "view:" + (event.packageName ?: "") + ":" + (node?.viewIdResourceName ?: cls)
        onProgress(ctx, key, event.packageName?.toString() ?: "", pct)
        return true
    }

    /** A notification event that carries a progress bar. Returns true if it was one. */
    fun handleNotification(ctx: Context, event: AccessibilityEvent, appLabel: String): Boolean {
        val n = event.parcelableData as? Notification ?: return false
        val ex = n.extras ?: return false
        val max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        if (max <= 0 || indeterminate) return false
        val cur = ex.getInt(Notification.EXTRA_PROGRESS, 0)
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val key = "notif:" + (event.packageName ?: "") + ":" + title
        onProgress(ctx, key, title.ifEmpty { appLabel }, (cur * 100) / max)
        return true
    }

    /**
     * Haptics: a light tick every 10 %, a firmer one at 50 %, and a double "thud" on completion.
     * Uses the phone's rich haptic primitives when it has them (Android 11+), else a short buzz.
     */
    @Volatile private var lastRecordMs = 0L
    private fun vibrate(ctx: Context, done: Boolean, strong: Boolean = false, src: String = "?") {
        // 5.15.31: note the progress buzz in the bug report (at most every 10 s), so an unexplained buzz can be traced.
        val n = System.currentTimeMillis()
        if (n - lastRecordMs > 10_000L) {
            lastRecordMs = n
            try { com.kapamilya.serena.speech.SerenaDiagnostics.record(ctx, "Haptic", null, "progress ${if (done) "done" else "tick"} ($src)") } catch (_: Throwable) {}
        }
        try {
            val vib: android.os.Vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
            }
            if (!vib.hasVibrator()) return
            val effect: android.os.VibrationEffect = if (android.os.Build.VERSION.SDK_INT >= 30 &&
                vib.areAllPrimitivesSupported(
                    android.os.VibrationEffect.Composition.PRIMITIVE_TICK,
                    android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
                )
            ) {
                val c = android.os.VibrationEffect.startComposition()
                when {
                    done -> c.addPrimitive(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK, 1f)
                        .addPrimitive(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 120)
                    strong -> c.addPrimitive(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK, 0.7f)
                    else -> c.addPrimitive(android.os.VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f)
                }
                c.compose()
            } else {
                when {
                    done -> android.os.VibrationEffect.createWaveform(longArrayOf(0, 40, 90, 40), -1)
                    strong -> android.os.VibrationEffect.createOneShot(35, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
                    else -> android.os.VibrationEffect.createOneShot(15, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
                }
            }
            vib.vibrate(effect)
        } catch (_: Throwable) {}
    }

    /** 70 ms sine beep, 330 Hz at 0 % up to 1320 Hz at 100 %, on the accessibility audio stream. */
    private fun beep(pct: Int) {
        handler.post {
            try {
                val rate = 22050
                val ms = 70
                val samples = rate * ms / 1000
                val freq = 330.0 * Math.pow(4.0, pct / 100.0)
                val buf = ShortArray(samples)
                for (i in 0 until samples) {
                    val env = minOf(1.0, i / 80.0, (samples - i) / 80.0)
                    buf[i] = (sin(2 * PI * freq * i / rate) * env * 0.35 * Short.MAX_VALUE).toInt().toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples * 2)
                    .build()
                track.write(buf, 0, samples)
                track.play()
                Thread.sleep(ms + 30L)
                track.release()
            } catch (_: Throwable) {}
        }
    }
}
