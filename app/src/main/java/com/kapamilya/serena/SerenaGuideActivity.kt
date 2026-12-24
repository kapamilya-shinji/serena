package com.kapamilya.serena

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.kapamilya.serena.guide.core.ReadingLevel
import com.kapamilya.serena.guide.core.Side
import com.kapamilya.serena.guide.device.GuideModels
import com.kapamilya.serena.guide.device.GuideNotice
import com.kapamilya.serena.guide.device.GuideSession
import com.kapamilya.serena.guide.device.SystemGuideSpeaker
import java.util.concurrent.Executors
import com.kapamilya.serena.guide.core.R as CoreR

/**
 * 5.15.18 (Shinji: "セレナガイドの機能を全部取り込んでみよう"): the whole Serena Guide inside Serena, so nobody
 * needs a second app. A copy of guide/GuideActivity with three changes: it talks with Serena's own voice while
 * Serena runs, its reading level is the same setting as live commentary's, and its strings carry the prefix sg_.
 * Everything else lives in :guide-core and is shared with the Guide app.
 */
class SerenaGuideActivity : AppCompatActivity() {
    private lateinit var guide: GuideSession
    private lateinit var page: LinearLayout
    private var startButton: Button? = null
    private var panelButton: Button? = null
    private var lastSaid: TextView? = null
    private val worker = Executors.newSingleThreadExecutor()
    private var downloading = false
    private var wanted: () -> Unit = {}
    private var gone = false

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin(wanted) else message(getString(R.string.sg_permission_settings))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val fallback = SystemGuideSpeaker(this, resources.configuration.locales[0]) { text ->
            @Suppress("DEPRECATION") window.decorView.announceForAccessibility(text)
        }
        guide = GuideSession(this, SerenaVoiceForGuide(fallback))
        guide.level = ReadingLevel.values()[SerenaScreenReaderService.commentaryLevel(this).coerceIn(0, 3)]
        guide.engine.onlyCameraUser = true
        guide.listener = object : GuideSession.Listener {
            override fun onRunning(running: Boolean) = showRunning(running)
            override fun onPanelRunning(running: Boolean) = showRunning(guide.running)
            override fun onSaid(text: String) { lastSaid?.text = text }
        }
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; val p = dp(20); setPadding(p, p, p, p) }
        val scroll = ScrollView(this).apply { addView(page) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom); insets
        }
        setContentView(scroll)
        if (guide.settings.noteHeard) mainPage() else notePage()
    }

    override fun onStop() {
        super.onStop()
        // Never go quiet without saying so.
        if (isChangingConfigurations) return
        if (guide.running) guide.stop(words = CoreR.string.guide_stopped_screen)
        if (guide.panel.running) guide.panel.stop()
    }

    override fun onDestroy() {
        gone = true
        guide.models.cancelled = true
        guide.close(); worker.shutdown()
        super.onDestroy()
    }

    // ---- pages ----

    private fun notePage() {
        page.removeAllViews(); startButton = null; panelButton = null; lastSaid = null
        heading(getString(CoreR.string.guide_safety_title), 24f)
        // One paragraph per view, so a screen reader can go through them one by one.
        getString(CoreR.string.guide_safety_note).split("\n").filter { it.isNotBlank() }.forEach { text(it) }
        button(getString(CoreR.string.guide_safety_accept)) { guide.settings.noteHeard = true; mainPage() }
    }

    private fun mainPage() {
        page.removeAllViews()
        heading(getString(R.string.sg_title_in_serena), 26f)
        startButton = button(getString(R.string.sg_start)) { if (guide.running) guide.stop() else tryStart { guide.start() } }.apply { minHeight = dp(96) }
        showRunning(guide.running)

        heading(getString(R.string.sg_ask_heading))
        button(getString(R.string.sg_all_sides)) { guide.tellAll() }
        button(getString(R.string.sg_side_front)) { guide.tell(Side.FRONT) }
        button(getString(R.string.sg_side_right)) { guide.tell(Side.RIGHT) }
        button(getString(R.string.sg_side_behind)) { guide.tell(Side.BEHIND) }
        button(getString(R.string.sg_side_left)) { guide.tell(Side.LEFT) }
        button(getString(R.string.sg_read_writing)) { guide.readWriting() }
        button(getString(R.string.sg_repeat)) { guide.repeat() }

        heading(getString(R.string.sg_panel_heading))
        panelButton = button(getString(R.string.sg_panel_start)) { if (guide.panel.running) guide.panel.stop() else startPanel() }
        button(getString(R.string.sg_panel_labels)) { guide.panel.tellLabels() }
        showRunning(guide.running)

        heading(getString(R.string.sg_level_heading))
        val group = RadioGroup(this)
        ReadingLevel.values().forEach { l ->
            group.addView(RadioButton(this).apply {
                id = View.generateViewId(); text = guide.phrases.level(l); big(this); isChecked = guide.level == l
                setOnClickListener { guide.level = l; SerenaScreenReaderService.setCommentaryLevel(this@SerenaGuideActivity, l.ordinal) }
            })
        }
        page.addView(group)
        text(getString(R.string.sg_level_shared))

        heading(getString(R.string.sg_settings_heading))
        val s = guide.settings
        switch(R.string.sg_set_front_camera, s.frontCamera) { s.frontCamera = it }
        switch(R.string.sg_set_ticking, s.ticking) { s.ticking = it }
        switch(R.string.sg_set_vibrate, s.vibrate) { s.vibrate = it }

        heading(getString(R.string.sg_more_heading))
        button(getString(R.string.sg_health)) { guide.tellHealth() }
        button(getString(R.string.sg_note_again)) { guide.stop(); guide.panel.stop(); notePage() }
        button(getString(R.string.sg_delete_data)) {
            guide.stop(say = false); guide.panel.stop(say = false)
            guide.models.delete(); message(getString(R.string.sg_delete_done))
        }
        text(getString(R.string.sg_about))

        heading(getString(R.string.sg_last_said_heading))
        lastSaid = text(guide.lastSaid.ifEmpty { getString(R.string.sg_nothing_said) })
    }

    override fun onResume() {
        super.onResume()
        // The level may have been changed in live commentary meanwhile.
        if (::guide.isInitialized) guide.level = ReadingLevel.values()[SerenaScreenReaderService.commentaryLevel(this).coerceIn(0, 3)]
    }

    private fun showRunning(running: Boolean) {
        startButton?.text = getString(if (running) R.string.sg_stop else R.string.sg_start)
        panelButton?.text = getString(if (guide.panel.running) R.string.sg_panel_stop else R.string.sg_panel_start)
        if (running || guide.panel.running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---- starting: permission, then data, then the guide ----

    private fun startPanel() {
        val go = { tryStart { guide.startPanel() } }
        if (guide.settings.panelNoteHeard) { go(); return }
        AlertDialog.Builder(this).setMessage(CoreR.string.guide_panel_note)
            .setPositiveButton(CoreR.string.guide_safety_accept) { _, _ -> guide.settings.panelNoteHeard = true; go() }
            .setNegativeButton(R.string.sg_cancel, null).show()
    }

    /** @param then runs once the permission and the data are there. */
    private fun tryStart(then: () -> Unit) {
        if (downloading) return
        wanted = then
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { begin(then); return }
        AlertDialog.Builder(this).setMessage(CoreR.string.guide_permission_why)
            .setPositiveButton(R.string.sg_ok) { _, _ -> askCamera.launch(Manifest.permission.CAMERA) }
            .setNegativeButton(R.string.sg_cancel, null).show()
    }

    private fun begin(then: () -> Unit) {
        if (guide.models.ready()) { then(); return }
        val mb = mega(guide.models.missingBytes())
        val ask = getString(CoreR.string.guide_download_ask, mb) +
            if (guide.models.metered()) "\n\n" + getString(CoreR.string.guide_download_metered) else ""
        AlertDialog.Builder(this).setTitle(CoreR.string.guide_download_title).setMessage(ask)
            .setPositiveButton(CoreR.string.guide_download_start) { _, _ -> download(then) }
            .setNegativeButton(CoreR.string.guide_download_later, null).show()
    }

    private fun download(then: () -> Unit) {
        if (downloading) return
        downloading = true
        var spoken = 0
        guide.say(getString(CoreR.string.guide_download_progress, 0), false)
        worker.execute {
            val problem: String? = try {
                guide.models.download { pct ->
                    runOnUiThread {
                        if (gone || !downloading) return@runOnUiThread
                        startButton?.text = getString(CoreR.string.guide_download_progress, pct)
                        if (pct >= spoken + 20 && pct < 100) { spoken = pct; guide.say(getString(CoreR.string.guide_download_progress, pct), false) }
                    }
                }
                null
            } catch (e: GuideModels.NoSpace) { getString(CoreR.string.guide_download_no_space, mega(e.needed) + 30)
            } catch (e: Throwable) { getString(CoreR.string.guide_download_failed) }
            runOnUiThread {
                if (gone) return@runOnUiThread
                downloading = false; showRunning(false)
                if (problem != null) message(problem) else { guide.say(getString(CoreR.string.guide_download_done), true); if (!isFinishing && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) then() }
            }
        }
    }

    private fun mega(bytes: Long): Int = ((bytes + 999_999) / 1_000_000).toInt()

    private fun message(t: String) {
        if (isFinishing) return
        AlertDialog.Builder(this).setMessage(t).setPositiveButton(R.string.sg_ok, null).show()
    }

    // ---- small view helpers ----

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun big(v: TextView) { v.textSize = 18f; v.minHeight = dp(56) }

    private fun heading(t: String, size: Float = 20f) = TextView(this).also {
        it.text = t; it.textSize = size; it.setPadding(0, dp(20), 0, dp(8)); it.isFocusable = true
        ViewCompat.setAccessibilityHeading(it, true); page.addView(it)
    }
    private fun text(t: String) = TextView(this).also { it.text = t; it.textSize = 17f; it.setPadding(0, dp(6), 0, dp(6)); page.addView(it) }
    private fun button(t: String, act: () -> Unit) = Button(this).also {
        it.text = t; it.isAllCaps = false; big(it); it.setOnClickListener { act() }
        page.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    private fun switch(t: Int, on: Boolean, act: (Boolean) -> Unit) {
        val s: CompoundButton = Switch(this)
        s.text = getString(t); s.isChecked = on; big(s); s.setOnCheckedChangeListener { _, v -> act(v) }
        page.addView(s, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
}

/** Serena's own voice while Serena runs; the phone's text-to-speech when she doesn't. */
private class SerenaVoiceForGuide(private val fallback: com.kapamilya.serena.guide.device.GuideSpeaker) :
    com.kapamilya.serena.guide.device.GuideSpeaker {
    private fun serena() = SerenaScreenReaderService.instance
    override fun speak(text: String, urgent: Boolean) {
        val s = serena()
        if (s == null) { fallback.speak(text, urgent); return }
        try {
            s.speak(text, if (urgent) android.speech.tts.TextToSpeech.QUEUE_FLUSH else android.speech.tts.TextToSpeech.QUEUE_ADD)
        } catch (_: Throwable) { fallback.speak(text, urgent) }
    }
    override val busy: Boolean
        get() = (serena()?.isSpeaking() == true) || fallback.busy
    override fun stop() {
        try { serena()?.stopSpeech() } catch (_: Throwable) {}
        fallback.stop()
    }
    override fun close() = fallback.close()
}
