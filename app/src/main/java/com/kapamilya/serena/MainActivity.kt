package com.kapamilya.serena

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.TextUtils
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.kapamilya.serena.databinding.ActivityMainBinding
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private var localTts: TextToSpeech? = null

    private val requestBackgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            Toast.makeText(this, getString(R.string.main_bg_location_granted), Toast.LENGTH_SHORT).show()
        }
        updateServiceStatusDisplay()
    }

    // 5.15.50: settings backup to a file the user picks, and back.
    private val exportSettingsLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        val msg = try {
            contentResolver.openOutputStream(uri)?.use { it.write(SettingsBackup.export(this).toByteArray()) }
            getString(R.string.backup_exported)
        } catch (e: Exception) { getString(R.string.backup_failed) }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        SerenaScreenReaderService.instance?.speak(msg, TextToSpeech.QUEUE_FLUSH)
    }
    private val importSettingsLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.backup_import_title))
            .setMessage(getString(R.string.backup_import_confirm))
            .setPositiveButton(getString(R.string.backup_import_yes)) { _, _ ->
                val msg = try {
                    val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                    getString(R.string.backup_imported, SettingsBackup.import(this, text))
                } catch (e: Exception) { getString(R.string.backup_not_serena) }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                SerenaScreenReaderService.instance?.speak(msg, TextToSpeech.QUEUE_FLUSH)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // 5.15.48: reading the calendar for the assistant's "今日の予定は？".
    private val requestCalendarLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val msg = getString(if (granted) R.string.calendar_permission_granted else R.string.calendar_permission_denied)
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        SerenaScreenReaderService.instance?.speak(msg, TextToSpeech.QUEUE_FLUSH)
    }

    private val requestAllPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val grantedCount = permissions.values.count { it }
        Toast.makeText(this, getString(R.string.main_permissions_updated_fmt, grantedCount, permissions.size), Toast.LENGTH_SHORT).show()
        updateServiceStatusDisplay()

        // 位置情報が許可された場合、Android 10+ で「常に許可」のバックグラウンド権限を案内＆リクエスト
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasBg = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

            if ((hasFine || hasCoarse) && !hasBg) {
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.main_bg_location_dialog_title))
                    .setMessage(getString(R.string.main_bg_location_dialog_msg))
                    .setPositiveButton(getString(R.string.main_bg_location_dialog_positive)) { _, _ ->
                        requestBackgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                    .setNegativeButton(getString(R.string.main_bg_location_dialog_negative), null)
                    .show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            binding = ActivityMainBinding.inflate(layoutInflater)
            setContentView(binding.root)
            KapamilyaKrisSoundEngine.attachToActivity(this)
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error inflating layout: ${e.message}", e)
            return
        }

        prefs = getSafeSharedPreferences(SerenaScreenReaderService.PREFS_NAME, Context.MODE_PRIVATE)
        safeRun("initCustomDictionary") { com.kapamilya.serena.ime.SerenaFullKanjiDetailDictionary.init(this) }

        safeRun("initLocalTts") { initLocalTts() }
        safeRun("setupStatusSection") { setupStatusSection() }
        safeRun("setupSecuritySection") { setupSecuritySection() }
        safeRun("setupPermissionsSection") { setupPermissionsSection() }
        safeRun("setupTtsControls") { setupTtsControls() }
        safeRun("setupHourlyChimeSection") { setupHourlyChimeSection() }
        safeRun("setupSmartBatterySection") { setupSmartBatterySection() }
        safeRun("setupCallAssistantSection") { setupCallAssistantSection() }
        safeRun("setupOperationGuideSection") { setupOperationGuideSection() }
        safeRun("setupShakeSensitivitySection") { setupShakeSensitivitySection() }
        safeRun("setupDeveloperCallSection") { setupDeveloperCallSection() }
        safeRun("setupTestBench") { setupTestBench() }
        safeRun("setupTelemetrySection") { setupTelemetrySection() }
        safeRun("setupTranslationSection") { setupTranslationSection() }

        safeRun("checkPreviousCrashOnStart") { checkPreviousCrashOnStart() }
        safeRun("checkTelemetryConsentOnStart") { checkTelemetryConsentOnStart() }
        safeRun("handleGemmaDownloadIntent") { handleGemmaDownloadIntent(intent) }
        safeRun("checkForUpdatesOnStart") {
            com.kapamilya.serena.update.AutoUpdateManager.getInstance(this).checkForUpdate { info ->
                if (info != null && info.isUpdateAvailable) {
                    com.kapamilya.serena.update.AutoUpdateManager.getInstance(this).showUpdateDialog(this, info)
                }
            }
        }
    }

    private inline fun safeRun(tag: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "safeRun error in $tag: ${e.message}", e)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleGemmaDownloadIntent(intent)
    }

    private fun handleGemmaDownloadIntent(intent: Intent?) {
        if (intent != null && (intent.action == "com.kapamilya.serena.ACTION_DOWNLOAD_GEMMA" || intent.getBooleanExtra("DOWNLOAD_GEMMA", false))) {
            val chatIntent = Intent(this, com.kapamilya.serena.ai.SerenaAiChatActivity::class.java).apply {
                putExtra(com.kapamilya.serena.ai.SerenaAiChatActivity.EXTRA_OPEN_MODEL_MANAGER, true)
            }
            startActivity(chatIntent)
        }
    }

    private var isLocalTtsReady = false

    private fun initLocalTts() {
        try {
            localTts?.shutdown()
            isLocalTtsReady = false
            localTts = TextToSpeech(applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val defaultLocale = Locale.getDefault()
                    val langRes = localTts?.setLanguage(defaultLocale)
                    if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                        localTts?.language = Locale.ENGLISH
                    }
                    val rate = prefs.getFloat(SerenaScreenReaderService.KEY_SPEECH_RATE, 1.0f).coerceIn(0.5f, 2.0f)
                    val pitch = prefs.getFloat(SerenaScreenReaderService.KEY_SPEECH_PITCH, 1.0f).coerceIn(0.5f, 2.0f)
                    localTts?.setSpeechRate(rate)
                    localTts?.setPitch(pitch)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        val audioAttributes = android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                        localTts?.setAudioAttributes(audioAttributes)
                    }
                    isLocalTtsReady = true
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "initLocalTts error: ${e.message}")
        }
    }

    override fun onDestroy() {
        if (isFinishing && !SerenaScreenReaderService.isServiceRunning()) {
            KapamilyaKrisSoundEngine.playKrisSheatheShutdown()
        }
        super.onDestroy()
        try {
            localTts?.stop()
            localTts?.shutdown()
            localTts = null
            isLocalTtsReady = false
        } catch (_: Exception) {}
    }

    private fun refreshTimerAccessButton(btn: android.widget.Button) {
        btn.text = getString(R.string.timer_access_button, getString(
            if (com.kapamilya.serena.timer.SerenaTimerListener.isEnabled(this)) R.string.state_on else R.string.state_off))
    }

    override fun onResume() {
        super.onResume()
        try { (window?.decorView?.findViewWithTag<android.widget.Button>("btn_timer_access"))?.let { refreshTimerAccessButton(it) } } catch (_: Exception) {}
        com.kapamilya.serena.update.AutoUpdateManager.setActiveActivity(this)
        if (::binding.isInitialized) {
            try {
                updateServiceStatusDisplay()
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Error in updateServiceStatusDisplay: ${e.message}")
            }
        }
        safeRun("checkAndResumePendingInstall") {
            com.kapamilya.serena.update.AutoUpdateManager.getInstance(this).checkAndResumePendingInstall()
        }
    }

    private fun setupStatusSection() {
        binding.tvAppVersion.text = "Kapamilya Serena v${BuildConfig.VERSION_NAME} • Bayanihan • Magna Carta • Kapamilya"
        binding.btnOpenAccessibility.setOnClickListener {
            showAccessibilityDisclosureDialog()
        }
        binding.btnOpenWelcomeGuide.setOnClickListener {
            showWelcomeDialog(isUserTriggered = true)
        }
        binding.btnCheckUpdate.setOnClickListener {
            Toast.makeText(this, getString(R.string.update_checking), Toast.LENGTH_SHORT).show()
            com.kapamilya.serena.update.AutoUpdateManager.getInstance(this).checkForUpdate { info ->
                if (info != null && info.isUpdateAvailable) {
                    com.kapamilya.serena.update.AutoUpdateManager.getInstance(this).showUpdateDialog(this, info)
                } else if (info != null) {
                    Toast.makeText(this, getString(R.string.update_already_latest, BuildConfig.VERSION_NAME), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, getString(R.string.update_download_failed, "Network error"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showAccessibilityDisclosureDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.disclosure_title)
            .setMessage(R.string.disclosure_message)
            .setPositiveButton(R.string.disclosure_agree) { _, _ ->
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                startActivity(intent)
            }
            .setNegativeButton(R.string.disclosure_cancel, null)
            .show()
    }

    private fun setupSecuritySection() {
        checkSecurityStatus()
        binding.btnRecheckSecurity.setOnClickListener {
            showTermsAndAiEthicsDialog()
        }
        try {
            val parentLayout = binding.btnRecheckSecurity.parent as? android.view.ViewGroup
            if (parentLayout != null && parentLayout.findViewWithTag<android.widget.Button>("btn_launch_kapamilya_shield") == null) {
                val btnShield = android.widget.Button(this).apply {
                    tag = "btn_launch_kapamilya_shield"
                    text = getString(R.string.shield_open_button)
                    contentDescription = getString(R.string.shield_open_button)
                    isAllCaps = false
                    textSize = 16f
                    setTextColor(android.graphics.Color.parseColor("#FFD700"))
                    setBackgroundColor(android.graphics.Color.parseColor("#132242"))
                    setPadding(32, 28, 32, 28)
                    val lp = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = 16
                        bottomMargin = 16
                    }
                    layoutParams = lp
                    setOnClickListener {
                        try {
                            val launchIntent = packageManager.getLaunchIntentForPackage("com.kapamilya.serena.shield")
                                ?: Intent().setClassName("com.kapamilya.serena.shield", "com.kapamilya.serena.shield.ShieldMainActivity")
                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(launchIntent)
                        } catch (_: Exception) {
                            val dlIntent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://gitlab.com/api/v4/projects/kapamilya%2Fserena/packages/generic/kapamilya-serena-shield/1.1.0/kapamilya-serena-shield-v1.1.0.apk")
                            )
                            startActivity(dlIntent)
                        }
                    }
                }
                val idx = parentLayout.indexOfChild(binding.btnRecheckSecurity)
                parentLayout.addView(btnShield, if (idx >= 0) idx else parentLayout.childCount)
            }
        } catch (_: Exception) {}
    }

    private fun showTermsAndAiEthicsDialog() {
        // 5.15.44: in the phone's language, and only what is true (web lookups and downloads do go online).
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.terms_title))
            .setMessage(getString(R.string.terms_body))
            .setPositiveButton(getString(R.string.terms_ok), null)
            .show()
    }

    private fun checkPreviousCrashOnStart() {
        try {
            val crashReport = SerenaApp.getLastCrashReport(this)
            if (crashReport != null) {
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.main_crash_dialog_title))
                    .setMessage(
                        getString(
                            R.string.main_crash_dialog_msg_fmt,
                            crashReport.take(400) + (if (crashReport.length > 400) getString(R.string.main_crash_dialog_more) else "")
                        )
                    )
                    .setPositiveButton(getString(R.string.main_crash_btn_copy)) { _, _ ->
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        val clip = android.content.ClipData.newPlainText("Serena Crash Report", crashReport)
                        clipboard.setPrimaryClip(clip)
                        Toast.makeText(this, getString(R.string.main_crash_toast_copied), Toast.LENGTH_LONG).show()
                        SerenaApp.clearCrashReport(this)
                    }
                    .setNeutralButton(getString(R.string.main_crash_btn_mail)) { _, _ ->
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:")
                            putExtra(Intent.EXTRA_EMAIL, arrayOf(BuildConfig.DEVELOPER_EMAIL))
                            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.main_crash_mail_subject))
                            putExtra(Intent.EXTRA_TEXT, crashReport)
                        }
                        try {
                            startActivity(Intent.createChooser(intent, getString(R.string.main_crash_mail_chooser)))
                        } catch (_: Exception) {}
                        SerenaApp.clearCrashReport(this)
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ ->
                        SerenaApp.clearCrashReport(this)
                    }
                    .setOnDismissListener {
                        SerenaApp.clearCrashReport(this)
                    }
                    .show()
            }
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Error checking crash report: ${e.message}")
        }
    }

    private fun checkSecurityStatus() {
        val securityHelper = DeviceSecurityHelper(this)
        val result = securityHelper.checkDeviceSecurity()

        binding.tvSecurityStatus.text = result.message
        binding.tvSecurityDetail.text = result.detailMessage

        when (result.status) {
            DeviceSecurityHelper.SecurityStatus.SECURE_OFFICIAL -> {
                binding.tvSecurityStatus.setTextColor(ContextCompat.getColor(this, R.color.status_green))
            }
            DeviceSecurityHelper.SecurityStatus.UPDATE_RECOMMENDED -> {
                binding.tvSecurityStatus.setTextColor(ContextCompat.getColor(this, R.color.serena_secondary))
            }
            DeviceSecurityHelper.SecurityStatus.MODIFIED_ENVIRONMENT -> {
                binding.tvSecurityStatus.setTextColor(ContextCompat.getColor(this, R.color.status_red))
            }
        }
    }

    private fun setupPermissionsSection() {
        binding.btnRequestOverlay.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, getString(R.string.main_overlay_not_needed), Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRequestNotification.setOnClickListener {
            requestNotificationPermission()
        }
    }

    private fun checkPermissionsOnStart() {
        val permissionsToRequest = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            permissionsToRequest.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            permissionsToRequest.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }

        val ungranted = permissionsToRequest.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (ungranted.isNotEmpty()) {
            requestAllPermissionsLauncher.launch(ungranted.toTypedArray())
        }
    }

    private fun requestNotificationPermission() {
        checkPermissionsOnStart()
    }

    private fun updateServiceStatusDisplay() {
        val isEnabled = isAccessibilityServiceEnabled(this, SerenaScreenReaderService::class.java)
        if (isEnabled) {
            binding.tvStatus.text = getString(R.string.status_enabled)
            binding.tvStatus.setTextColor(ContextCompat.getColor(this, R.color.status_green))
        } else {
            binding.tvStatus.text = getString(R.string.status_disabled)
            binding.tvStatus.setTextColor(ContextCompat.getColor(this, R.color.status_red))
        }

        // Overlay status check
        val canDrawOverlays = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }

        if (canDrawOverlays) {
            binding.tvOverlayStatus.text = getString(R.string.status_perm_granted)
            binding.tvOverlayStatus.setTextColor(ContextCompat.getColor(this, R.color.status_green))
        } else {
            binding.tvOverlayStatus.text = getString(R.string.status_perm_denied)
            binding.tvOverlayStatus.setTextColor(ContextCompat.getColor(this, R.color.status_red))
        }

        // Notification permission status check
        val notificationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        if (notificationGranted) {
            binding.tvNotificationStatus.text = getString(R.string.status_perm_granted)
            binding.tvNotificationStatus.setTextColor(ContextCompat.getColor(this, R.color.status_green))
        } else {
            binding.tvNotificationStatus.text = getString(R.string.status_perm_denied)
            binding.tvNotificationStatus.setTextColor(ContextCompat.getColor(this, R.color.status_red))
        }
    }

    private fun requestAllPermissionsAtOnce() {
        val permissionsToRequest = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.CALL_PHONE
        )

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            permissionsToRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            permissionsToRequest.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            permissionsToRequest.add(Manifest.permission.READ_MEDIA_IMAGES)
            permissionsToRequest.add(Manifest.permission.READ_MEDIA_AUDIO)
        }

        val ungranted = permissionsToRequest.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (ungranted.isNotEmpty()) {
            requestAllPermissionsLauncher.launch(ungranted.toTypedArray())
        }
    }

    private fun isAccessibilityServiceEnabled(context: Context, service: Class<*>): Boolean {
        if (SerenaScreenReaderService.isServiceRunning()) return true

        val expectedFull = "${context.packageName}/${service.name}"
        val expectedShort = "${context.packageName}/.${service.simpleName}"
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val colonSplitter = TextUtils.SimpleStringSplitter(':')
        colonSplitter.setString(enabledServices)

        while (colonSplitter.hasNext()) {
            val componentName = colonSplitter.next()
            if (componentName.equals(expectedFull, ignoreCase = true) ||
                componentName.equals(expectedShort, ignoreCase = true) ||
                componentName.contains(service.simpleName, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private fun setupTtsControls() {
        val currentRate = prefs.getFloat(SerenaScreenReaderService.KEY_SPEECH_RATE, 1.0f).coerceIn(0.5f, 2.0f)
        val currentPitch = prefs.getFloat(SerenaScreenReaderService.KEY_SPEECH_PITCH, 1.0f).coerceIn(0.5f, 2.0f)

        try {
            val stepIndex = Math.round((currentRate - 0.5f) / 0.1f).coerceIn(0, 15)
            val snappedRate = (0.5f + stepIndex * 0.1f).coerceIn(0.5f, 2.0f)
            binding.sliderSpeed.value = String.format(Locale.US, "%.1f", snappedRate).toFloat()
        } catch (_: Exception) {
            binding.sliderSpeed.value = 1.0f
        }

        try {
            val stepIndex = Math.round((currentPitch - 0.5f) / 0.1f).coerceIn(0, 15)
            val snappedPitch = (0.5f + stepIndex * 0.1f).coerceIn(0.5f, 2.0f)
            binding.sliderPitch.value = String.format(Locale.US, "%.1f", snappedPitch).toFloat()
        } catch (_: Exception) {
            binding.sliderPitch.value = 1.0f
        }

        binding.tvSpeedLabel.text = getString(R.string.label_speech_rate_format, binding.sliderSpeed.value)
        binding.tvPitchLabel.text = getString(R.string.label_pitch_format, binding.sliderPitch.value)
        binding.sliderSpeed.contentDescription = binding.tvSpeedLabel.text
        binding.sliderPitch.contentDescription = binding.tvPitchLabel.text

        binding.sliderSpeed.addOnChangeListener { _, value, _ ->
            val snapped = String.format(Locale.US, "%.1f", value).toFloat()
            binding.tvSpeedLabel.text = getString(R.string.label_speech_rate_format, snapped)
            binding.sliderSpeed.contentDescription = binding.tvSpeedLabel.text
            prefs.edit().putFloat(SerenaScreenReaderService.KEY_SPEECH_RATE, snapped).apply()
            SerenaScreenReaderService.instance?.updateTtsSettings()
            localTts?.setSpeechRate(snapped)
        }

        binding.sliderPitch.addOnChangeListener { _, value, _ ->
            val snapped = String.format(Locale.US, "%.1f", value).toFloat()
            binding.tvPitchLabel.text = getString(R.string.label_pitch_format, snapped)
            binding.sliderPitch.contentDescription = binding.tvPitchLabel.text
            prefs.edit().putFloat(SerenaScreenReaderService.KEY_SPEECH_PITCH, snapped).apply()
            SerenaScreenReaderService.instance?.updateTtsSettings()
            localTts?.setPitch(snapped)
        }

        binding.btnTestSpeech.setOnClickListener {
            val sampleText = getString(R.string.main_tts_test_speech_fmt, binding.sliderSpeed.value)
            if (SerenaScreenReaderService.isServiceRunning()) {
                SerenaScreenReaderService.instance?.speak(sampleText, TextToSpeech.QUEUE_FLUSH)
            } else {
                localTts?.speak(sampleText, TextToSpeech.QUEUE_FLUSH, null, "testUtterance")
            }
        }

        binding.btnOpenTtsSettings.setOnClickListener {
            try {
                val intent = Intent("com.android.settings.TTS_SETTINGS")
                startActivity(intent)
                Toast.makeText(this, getString(R.string.main_tts_filipino_guide), Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                val intent = Intent(Settings.ACTION_SETTINGS)
                startActivity(intent)
            }
        }

        binding.btnManageCustomDictionary.setOnClickListener {
            showCustomDictionaryDialog()
        }
    }

    private fun setupHourlyChimeSection() {
        val isEnabled = prefs.getBoolean(SerenaScreenReaderService.KEY_HOURLY_CHIME_ENABLED, true)
        binding.switchHourlyChime.isChecked = isEnabled

        binding.switchHourlyChime.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_HOURLY_CHIME_ENABLED, isChecked).apply()
            val statusStr = if (isChecked) getString(R.string.main_hourly_chime_enabled) else getString(R.string.main_hourly_chime_disabled)
            Toast.makeText(this, statusStr, Toast.LENGTH_SHORT).show()
        }

        val isHalfHour = prefs.getBoolean(SerenaScreenReaderService.KEY_HOURLY_CHIME_HALF_HOUR, false)
        binding.switchHourlyChimeHalfHour.isChecked = isHalfHour

        binding.switchHourlyChimeHalfHour.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_HOURLY_CHIME_HALF_HOUR, isChecked).apply()
            val statusStr = if (isChecked) getString(R.string.main_hourly_chime_half_enabled) else getString(R.string.main_hourly_chime_half_disabled)
            Toast.makeText(this, statusStr, Toast.LENGTH_SHORT).show()
        }

        binding.btnTestHourlyChime.setOnClickListener {
            val calendar = Calendar.getInstance()
            val currentHour = calendar.get(Calendar.HOUR_OF_DAY)
            val currentMin = calendar.get(Calendar.MINUTE)
            val isHalf = binding.switchHourlyChimeHalfHour.isChecked && currentMin >= 30
            val testMin = if (isHalf) 30 else 0

            if (SerenaScreenReaderService.isServiceRunning()) {
                SerenaScreenReaderService.instance?.triggerHourlyAnnouncement(currentHour, testMin)
            } else {
                val isAm = currentHour < 12
                val displayHour = when {
                    currentHour == 0 -> 12
                    currentHour > 12 -> currentHour - 12
                    else -> currentHour
                }
                val periodStr = if (isAm) getString(R.string.main_time_am) else getString(R.string.main_time_pm)
                val sampleText = if (testMin == 30) {
                    getString(R.string.main_hourly_chime_test_half_fmt, periodStr, displayHour)
                } else {
                    getString(R.string.main_hourly_chime_test_fmt, periodStr, displayHour)
                }
                localTts?.speak(sampleText, TextToSpeech.QUEUE_FLUSH, null, "testHourlyChime")
            }
        }
    }

    private fun setupSmartBatterySection() {
        val is80 = prefs.getBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_80, true)
        binding.switchSmartBattery80.isChecked = is80
        binding.switchSmartBattery80.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_80, isChecked).apply()
            val msg = if (isChecked) getString(R.string.main_smart_battery_80_enabled) else getString(R.string.main_smart_battery_80_disabled)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        val isLow = prefs.getBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_LOW, true)
        binding.switchSmartBatteryLow.isChecked = isLow
        binding.switchSmartBatteryLow.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_LOW, isChecked).apply()
            val msg = if (isChecked) getString(R.string.main_smart_battery_low_enabled) else getString(R.string.main_smart_battery_low_disabled)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        val isSteps = prefs.getBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_STEPS, true)
        binding.switchSmartBatterySteps.isChecked = isSteps
        binding.switchSmartBatterySteps.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_STEPS, isChecked).apply()
            val msg = if (isChecked) getString(R.string.main_smart_battery_steps_enabled) else getString(R.string.main_smart_battery_steps_disabled)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        val isEstimate = prefs.getBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_ESTIMATE, true)
        binding.switchSmartBatteryEstimate.isChecked = isEstimate
        binding.switchSmartBatteryEstimate.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_SMART_BATTERY_ESTIMATE, isChecked).apply()
            val msg = if (isChecked) getString(R.string.main_smart_battery_estimate_enabled) else getString(R.string.main_smart_battery_estimate_disabled)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnTestSmartBattery.setOnClickListener {
            if (SerenaScreenReaderService.isServiceRunning()) {
                SerenaScreenReaderService.instance?.testSmartBatteryAnnouncement()
            } else {
                val sample80 = getString(R.string.battery_protect_80_reached)
                val sampleEst = getString(R.string.battery_estimate_time_fmt, 45)
                localTts?.speak("$sample80 $sampleEst", TextToSpeech.QUEUE_FLUSH, null, "testSmartBattery")
            }
            Toast.makeText(this, getString(R.string.test_smart_battery_announced), Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupCallAssistantSection() {
        val isPeriodicEnabled = prefs.getBoolean(SerenaScreenReaderService.KEY_CALL_PERIODIC_ANNOUNCE, false)
        binding.switchCallPeriodicAnnounce.isChecked = isPeriodicEnabled

        binding.switchCallPeriodicAnnounce.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_CALL_PERIODIC_ANNOUNCE, isChecked).apply()
            val statusStr = if (isChecked) getString(R.string.main_call_timer_enabled) else getString(R.string.main_call_timer_disabled)
            Toast.makeText(this, statusStr, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupOperationGuideSection() {
        val isEnabled = prefs.getBoolean(SerenaScreenReaderService.KEY_ANNOUNCE_OPERATION_ACTIONS, false)
        binding.switchAnnounceOperationActions.isChecked = isEnabled

        binding.switchAnnounceOperationActions.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_ANNOUNCE_OPERATION_ACTIONS, isChecked).apply()
            val statusStr = if (isChecked) getString(R.string.main_guide_enabled) else getString(R.string.main_guide_disabled)
            Toast.makeText(this, statusStr, Toast.LENGTH_SHORT).show()
        }

        val isUsageHints = prefs.getBoolean(SerenaScreenReaderService.KEY_SPEAK_USAGE_HINTS, true)
        binding.switchUsageHints.isChecked = isUsageHints

        binding.switchUsageHints.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_SPEAK_USAGE_HINTS, isChecked).apply()
            val statusStr = if (isChecked) getString(R.string.usage_hints_enabled) else getString(R.string.usage_hints_disabled)
            Toast.makeText(this, statusStr, Toast.LENGTH_SHORT).show()
        }

        // 5.15.6: whether the status bar announcement also says the weather (on by default).
        binding.switchStatusWeather.isChecked = prefs.getBoolean(SerenaScreenReaderService.KEY_STATUS_WEATHER, true)
        binding.switchStatusWeather.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_STATUS_WEATHER, isChecked).apply()
            Toast.makeText(this, getString(if (isChecked) R.string.status_weather_on else R.string.status_weather_off), Toast.LENGTH_SHORT).show()
        }

        // 5.15.8: centimeters or feet for the camera's distance tips.
        binding.switchDistanceFeet.isChecked = SerenaScreenReaderService.distanceInFeet(this)
        binding.switchDistanceFeet.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_DISTANCE_FEET, isChecked).apply()
            Toast.makeText(this, getString(if (isChecked) R.string.distance_feet_on else R.string.distance_feet_off), Toast.LENGTH_SHORT).show()
        }
        // 5.15.15: keyboard sounds and lock/unlock sounds.
        binding.switchTypingSounds.isChecked = prefs.getBoolean(SerenaScreenReaderService.KEY_TYPING_SOUNDS, true)
        binding.switchTypingSounds.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_TYPING_SOUNDS, on).apply()
        }
        binding.switchLockSounds.isChecked = prefs.getBoolean(SerenaScreenReaderService.KEY_LOCK_SOUNDS, true)
        binding.switchLockSounds.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean(SerenaScreenReaderService.KEY_LOCK_SOUNDS, on).apply()
        }
        // 5.15.36 (Shinji: "4つとも入れとけ。で、選べるようにしといてくれ。自分で確かめる"): which recorded or made
        // sound plays for keys and for locking. Picking one plays it at once (the lock: lock, then unlock).
        com.kapamilya.serena.sound.RecordedSounds.prepare(this)
        val typingNames = intArrayOf(R.string.typing_style_high, R.string.typing_style_low, R.string.typing_style_made)
        val lockNames = intArrayOf(R.string.lock_style_heavy, R.string.lock_style_light, R.string.lock_style_made)
        fun showSoundStyles() {
            binding.btnTypingSoundStyle.text = getString(R.string.typing_style_setting, getString(typingNames[com.kapamilya.serena.sound.RecordedSounds.typingStyle(this)]))
            binding.btnLockSoundStyle.text = getString(R.string.lock_style_setting, getString(lockNames[com.kapamilya.serena.sound.RecordedSounds.lockStyle(this)]))
        }
        showSoundStyles()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        binding.btnTypingSoundStyle.setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.typing_style_title)
                .setSingleChoiceItems(typingNames.map { getString(it) }.toTypedArray(), com.kapamilya.serena.sound.RecordedSounds.typingStyle(this)) { _, which ->
                    com.kapamilya.serena.sound.RecordedSounds.setTypingStyle(this, which)
                    showSoundStyles()
                    listOf(0L, 180L, 360L).forEachIndexed { i, t -> handler.postDelayed({ com.kapamilya.serena.sound.TypingSounds.play(isDelete = i == 2, ctx = this) }, t + 150L) }
                }
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
        binding.btnLockSoundStyle.setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.lock_style_title)
                .setSingleChoiceItems(lockNames.map { getString(it) }.toTypedArray(), com.kapamilya.serena.sound.RecordedSounds.lockStyle(this)) { _, which ->
                    com.kapamilya.serena.sound.RecordedSounds.setLockStyle(this, which)
                    showSoundStyles()
                    handler.postDelayed({ com.kapamilya.serena.sound.LockSounds.playLock(this) }, 150L)
                    handler.postDelayed({ com.kapamilya.serena.sound.LockSounds.playUnlock(this) }, 900L)
                }
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
        // 5.15.16: the voices' and components' credits and licences.
        binding.btnCredits.setOnClickListener { startActivity(android.content.Intent(this, CreditsActivity::class.java)) }
        // 5.15.14: how much the camera's live commentary says.
        fun showCommentaryLevel() {
            val name = SerenaScreenReaderService.commentaryLevelName(this, SerenaScreenReaderService.commentaryLevel(this))
            binding.btnCommentaryLevel.text = getString(R.string.commentary_level_setting, name)
        }
        showCommentaryLevel()
        // 5.15.50: settings backup buttons.
        try {
            val parent = binding.btnCommentaryLevel.parent as? android.view.ViewGroup
            if (parent != null && parent.findViewWithTag<android.widget.Button>("btn_settings_export") == null) {
                val exp = android.widget.Button(this).apply { tag = "btn_settings_export"; isAllCaps = false; text = getString(R.string.backup_export_button) }
                exp.setOnClickListener { exportSettingsLauncher.launch("serena-settings.json") }
                val imp = android.widget.Button(this).apply { tag = "btn_settings_import"; isAllCaps = false; text = getString(R.string.backup_import_button) }
                imp.setOnClickListener { importSettingsLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                val at = parent.indexOfChild(binding.btnCommentaryLevel) + 1
                parent.addView(imp, at); parent.addView(exp, at)
            }
        } catch (_: Exception) {}
        // 5.15.49: gesture practice (each gesture is named, nothing happens).
        try {
            val parent = binding.btnCommentaryLevel.parent as? android.view.ViewGroup
            if (parent != null && parent.findViewWithTag<android.widget.Button>("btn_gesture_practice") == null) {
                val btn = android.widget.Button(this)
                btn.tag = "btn_gesture_practice"
                btn.isAllCaps = false
                btn.text = getString(R.string.practice_button)
                btn.setOnClickListener {
                    val svc = SerenaScreenReaderService.instance
                    if (svc == null) Toast.makeText(this, getString(R.string.practice_needs_serena), Toast.LENGTH_LONG).show()
                    else svc.gesturePractice.start()
                }
                parent.addView(btn, parent.indexOfChild(binding.btnCommentaryLevel) + 1)
            }
        } catch (_: Exception) {}
        // 5.15.48: a button to let the assistant read the calendar.
        try {
            val parent = binding.btnCommentaryLevel.parent as? android.view.ViewGroup
            if (parent != null && parent.findViewWithTag<android.widget.Button>("btn_calendar_permission") == null &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
                val btn = android.widget.Button(this)
                btn.tag = "btn_calendar_permission"
                btn.isAllCaps = false
                btn.text = getString(R.string.calendar_permission_button)
                btn.setOnClickListener { requestCalendarLauncher.launch(Manifest.permission.READ_CALENDAR) }
                parent.addView(btn, parent.indexOfChild(binding.btnCommentaryLevel) + 1)
            }
        } catch (_: Exception) {}
        // 5.16.0: how chat stickers are described (Shinji, Dec 31): off, when touched (default), or all.
        try {
            val parent = binding.btnCommentaryLevel.parent as? android.view.ViewGroup
            if (parent != null && parent.findViewWithTag<android.widget.Button>("btn_sticker_mode") == null) {
                val btn = android.widget.Button(this)
                btn.tag = "btn_sticker_mode"
                btn.isAllCaps = false
                val label = {
                    val m = com.kapamilya.serena.sticker.StickerReader.modeOf(this)
                    btn.text = getString(R.string.sticker_setting, getString(when (m) {
                        com.kapamilya.serena.sticker.StickerRules.Mode.OFF -> R.string.sticker_mode_off
                        com.kapamilya.serena.sticker.StickerRules.Mode.TOUCH -> R.string.sticker_mode_touch
                        com.kapamilya.serena.sticker.StickerRules.Mode.ALL -> R.string.sticker_mode_all
                    }))
                }
                label()
                btn.setOnClickListener {
                    val all = com.kapamilya.serena.sticker.StickerRules.Mode.values()
                    val next = all[(com.kapamilya.serena.sticker.StickerReader.modeOf(this).ordinal + 1) % all.size]
                    com.kapamilya.serena.sticker.StickerReader.setMode(this, next)
                    label()
                    btn.announceForAccessibility(btn.text)
                }
                parent.addView(btn, parent.indexOfChild(binding.btnCommentaryLevel) + 1)
            }
        } catch (_: Exception) {}
        // 5.15.63: notification access, so Serena can say how long is left on the clock app's timers.
        try {
            val parent = binding.btnCommentaryLevel.parent as? android.view.ViewGroup
            if (parent != null && parent.findViewWithTag<android.widget.Button>("btn_timer_access") == null) {
                val btn = android.widget.Button(this)
                btn.tag = "btn_timer_access"
                btn.isAllCaps = false
                refreshTimerAccessButton(btn)
                btn.setOnClickListener {
                    val i = if (android.os.Build.VERSION.SDK_INT >= 30)
                        android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                android.content.ComponentName(this, com.kapamilya.serena.timer.SerenaTimerListener::class.java).flattenToString())
                    else android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                    try { startActivity(i) } catch (_: Exception) {
                        try { startActivity(android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } catch (_: Exception) {}
                    }
                }
                parent.addView(btn, parent.indexOfChild(binding.btnCommentaryLevel) + 1)
            }
        } catch (_: Exception) {}
        // 5.15.46: facial movements (MediaPipe) in the camera's people description, on or off.
        try {
            val parent = binding.btnCommentaryLevel.parent as? android.view.ViewGroup
            if (parent != null && parent.findViewWithTag<android.widget.Button>("btn_face_movements") == null) {
                val btn = android.widget.Button(this)
                btn.tag = "btn_face_movements"
                btn.isAllCaps = false
                val label = {
                    btn.text = getString(R.string.face_moves_setting, getString(if (com.kapamilya.serena.ai.FaceLandmarkerBridge.isOn(this)) R.string.state_on else R.string.state_off))
                }
                label()
                btn.setOnClickListener {
                    com.kapamilya.serena.ai.FaceLandmarkerBridge.setOn(this, !com.kapamilya.serena.ai.FaceLandmarkerBridge.isOn(this))
                    label()
                    btn.announceForAccessibility(btn.text)
                }
                parent.addView(btn, parent.indexOfChild(binding.btnCommentaryLevel) + 1)
            }
        } catch (_: Exception) {}
        binding.btnCommentaryLevel.setOnClickListener {
            val names = (0..3).map { SerenaScreenReaderService.commentaryLevelName(this, it) }.toTypedArray()
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.commentary_level_title)
                .setSingleChoiceItems(names, SerenaScreenReaderService.commentaryLevel(this)) { d, which ->
                    SerenaScreenReaderService.setCommentaryLevel(this, which)
                    showCommentaryLevel()
                    d.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun setupShakeSensitivitySection() {
        val currentThreshold = prefs.getFloat(SerenaScreenReaderService.KEY_SHAKE_THRESHOLD, 2.3f)
        when (currentThreshold) {
            2.3f -> binding.rbShakeSensitive.isChecked = true
            3.5f -> binding.rbShakeNormal.isChecked = true
            4.3f -> binding.rbShakeFirm.isChecked = true
            else -> binding.rbShakeSensitive.isChecked = true
        }

        binding.rgShakeSensitivity.setOnCheckedChangeListener { _, checkedId ->
            val newThreshold = when (checkedId) {
                R.id.rbShakeSensitive -> 2.3f
                R.id.rbShakeNormal -> 3.5f
                R.id.rbShakeFirm -> 4.3f
                else -> 2.3f
            }
            prefs.edit().putFloat(SerenaScreenReaderService.KEY_SHAKE_THRESHOLD, newThreshold).apply()
            
            val label = when (newThreshold) {
                2.3f -> getString(R.string.main_shake_light)
                3.5f -> getString(R.string.main_shake_standard)
                4.3f -> getString(R.string.main_shake_firm)
                else -> getString(R.string.main_shake_light)
            }
            Toast.makeText(this, getString(R.string.main_shake_sensitivity_toast_fmt, label), Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupDeveloperCallSection() {
        val phoneNumber = "08094959134"
        val developerEmail = "shinjisakiyama@gmail.com"
        val developerName = "Shinji"

        // 1. 電話サポート（直接ダイヤル起動）
        binding.btnCallDeveloper.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneNumber"))
                startActivity(intent)
                Toast.makeText(this, getString(R.string.main_support_call_toast_fmt, developerName), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.main_support_call_fail_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }

        // 2. メールサポート（Gmail / 標準メーラー起動）
        binding.btnEmailDeveloper.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_SENDTO).apply {
                    data = Uri.parse("mailto:$developerEmail")
                    putExtra(Intent.EXTRA_SUBJECT, getString(R.string.main_support_mail_subject))
                    putExtra(Intent.EXTRA_TEXT, getString(R.string.main_support_mail_body))
                }
                startActivity(intent)
                Toast.makeText(this, getString(R.string.main_support_mail_toast), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.main_support_mail_fail_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }

        // 3. LINE / WhatsApp / SMS 等のメッセージサポートダイアログ
        binding.btnMessageDeveloper.setOnClickListener {
            val options = arrayOf(
                getString(R.string.main_support_msg_wa),
                getString(R.string.main_support_msg_sms),
                getString(R.string.main_support_msg_line),
                getString(R.string.main_support_msg_other)
            )
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.main_support_msg_dialog_title))
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> {
                            // WhatsApp 直通リンク
                            try {
                                val url = "https://wa.me/818094959134?text=" + Uri.encode(getString(R.string.main_support_mail_body))
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                startActivity(intent)
                                Toast.makeText(this, getString(R.string.main_support_wa_toast), Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(this, getString(R.string.main_support_wa_fail_fmt, e.message ?: ""), Toast.LENGTH_SHORT).show()
                            }
                        }
                        1 -> {
                            // SMS 直通
                            try {
                                val smsUri = Uri.parse("smsto:$phoneNumber")
                                val intent = Intent(Intent.ACTION_SENDTO, smsUri).apply {
                                    putExtra("sms_body", getString(R.string.main_support_mail_body))
                                }
                                startActivity(intent)
                                Toast.makeText(this, getString(R.string.main_support_sms_toast), Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(this, getString(R.string.main_support_sms_fail_fmt, e.message ?: ""), Toast.LENGTH_SHORT).show()
                            }
                        }
                        2 -> {
                            // LINE 電話番号検索サポート
                            try {
                                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                val clip = android.content.ClipData.newPlainText("Shinji Phone", phoneNumber)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(this, getString(R.string.main_support_line_toast_fmt, phoneNumber), Toast.LENGTH_LONG).show()

                                val lineIntent = packageManager.getLaunchIntentForPackage("jp.naver.line.android")
                                if (lineIntent != null) {
                                    startActivity(lineIntent)
                                } else {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://line.me/")))
                                }
                            } catch (e: Exception) {
                                Toast.makeText(this, getString(R.string.main_support_line_fail_fmt, e.message ?: ""), Toast.LENGTH_SHORT).show()
                            }
                        }
                        3 -> {
                            // その他共有
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, getString(R.string.main_support_mail_body))
                            }
                            val chooser = Intent.createChooser(sendIntent, getString(R.string.main_support_other_chooser))
                            startActivity(chooser)
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // 4. スペイン語翻訳貢献者 (Luis Carlos) へのメール連絡
        binding.btnEmailLuis.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_SENDTO).apply {
                    data = Uri.parse("mailto:luiscarlosgonzalezmorales655@gmail.com")
                    putExtra(Intent.EXTRA_SUBJECT, "[Kapamilya Serena] Spanish Feedback & Community")
                    putExtra(Intent.EXTRA_TEXT, "Hi Luis Carlos,\n\nThank you for translating Kapamilya Serena into Spanish!\n\n")
                }
                startActivity(intent)
                Toast.makeText(this, getString(R.string.main_support_luis_toast), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.main_support_mail_fail_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setupTestBench() {
        binding.btnTestA.setOnClickListener {
            Toast.makeText(this, getString(R.string.main_test_btn_a_toast), Toast.LENGTH_SHORT).show()
        }

        binding.btnTestB.setOnClickListener {
            Toast.makeText(this, getString(R.string.main_test_btn_b_toast), Toast.LENGTH_SHORT).show()
        }

        binding.switchDetailMode.setOnCheckedChangeListener { _, isChecked ->
            val modeStr = if (isChecked) getString(R.string.main_mode_detailed) else getString(R.string.main_mode_standard)
            Toast.makeText(this, getString(R.string.main_test_bench_mode_fmt, modeStr), Toast.LENGTH_SHORT).show()
        }

        binding.btnTriggerMenu.setOnClickListener {
            if (SerenaScreenReaderService.isServiceRunning()) {
                SerenaScreenReaderService.instance?.triggerSerenaMenu()
            } else {
                Toast.makeText(this, getString(R.string.main_service_already_enabled), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setupTelemetrySection() {
        val telemetry = AlphaTelemetryHelper.getInstance(this)

        binding.switchTelemetryOptIn.isChecked = telemetry.isConsentGranted()
        binding.switchTelemetryOptIn.setOnCheckedChangeListener { _, isChecked ->
            telemetry.setConsentStatus(isChecked)
            val msg = if (isChecked) getString(R.string.main_telemetry_enabled) else getString(R.string.main_telemetry_disabled)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnSendTelemetry.setOnClickListener {
            if (!telemetry.isConsentGranted()) {
                showTelemetryConsentDialog()
            } else {
                telemetry.sendReportViaEmail(this)
            }
        }

        binding.btnCopyTelemetry.setOnClickListener {
            telemetry.copyReportToClipboard(this)
        }
    }

    private fun checkTelemetryConsentOnStart() {
        val telemetry = AlphaTelemetryHelper.getInstance(this)
        if (!telemetry.isConsentAsked()) {
            showTelemetryConsentDialog()
        } else {
            checkAiEthicsConsentOnStart()
        }
    }

    private fun checkAiEthicsConsentOnStart() {
        val hasConsented = prefs.getBoolean(KEY_AI_ETHICS_CONSENT, false)
        if (!hasConsented) {
            showAiEthicsConsentDialog()
        } else {
            checkWelcomeGuideOnStart()
        }
    }

    private fun checkWelcomeGuideOnStart() {
        val hideWelcome = prefs.getBoolean(KEY_HIDE_WELCOME_DIALOG, false)
        if (!hideWelcome) {
            showWelcomeDialog(isUserTriggered = false)
        } else {
            checkPermissionsOnStart()
        }
    }

    private var isWelcomeTtsPlaying = false

    private fun showWelcomeDialog(isUserTriggered: Boolean = false) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_welcome_serena, null)
        val cbDontShowAgain = dialogView.findViewById<android.widget.CheckBox>(R.id.cbDontShowAgain)
        val btnPlayTts = dialogView.findViewById<android.widget.Button>(R.id.btnPlayWelcomeTts)
        val btnDismiss = dialogView.findViewById<android.widget.Button>(R.id.btnDismissWelcome)

        cbDontShowAgain.isChecked = prefs.getBoolean(KEY_HIDE_WELCOME_DIALOG, false)

        val welcomeGuideText = getString(R.string.welcome_tts_guide_text)

        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        isWelcomeTtsPlaying = false

        btnPlayTts.setOnClickListener {
            if (isWelcomeTtsPlaying) {
                try { localTts?.stop() } catch (_: Exception) {}
                if (SerenaScreenReaderService.isServiceRunning()) {
                    SerenaScreenReaderService.instance?.speak(getString(R.string.welcome_btn_stop_tts), TextToSpeech.QUEUE_FLUSH)
                }
                btnPlayTts.text = getString(R.string.welcome_btn_play_tts)
                btnPlayTts.setBackgroundColor(ContextCompat.getColor(this, R.color.serena_accent))
                isWelcomeTtsPlaying = false
            } else {
                isWelcomeTtsPlaying = true
                btnPlayTts.text = getString(R.string.welcome_btn_stop_tts)
                btnPlayTts.setBackgroundColor(ContextCompat.getColor(this, R.color.status_red))

                val rate = prefs.getFloat(SerenaScreenReaderService.KEY_SPEECH_RATE, 1.0f).coerceIn(0.5f, 2.0f)
                val pitch = prefs.getFloat(SerenaScreenReaderService.KEY_SPEECH_PITCH, 1.0f).coerceIn(0.5f, 2.0f)

                localTts?.setSpeechRate(rate)
                localTts?.setPitch(pitch)

                localTts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        runOnUiThread {
                            btnPlayTts.text = getString(R.string.welcome_btn_play_tts)
                            btnPlayTts.setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.serena_accent))
                            isWelcomeTtsPlaying = false
                        }
                    }
                    override fun onError(utteranceId: String?) {
                        runOnUiThread {
                            btnPlayTts.text = getString(R.string.welcome_btn_play_tts)
                            btnPlayTts.setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.serena_accent))
                            isWelcomeTtsPlaying = false
                        }
                    }
                })

                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                }

                if (SerenaScreenReaderService.isServiceRunning() && SerenaScreenReaderService.instance != null) {
                    SerenaScreenReaderService.instance?.speak(welcomeGuideText, TextToSpeech.QUEUE_FLUSH)
                } else if (isLocalTtsReady && localTts != null) {
                    localTts?.speak(welcomeGuideText, TextToSpeech.QUEUE_FLUSH, params, "welcome_guide_utterance")
                } else {
                    localTts = TextToSpeech(applicationContext) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            localTts?.language = Locale.getDefault()
                            localTts?.setSpeechRate(rate)
                            localTts?.setPitch(pitch)
                            isLocalTtsReady = true
                            localTts?.speak(welcomeGuideText, TextToSpeech.QUEUE_FLUSH, params, "welcome_guide_utterance")
                        }
                    }
                }
            }
        }

        cbDontShowAgain.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(KEY_HIDE_WELCOME_DIALOG, isChecked).apply()
        }

        btnDismiss.setOnClickListener {
            if (isWelcomeTtsPlaying) {
                localTts?.stop()
                isWelcomeTtsPlaying = false
            }
            prefs.edit().putBoolean(KEY_HIDE_WELCOME_DIALOG, cbDontShowAgain.isChecked).apply()
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            if (isWelcomeTtsPlaying) {
                localTts?.stop()
                isWelcomeTtsPlaying = false
            }
            if (!isUserTriggered) {
                checkPermissionsOnStart()
            }
        }

        dialog.show()
    }

    private fun showAiEthicsConsentDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_ethics_title)
            .setMessage(R.string.ai_ethics_message)
            .setPositiveButton(R.string.ai_ethics_agree) { dialog, _ ->
                prefs.edit().putBoolean(KEY_AI_ETHICS_CONSENT, true).apply()
                dialog.dismiss()
                checkWelcomeGuideOnStart()
            }
            .setNeutralButton(R.string.ai_ethics_view_google) { _, _ ->
                try {
                    val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://ai.google/responsibility/principles/"))
                    startActivity(browserIntent)
                } catch (_: Exception) {}
            }
            .setNegativeButton(R.string.ai_ethics_disagree) { dialog, _ ->
                prefs.edit().putBoolean(KEY_AI_ETHICS_CONSENT, false).apply()
                dialog.dismiss()
                checkWelcomeGuideOnStart()
            }
            .setCancelable(false)
            .show()
    }

    companion object {
        const val KEY_AI_ETHICS_CONSENT = "key_ai_ethics_consent_agreed"
        const val KEY_HIDE_WELCOME_DIALOG = "key_hide_welcome_dialog"
    }

    private fun showTelemetryConsentDialog() {
        val telemetry = AlphaTelemetryHelper.getInstance(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_telemetry_title)
            .setMessage(R.string.dialog_telemetry_message)
            .setPositiveButton(R.string.dialog_telemetry_agree) { dialog, _ ->
                telemetry.setConsentStatus(true)
                binding.switchTelemetryOptIn.isChecked = true
                Toast.makeText(this, getString(R.string.main_telemetry_thanks), Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                checkAiEthicsConsentOnStart()
            }
            .setNegativeButton(R.string.dialog_telemetry_refuse) { dialog, _ ->
                telemetry.setConsentStatus(false)
                binding.switchTelemetryOptIn.isChecked = false
                dialog.dismiss()
                checkAiEthicsConsentOnStart()
            }
            .setCancelable(false)
            .show()
    }

    private fun showCustomDictionaryDialog() {
        com.kapamilya.serena.ime.SerenaFullKanjiDetailDictionary.init(this)
        val entries = com.kapamilya.serena.ime.SerenaFullKanjiDetailDictionary.getAllCustomDetails()
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }

        val etWord = android.widget.EditText(this).apply {
            hint = getString(R.string.dict_word_hint)
            contentDescription = getString(R.string.dict_word_desc)
        }
        val etReading = android.widget.EditText(this).apply {
            hint = getString(R.string.dict_reading_hint)
            contentDescription = getString(R.string.dict_reading_desc)
        }
        container.addView(etWord)
        container.addView(etReading)

        if (entries.isNotEmpty()) {
            val tvListTitle = android.widget.TextView(this).apply {
                text = getString(R.string.dict_list_title, entries.size)
                textSize = 14f
            }
            container.addView(tvListTitle)
            entries.entries.take(10).forEach { (k, v) ->
                val tvItem = android.widget.TextView(this).apply {
                    text = "・$k → $v"
                    textSize = 14f
                    setPadding(0, 6, 0, 6)
                    isClickable = true
                    isFocusable = true
                    contentDescription = getString(R.string.dict_entry_desc, k, v)
                    setOnClickListener {
                        com.kapamilya.serena.ime.SerenaFullKanjiDetailDictionary.removeCustomDetail(this@MainActivity, k)
                        val msg = getString(R.string.dict_deleted, k)
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        SerenaScreenReaderService.instance?.speak(msg, TextToSpeech.QUEUE_FLUSH)
                    }
                }
                container.addView(tvItem)
            }
        }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.dict_title))
            .setMessage(getString(R.string.dict_message))
            .setView(container)
            .setPositiveButton(getString(R.string.dict_save)) { _, _ ->
                val word = etWord.text?.toString()?.trim() ?: ""
                val reading = etReading.text?.toString()?.trim() ?: ""
                if (word.isNotEmpty() && reading.isNotEmpty()) {
                    com.kapamilya.serena.ime.SerenaFullKanjiDetailDictionary.setCustomDetail(this, word, reading)
                    val msg = getString(R.string.dict_added, word, reading)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    if (SerenaScreenReaderService.isServiceRunning()) {
                        SerenaScreenReaderService.instance?.speak(msg, TextToSpeech.QUEUE_FLUSH)
                    } else {
                        localTts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "dictSaved")
                    }
                } else {
                    val err = getString(R.string.dict_need_both)
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                    SerenaScreenReaderService.instance?.speak(err, TextToSpeech.QUEUE_FLUSH)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setupTranslationSection() {
        val helper = com.kapamilya.serena.translation.InstantTranslationHelper(this)
        val targetLangName = if (helper.targetLanguageCode == "ja") "日本語 (ja)" else Locale.getDefault().displayLanguage
        binding.tvTranslationTargetInfo.text = getString(R.string.translation_target_format, targetLangName)

        when (helper.mode) {
            com.kapamilya.serena.translation.TranslationMode.ORIGINAL_THEN_TRANSLATION -> binding.rbTransOriginalThenTrans.isChecked = true
            com.kapamilya.serena.translation.TranslationMode.TRANSLATION_ONLY -> binding.rbTransOnly.isChecked = true
            com.kapamilya.serena.translation.TranslationMode.OFF -> binding.rbTransOff.isChecked = true
        }

        binding.rgTranslationMode.setOnCheckedChangeListener { _, checkedId ->
            val newMode = when (checkedId) {
                R.id.rbTransOriginalThenTrans -> com.kapamilya.serena.translation.TranslationMode.ORIGINAL_THEN_TRANSLATION
                R.id.rbTransOnly -> com.kapamilya.serena.translation.TranslationMode.TRANSLATION_ONLY
                else -> com.kapamilya.serena.translation.TranslationMode.OFF
            }
            helper.mode = newMode
            Toast.makeText(this, getString(R.string.main_translation_mode_toast_fmt, newMode.displayName), Toast.LENGTH_SHORT).show()
        }
    }
}


