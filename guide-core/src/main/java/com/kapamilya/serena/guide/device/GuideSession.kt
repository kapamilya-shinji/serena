package com.kapamilya.serena.guide.device

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import com.kapamilya.serena.guide.core.*
import com.kapamilya.serena.guide.core.R

/**
 * The whole guide in one object: sees, decides what to say, says it, answers questions. Main thread only.
 *
 * ```
 * val guide = GuideSession(context, speaker)      // costs nothing yet
 * guide.start()                                   // camera and models are used from here ...
 * guide.stop()                                    // ... to here
 * ```
 */
class GuideSession(
    context: Context,
    private val speaker: GuideSpeaker,
    val settings: GuideSettings = GuideSettings(context),
    val models: GuideModels = GuideModels(context)
) {
    interface Listener {
        fun onRunning(running: Boolean) {}
        fun onPanelRunning(running: Boolean) {}
        /** Every sentence as it is spoken, to show on screen or on a braille display. */
        fun onSaid(text: String) {}
        fun onNotice(notice: GuideNotice) {}
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    /** For hosts that want to do their own talking. */
    val engine = GuideEngine(app, models)
    val phrases = GuidePhrases(context) { settings.feet }
    /** 指先読み: the names of keys on flat panels, under the finger. Starting it stops the guide, and the other way round. */
    val panel = PanelSession(app, speaker, phrases, models).also { p ->
        p.onSaid = { t -> lastSaid = t; listener?.onSaid(t) }
        p.onRunning = { listener?.onPanelRunning(it) }
    }
    fun startPanel() { stop(say = false); panel.start() }
    private val narrator = Narrator()
    private var tone: ToneGenerator? = null
    var listener: Listener? = null

    var lastSaid: String = ""
        private set
    val running: Boolean get() = engine.running
    private var quietSince = 0L
    private var urgentSaidMs = 0L

    /** How much is read. Can be changed while running. */
    var level: ReadingLevel
        get() = settings.level
        set(v) { settings.level = v; engine.level = v; narrator.level = v; narrator.reset() }

    fun start() {
        if (running) return
        panel.stop(say = false)
        engine.level = settings.level; narrator.level = settings.level; narrator.reset()
        engine.useFrontCamera = settings.frontCamera
        engine.onNotice = ::notice
        engine.start()
        if (!running) return
        tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 22) } catch (_: Exception) { null }
        quietSince = SystemClock.elapsedRealtime()
        main.removeCallbacks(tick); main.postDelayed(tick, 300)
        listener?.onRunning(true)
    }

    /** @param say tells the user, because a guide that just goes quiet is dangerous. */
    fun stop(say: Boolean = true, words: Int = R.string.guide_stopped) {
        val was = running
        main.removeCallbacks(tick)
        engine.stop()
        try { tone?.release() } catch (_: Exception) {}
        tone = null
        if (was) {
            if (say) this.say(phrasesText(words), true) else speaker.stop()
            listener?.onRunning(false)
        }
    }

    /** Ends for good, together with the voice. */
    fun close() { panel.stop(say = false); stop(say = false); speaker.close(); listener = null }

    // ---- questions ----

    fun tell(side: Side) {
        if (!needRunning()) return
        say(phrases.side(side, engine.view(side), engine.around()), true)
    }

    fun tellAll() {
        if (!needRunning()) return
        val all = engine.around()
        say(listOf(Side.FRONT, Side.RIGHT, Side.BEHIND, Side.LEFT).joinToString(" ") { phrases.side(it, engine.view(it), all, 4) }, true)
    }

    fun readWriting() {
        if (!needRunning()) return
        say(phrasesText(R.string.guide_reading), true)
        engine.readWriting { l ->
            when {
                l == null -> say(phrasesText(R.string.guide_reading_failed), true)
                l.isEmpty() -> say(phrasesText(R.string.guide_no_writing), true)
                else -> say(l.take(8).joinToString(phrasesText(R.string.guide_between)) { phrases.group(Group(listOf(it))) }, true)
            }
        }
    }

    fun repeat() { if (lastSaid.isNotEmpty()) speaker.speak(lastSaid, true) }

    /** The numbers behind it, for trying it out and for bug reports. */
    fun health(): String {
        val h = engine.health() ?: return phrasesText(R.string.guide_not_running)
        return phrases.health(h)
    }
    fun tellHealth() = say(health(), true)

    // ---- talking ----

    private fun phrasesText(id: Int): String = phrases.get(id)

    private fun needRunning(): Boolean {
        if (running) return true
        say(phrasesText(R.string.guide_not_running), true)
        return false
    }

    /** Says a sentence of the host's own through the same voice. */
    fun say(text: String, urgent: Boolean) {
        lastSaid = text; quietSince = SystemClock.elapsedRealtime()
        try { speaker.speak(text, urgent) } catch (e: Exception) { Log.w(TAG, "speak", e) }
        listener?.onSaid(text)
    }

    private fun notice(n: GuideNotice) {
        val over = n == GuideNotice.CAMERA_TAKEN || n == GuideNotice.CAMERA_FAILED || n == GuideNotice.NO_PERMISSION || n == GuideNotice.MODELS_BROKEN
        if (over) stop(say = false)
        // Broken files are fetched again next time.
        if (n == GuideNotice.MODELS_BROKEN) models.delete()
        say(phrases.notice(n), true)
        listener?.onNotice(n)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try { step() } catch (e: Exception) { Log.w(TAG, "step", e) }
            main.postDelayed(this, 150)
        }
    }

    private fun step() {
        val now = SystemClock.elapsedRealtime()
        val busy = speaker.busy
        val around = engine.around()
        // While something is being said only a new danger may cut in, and not twice within a second and a half.
        val list = if (!busy) around else around.filter { it.collision != Collision.NONE }
        if (busy && (list.isEmpty() || now - urgentSaidMs < 1_500)) { quietSince = now; return }
        val a = narrator.next(now, list)
        if (a != null && (!busy || a.urgent)) {
            if (a.urgent) { urgentSaidMs = now; if (settings.vibrate) buzz() }
            say(phrases.text(a), a.urgent)
        } else if (!busy && settings.ticking && now - quietSince > 7_000) {
            quietSince = now
            try { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 35) } catch (_: Exception) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun buzz() {
        try {
            (app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 70, 60, 70), -1))
        } catch (_: Exception) {}
    }

    private companion object { const val TAG = "SerenaGuide" }
}
