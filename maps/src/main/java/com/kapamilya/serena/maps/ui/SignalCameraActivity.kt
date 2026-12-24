package com.kapamilya.serena.maps.ui

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.kapamilya.serena.guide.core.Thing
import com.kapamilya.serena.guide.device.GuideEngine
import com.kapamilya.serena.guide.device.GuideModels
import com.kapamilya.serena.guide.device.GuideNotice
import com.kapamilya.serena.maps.Lang
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.Fix
import com.kapamilya.serena.maps.core.Geo
import com.kapamilya.serena.maps.core.LatLng
import com.kapamilya.serena.maps.core.MappedLight
import com.kapamilya.serena.maps.core.PlaceCategory
import com.kapamilya.serena.maps.core.SeenLight
import com.kapamilya.serena.maps.core.SignalEye
import com.kapamilya.serena.maps.nav.LocationSource
import com.kapamilya.serena.maps.nav.NavSession

/**
 * Looks for traffic lights with the camera and says that they are there and in which direction. Never a colour,
 * never "you can cross". Works beside a running guidance: both use the same voice, one after the other.
 *
 * Pictures are only looked at on the phone. The camera runs only while this screen is open.
 */
class SignalCameraActivity : LocatingActivity() {
    private val models by lazy { GuideModels(this, GuideModels.DETECTOR_ONLY) }
    private var engine: GuideEngine? = null
    private val eye = SignalEye()
    private var source: LocationSource? = null
    private var fix: Fix? = null
    private var mapped: List<LatLng> = emptyList()
    private var mappedAt: LatLng? = null
    private var askingMap = false
    private var mapFailedAt = 0L
    private var downloading = false
    private var starting = false

    private lateinit var startButton: Button
    private lateinit var askButton: Button
    private lateinit var last: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs.eyeNoteHeard(this)) mainPage() else notePage()
    }

    // ------------------------------------------------------------ pages

    private fun notePage() {
        column.removeAllViews()
        heading(getString(R.string.eye_title))
        note()
        button(getString(R.string.about_understood), primary = true) {
            Prefs.setEyeNoteHeard(this)
            mainPage()
            focusOn(startButton)
        }
    }

    private fun note() = getString(R.string.eye_note).split("\n").filter { it.isNotBlank() }.forEach { text(it.trim()) }

    private fun mainPage() {
        column.removeAllViews()
        heading(getString(R.string.eye_title))
        startButton = button(getString(R.string.eye_start), primary = true) { if (engine != null) stopLooking(R.string.eye_stopped) else prepare() }
        askButton = button(getString(R.string.eye_ask)) { tellNow() }
        askButton.visibility = View.GONE
        last = text("", 22f)
        last.visibility = View.GONE
        heading(getString(R.string.about_safety_title), false)
        note()
    }

    // ------------------------------------------------------------ permission, data, start

    private fun prepare() {
        if (downloading || starting) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        if (models.ready()) {
            begin()
            return
        }
        val mb = ((models.missingBytes() + 999_999) / 1_000_000).toInt()
        val ask = getString(R.string.eye_download_ask, mb) + if (models.metered()) "\n" + getString(R.string.eye_download_metered) else ""
        AlertDialog.Builder(this).setMessage(ask)
            .setPositiveButton(R.string.eye_download_start) { _, _ -> download() }
            .setNegativeButton(R.string.eye_download_later, null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) prepare() else tell(last, getString(R.string.eye_no_permission))
    }

    private fun download() {
        if (downloading) return
        downloading = true
        startButton.isEnabled = false
        tell(last, getString(R.string.eye_download_progress, 0))
        var said = 0
        background({
            models.download { percent ->
                main.post {
                    if (isDestroyed || !downloading) return@post
                    last.text = getString(R.string.eye_download_progress, percent)
                    if (percent >= said + 25 && percent < 100) {
                        said = percent
                        speak(last.text.toString())
                    }
                }
            }
        }) { r ->
            downloading = false
            startButton.isEnabled = true
            r.onSuccess {
                tell(last, getString(R.string.eye_download_done))
                focusOn(startButton)
            }.onFailure {
                tell(last, getString(if (it is GuideModels.NoSpace) R.string.eye_download_no_space else R.string.eye_download_failed))
            }
        }
    }

    /** The position is only needed to compare with the map. Without it the camera works too, but everything stays "maybe". */
    private fun begin() {
        starting = true
        withPermission { ok ->
            starting = false
            if (isDestroyed || isFinishing || engine != null) return@withPermission
            if (ok) source = LocationSource(this) { onFix(it) }.also { it.start() }
            NavSession.lastFix?.let { if (NavSession.running) onFix(it) }
            eye.clear()
            val e = GuideEngine(this, models)
            e.detectorOnly = true
            e.useFrontCamera = false
            e.onNotice = { onNotice(it) }
            engine = e
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            startButton.text = getString(R.string.eye_stop)
            askButton.visibility = View.VISIBLE
            show(getString(R.string.eye_starting))
            e.start()
            main.postDelayed(tick, TICK_MS)
        }
    }

    private fun stopLooking(reason: Int?) {
        val e = engine ?: return
        engine = null
        main.removeCallbacks(tick)
        e.stop()
        source?.stop()
        source = null
        eye.clear()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        startButton.text = getString(R.string.eye_start)
        askButton.visibility = View.GONE
        if (reason != null) say(getString(reason), true)
    }

    override fun onStop() {
        // Android takes the camera away when the screen is left. Going quiet without a word would be dangerous.
        stopLooking(R.string.eye_stopped_screen)
        super.onStop()
    }

    override fun onDestroy() {
        models.cancelled = true
        super.onDestroy()
    }

    // ------------------------------------------------------------ looking

    private val tick = object : Runnable {
        override fun run() {
            val e = engine ?: return
            val now = SystemClock.elapsedRealtime()
            val lights = e.around().filter { it.thing == Thing.TRAFFIC_LIGHT && it.inView && it.ageMs < FRESH_MS }
                .map { SeenLight(it.id, it.relativeDeg.toDouble(), it.confidence.toDouble(), now - it.ageMs) }
            eye.look(now, lights, mapLights())
            val news = eye.news(now)
            // Turns and stairs of a running guidance go first; the light is said when the voice is free.
            if (news != null && !busy()) {
                eye.said(news, now)
                say(phrases.eye(news, careful = true), false)
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    private fun mapLights(): List<MappedLight> {
        val f = (if (NavSession.running) NavSession.lastFix else null) ?: fix ?: return emptyList()
        // A position that is too vague would make the camera's mistakes sound confirmed.
        if (f.accuracy > MAX_ERROR_M) return emptyList()
        return SignalEye.fromMap(f.position, compass.heading, mapped)
    }

    private fun onFix(f: Fix) {
        fix = f
        compass.setPlace(f.position)
        val far = mappedAt?.let { Geo.distance(it, f.position) > REFRESH_M } ?: true
        if (!far || askingMap || SystemClock.elapsedRealtime() - mapFailedAt < 30_000 && mapFailedAt != 0L) return
        askingMap = true
        background({ services.around(f.position, PlaceCategory.SIGNALS, MAP_RADIUS_M, Lang.osmCode(this)).map { it.position } }) { r ->
            askingMap = false
            r.onSuccess {
                mapped = it
                mappedAt = f.position
            }.onFailure { mapFailedAt = SystemClock.elapsedRealtime() }
        }
    }

    /** Asked for: always an answer, and "not found" never sounds like "none there". */
    private fun tellNow() {
        val c = eye.current
        if (c != null) {
            eye.said(c, SystemClock.elapsedRealtime())
            say(phrases.eye(c), true)
        } else {
            say(phrases.eyeNothing(mapLights().firstOrNull()), true)
        }
    }

    private fun onNotice(n: GuideNotice) {
        if (engine == null) return
        when (n) {
            GuideNotice.WORKING, GuideNotice.WORKING_WITH_REAR -> say(getString(R.string.eye_started), false)
            GuideNotice.CAMERA_TAKEN -> stopLooking(R.string.eye_taken)
            GuideNotice.CAMERA_FAILED -> stopLooking(R.string.eye_failed)
            GuideNotice.NO_PERMISSION -> stopLooking(R.string.eye_no_permission)
            GuideNotice.MODELS_MISSING -> stopLooking(R.string.eye_data_missing)
            GuideNotice.MODELS_BROKEN -> {
                models.delete()
                stopLooking(R.string.eye_data_broken)
            }
            GuideNotice.NO_PICTURES -> say(getString(R.string.eye_no_pictures), true)
            GuideNotice.PICTURES_BACK -> say(getString(R.string.eye_pictures_back), false)
            GuideNotice.TOO_DARK -> say(getString(R.string.eye_dark), false)
            GuideNotice.COVERED -> say(getString(R.string.eye_covered), false)
            GuideNotice.LOOKS_DOWN -> say(getString(R.string.eye_down), false)
            GuideNotice.LOOKS_UP -> say(getString(R.string.eye_up), false)
            GuideNotice.WARM -> say(getString(R.string.eye_warm), false)
            GuideNotice.HOT -> say(getString(R.string.eye_hot), false)
            GuideNotice.COOL_AGAIN -> Unit
        }
    }

    // ------------------------------------------------------------ voice

    /** The guidance's own voice while it runs, so the two never talk at the same time. */
    private fun busy(): Boolean = (NavSession.voice ?: voice()).busy

    private fun speak(text: String, urgent: Boolean = false) = (NavSession.voice ?: voice()).say(text, urgent && NavSession.voice == null)

    private fun show(text: String) {
        last.text = text
        last.visibility = View.VISIBLE
    }

    private fun say(text: String, urgent: Boolean) {
        show(text)
        speak(text, urgent)
    }

    private companion object {
        const val REQ_CAMERA = 12
        const val TICK_MS = 300L
        const val FRESH_MS = 1_200L
        const val MAP_RADIUS_M = 200
        const val REFRESH_M = 80.0
        const val MAX_ERROR_M = 35.0
    }
}
