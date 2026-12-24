package com.kapamilya.serena.guide.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.kapamilya.serena.guide.core.*
import com.kapamilya.serena.guide.core.R
import java.util.concurrent.atomic.AtomicReference

/**
 * "指先読み": point the camera at a flat panel (microwave, water heater, lift), move a finger over it, and hear the name
 * of the key under the finger. Only one of [GuideSession] and [PanelSession] may run at a time: stop the other first.
 * Main thread only. Nothing leaves the phone, and nothing is remembered after [stop].
 */
class PanelSession(
    context: Context,
    private val speaker: GuideSpeaker,
    private val phrases: GuidePhrases,
    private val models: GuideModels
) {
    var onSaid: (String) -> Unit = {}
    var onRunning: (Boolean) -> Unit = {}

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var run: Run? = null
    val running: Boolean get() = run != null

    fun start() {
        if (run != null) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { say(phrases.notice(GuideNotice.NO_PERMISSION), true); return }
        if (!models.ready()) { say(phrases.notice(GuideNotice.MODELS_MISSING), true); return }
        run = try { Run().also { it.begin() } } catch (e: Throwable) { Log.w(TAG, "start", e); say(phrases.notice(GuideNotice.CAMERA_FAILED), true); null }
        if (run != null) { say(phrases.get(R.string.guide_panel_started), true); onRunning(true) }
    }

    fun stop(say: Boolean = true) {
        val r = run ?: return
        run = null; r.end()
        if (say) say(phrases.get(R.string.guide_panel_stopped), true)
        onRunning(false)
    }

    /** Every label read so far, top to bottom. */
    fun tellLabels() {
        val l = run?.labels().orEmpty()
        say(if (l.isEmpty()) phrases.get(R.string.guide_panel_nothing_yet) else phrases.get(R.string.guide_panel_labels, l.joinToString(phrases.get(R.string.guide_between))), true)
    }

    private fun say(t: String, urgent: Boolean) { try { speaker.speak(t, urgent) } catch (e: Exception) { Log.w(TAG, "speak", e) }; onSaid(t) }

    private inner class Run {
        private inner class Shot(val picture: Picture, val ms: Long)

        private val thread = HandlerThread("guide-panel", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        private val h = Handler(thread.looper)
        private val sense = HandlerThread("guide-sense").apply { start() }
        private val sensors = GuideSensors(app, Handler(sense.looper))
        private val next = AtomicReference<Shot?>()
        private val camera = GuideCamera(app, { alive && next.get() == null && !working }, ::take, ::problem, wide = false)
        @Volatile private var alive = true
        @Volatile private var working = false
        @Volatile private var lastPicture = SystemClock.elapsedRealtime() + 4_000
        private var turn = Turn.NONE

        private var reader: TextReader? = null
        private var hands: HandFinder? = null
        private val panel = PanelMemory()
        @Volatile private var names: List<String> = emptyList()

        private var candidate: UnderFinger? = null; private var candidateMs = 0L
        private var told: UnderFinger? = null
        private var tipSeenMs = 0L; private var hintMs = 0L; private var learnedTold = 0
        private var framing = Framing.GOOD; private var framingSince = 0L

        fun labels() = names

        fun begin() {
            sensors.start()
            h.post {
                try {
                    hands = HandFinder(models.file(GuideModels.Part.PALM).path, models.file(GuideModels.Part.HAND).path, 2)
                    reader = TextReader(models.file(GuideModels.Part.TEXT_FIND).path, models.file(GuideModels.Part.TEXT_READ).path, TextReader.letters(models.file(GuideModels.Part.LETTERS)), 4)
                } catch (e: Throwable) {
                    Log.w(TAG, "models", e); models.delete(); fail(GuideNotice.MODELS_BROKEN)
                }
            }
            camera.start(tryBoth = false) {}
            main.postDelayed(watch, 1_000)
        }

        fun end() {
            alive = false
            main.removeCallbacks(watch)
            camera.stop(); sensors.stop(); next.set(null)
            h.post { try { reader?.close() } catch (_: Throwable) {}; try { hands?.close() } catch (_: Throwable) {}; reader = null; hands = null }
            thread.quitSafely(); sense.quitSafely()
        }

        private val watch = object : Runnable {
            override fun run() {
                if (!alive) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastPicture > 5_000) { lastPicture = now + 15_000; say(phrases.notice(GuideNotice.NO_PICTURES), true) }
                main.postDelayed(this, 1_000)
            }
        }

        private fun problem(p: GuideCamera.Problem) {
            fail(when (p) {
                GuideCamera.Problem.TAKEN_BY_OTHER_APP -> GuideNotice.CAMERA_TAKEN
                GuideCamera.Problem.NOT_ALLOWED -> GuideNotice.NO_PERMISSION
                GuideCamera.Problem.FAILED -> GuideNotice.CAMERA_FAILED
            })
        }

        private fun fail(n: GuideNotice) { main.post { if (alive) { stop(say = false); say(phrases.notice(n), true) } } }

        private fun take(p: Picture, v: CameraView, nanos: Long) {
            lastPicture = SystemClock.elapsedRealtime()
            turn = Turn.from(sensors.at(nanos), Facing.BACK, turn)
            next.set(Shot(p.rotated(turn), lastPicture))
            h.post { work() }
        }

        private fun work() {
            val s = next.getAndSet(null) ?: return
            val r = reader ?: return; val f = hands ?: return
            if (!alive) return
            working = true
            try {
                val now = s.ms
                if (s.picture.light().first < 14f) { hint(phrases.notice(GuideNotice.TOO_DARK), now); return }
                val tip = f.find(s.picture)
                // Learning needs all the writing; once the panel is known, fewer lines are enough to find it again.
                val lines = r.read(s.picture, longSide = 960, minScore = 0.75f, maxLines = if (tip != null && panel.known) 12 else 30, minHeightPx = 9f)
                panel.see(lines, tip)
                names = panel.labels
                if (tip != null) { tipSeenMs = now; point(panel.under(tip), now) }
                else { candidate = null; if (now - tipSeenMs > 1_500) { told = null; frame(Framing.of(lines, s.picture.width, s.picture.height), now) } }
            } catch (e: Throwable) { Log.w(TAG, "work", e) } finally { working = false }
        }

        private fun point(u: UnderFinger, now: Long) {
            // The finger has to rest for a moment, so passing over keys does not chatter.
            if (u != candidate) { candidate = u; candidateMs = now; return }
            if (now - candidateMs < 180 || u == told) return
            if (u is UnderFinger.PanelLost && now - candidateMs < 1_500) return
            told = u
            val t = when (u) {
                is UnderFinger.Label -> if (u.sure) u.text else phrases.get(R.string.guide_panel_maybe, u.text)
                is UnderFinger.Between -> phrases.get(R.string.guide_panel_between, u.a, u.b)
                UnderFinger.NoWriting -> phrases.get(R.string.guide_panel_no_writing)
                UnderFinger.PanelLost -> phrases.get(R.string.guide_panel_lost)
            }
            main.post { if (alive) say(t, true) }
        }

        /** No finger in view: help to get the whole panel into the picture. */
        private fun frame(f: Framing, now: Long) {
            if (f != framing) { framing = f; framingSince = now; return }
            if (now - framingSince < 900) return
            if (f == Framing.GOOD) {
                if (panel.size >= 2 && panel.size != learnedTold && now - hintMs > 4_000 && !speaker.busy) {
                    learnedTold = panel.size
                    hint(phrases.get(R.string.guide_panel_learned, panel.size), now)
                }
                return
            }
            hint(phrases.framing(f), now)
        }

        private fun hint(t: String, now: Long) {
            if (now - hintMs < 5_000) return
            hintMs = now
            main.post { if (alive && !speaker.busy) say(t, false) }
        }
    }

    private companion object { const val TAG = "SerenaGuidePanel" }
}
