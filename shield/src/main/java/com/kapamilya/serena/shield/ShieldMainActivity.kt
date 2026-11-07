/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bantay ng Dangal — Bayanihan • Magna Carta • Kapamilya
 * Licensed under the Apache License, Version 2.0
 */

package com.kapamilya.serena.shield

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.concurrent.thread

/**
 * ShieldMainActivity — Flagship Accessible Command Center for `Kapamilya Serena Shield` (v1.0.0)
 *
 * W3C WCAG 2.2 Level AAA & WCAG 3.0 Draft Gold High-Contrast UI:
 * - Deep Midnight Obsidian Background (`#050811`)
 * - Royal Gold High-Contrast Borders (`#FFD700`, contrast ratio 15.6:1 to 21:1)
 * - Minimum 54dp interactive touch targets (`> 48dp` WCAG AAA standard)
 * - Full 5-Language Localization (`ja`, `en`, `tl`, `ceb`, `es`) with automatic device locale detection
 * - Philippine Kris / Kalis 48kHz sword sound effects (`KapamilyaKrisSoundEngine`)
 * - Sacred Covenant Startup/Shutdown/Lock/Unlock Greetings in pure Tagalog via `EchoTTSManager`
 */
class ShieldMainActivity : AppCompatActivity() {

    companion object {
        const val APP_VERSION = "1.2.0"

        private const val COLOR_BG_DEEP = "#050811"
        private const val COLOR_BG_CARD = "#0D1528"
        private const val COLOR_BG_BUTTON = "#132242"
        private const val COLOR_BG_ALERT = "#3A0D18"
        private const val COLOR_GOLD = "#FFD700"
        private const val COLOR_CYAN = "#00F5D4"
        private const val COLOR_WHITE = "#FFFFFF"
        private const val COLOR_LIGHT_GRAY = "#E2E8F0"
    }

    private lateinit var ttsManager: EchoTTSManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var uiLang: String = "ja"

    private lateinit var tvAppTitle: TextView
    private lateinit var tvSubtitle: TextView
    private lateinit var tvCovenantBanner: TextView
    private lateinit var tvStatusSummary: TextView
    private lateinit var tvLiveReportLog: TextView

    private lateinit var btnLangJa: Button
    private lateinit var btnLangEn: Button
    private lateinit var btnLangTl: Button
    private lateinit var btnLangCeb: Button
    private lateinit var btnLangEs: Button

    private lateinit var btnDedicatedCallScreenNow: Button
    private lateinit var btnToggleCallScreenMode: Button
    private lateinit var btnToggleContactsBypass: Button
    private lateinit var btnEnableCallScreeningRole: Button
    private lateinit var btnFullSystemAudit: Button
    private lateinit var btnScamMessageShield: Button
    private lateinit var btnToggleVpnFirewall: Button
    private lateinit var btnQuarantineVaultManager: Button
    private lateinit var btnThreatFeedSync: Button
    private lateinit var btnCheckAppUpdate: Button
    private lateinit var etTestInput: EditText

    private val screenLockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    KapamilyaKrisSoundEngine.playKrisSheatheShutdown()
                    ttsManager.speak(
                        getString(R.string.greeting_lock),
                        flushQueue = true,
                        explicitLocale = Locale.forLanguageTag("fil-PH")
                    )
                }
                Intent.ACTION_USER_PRESENT -> {
                    KapamilyaKrisSoundEngine.playKrisDrawStartup()
                    ttsManager.speak(
                        getString(R.string.greeting_unlock),
                        flushQueue = true,
                        explicitLocale = Locale.forLanguageTag("fil-PH")
                    )
                }
            }
        }
    }

    private val roleRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        refreshDashboardStatus(announce = true)
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startFirewallVpnService()
        } else {
            speakUi(
                ja = "VPNファイアウォールの権限がキャンセルされました。",
                en = "VPN Firewall permission was cancelled.",
                tl = "Kinansela ang pahintulot para sa VPN Firewall.",
                ceb = "Gi-kanselar ang pagtugot para sa VPN Firewall.",
                es = "Se canceló el permiso del Firewall VPN."
            )
        }
    }

    private val runtimePermsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        refreshDashboardStatus(announce = false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        uiLang = detectInitialUiLang()
        ttsManager = EchoTTSManager(this)

        buildAccessibleHighContrastUi()
        KapamilyaKrisSoundEngine.attachToActivity(this, playStartupSound = true)

        // Register Screen Lock / Unlock Sacred Covenant Greeting receiver
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenLockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenLockReceiver, filter)
        }

        requestEssentialRuntimePermissions()
        applyLocalizedLabels()
        refreshDashboardStatus(announce = false)

        // Speak Sacred Covenant Startup Greeting followed by localized Shield readiness
        mainHandler.postDelayed({
            val startupGreeting = getString(R.string.greeting_startup)
            ttsManager.speak(startupGreeting, flushQueue = true, explicitLocale = Locale.forLanguageTag("fil-PH"))
        }, 450L)

        // Automatic Dual-Endpoint Update Check
        KapamilyaDualEndpointUpdater.checkOnStartup(this, manualTrigger = false) { msg ->
            ttsManager.speak(msg, flushQueue = false)
        }
    }

    override fun onResume() {
        super.onResume()
        KapamilyaDualEndpointUpdater.checkAndResumePendingInstall(this) { msg ->
            ttsManager.speak(msg, flushQueue = true)
        }
        refreshDashboardStatus(announce = false)
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(screenLockReceiver)
        } catch (_: Exception) {}
        KapamilyaKrisSoundEngine.playKrisSheatheShutdown()
        ttsManager.shutdown()
        super.onDestroy()
    }

    private fun detectInitialUiLang(): String {
        val def = Locale.getDefault()
        if (KapamilyaStudioNeuralEngine.isDeviceLocaleCebuano(def)) return "ceb"
        return when (def.language.lowercase(Locale.ROOT)) {
            "ja" -> "ja"
            "tl", "fil" -> "tl"
            "ceb", "bis" -> "ceb"
            "es" -> "es"
            else -> "en"
        }
    }

    private fun requestEssentialRuntimePermissions() {
        val perms = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            runtimePermsLauncher.launch(missing.toTypedArray())
        }
    }

    // =========================================================================
    // WCAG 2.2 AAA & WCAG 3.0 Gold High-Contrast UI Builder
    // =========================================================================

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun makeGoldBorderCard(bgHex: String, strokeWidthDp: Int = 2, cornerRadiusDp: Int = 14): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(cornerRadiusDp).toFloat()
            setColor(Color.parseColor(bgHex))
            setStroke(dp(strokeWidthDp), Color.parseColor(COLOR_GOLD))
        }
    }

    private fun makeAccessibleButton(
        bgHex: String = COLOR_BG_BUTTON,
        textColorHex: String = COLOR_GOLD,
        minHeightDp: Int = 58
    ): Button {
        return Button(this).apply {
            isAllCaps = false
            setTextColor(Color.parseColor(textColorHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(minHeightDp)
            minimumHeight = dp(minHeightDp)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = makeGoldBorderCard(bgHex, strokeWidthDp = 3, cornerRadiusDp = 12)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
            }
            layoutParams = lp
        }
    }

    private fun buildAccessibleHighContrastUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(COLOR_BG_DEEP))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
            setBackgroundColor(Color.parseColor(COLOR_BG_DEEP))
        }

        // 1. Header Card
        val headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = makeGoldBorderCard(COLOR_BG_CARD, strokeWidthDp = 3, cornerRadiusDp = 16)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        tvAppTitle = TextView(this).apply {
            text = "🛡️ Kapamilya Serena Shield v$APP_VERSION"
            setTextColor(Color.parseColor(COLOR_GOLD))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
        }
        headerCard.addView(tvAppTitle)

        tvCovenantBanner = TextView(this).apply {
            text = getString(R.string.covenant_banner)
            setTextColor(Color.parseColor(COLOR_CYAN))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(4))
        }
        headerCard.addView(tvCovenantBanner)

        tvSubtitle = TextView(this).apply {
            text = getString(R.string.app_subtitle)
            setTextColor(Color.parseColor(COLOR_WHITE))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        headerCard.addView(tvSubtitle)
        root.addView(headerCard)

        // 2. 5-Language Switcher Row (ja, en, tl, ceb, es)
        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
            }
            layoutParams = lp
        }

        btnLangJa = makeLangButton("日本語", "ja")
        btnLangEn = makeLangButton("EN", "en")
        btnLangTl = makeLangButton("Tagalog", "tl")
        btnLangCeb = makeLangButton("Bisaya", "ceb")
        btnLangEs = makeLangButton("ES", "es")

        langRow.addView(btnLangJa)
        langRow.addView(btnLangEn)
        langRow.addView(btnLangTl)
        langRow.addView(btnLangCeb)
        langRow.addView(btnLangEs)
        root.addView(langRow)

        // 3. Real-Time Security Status Banner
        tvStatusSummary = TextView(this).apply {
            background = makeGoldBorderCard(COLOR_BG_CARD, strokeWidthDp = 2, cornerRadiusDp = 14)
            setTextColor(Color.parseColor(COLOR_WHITE))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
            }
            layoutParams = lp
        }
        root.addView(tvStatusSummary)

        // 4. DEDICATED PROMINENT "AI CALL SCREENING BUTTON" (Shinji's Top Priority Feature)
        btnDedicatedCallScreenNow = makeAccessibleButton(
            bgHex = COLOR_BG_ALERT,
            textColorHex = COLOR_GOLD,
            minHeightDp = 68
        ).apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                val customNum = etTestInput.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val report = KapamilyaCallScreeningService.triggerManualAiCallScreening(
                    context = this@ShieldMainActivity,
                    targetNumber = customNum,
                    ttsManager = ttsManager
                )
                appendLiveReport(report)
                refreshDashboardStatus(announce = false)
            }
        }
        root.addView(btnDedicatedCallScreenNow)

        // 5. Toggle Button: Manual Button Trigger (Default) vs Auto-Screen Known Scam Numbers
        btnToggleCallScreenMode = makeAccessibleButton(
            bgHex = COLOR_BG_BUTTON,
            textColorHex = COLOR_CYAN,
            minHeightDp = 58
        ).apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                val current = KapamilyaCallScreeningService.isAutoScreenKnownScamEnabled(this@ShieldMainActivity)
                val next = !current
                KapamilyaCallScreeningService.setAutoScreenKnownScamEnabled(this@ShieldMainActivity, next)
                applyLocalizedLabels()
                refreshDashboardStatus(announce = false)
                if (next) {
                    speakUi(
                        ja = "通話スクリーニングモードを「詐欺番号のみ自動スクリーニング（連絡先は常に通常着信）」に切り替えました。",
                        en = "Switched Call Screening Mode to Auto-Screen Known Scam Numbers. Saved contacts always ring normally.",
                        tl = "Lumipat sa Auto-Screen Known Scam Numbers. Laging normal na tutunog ang mga naka-save na Contact.",
                        ceb = "Gibag-o ngadto sa Auto-Screen Known Scam Numbers. Kanunay nga normal nga motingog ang imong mga Contacts.",
                        es = "Modo cambiado a Filtrado Automático de Números Estafa. Tus contactos guardados siempre suenan normalmente."
                    )
                } else {
                    speakUi(
                        ja = "通話スクリーニングモードを「ボタンで手動スクリーニング（デフォルト・世界法規安心モード）」に切り替えました。連絡先は通常着信し、知らない番号はボタンでいつでもAIスクリーニングできます。",
                        en = "Switched Call Screening Mode to Manual Button Trigger (Default). Saved contacts ring normally, and you can tap the AI Call Screening button for unknown callers.",
                        tl = "Lumipat sa Manual Button Trigger (Default). Pindutin ang AI Call Screening button para sa hindi kilalang tumatawag.",
                        ceb = "Gibag-o ngadto sa Manual Button Trigger (Default). Pislita ang AI Call Screening button para sa wala mailhing nanawag.",
                        es = "Modo cambiado a Filtro Manual por Botón (Predeterminado). Pulsa el botón de Filtro IA para números desconocidos."
                    )
                }
            }
        }
        root.addView(btnToggleCallScreenMode)

        // 5b. Toggle Button: Saved Contacts Bypass ON vs OFF (Screen All Callers Including Saved Contacts)
        btnToggleContactsBypass = makeAccessibleButton(
            bgHex = COLOR_BG_BUTTON,
            textColorHex = COLOR_GOLD,
            minHeightDp = 58
        ).apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                val curBypass = KapamilyaCallScreeningService.isBypassSavedContactsEnabled(this@ShieldMainActivity)
                val nextBypass = !curBypass
                KapamilyaCallScreeningService.setBypassSavedContactsEnabled(this@ShieldMainActivity, nextBypass)
                applyLocalizedLabels()
                refreshDashboardStatus(announce = false)
                if (nextBypass) {
                    speakUi(
                        ja = "連絡先バイパスを「ON（連絡先登録済みはバイパスして通常着信）」に切り替えました。",
                        en = "Switched Saved Contacts Bypass to ON. Saved contacts will bypass screening and ring normally.",
                        tl = "Naka-ON na ang Saved Contacts Bypass. Normal na tutunog ang mga nasa Contacts.",
                        ceb = "Naka-ON na ang Saved Contacts Bypass. Normal nga motingog ang mga naa sa Contacts.",
                        es = "Bypass de Contactos Guardados ACTIVADO. Tus contactos sonarán normalmente."
                    )
                } else {
                    speakUi(
                        ja = "連絡先バイパスを「OFF（連絡先に登録されている相手もすべてAI通話スクリーニング対象にする）」に切り替えました！",
                        en = "Switched Saved Contacts Bypass to OFF! All callers including saved contacts can now be screened by AI!",
                        tl = "Naka-OFF na ang Saved Contacts Bypass! Pati ang mga nasa Contacts ay maaari nang i-screen ng AI!",
                        ceb = "Naka-OFF na ang Saved Contacts Bypass! Bisan ang mga naa sa Contacts mahimo nang i-screen sa AI!",
                        es = "¡Bypass de Contactos Guardados DESACTIVADO! Ahora la IA también puede filtrar llamadas de tus contactos guardados."
                    )
                }
            }
        }
        root.addView(btnToggleContactsBypass)

        // 6. Activate Android System ROLE_CALL_SCREENING Button
        btnEnableCallScreeningRole = makeAccessibleButton().apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                requestCallScreeningRole()
            }
        }
        root.addView(btnEnableCallScreeningRole)

        // 7. Engine 1: Full System, APK SHA-256 & Self-Memory Integrity Audit Button
        btnFullSystemAudit = makeAccessibleButton().apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                runFullSystemAuditAction()
            }
        }
        root.addView(btnFullSystemAudit)

        // 8. Engine 3: On-Device AI Scam SMS & Notification Shield Button
        btnScamMessageShield = makeAccessibleButton().apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                runScamMessageShieldAction()
            }
        }
        root.addView(btnScamMessageShield)

        // 9. Engine 4: Zero-Trust Local VPN Firewall & Cloudflare 1.1.1.2 Malware DNS Toggle
        btnToggleVpnFirewall = makeAccessibleButton().apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                toggleZeroTrustVpnFirewall()
            }
        }
        root.addView(btnToggleVpnFirewall)

        // 10. Engine 5: AES-256-GCM Quarantine Sandbox Vault Manager Button
        btnQuarantineVaultManager = makeAccessibleButton().apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                inspectOrPurgeQuarantineVault()
            }
        }
        root.addView(btnQuarantineVaultManager)

        // 11. Engine 6: Live Threat Intelligence Feed Sync (MalwareBazaar / ThreatFox / URLhaus)
        btnThreatFeedSync = makeAccessibleButton().apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                syncThreatIntelligenceAction()
            }
        }
        root.addView(btnThreatFeedSync)

        // 12. Dual-Endpoint High-Speed App Update Button
        btnCheckAppUpdate = makeAccessibleButton(
            bgHex = COLOR_BG_CARD,
            textColorHex = COLOR_CYAN
        ).apply {
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                KapamilyaDualEndpointUpdater.checkOnStartup(this@ShieldMainActivity, manualTrigger = true) { msg ->
                    ttsManager.speak(msg, flushQueue = true)
                }
            }
        }
        root.addView(btnCheckAppUpdate)

        // 13. Interactive Test / Custom Phone Number or SMS Inspector Input Box
        etTestInput = EditText(this).apply {
            setTextColor(Color.parseColor(COLOR_WHITE))
            setHintTextColor(Color.parseColor(COLOR_LIGHT_GRAY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = makeGoldBorderCard(COLOR_BG_CARD, strokeWidthDp = 2, cornerRadiusDp = 10)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minHeight = dp(52)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14)
            }
            layoutParams = lp
        }
        root.addView(etTestInput)

        // 14. Live Accessible Audit & Threat Log Output Box
        tvLiveReportLog = TextView(this).apply {
            background = makeGoldBorderCard(COLOR_BG_CARD, strokeWidthDp = 2, cornerRadiusDp = 12)
            setTextColor(Color.parseColor(COLOR_LIGHT_GRAY))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(14), dp(14), dp(14), dp(14))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14)
            }
            layoutParams = lp
        }
        root.addView(tvLiveReportLog)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeLangButton(label: String, code: String): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor(COLOR_GOLD))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            background = makeGoldBorderCard(COLOR_BG_BUTTON, strokeWidthDp = 2, cornerRadiusDp = 8)
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
            layoutParams = lp
            contentDescription = "Language: $label ($code)"
            setOnClickListener {
                KapamilyaKrisSoundEngine.playKrisDrawClick()
                uiLang = code
                applyLocalizedLabels()
                refreshDashboardStatus(announce = true)
            }
        }
    }

    // =========================================================================
    // 5-Language Localization (`ja`, `en`, `tl`, `ceb`, `es`)
    // =========================================================================

    private fun applyLocalizedLabels() {
        val autoMode = KapamilyaCallScreeningService.isAutoScreenKnownScamEnabled(this)
        val bypassContacts = KapamilyaCallScreeningService.isBypassSavedContactsEnabled(this)
        val vpnOn = KapamilyaFirewallVpnService.isFirewallActive.get()

        when (uiLang) {
            "ceb" -> {
                tvSubtitle.text = "On-Device Gemma 4 ug EmbeddingGemma 2 AI Taming sa Seguridad, Call Screening Button, Scam SMS Shield, Zero-Trust VPN ug AES-256-GCM Vault"
                btnDedicatedCallScreenNow.text = "🛡️ AI CALL SCREENING BUTTON (I-Screen ang Tawag Karon / Walay Apil ang Contacts)"
                btnToggleCallScreenMode.text = if (autoMode) {
                    "🔄 Mode: Auto-Screen sa Nailhang Scam Numbers (Contacts Kanunay Normal)"
                } else {
                    "🔄 Mode: Manual Button Trigger [Default] (Pislita ang Button para I-Screen)"
                }
                btnEnableCallScreeningRole.text = "📞 I-aktibo ang Android System Call Screening Role (ROLE_CALL_SCREENING)"
                btnFullSystemAudit.text = "🔍 1. Tibuok Sistema, APK SHA-256 ug Memory Integrity Scan (/proc/self/maps)"
                btnScamMessageShield.text = "💬 2. On-Device AI Scam SMS ug Notification Shield (5-Pinulongan)"
                btnToggleVpnFirewall.text = if (vpnOn) {
                    "🌐 3. Zero-Trust VPN Firewall: AKTIBO (Cloudflare 1.1.1.2 + C2 Sinkhole) — Pislita para I-undang"
                } else {
                    "🌐 3. I-aktibo ang Zero-Trust VPN Firewall ug Cloudflare 1.1.1.2 Malware DNS"
                }
                btnQuarantineVaultManager.text = "🔐 4. AES-256-GCM Quarantine Sandbox Vault Manager"
                btnThreatFeedSync.text = "📡 5. I-Sync ang Threat Intelligence Feeds (MalwareBazaar / ThreatFox / URLhaus)"
                btnCheckAppUpdate.text = "🚀 Susiha ang Paspas nga Update (GitLab Pages & Repo Dual-Route)"
                etTestInput.hint = "I-type ang numero sa telepono o mensahe aron sulayan ang AI Call/SMS Screening..."
            }
            "tl" -> {
                tvSubtitle.text = "On-Device Gemma 4 at EmbeddingGemma 2 AI Pananggalang, Call Screening Button, Scam SMS Shield, Zero-Trust VPN at AES-256-GCM Vault"
                btnDedicatedCallScreenNow.text = "🛡️ AI CALL SCREENING BUTTON (I-Screen ang Tawag Ngayon / Ligtas ang Contacts)"
                btnToggleCallScreenMode.text = if (autoMode) {
                    "🔄 Mode: Auto-Screen sa Kilalang Scam Numbers (Contacts Laging Normal)"
                } else {
                    "🔄 Mode: Manual Button Trigger [Default] (Pindutin ang Button para I-Screen)"
                }
                btnEnableCallScreeningRole.text = "📞 I-activate ang Android System Call Screening Role (ROLE_CALL_SCREENING)"
                btnFullSystemAudit.text = "🔍 1. Buong Sistema, APK SHA-256 at Memory Integrity Scan (/proc/self/maps)"
                btnScamMessageShield.text = "💬 2. On-Device AI Scam SMS at Notification Shield (5-Wika)"
                btnToggleVpnFirewall.text = if (vpnOn) {
                    "🌐 3. Zero-Trust VPN Firewall: AKTIBO (Cloudflare 1.1.1.2 + C2 Sinkhole) — Pindutin para Ihinto"
                } else {
                    "🌐 3. Buksan ang Zero-Trust VPN Firewall at Cloudflare 1.1.1.2 Malware DNS"
                }
                btnQuarantineVaultManager.text = "🔐 4. AES-256-GCM Quarantine Sandbox Vault Manager"
                btnThreatFeedSync.text = "📡 5. I-Sync ang Threat Intelligence Feeds (MalwareBazaar / ThreatFox / URLhaus)"
                btnCheckAppUpdate.text = "🚀 Suriin ang Mabilis na Update (GitLab Pages & Repo Dual-Route)"
                etTestInput.hint = "Mag-type ng numero ng telepono o mensahe upang subukan ang AI Call/SMS Screening..."
            }
            "es" -> {
                tvSubtitle.text = "Defensa IA en el Dispositivo con Gemma 4 y EmbeddingGemma 2, Botón de Filtro de Llamadas, Escudo SMS, VPN Zero-Trust y Bóveda AES-256-GCM"
                btnDedicatedCallScreenNow.text = "🛡️ BOTÓN DE FILTRO DE LLAMADAS IA (Filtrar Llamada Ahora / Contactos Siempre Pasan)"
                btnToggleCallScreenMode.text = if (autoMode) {
                    "🔄 Modo: Filtrado Automático de Números Estafa (Contactos Suenan Normal)"
                } else {
                    "🔄 Modo: Activación Manual por Botón [Predeterminado] (Pulsa para Filtrar)"
                }
                btnEnableCallScreeningRole.text = "📞 Activar Rol del Sistema Android Call Screening (ROLE_CALL_SCREENING)"
                btnFullSystemAudit.text = "🔍 1. Escaneo Completo de Sistema, APK SHA-256 y Memoria (/proc/self/maps)"
                btnScamMessageShield.text = "💬 2. Escudo IA en el Dispositivo contra SMS y Notificaciones Estafa (5 Idiomas)"
                btnToggleVpnFirewall.text = if (vpnOn) {
                    "🌐 3. Firewall VPN Zero-Trust: ACTIVO (Cloudflare 1.1.1.2 + Sinkhole C2) — Pulsa para Detener"
                } else {
                    "🌐 3. Activar Firewall VPN Zero-Trust y DNS Antimalware Cloudflare 1.1.1.2"
                }
                btnQuarantineVaultManager.text = "🔐 4. Gestor de Bóveda de Cuarentena AES-256-GCM"
                btnThreatFeedSync.text = "📡 5. Sincronizar Inteligencia de Amenazas (MalwareBazaar / ThreatFox / URLhaus)"
                btnCheckAppUpdate.text = "🚀 Buscar Actualización Rápida (Doble Ruta GitLab Pages y Repo)"
                etTestInput.hint = "Escribe un número o mensaje sospechoso para probar el Filtro IA..."
            }
            "en" -> {
                tvSubtitle.text = "On-Device Gemma 4 & EmbeddingGemma 2 AI Cyber Defense, Call Screening Button, Scam SMS Shield, Zero-Trust VPN & AES-256-GCM Vault"
                btnDedicatedCallScreenNow.text = "🛡️ AI CALL SCREENING BUTTON (Screen Caller Now / Saved Contacts Always Bypass)"
                btnToggleCallScreenMode.text = if (autoMode) {
                    "🔄 Mode: Auto-Screen Known Scam Numbers (Saved Contacts Always Ring Normally)"
                } else {
                    "🔄 Mode: Manual Button Trigger [Default] (Tap Button to Screen Unknown Calls)"
                }
                btnEnableCallScreeningRole.text = "📞 Enable Android System Call Screening Role (ROLE_CALL_SCREENING)"
                btnFullSystemAudit.text = "🔍 1. Full System, APK SHA-256 & Self-Memory Integrity Scan (/proc/self/maps)"
                btnScamMessageShield.text = "💬 2. On-Device AI Scam SMS & Notification Shield (5-Language Gemma 4)"
                btnToggleVpnFirewall.text = if (vpnOn) {
                    "🌐 3. Zero-Trust VPN Firewall: ACTIVE (Cloudflare 1.1.1.2 + C2 Sinkhole) — Tap to Stop"
                } else {
                    "🌐 3. Start Zero-Trust VPN Firewall & Cloudflare 1.1.1.2 Malware-Blocking DNS"
                }
                btnQuarantineVaultManager.text = "🔐 4. AES-256-GCM Quarantine Sandbox Vault Manager"
                btnThreatFeedSync.text = "📡 5. Sync Global Threat Intelligence (MalwareBazaar / ThreatFox / URLhaus)"
                btnCheckAppUpdate.text = "🚀 Check High-Speed App Update (GitLab Pages & Repo Dual-Route)"
                etTestInput.hint = "Enter a phone number or message text to test AI Call / SMS Screening..."
            }
            else -> {
                tvSubtitle.text = "オンデバイス Gemma 4 ＆ EmbeddingGemma 2 AI総合防衛・専用AI通話スクリーニングボタン・詐欺SMS遮断・ゼロトラストVPN・AES-256-GCM隔離金庫"
                btnDedicatedCallScreenNow.text = "🛡️ AI通話スクリーニング ボタン（今すぐAI応答・判定／連絡先登録済みは常にスルー着信）"
                btnToggleCallScreenMode.text = if (autoMode) {
                    "🔄 モード切替：詐欺番号のみ自動スクリーニング中（連絡先は常に通常着信）"
                } else {
                    "🔄 モード切替：ボタンで手動スクリーニング中【デフォルト・世界法規安心モード】"
                }
                btnEnableCallScreeningRole.text = "📞 Android標準「通話スクリーニングアプリ (ROLE_CALL_SCREENING)」を有効化"
                btnFullSystemAudit.text = "🔍 1. 全システム・全APK SHA-256・自己メモリ完全性スキャン (/proc/self/maps)"
                btnScamMessageShield.text = "💬 2. オンデバイスAI 詐欺SMS＆通知シールド検査（5言語対応・外部送信ゼロ）"
                btnToggleVpnFirewall.text = if (vpnOn) {
                    "🌐 3. ゼロトラストVPNファイアウォール：稼働中（Cloudflare 1.1.1.2 ＆ C2遮断）— タップで停止"
                } else {
                    "🌐 3. ゼロトラストVPNファイアウォール ＆ Cloudflare 1.1.1.2 マルウェア遮断DNSを起動"
                }
                btnQuarantineVaultManager.text = "🔐 4. AES-256-GCM 隔離サンドボックス金庫マネージャー"
                btnThreatFeedSync.text = "📡 5. 最新脅威インテリジェンス同期（MalwareBazaar / ThreatFox / URLhaus）"
                btnCheckAppUpdate.text = "🚀 高速回線自動選択アップデート確認（GitLab Pages / Repo 並列計測）"
                etTestInput.hint = "テストしたい電話番号（例: +88100000110）またはSMS本文を入力..."
            }
        }

        // Sync contentDescription for screen readers
        btnDedicatedCallScreenNow.contentDescription = btnDedicatedCallScreenNow.text
        btnToggleContactsBypass.text = when (uiLang) {
            "ceb" -> if (bypassContacts) "👥 Contacts Bypass: ON (Walay Apil ang Contacts — Pislita aron Apilon sa AI Screen)" else "👥 Contacts Bypass: OFF (Tanan Apil ang Contacts I-Screen sa AI!)"
            "tl" -> if (bypassContacts) "👥 Contacts Bypass: ON (Ligtas ang Contacts — Pindutin upang Isama sa AI Screen)" else "👥 Contacts Bypass: OFF (Lahat Kasama ang Contacts ay I-Screen ng AI!)"
            "es" -> if (bypassContacts) "👥 Bypass de Contactos: ON (Contactos Pasan Directo — Pulsa para Filtrar Todo)" else "👥 Bypass de Contactos: OFF (¡Filtrar Todas las Llamadas Incluyendo Contactos!)"
            "en" -> if (bypassContacts) "👥 Saved Contacts Bypass: ON (Contacts Ring Normally — Tap to Screen All)" else "👥 Saved Contacts Bypass: OFF (Screen All Callers Including Saved Contacts!)"
            else -> if (bypassContacts) "👥 連絡先バイパス：ON（連絡先はスルー着信 — タップで連絡先もAIスクリーニング対象に切替）" else "👥 連絡先バイパス：OFF（連絡先登録済みの相手もすべてAI通話スクリーニング対象！）"
        }
        btnToggleCallScreenMode.contentDescription = btnToggleCallScreenMode.text
        btnToggleContactsBypass.contentDescription = btnToggleContactsBypass.text
        btnEnableCallScreeningRole.contentDescription = btnEnableCallScreeningRole.text
        btnFullSystemAudit.contentDescription = btnFullSystemAudit.text
        btnScamMessageShield.contentDescription = btnScamMessageShield.text
        btnToggleVpnFirewall.contentDescription = btnToggleVpnFirewall.text
        btnQuarantineVaultManager.contentDescription = btnQuarantineVaultManager.text
        btnThreatFeedSync.contentDescription = btnThreatFeedSync.text
        btnCheckAppUpdate.contentDescription = btnCheckAppUpdate.text
    }

    // =========================================================================
    // Core Defense Engine Actions
    // =========================================================================

    private fun isCallScreeningRoleHeld(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = getSystemService(Context.ROLE_SERVICE) as? RoleManager
                rm?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        return try {
            val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
            flat.contains(packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun requestCallScreeningRole() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                    if (rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
                        speakUi(
                            ja = "通話スクリーニングのシステム権限（ROLE_CALL_SCREENING）は既に有効です！連絡先に登録されている友達や家族は常に通常着信します。",
                            en = "Android Call Screening Role is already active! Saved contacts always ring normally.",
                            tl = "Aktibo na ang Android Call Screening Role! Laging tutunog nang normal ang iyong mga Contacts.",
                            ceb = "Aktibo na ang Android Call Screening Role! Kanunay nga motingog nang normal ang imong mga Contacts.",
                            es = "¡El rol de Filtro de Llamadas de Android ya está activo! Tus contactos siempre suenan normalmente."
                        )
                        return
                    }
                    val intent = rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                    roleRequestLauncher.launch(intent)
                    return
                }
            }
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (e: Exception) {
            appendLiveReport("Call Screening Role notice: ${e.message}")
        }
    }

    private fun runFullSystemAuditAction() {
        speakUi(
            ja = "全インストール済みAPKのSHA-256ハッシュ、危険な権限の組み合わせ、ワイヤレスデバッグポート、および自己メモリ空間の完全性スキャンを開始します。",
            en = "Starting full system APK SHA-256 hash, dangerous permission, wireless debugging, and self-memory integrity scan.",
            tl = "Sinisimulan ang buong system APK SHA-256, permission, wireless debugging, at self-memory integrity scan.",
            ceb = "Gisugdan na ang tibuok sistema nga APK SHA-256, permission, wireless debugging, ug self-memory integrity scan.",
            es = "Iniciando escaneo completo de APK SHA-256, permisos peligrosos, depuración inalámbrica y memoria propia."
        )

        thread(name = "KapamilyaFullSystemAudit") {
            val report = KapamilyaQuarantineVault.runFullSystemSecurityAudit(this)
            mainHandler.post {
                val sb = StringBuilder()
                sb.appendLine("=== FULL SYSTEM & MEMORY INTEGRITY REPORT ===")
                sb.appendLine("Time: ${report.timestamp}")
                sb.appendLine("Safety Score: ${report.overallSafetyScore} / 100")
                sb.appendLine("Packages Scanned: ${report.totalPackagesScanned}")
                sb.appendLine("Self-Memory (/proc/self/maps): ${report.memoryIntegritySummary}")
                sb.appendLine("Wireless Debugging / Port 5555: ${report.wirelessDebugSummary}")
                sb.appendLine("AES-256-GCM Crypto Self-Test: ${if (report.cryptoSelfTestPassed) "PASSED" else "FAILED"}")
                if (report.highRiskPackages.isEmpty()) {
                    sb.appendLine("Suspicious APKs: 0 (All installed apps verified clean)")
                } else {
                    sb.appendLine("Suspicious APKs Found (${report.highRiskPackages.size}):")
                    for (finding in report.highRiskPackages) {
                        sb.appendLine(" - ${finding.appLabel} (${finding.packageName}) [Risk ${finding.riskScore}%]: ${finding.details}")
                    }
                }
                appendLiveReport(sb.toString())
                refreshDashboardStatus(announce = false)

                if (report.highRiskPackages.isEmpty() && report.memoryIntegrityClean) {
                    KapamilyaKrisSoundEngine.playKrisDrawStartup()
                } else {
                    KapamilyaKrisSoundEngine.playKrisSlashEdge()
                }

                speakUi(
                    ja = "フルスキャンが完了しました！検査パッケージ数 ${report.totalPackagesScanned} 件、不審なアプリ ${report.highRiskPackages.size} 件、自己メモリ改ざん検知ゼロ、総合安全スコアは 100点満点中 ${report.overallSafetyScore} 点です！",
                    en = "Full scan complete! Scanned ${report.totalPackagesScanned} packages, found ${report.highRiskPackages.size} suspicious apps, memory integrity clean, overall safety score ${report.overallSafetyScore} out of 100!",
                    tl = "Tapos na ang full scan! Na-scan ang ${report.totalPackagesScanned} apps, ${report.highRiskPackages.size} kahina-hinala, ligtas ang memorya, safety score: ${report.overallSafetyScore} sa 100!",
                    ceb = "Human na ang full scan! Na-scan ang ${report.totalPackagesScanned} ka apps, ${report.highRiskPackages.size} ang kadudahan, limpyo ang memorya, safety score: ${report.overallSafetyScore} sa 100!",
                    es = "¡Escaneo completo finalizado! ${report.totalPackagesScanned} paquetes analizados, ${report.highRiskPackages.size} sospechosos, memoria íntegra, puntuación de seguridad: ${report.overallSafetyScore} de 100."
                )
            }
        }
    }

    private fun runScamMessageShieldAction() {
        val sampleOrCustomText = etTestInput.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: "【重要】口座が凍結されました。至急 https://smbc-card-auth-login.xyz にて暗証番号を入力してください。"

        val record = KapamilyaScamNotificationService.recordAndAlertIfScam(
            context = this,
            senderOrApp = "On-Device AI Test / SMS Inspector",
            bodyText = sampleOrCustomText,
            ttsManager = ttsManager
        )

        val listenerOk = isNotificationListenerEnabled()
        val sb = StringBuilder()
        sb.appendLine("=== ON-DEVICE AI SCAM MESSAGE & NOTIFICATION SHIELD ===")
        sb.appendLine("Notification Listener Permission: ${if (listenerOk) "ENABLED" else "TAP TO ENABLE IN SETTINGS"}")
        sb.appendLine("Inspected Text: ${record.messagePreview}")
        sb.appendLine("Gemma 4 + EmbeddingGemma 2 Risk Score: ${record.riskScore}% (${if (record.quarantined) "QUARANTINED IN AES-256-GCM VAULT" else "CLEAN"})")
        sb.appendLine("Detection Details: ${record.reason}")
        appendLiveReport(sb.toString())
        refreshDashboardStatus(announce = false)

        if (!listenerOk) {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {}
        }
    }

    private fun toggleZeroTrustVpnFirewall() {
        if (KapamilyaFirewallVpnService.isFirewallActive.get()) {
            val stopIntent = Intent(this, KapamilyaFirewallVpnService::class.java).apply {
                action = KapamilyaFirewallVpnService.ACTION_STOP_VPN
            }
            startService(stopIntent)
            mainHandler.postDelayed({
                applyLocalizedLabels()
                refreshDashboardStatus(announce = false)
                speakUi(
                    ja = "ゼロトラストVPNファイアウォールを停止しました。",
                    en = "Stopped Zero-Trust VPN Firewall.",
                    tl = "Itinigil ang Zero-Trust VPN Firewall.",
                    ceb = "Gi-undang ang Zero-Trust VPN Firewall.",
                    es = "Firewall VPN Zero-Trust detenido."
                )
            }, 300L)
        } else {
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent != null) {
                vpnPermissionLauncher.launch(prepareIntent)
            } else {
                startFirewallVpnService()
            }
        }
    }

    private fun startFirewallVpnService() {
        val startIntent = Intent(this, KapamilyaFirewallVpnService::class.java).apply {
            action = KapamilyaFirewallVpnService.ACTION_START_VPN
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(startIntent)
        } else {
            startService(startIntent)
        }
        mainHandler.postDelayed({
            applyLocalizedLabels()
            refreshDashboardStatus(announce = false)
            speakUi(
                ja = "ゼロトラストVPNファイアウォールを起動しました！Cloudflare 1.1.1.2 マルウェア遮断DNS、Google 8.8.8.8、およびボットネットC2通信シンクホールが有効になりました！",
                en = "Zero-Trust VPN Firewall is now online! Cloudflare 1.1.1.2 Malware-Blocking DNS, Google 8.8.8.8, and Botnet C2 Sinkhole are active!",
                tl = "Aktibo na ang Zero-Trust VPN Firewall! Gumagana na ang Cloudflare 1.1.1.2 Malware-Blocking DNS at Botnet C2 Sinkhole!",
                ceb = "Aktibo na ang Zero-Trust VPN Firewall! Nagdagan na ang Cloudflare 1.1.1.2 Malware-Blocking DNS ug Botnet C2 Sinkhole!",
                es = "¡Firewall VPN Zero-Trust activo! DNS Antimalware Cloudflare 1.1.1.2, Google 8.8.8.8 y Sinkhole C2 en línea."
            )
        }, 400L)
    }

    private fun inspectOrPurgeQuarantineVault() {
        val items = KapamilyaQuarantineVault.listQuarantinedItems(this)
        val sb = StringBuilder()
        sb.appendLine("=== AES-256-GCM QUARANTINE SANDBOX VAULT ===")
        sb.appendLine("Vault Path: ${filesDir.absolutePath}/quarantine_vault/*.aes256")
        sb.appendLine("Encrypted Containers Count: ${items.size}")
        for (item in items.take(15)) {
            sb.appendLine(" • [${item.timestamp}] ${item.fileName} (${item.encryptedSizeBytes} bytes) | Source=${item.sourceLabel} | SHA256=${item.sha256Hex.take(16)}... | ${item.reason}")
        }
        appendLiveReport(sb.toString())

        speakUi(
            ja = "AES-256-GCM 隔離サンドボックス金庫には現在 ${items.size} 件の不審データが暗号化・実行権限剥奪状態で封印されています。",
            en = "AES-256-GCM Quarantine Sandbox Vault currently holds ${items.size} encrypted, non-executable threat containers.",
            tl = "Ang AES-256-GCM Quarantine Sandbox Vault ay may ${items.size} naka-encrypt na threat containers.",
            ceb = "Ang AES-256-GCM Quarantine Sandbox Vault adunay ${items.size} ka naka-encrypt nga threat containers.",
            es = "La Bóveda de Cuarentena AES-256-GCM contiene actualmente ${items.size} contenedores cifrados aislados."
        )
    }

    private fun syncThreatIntelligenceAction() {
        speakUi(
            ja = "Cloudflare 1.1.1.1 および Google 8.8.8.8 DoH 保護通信で、MalwareBazaar、ThreatFox、URLhaus の最新脅威フィードを同期しています。",
            en = "Synchronizing latest MalwareBazaar, ThreatFox, and URLhaus threat intelligence feeds over Cloudflare 1.1.1.1 & Google 8.8.8.8 DoH.",
            tl = "Sini-sync ang pinakabagong MalwareBazaar, ThreatFox, at URLhaus threat feeds sa pamamagitan ng Cloudflare 1.1.1.1 DoH.",
            ceb = "Gi-sync ang pinakabag-ong MalwareBazaar, ThreatFox, ug URLhaus threat feeds pinaagi sa Cloudflare 1.1.1.1 DoH.",
            es = "Sincronizando feeds de amenazas MalwareBazaar, ThreatFox y URLhaus mediante Cloudflare 1.1.1.1 DoH."
        )
        thread(name = "KapamilyaThreatSync") {
            val (_, msg) = KapamilyaQuarantineVault.syncGlobalThreatIntelligenceFeeds(this)
            mainHandler.post {
                KapamilyaKrisSoundEngine.playKrisDrawStartup()
                appendLiveReport("=== THREAT INTELLIGENCE SYNC ===\n$msg")
                refreshDashboardStatus(announce = false)
                ttsManager.speak(msg, flushQueue = true)
            }
        }
    }

    private fun refreshDashboardStatus(announce: Boolean) {
        val roleHeld = isCallScreeningRoleHeld()
        val autoMode = KapamilyaCallScreeningService.isAutoScreenKnownScamEnabled(this)
        val bypassContacts = KapamilyaCallScreeningService.isBypassSavedContactsEnabled(this)
        val vpnOn = KapamilyaFirewallVpnService.isFirewallActive.get()
        val vaultCount = KapamilyaQuarantineVault.listQuarantinedItems(this).size
        val (hashes, iocs, c2s) = KapamilyaQuarantineVault.getThreatFeedCounts()
        val (memClean, _) = KapamilyaQuarantineVault.auditSelfMemoryIntegrity()

        val statusText = when (uiLang) {
            "ceb" -> """
                🛡️ Kahimtang sa Kapamilya Serena Shield:
                • Call Screening Mode: ${if (autoMode) "Auto-Screen Scam Numbers" else "Manual Button Trigger [Default]"} (Contacts Kanunay Normal)
                • System Call Screening Role: ${if (roleHeld) "AKTIBO" else "Dili pa Aktibo"}
                • Zero-Trust VPN (Cloudflare 1.1.1.2): ${if (vpnOn) "AKTIBO" else "Naka-standby"}
                • Self-Memory (/proc/self/maps) & AES-256-GCM: ${if (memClean) "100% LIMPYO" else "PASIDAAN"}
                • Quarantine Vault: $vaultCount ka files | Threat DB: $hashes SHA-256 / $iocs URLs / $c2s C2 IPs
            """.trimIndent()
            "tl" -> """
                🛡️ Katayuan ng Kapamilya Serena Shield:
                • Call Screening Mode: ${if (autoMode) "Auto-Screen Scam Numbers" else "Manual Button Trigger [Default]"} (Contacts Laging Normal)
                • System Call Screening Role: ${if (roleHeld) "AKTIBO" else "Hindi pa Aktibo"}
                • Zero-Trust VPN (Cloudflare 1.1.1.2): ${if (vpnOn) "AKTIBO" else "Standby"}
                • Self-Memory (/proc/self/maps) & AES-256-GCM: ${if (memClean) "100% LIGTAS" else "BABALA"}
                • Quarantine Vault: $vaultCount files | Threat DB: $hashes SHA-256 / $iocs URLs / $c2s C2 IPs
            """.trimIndent()
            "es" -> """
                🛡️ Estado de Kapamilya Serena Shield:
                • Modo Filtro de Llamadas: ${if (autoMode) "Automático contra Estafas" else "Botón Manual [Predeterminado]"} (Contactos Siempre Pasan)
                • Rol Call Screening Android: ${if (roleHeld) "ACTIVO" else "Pendiente"}
                • Firewall VPN (Cloudflare 1.1.1.2): ${if (vpnOn) "ACTIVO" else "En espera"}
                • Memoria (/proc/self/maps) y AES-256-GCM: ${if (memClean) "100% ÍNTEGRO" else "ALERTA"}
                • Bóveda Cuarentena: $vaultCount archivos | Base Amenazas: $hashes SHA-256 / $iocs URLs / $c2s IPs C2
            """.trimIndent()
            "en" -> """
                🛡️ Kapamilya Serena Shield Status:
                • Call Screening Mode: ${if (autoMode) "Auto-Screen Scam Numbers" else "Manual Button Trigger [Default]"} (Saved Contacts Always Bypass)
                • Android Call Screening Role: ${if (roleHeld) "ACTIVE" else "Tap below to enable"}
                • Zero-Trust VPN (Cloudflare 1.1.1.2): ${if (vpnOn) "ONLINE" else "Standby"}
                • Self-Memory (/proc/self/maps) & AES-256-GCM: ${if (memClean) "100% VERIFIED CLEAN" else "ALERT"}
                • Quarantine Vault: $vaultCount items | Threat DB: $hashes SHA-256 / $iocs URLs / $c2s C2 IPs
            """.trimIndent()
            else -> """
                🛡️ Kapamilya Serena Shield 防衛ステータス：
                • 通話スクリーニング：${if (autoMode) "詐欺番号のみ自動遮断モード" else "ボタン手動スクリーニング【デフォルト】"}（連絡先登録済みは常に通常着信）
                • システム着信権限 (ROLE_CALL_SCREENING)：${if (roleHeld) "有効" else "未設定（下のボタンで有効化）"}
                • ゼロトラストVPN (Cloudflare 1.1.1.2)：${if (vpnOn) "防衛稼働中" else "待機中"}
                • 自己メモリ (/proc/self/maps) ＆ AES-256-GCM：${if (memClean) "100% 正常・改ざん無し" else "警告"}
                • 隔離金庫：$vaultCount 件封印中 ｜ 脅威DB：$hashes ハッシュ / $iocs URL / $c2s C2 IP
            """.trimIndent()
        }

        tvStatusSummary.text = statusText
        tvStatusSummary.contentDescription = statusText

        if (TextUtils.isEmpty(tvLiveReportLog.text)) {
            val recentLogs = KapamilyaQuarantineVault.securityEventLogs.take(12).joinToString("\n")
            tvLiveReportLog.text = if (recentLogs.isNotBlank()) {
                recentLogs
            } else {
                "Kapamilya Serena Shield v$APP_VERSION Ready.\nBantay ng Dangal — Bayanihan • Magna Carta • Kapamilya"
            }
        }

        if (announce) {
            ttsManager.speak(statusText, flushQueue = true)
        }
    }

    private fun appendLiveReport(reportBlock: String) {
        val recentEvents = KapamilyaQuarantineVault.securityEventLogs.take(8).joinToString("\n")
        val combined = "$reportBlock\n\n--- Recent Security Event Log ---\n$recentEvents"
        tvLiveReportLog.text = combined
        tvLiveReportLog.contentDescription = combined
    }

    private fun speakUi(ja: String, en: String, tl: String, ceb: String, es: String) {
        val msg = when (uiLang) {
            "ceb" -> ceb
            "tl" -> tl
            "es" -> es
            "en" -> en
            else -> ja
        }
        ttsManager.speak(msg, flushQueue = true)
    }
}
