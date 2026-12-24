package com.kapamilya.serena.guide.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.kapamilya.serena.guide.core.*
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Things the user has to hear about, apart from what is around. */
enum class GuideNotice {
    /** The first pictures were understood; the guide works. */
    WORKING,
    WORKING_WITH_REAR,
    NO_PERMISSION, CAMERA_TAKEN, CAMERA_FAILED,
    /** No pictures for some seconds. Silence would look like "nothing there". */
    NO_PICTURES, PICTURES_BACK,
    TOO_DARK, COVERED, LOOKS_DOWN, LOOKS_UP,
    WARM, HOT, COOL_AGAIN,
    MODELS_MISSING, MODELS_BROKEN
}

/** Numbers for "how is it doing", so problems on a real phone can be reported. */
data class GuideHealth(
    val detectorMs: Int, val sceneMs: Int, val readerMs: Int, val looksPerSecond: Float,
    val seesBehind: Boolean, val remembersTurning: Boolean, val batteryCelsius: Float?, val heat: Heat
)

/**
 * Sees. Gives out plain [Sighting]s, says nothing by itself and draws nothing, so the Guide app and Serena can both
 * use it. Everything heavy (camera, models, threads, sensors) exists only between [start] and [stop].
 *
 * No exception leaves this class: problems come as [GuideNotice].
 */
class GuideEngine(context: Context, private val models: GuideModels = GuideModels(context)) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    @Volatile var level: ReadingLevel = ReadingLevel.IMPORTANT
    /** False: never open the selfie camera, only remember what was seen when turning round. */
    @Volatile var useFrontCamera: Boolean = true
    /** True: only the fast detector runs (people, vehicles, traffic lights ...). Saves battery for hosts that need no more. */
    @Volatile var detectorOnly: Boolean = false
    /** True when no other part of the host has CameraX bound: needed to see behind again after a one-camera use. */
    @Volatile var onlyCameraUser: Boolean = false
    /** Called on the main thread. */
    @Volatile var onNotice: (GuideNotice) -> Unit = {}

    private var run: Run? = null
    val running: Boolean get() = run != null

    /** Main thread. Asks for nothing: the host gets the camera permission first and explains why. */
    fun start() {
        if (run != null) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onNotice(GuideNotice.NO_PERMISSION); return
        }
        if (!models.ready()) { onNotice(GuideNotice.MODELS_MISSING); return }
        run = try { Run().also { it.begin() } } catch (e: Throwable) {
            Log.w(TAG, "start", e); onNotice(GuideNotice.CAMERA_FAILED); null
        }
    }

    /** Main thread. Lets go of the camera at once and of the models as soon as the last picture is done. */
    fun stop() { run?.end(); run = null }

    /** What is around right now, most pressing first. Any thread. Empty does not mean that nothing is there. */
    fun around(): List<Sighting> = run?.around() ?: emptyList()

    /** Whether [side] is in view, only remembered, or unknown. Any thread. */
    fun view(side: Side): SideView = run?.view(side) ?: SideView.NOT_SEEN

    /** Reads all writing in view once, whatever the level. [done] comes on the main thread. */
    fun readWriting(done: (List<Sighting>?) -> Unit) { val r = run; if (r == null) done(null) else r.readNow(done) }

    fun health(): GuideHealth? = run?.health()

    private inner class Run {
        private val lock = Any()
        private val surroundings = Surroundings()
        private val fast = HandlerThread("guide-fast", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        private val slow = HandlerThread("guide-slow", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        private val sense = HandlerThread("guide-sense").apply { start() }
        private val fastH = Handler(fast.looper); private val slowH = Handler(slow.looper)
        private val sensors = GuideSensors(app, Handler(sense.looper))

        private inner class Shot(val picture: Picture, val view: CameraView, val att: Attitude, val ms: Long, val steps: Int)

        private val back = AtomicReference<Shot?>(); private val front = AtomicReference<Shot?>()
        /** Kept for the slow models, which take the newest one when they are ready. */
        private val lastBack = AtomicReference<Shot?>()
        private val camera = GuideCamera(app, ::wants, ::take, ::cameraProblem, onlyUser = onlyCameraUser, onRearLost = ::rearLost)

        private var detector: ThingDetector? = null
        private var scene: SceneReader? = null
        private var reader: TextReader? = null

        @Volatile private var alive = true
        @Volatile private var pace = Pace.of(Heat.COOL, paceLevel())
        @Volatile private var heat = Heat.COOL
        @Volatile private var lastPictureMs = 0L
        @Volatile private var nextBackMs = 0L
        @Volatile private var nextFrontMs = 0L
        @Volatile private var detMs = 0; @Volatile private var sceneMs = 0; @Volatile private var readMs = 0
        @Volatile private var looks = 0; @Volatile private var firstLookMs = 0L
        private var turnBack = Turn.NONE; private var turnFront = Turn.NONE
        private var lost = false; private var told = HashMap<GuideNotice, Long>()
        private var darkSince = 0L; private var tiltSince = 0L
        private var slowBusy = false; private var secondLook = false
        private var sceneAt = 0L; private var sceneHeading = 999f; private var sceneSteps = -99; private var textAt = 0L

        fun begin() {
            sensors.start()
            fastH.post {
                try {
                    detector = ThingDetector(models.file(GuideModels.Part.DETECTOR).path, 3)
                } catch (e: Throwable) { Log.w(TAG, "detector", e); notice(GuideNotice.MODELS_BROKEN) }
            }
            lastPictureMs = SystemClock.elapsedRealtime() + 4_000
            camera.start(useFrontCamera && sensors.hasTurning) { }
            main.postDelayed(watch, 1_000)
        }

        fun end() {
            alive = false
            main.removeCallbacks(watch)
            camera.stop(); sensors.stop()
            back.set(null); front.set(null); lastBack.set(null)
            // The models are closed by the threads that use them, after the work in hand.
            fastH.post { try { detector?.close() } catch (_: Throwable) {}; detector = null }
            slowH.post {
                try { scene?.close() } catch (_: Throwable) {}
                try { reader?.close() } catch (_: Throwable) {}
                scene = null; reader = null
            }
            fast.quitSafely(); slow.quitSafely(); sense.quitSafely()
        }

        fun around(): List<Sighting> {
            val h = sensors.now().heading; val now = SystemClock.elapsedRealtime(); val st = sensors.steps
            return synchronized(lock) { surroundings.list(now, h, st) }
        }

        fun view(side: Side): SideView {
            val h = sensors.now().heading; val now = SystemClock.elapsedRealtime(); val st = sensors.steps
            return synchronized(lock) { surroundings.view(side, now, h, st) }
        }

        fun health() = GuideHealth(detMs, sceneMs, readMs,
            if (firstLookMs == 0L) 0f else looks * 1000f / (SystemClock.elapsedRealtime() - firstLookMs).coerceAtLeast(1000),
            camera.seesBehind, sensors.hasTurning, batteryCelsius(), heat)

        // ---- pictures ----

        private fun wants(f: Facing): Boolean {
            val now = SystemClock.elapsedRealtime()
            lastPictureMs = now
            return alive && if (f == Facing.BACK) now >= nextBackMs && back.get() == null else now >= nextFrontMs && front.get() == null
        }

        private fun take(p: Picture, v: CameraView, nanos: Long) {
            val now = SystemClock.elapsedRealtime()
            val att = sensors.at(nanos)
            val isBack = v.facing == Facing.BACK
            val turn = Turn.from(att, v.facing, if (isBack) turnBack else turnFront)
            if (isBack) turnBack = turn else turnFront = turn
            val upright = p.rotated(turn)
            val shot = Shot(upright, CameraView(upright.width, upright.height, v.focalPx, v.facing, turn), att, now, sensors.steps)
            if (isBack) { nextBackMs = now + pace.detectorMs; back.set(shot); lastBack.set(shot) }
            else { nextFrontMs = now + pace.rearMs; front.set(shot) }
            if (alive) fastH.post { look(if (isBack) back else front) }
        }

        private fun look(from: AtomicReference<Shot?>) {
            val s = from.getAndSet(null) ?: return
            val d = detector ?: return
            if (!alive) return
            try {
                val (mean, spread) = s.picture.light()
                val blind = mean < 12f || spread < 5f
                if (s.view.facing == Facing.BACK) checkView(s, mean, blind)
                if (blind) return
                val t = SystemClock.elapsedRealtime()
                val found = d.detect(s.picture)
                val took = (SystemClock.elapsedRealtime() - t).toInt()
                detMs = if (detMs == 0) took else (detMs * 7 + took) / 8
                val things: List<Found>; val arcs: List<SeenArc>
                if (s.view.facing == Facing.FRONT) {
                    val (rest, open) = Lookout.withoutUser(found, s.picture.width, s.picture.height)
                    things = rest
                    arcs = open.mapNotNull { Lookout.arc(s.view, s.att, it.first, it.second) }
                } else { things = found; arcs = listOfNotNull(Lookout.arc(s.view, s.att)) }
                val obs = Lookout.observe(things, s.view, s.att)
                synchronized(lock) { surroundings.add(Look(Eye.DETECTOR, s.view.facing, s.ms, s.steps, arcs, obs)) }
                looks++
                if (firstLookMs == 0L) {
                    firstLookMs = SystemClock.elapsedRealtime()
                    notice(if (camera.seesBehind) GuideNotice.WORKING_WITH_REAR else GuideNotice.WORKING)
                }
                if (s.view.facing == Facing.BACK) slowWork()
            } catch (e: Throwable) { Log.w(TAG, "look", e) }
        }

        /** The user cannot see that the lens is covered or points at the floor, so it has to be said. */
        private fun checkView(s: Shot, mean: Float, blind: Boolean) {
            val now = s.ms
            if (blind) {
                if (darkSince == 0L) darkSince = now
                if (now - darkSince > 2_500) noticeSeldom(if (mean < 12f) GuideNotice.TOO_DARK else GuideNotice.COVERED, 20_000)
            } else darkSince = 0L
            val tilt = s.att.backCameraTilt
            if (abs(tilt) > 50f) {
                if (tiltSince == 0L) tiltSince = now
                if (now - tiltSince > 3_500) noticeSeldom(if (tilt < 0) GuideNotice.LOOKS_DOWN else GuideNotice.LOOKS_UP, 30_000)
            } else tiltSince = 0L
        }

        // ---- the slower models, one at a time ----

        private fun slowWork() {
            if (slowBusy || !alive) return
            val now = SystemClock.elapsedRealtime()
            val h = sensors.now().heading; val st = sensors.steps
            val moved = abs(Angles.wrap(h - sceneHeading)) > 12f || st - sceneSteps >= 2 || now - sceneAt > 8_000
            val calm = sensors.turningSpeed() < 45f
            val job: (() -> Unit)? = when {
                calm && moved && now - sceneAt >= pace.sceneMs -> { sceneAt = now; sceneHeading = h; sceneSteps = st; ::sceneLook }
                calm && now - textAt >= pace.readerMs -> { textAt = now; { textLook() } }
                else -> null
            }
            if (job != null) { slowBusy = true; slowH.post { try { job() } catch (e: Throwable) { Log.w(TAG, "slow", e) } finally { fastH.post { slowBusy = false } } } }
        }

        private fun sceneLook() {
            val s = lastBack.get() ?: return
            if (!alive) return
            val m = scene ?: SceneReader(models.file(GuideModels.Part.SCENE).path, 2).also { scene = it }
            val t = SystemClock.elapsedRealtime()
            val found = m.read(s.picture)
            sceneMs = (SystemClock.elapsedRealtime() - t).toInt()
            put(Eye.SCENE, s, found)
            // Something dangerous, but not certain: look once more soon instead of waiting until the user moves.
            val doubt = found.any { it.confidence < 0.8f && (it.thing == Thing.STAIRS || it.thing == Thing.PLATFORM) }
            if (doubt && !secondLook) { secondLook = true; sceneHeading = 999f } else secondLook = false
        }

        private fun textLook(): List<Found> {
            val s = lastBack.get() ?: return emptyList()
            if (!alive) return emptyList()
            val m = reader ?: TextReader(models.file(GuideModels.Part.TEXT_FIND).path, models.file(GuideModels.Part.TEXT_READ).path,
                TextReader.letters(models.file(GuideModels.Part.LETTERS)), 2).also { reader = it }
            val t = SystemClock.elapsedRealtime()
            val found = Lookout.joinLines(m.read(s.picture))
            readMs = (SystemClock.elapsedRealtime() - t).toInt()
            put(Eye.READER, s, found)
            return found
        }

        private fun put(eye: Eye, s: Shot, found: List<Found>) {
            val obs = Lookout.observe(found, s.view, s.att)
            val arcs = listOfNotNull(Lookout.arc(s.view, s.att))
            synchronized(lock) { surroundings.add(Look(eye, s.view.facing, s.ms, s.steps, arcs, obs)) }
        }

        fun readNow(done: (List<Sighting>?) -> Unit) {
            slowH.post {
                val ok = try { textLook(); true } catch (e: Throwable) { Log.w(TAG, "read", e); false }
                val l = if (ok) around().filter { it.thing == Thing.TEXT && it.ageMs < 4_000 } else null
                main.post { if (alive) done(l) }
            }
        }

        // ---- looking after itself, once a second ----

        private val watch = object : Runnable {
            override fun run() {
                if (!alive) return
                val now = SystemClock.elapsedRealtime()
                if (!lost && now - lastPictureMs > 3_500) { lost = true; onNotice(GuideNotice.NO_PICTURES) }
                else if (lost && now - lastPictureMs < 1_000) { lost = false; onNotice(GuideNotice.PICTURES_BACK) }
                val h = readHeat()
                if (h != heat) {
                    val was = heat; heat = h
                    when {
                        h == Heat.HOT -> onNotice(GuideNotice.HOT)
                        h == Heat.WARM && was == Heat.COOL -> onNotice(GuideNotice.WARM)
                        h == Heat.COOL -> onNotice(GuideNotice.COOL_AGAIN)
                    }
                }
                pace = Pace.of(heat, paceLevel())
                main.postDelayed(this, 1_000)
            }
        }

        private fun readHeat(): Heat {
            if (Build.VERSION.SDK_INT >= 29) try {
                val s = (app.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
                if (s >= PowerManager.THERMAL_STATUS_SEVERE) return Heat.HOT
                if (s >= PowerManager.THERMAL_STATUS_MODERATE) return Heat.WARM
            } catch (_: Exception) {}
            val c = batteryCelsius() ?: return Heat.COOL
            // A little lower to leave a state than to enter it, so it does not flip back and forth.
            return when {
                c >= (if (heat == Heat.HOT) 44f else 46f) -> Heat.HOT
                c >= (if (heat == Heat.COOL) 42f else 40.5f) -> Heat.WARM
                else -> Heat.COOL
            }
        }

        private fun cameraProblem(p: GuideCamera.Problem) {
            if (!alive) return
            onNotice(when (p) {
                GuideCamera.Problem.TAKEN_BY_OTHER_APP -> GuideNotice.CAMERA_TAKEN
                GuideCamera.Problem.NOT_ALLOWED -> GuideNotice.NO_PERMISSION
                GuideCamera.Problem.FAILED -> GuideNotice.CAMERA_FAILED
            })
        }

        /** Tells again, now without the rear, what is looking. */
        private fun rearLost() { if (alive && firstLookMs != 0L) onNotice(GuideNotice.WORKING) }

        private fun notice(n: GuideNotice) { main.post { if (alive) onNotice(n) } }

        private fun noticeSeldom(n: GuideNotice, every: Long) {
            val now = SystemClock.elapsedRealtime()
            if (now - (told[n] ?: -every) >= every) { told[n] = now; notice(n) }
        }
    }

    private fun paceLevel() = if (detectorOnly) ReadingLevel.PEOPLE else level

    private fun batteryCelsius(): Float? = try {
        app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it > 0 }?.let { it / 10f }
    } catch (_: Exception) { null }

    private companion object { const val TAG = "SerenaGuide" }
}
