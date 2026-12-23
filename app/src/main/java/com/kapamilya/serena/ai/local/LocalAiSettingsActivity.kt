package com.kapamilya.serena.ai.local

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.kapamilya.serena.R

/**
 * Settings for the on-device AI, built only from standard widgets so that TalkBack and Serena
 * read every part: model choice (Gemma 4 E2B / E4B), downloads with the size shown first,
 * the meaning model (EmbeddingGemma 2), the AI feature switches, and the image description mode.
 */
class LocalAiSettingsActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val rows = mutableMapOf<LocalAiModel, Pair<TextView, LinearLayout>>()
    private val lastAnnounced = mutableMapOf<LocalAiModel, LocalModelManager.State>()

    private val poll = object : Runnable {
        override fun run() {
            LocalAiModel.entries.forEach { refreshRow(it, announceChange = true) }
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.lai_settings_title)
        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(heading(getString(R.string.lai_settings_title)))
        root.addView(text(getString(R.string.lai_settings_intro)))

        root.addView(heading(getString(R.string.lai_choose_model_heading)))
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val rE2b = RadioButton(this).apply { id = View.generateViewId(); text = getString(R.string.lai_model_e2b); textSize = 18f }
        val rE4b = RadioButton(this).apply { id = View.generateViewId(); text = getString(R.string.lai_model_e4b); textSize = 18f }
        group.addView(rE2b); group.addView(rE4b)
        when (LocalAiSettings.selectedChatModel(this)) {
            LocalAiModel.GEMMA4_E4B -> rE4b.isChecked = true
            else -> rE2b.isChecked = true
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            LocalAiSettings.setSelectedChatModel(this, if (checkedId == rE4b.id) LocalAiModel.GEMMA4_E4B else LocalAiModel.GEMMA4_E2B)
        }
        root.addView(group)
        root.addView(modelRow(LocalAiModel.GEMMA4_E2B))
        root.addView(modelRow(LocalAiModel.GEMMA4_E4B))

        root.addView(heading(getString(R.string.lai_embedding_heading)))
        root.addView(modelRow(LocalAiModel.EMBEDDING_GEMMA_2))

        root.addView(heading(getString(R.string.lai_features_heading)))
        root.addView(switch(getString(R.string.lai_auto_label), LocalAiSettings.isAutoLabelEnabled(this)) { _, on ->
            LocalAiSettings.setAutoLabelEnabled(this, on)
        })
        root.addView(switch(getString(R.string.lai_what_changed), LocalAiSettings.isWhatChangedEnabled(this)) { _, on ->
            LocalAiSettings.setWhatChangedEnabled(this, on)
        })

        root.addView(heading(getString(R.string.lai_image_desc_heading)))
        val modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val modes = listOf(
            LocalAiSettings.ImageDescMode.TEXT_ONLY to getString(R.string.lai_image_desc_text),
            LocalAiSettings.ImageDescMode.IMAGE_ONLY to getString(R.string.lai_image_desc_image),
            LocalAiSettings.ImageDescMode.ALL to getString(R.string.lai_image_desc_all)
        )
        val current = LocalAiSettings.imageDescMode(this)
        val idToMode = mutableMapOf<Int, LocalAiSettings.ImageDescMode>()
        for ((mode, label) in modes) {
            val rb = RadioButton(this).apply { id = View.generateViewId(); text = label; textSize = 18f }
            idToMode[rb.id] = mode
            modeGroup.addView(rb)
            if (mode == current) rb.isChecked = true
        }
        modeGroup.setOnCheckedChangeListener { _, id -> idToMode[id]?.let { LocalAiSettings.setImageDescMode(this, it) } }
        root.addView(modeGroup)

        root.addView(button(getString(R.string.lai_open_whats_new)) {
            startActivity(Intent(this, WhatsNewActivity::class.java))
        })
        root.addView(button(getString(R.string.lai_report_problem)) {
            startActivity(Intent(this, BugReportActivity::class.java))
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        handler.post(poll)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(poll)
    }

    private fun modelRow(model: LocalAiModel): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        val status = text("").apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(status)
        box.addView(buttons)
        rows[model] = status to buttons
        refreshRow(model, announceChange = false)
        return box
    }

    private fun refreshRow(model: LocalAiModel, announceChange: Boolean) {
        val (status, buttons) = rows[model] ?: return
        val st = LocalModelManager.refresh(this, model)
        val name = model.displayName
        val newText = when (st.state) {
            LocalModelManager.State.INSTALLED -> getString(R.string.lai_status_installed, name)
            LocalModelManager.State.DOWNLOADING -> getString(R.string.lai_status_downloading, name, st.percent)
            LocalModelManager.State.PAUSED_OR_WAITING -> getString(R.string.lai_status_waiting, name)
            LocalModelManager.State.FAILED -> getString(R.string.lai_status_failed, name)
            LocalModelManager.State.NOT_DOWNLOADED -> getString(R.string.lai_status_not_downloaded, name)
        }
        // Progress changes every poll; only let the live region speak when the state itself changes.
        val stateChanged = lastAnnounced[model] != st.state
        if (status.text.toString() != newText) {
            if (!stateChanged && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
                status.text = newText
                status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            } else {
                status.text = newText
            }
        }
        if (!stateChanged && buttons.childCount > 0) return
        lastAnnounced[model] = st.state
        buttons.removeAllViews()
        when (st.state) {
            LocalModelManager.State.INSTALLED ->
                buttons.addView(button(getString(R.string.lai_btn_delete, name)) { confirmDelete(model) })
            LocalModelManager.State.DOWNLOADING, LocalModelManager.State.PAUSED_OR_WAITING ->
                buttons.addView(button(getString(R.string.lai_btn_cancel, name)) {
                    LocalModelManager.cancelDownload(this, model); refreshRow(model, true)
                })
            else ->
                buttons.addView(button(getString(R.string.lai_btn_download, name, model.sizeLabel())) { confirmDownload(model) })
        }
    }

    private fun confirmDownload(model: LocalAiModel) {
        val free = LocalModelManager.freeBytes(this)
        val freeLabel = if (free >= 0) Formatter.formatShortFileSize(this, free) else "?"
        if (!LocalModelManager.hasRoomFor(this, model)) {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.lai_confirm_title, model.displayName))
                .setMessage(getString(R.string.lai_confirm_no_room, model.sizeLabel(), freeLabel))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.lai_confirm_title, model.displayName))
            .setMessage(getString(R.string.lai_confirm_message, model.sizeLabel(), freeLabel))
            .setPositiveButton(getString(R.string.lai_confirm_wifi)) { _, _ ->
                LocalModelManager.startDownload(this, model, allowMobileData = false); refreshRow(model, true)
            }
            .setNeutralButton(getString(R.string.lai_confirm_mobile)) { _, _ ->
                LocalModelManager.startDownload(this, model, allowMobileData = true); refreshRow(model, true)
            }
            .setNegativeButton(getString(R.string.lai_cancel), null)
            .show()
    }

    private fun confirmDelete(model: LocalAiModel) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.lai_delete_confirm, model.displayName))
            .setPositiveButton(getString(R.string.lai_delete)) { _, _ -> LocalModelManager.delete(this, model); refreshRow(model, true) }
            .setNegativeButton(getString(R.string.lai_cancel), null)
            .show()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun heading(t: String) = TextView(this).apply {
        text = t
        textSize = 22f
        setPadding(0, dp(16), 0, dp(4))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }

    private fun text(t: String) = TextView(this).apply { text = t; textSize = 18f; setPadding(0, dp(4), 0, dp(4)) }

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        textSize = 18f
        isAllCaps = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener { onClick() }
    }

    @Suppress("DEPRECATION")
    private fun switch(t: String, checked: Boolean, onChange: (CompoundButton, Boolean) -> Unit) = Switch(this).apply {
        text = t
        textSize = 18f
        isChecked = checked
        setPadding(0, dp(8), 0, dp(8))
        setOnCheckedChangeListener(onChange)
    }
}
