package com.kapamilya.serena.ai.local

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService

/**
 * "Report a problem": builds a short report and hands it to the phone's own mail app.
 * Nothing is sent by Serena itself; the user presses Send in their mail app.
 * Screen text is left out unless the user ticks the box, because it can hold mail or personal data.
 */
class BugReportActivity : Activity() {

    companion object {
        /** Recipient chosen by the developer (public on purpose, Dec 23, 2026). */
        const val REPORT_EMAIL = "shinjisakiyama@gmail.com"
        const val EXTRA_SCREEN_TEXT = "screen_text"
        const val EXTRA_PACKAGE = "screen_package"
        const val EXTRA_FOCUS_SHAPE = "focus_shape"
    }

    private lateinit var describe: EditText
    private lateinit var includeScreen: CheckBox
    // 5.15.41 (Shinji: "厚くしちゃうか。一種のバグトラッカーみたいな感じで"; "答えたくなかったら答えたくないでいい"):
    // three short questions, each with "I'd rather not answer", a number for every report, and the log as a file.
    private val answers = mutableListOf<Pair<EditText, CheckBox>>()
    private val prefs by lazy { com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(this, "serena_bug_reports") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.lai_report_title)
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        root.addView(TextView(this).apply {
            text = getString(R.string.lai_report_title); textSize = 22f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
        })
        root.addView(TextView(this).apply { text = getString(R.string.lai_report_note); textSize = 18f })
        for (q in intArrayOf(R.string.report_q_doing, R.string.report_q_happened, R.string.report_q_wanted)) {
            root.addView(TextView(this).apply { setText(q); textSize = 18f; setPadding(0, dp(12), 0, 0) })
            val field = EditText(this).apply { hint = getString(q); contentDescription = getString(q); textSize = 18f; minLines = 2 }
            val skip = CheckBox(this).apply {
                text = getString(R.string.report_rather_not); textSize = 16f
                setOnCheckedChangeListener { _, on -> field.isEnabled = !on; if (on) field.setText("") }
            }
            root.addView(field); root.addView(skip)
            answers += field to skip
        }
        describe = answers[0].first
        includeScreen = CheckBox(this).apply {
            text = getString(R.string.lai_report_include_screen); textSize = 18f; isChecked = false
            isEnabled = !intent.getStringExtra(EXTRA_SCREEN_TEXT).isNullOrBlank()
        }
        root.addView(includeScreen)
        root.addView(button(getString(R.string.lai_report_preview_button)) {
            // 5.15.41: says what will be sent, not the whole log (a long log read aloud used to stall the voice).
            SerenaScreenReaderService.instance?.speak(getString(R.string.report_what_is_sent, nextNumber(), if (includeScreen.isChecked) getString(R.string.report_with_screen) else ""), TextToSpeech.QUEUE_FLUSH)
        })
        root.addView(button(getString(R.string.lai_report_send)) { send() })
        // 5.15.41: the reports handed to the mail app before, newest first.
        val history = prefs.getString("history", "").orEmpty().lines().filter { it.isNotBlank() }.takeLast(10).reversed()
        if (history.isNotEmpty()) {
            root.addView(TextView(this).apply {
                text = getString(R.string.report_history_title); textSize = 20f; setPadding(0, dp(16), 0, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
            })
            history.forEach { h -> root.addView(TextView(this).apply { text = h; textSize = 16f; isFocusable = true }) }
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }

    /**
     * 5.15.30 (Shinji: after the assistant, every sound came from the earpiece, even after a restart): the phone's
     * audio mode, where sound goes now, whether any app records, and the accessibility balance. No sound content.
     */
    private fun soundState(): String = try {
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val mode = when (am.mode) {
            android.media.AudioManager.MODE_NORMAL -> "normal"; android.media.AudioManager.MODE_IN_CALL -> "in call"
            android.media.AudioManager.MODE_IN_COMMUNICATION -> "in communication"; android.media.AudioManager.MODE_RINGTONE -> "ringtone"
            else -> am.mode.toString()
        }
        val outs = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).joinToString(",") { it.type.toString() }
        val comm = if (Build.VERSION.SDK_INT >= 31) am.communicationDevice?.type?.toString() ?: "none" else "?"
        val recording = am.activeRecordingConfigurations.size
        val mono = try { android.provider.Settings.System.getInt(contentResolver, "master_mono", 0) } catch (_: Exception) { -1 }
        val balance = try { android.provider.Settings.System.getFloat(contentResolver, "master_balance", 0f) } catch (_: Exception) { Float.NaN }
        "mode=$mode, speakerphone=${am.isSpeakerphoneOn}, communication device=$comm, outputs=$outs, recording now=$recording, " +
            "mono=$mono, balance=$balance, music active=${am.isMusicActive}"
    } catch (e: Exception) { "? (${e.javaClass.simpleName})" }

    private fun buildBody(): String = buildString {
        appendLine("Serena: ${versionName()}")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        intent.getStringExtra(EXTRA_PACKAGE)?.takeIf { it.isNotBlank() }?.let { appendLine("App on screen: $it") }
        appendLine("AI model: ${LocalAiSettings.selectedChatModel(this@BugReportActivity).displayName}, installed=${GemmaOnDevice.isModelInstalled(this@BugReportActivity)}")
        GemmaOnDevice.lastError?.let { appendLine("AI last error: $it") }
        appendLine("Sound: ${soundState()}")
        com.kapamilya.serena.LiveVisionActivity.lastDescribeMs.takeIf { it >= 0 }?.let { appendLine("AI last camera picture: $it ms") }
        // 5.15.1: why a voice engine could not load, and how Serena's last processes ended.
        // Only engine names, error messages and times; nothing that was read aloud.
        // 5.15.15: the shape of the item in focus (class names and yes/no marks only, no words from the screen).
        intent.getStringExtra(EXTRA_FOCUS_SHAPE)?.takeIf { it.isNotBlank() }?.let { appendLine().appendLine("Item in focus:").appendLine(it) }
        com.kapamilya.serena.speech.SerenaDiagnostics.recent(this@BugReportActivity).takeIf { it.isNotEmpty() }?.let {
            appendLine().appendLine("Voice engine errors:").appendLine(it.lines().takeLast(40).joinToString("\n"))
        }
        com.kapamilya.serena.speech.SerenaDiagnostics.lastExits(this@BugReportActivity).takeIf { it.isNotEmpty() }?.let {
            appendLine().appendLine("How Serena last closed:").appendLine(it)
        }
        com.kapamilya.serena.SerenaApp.getLastCrashReport(this@BugReportActivity)?.let {
            appendLine().appendLine("Last crash:").appendLine(it.take(1500))
        }
        if (includeScreen.isChecked) {
            intent.getStringExtra(EXTRA_SCREEN_TEXT)?.let { appendLine().appendLine("Screen text:").appendLine(it.take(1500)) }
        }
    }

    private fun nextNumber(): String = "S-%04d".format(prefs.getInt("next", 1))

    /** The three answers, each or "(rather not say)", for the short mail body. */
    private fun answersText(): String = buildString {
        val labels = intArrayOf(R.string.report_q_doing, R.string.report_q_happened, R.string.report_q_wanted)
        answers.forEachIndexed { i, (f, skip) ->
            val a = if (skip.isChecked) "(rather not say)" else f.text?.toString()?.trim().orEmpty().ifBlank { "-" }
            appendLine("${getString(labels[i])} $a")
        }
    }

    private fun send() {
        val number = nextNumber()
        val subject = getString(R.string.lai_report_subject, versionName()) + " " + number
        val shortBody = "Report $number\nSerena ${versionName()}\n\n" + answersText() + "\nThe log is in the attached file."
        // 5.15.41: the long log goes as a text file, so the mail body stays short (a long body stalled the voice).
        val file = try {
            val dir = java.io.File(cacheDir, "reports").also { it.mkdirs() }
            java.io.File(dir, "serena-report-$number.txt").also { it.writeText("Report $number\n\n" + answersText() + "\n" + buildBody()) }
        } catch (_: Exception) { null }
        val uri = file?.let { try { androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", it) } catch (_: Exception) { null } }
        val mail = if (uri != null) Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(REPORT_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, shortBody)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        } else Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(REPORT_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, answersText() + "\n" + buildBody().take(2000))
        }
        try {
            startActivity(mail)
            val n = prefs.getInt("next", 1)
            val stamp = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date())
            prefs.edit().putInt("next", n + 1)
                .putString("history", (prefs.getString("history", "").orEmpty() + "\n" + getString(R.string.report_history_line, number, stamp, versionName())).lines().takeLast(30).joinToString("\n"))
                .apply()
            // 5.15.9: the mail app takes over from here, and Serena can't see whether the mail was really sent,
            // so it only says what is sure (the mail app was opened) and closes this screen, so it isn't left
            // behind when the user comes back. If no mail app opens, the screen stays with what was written.
            Toast.makeText(applicationContext, getString(R.string.lai_report_handed), Toast.LENGTH_LONG).show()
            finish()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.lai_report_no_mail_app), Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; textSize = 18f; isAllCaps = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener { onClick() }
    }
}
