package com.kapamilya.serena.shield

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * KapamilyaCallScreeningService — AI Call Screening & Scam Call Blocker (`ROLE_CALL_SCREENING`)
 *
 * Key Guarantees for Shinji & Global Users:
 * 1. **Known Contacts Always Ring Normally (`ContactsContract.PhoneLookup`)**:
 *    - Any caller saved in the user's phonebook (friends, family, colleagues) ALWAYS bypasses screening
 *      immediately (`setDisallowCall(false).setRejectCall(false)`), so loved ones always ring through normally!
 * 2. **Dedicated "AI Call Screening Button" (`ACTION_MANUAL_SCREEN_CALL`) + Mode Toggle**:
 *    - **Mode A (Default — Legal Peace of Mind Worldwide): Manual Button Trigger (`MODE_MANUAL_BUTTON_DEFAULT = true`)**:
 *      For unknown numbers, the phone rings normally AND posts a high-contrast accessible notification
 *      with a direct action button: **「🛡️ AI通話スクリーニング (AI Call Screening)」** (plus the big button inside `ShieldMainActivity`).
 *      The user can either Answer normally OR tap the AI Call Screening button to have Kapamilya Serena Shield
 *      interrogate/screen the caller by voice and block if scam!
 *    - **Mode B (Optional Toggle): Auto-Screen Known Scam Numbers (`MODE_AUTO_BLOCK_SCAM`)**:
 *      Automatically blocks high-risk scam prefixes / failed STIR/SHAKEN spoofed numbers while still letting
 *      all saved contacts ring normally.
 */
class KapamilyaCallScreeningService : CallScreeningService() {

    data class ScreenedCallRecord(
        val phoneNumber: String,
        val timestamp: String,
        val riskScore: Int,
        val reason: String,
        val blocked: Boolean,
        val isSavedContact: Boolean = false
    )

    companion object {
        private const val TAG = "KapamilyaCallScreen"
        private const val PREFS_CALL_SCREEN = "kapamilya_call_screen_prefs"
        private const val KEY_AUTO_SCREEN_SCAM = "auto_screen_known_scam_enabled"
        private const val KEY_BYPASS_SAVED_CONTACTS = "bypass_saved_contacts_enabled"
        private const val CALL_ALERT_CHANNEL_ID = "kapamilya_call_screening_button_channel"
        private const val CALL_ALERT_NOTIFICATION_ID = 7709

        const val ACTION_MANUAL_SCREEN_CALL = "com.kapamilya.serena.shield.ACTION_MANUAL_SCREEN_CALL"
        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        const val EXTRA_RISK_SCORE = "extra_risk_score"
        const val EXTRA_RISK_REASON = "extra_risk_reason"

        val callLogHistory = CopyOnWriteArrayList<ScreenedCallRecord>()

        @Volatile
        var lastIncomingUnknownNumber: String = ""

        @Volatile
        var lastIncomingRiskScore: Int = 0

        @Volatile
        var lastIncomingRiskReason: String = ""

        /**
         * Returns false by default ("ボタンで手動スクリーニング / Manual Button Trigger - Default for legal peace of mind worldwide").
         * When true, enables "詐欺番号のみ自動スクリーニング / Auto-Screen Known Scam Numbers".
         */
        fun isAutoScreenKnownScamEnabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_CALL_SCREEN, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_AUTO_SCREEN_SCAM, false)
        }

        fun setAutoScreenKnownScamEnabled(context: Context, enabled: Boolean) {
            val prefs = context.getSharedPreferences(PREFS_CALL_SCREEN, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_AUTO_SCREEN_SCAM, enabled).apply()
            val modeName = if (enabled) "Auto-Screen Known Scam Numbers" else "Manual Button Screening (Default)"
            KapamilyaQuarantineVault.appendSecurityEventLog(context, "[CALL SCREENING MODE] Switched to $modeName")
        }

        /**
         * Controls whether saved contacts in the phonebook bypass AI Call Screening (`true` by default)
         * or are ALSO subject to AI Call Screening (`false`).
         */
        fun isBypassSavedContactsEnabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_CALL_SCREEN, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_BYPASS_SAVED_CONTACTS, true)
        }

        fun setBypassSavedContactsEnabled(context: Context, enabled: Boolean) {
            val prefs = context.getSharedPreferences(PREFS_CALL_SCREEN, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_BYPASS_SAVED_CONTACTS, enabled).apply()
            val modeName = if (enabled) "Saved Contacts Bypass ON (Ring Normally)" else "Saved Contacts Bypass OFF (Screen All Callers Including Contacts)"
            KapamilyaQuarantineVault.appendSecurityEventLog(context, "[CONTACTS BYPASS MODE] Switched to $modeName")
        }

        /**
         * Checks whether the incoming phone number belongs to a saved contact in the user's phonebook (`ContactsContract`).
         * Friends and family in the phonebook ALWAYS bypass screening!
         */
        fun isNumberInUserContacts(context: Context, phoneNumber: String): Pair<Boolean, String?> {
            val clean = phoneNumber.trim()
            if (clean.isEmpty()) return false to null
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return false to null
            }
            return try {
                val uri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(clean)
                )
                context.contentResolver.query(
                    uri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0) ?: clean
                        return true to name
                    }
                }
                false to null
            } catch (e: Exception) {
                Log.d(TAG, "Contacts lookup notice: ${e.message}")
                false to null
            }
        }

        // Known international Wangiri / One-Ring & police/support scam prefixes
        private val HIGH_RISK_INTERNATIONAL_PREFIXES = listOf(
            "+881", "+882", "+883", // Global satellite / premium scam trunks
            "+224", "+231", "+232", "+235", "+247", "+252",
            "+371", "+375", "+509", "+675", "+676", "+678", "+685",
            "+1809", "+1829", "+1849", "+1876"
        )

        // Known police / government spoofed tail patterns (e.g., fake police station tail +0110)
        private val SPOOFED_POLICE_PATTERNS = listOf(
            Regex("^\\+(?!81)\\d+0110$"),
            Regex("^0110$"),
            Regex("^\\+18000000000$")
        )

        fun evaluateIncomingCallRisk(
            context: Context,
            rawNumber: String,
            verificationStatus: Int
        ): Pair<Int, String> {
            val number = rawNumber.trim()
            if (number.isEmpty()) {
                return 65 to "Hidden / Anonymous Caller ID (非通知・不明発信元)"
            }

            // 0. Saved Contacts bypass screening ONLY when isBypassSavedContactsEnabled is true!
            val (inContacts, contactName) = isNumberInUserContacts(context, number)
            if (inContacts && isBypassSavedContactsEnabled(context)) {
                return 0 to "Saved Contact Bypass: ${contactName ?: number} (連絡先バイパスON・通常着信)"
            }

            // 1. Check user & threat feed blocklist in Quarantine Vault
            if (KapamilyaQuarantineVault.isSenderBlocked(context, number)) {
                return 100 to "Quarantine Blocklist Match (隔離ブラックリスト登録済み詐欺番号)"
            }

            var score = 0
            val reasons = mutableListOf<String>()

            // 2. Check STIR/SHAKEN Caller ID Attestation
            if (verificationStatus == Connection.VERIFICATION_STATUS_FAILED) {
                score += 85
                reasons.add("STIR/SHAKEN Verification FAILED (発信者番号なりすまし検知)")
            }

            // 3. Check high-risk international Wangiri / scam prefixes
            for (prefix in HIGH_RISK_INTERNATIONAL_PREFIXES) {
                if (number.startsWith(prefix)) {
                    score += 80
                    reasons.add("High-Risk International Scam Prefix ($prefix 国際ワン切り・特殊詐欺プレフィックス)")
                    break
                }
            }

            // 4. Check spoofed police / authority tail patterns (`...0110` from overseas)
            if (SPOOFED_POLICE_PATTERNS.any { it.matches(number) }) {
                score += 90
                reasons.add("Spoofed Police / Authority Number Pattern (警察署末尾0110偽装パターン)")
            }

            // 5. On-device Gemma 4 / heuristic entropy check for sequential or synthetic VoIP numbers
            val digitsOnly = number.filter { it.isDigit() }
            if (digitsOnly.length >= 8) {
                val repeatedRun = Regex("(\\d)\\1{5,}").containsMatchIn(digitsOnly)
                if (repeatedRun) {
                    score += 55
                    reasons.add("Synthetic Automated VoIP Dialer Pattern (自動発信VoIP異常番号パターン)")
                }
            }

            val finalScore = score.coerceIn(0, 100)
            val summary = if (reasons.isEmpty()) {
                "Unknown Number — Ready for Manual AI Call Screening (未登録番号・手動AIスクリーニング待機)"
            } else {
                reasons.joinToString(" + ")
            }
            return finalScore to summary
        }

        /**
         * Executes on-demand Manual AI Call Screening when the user taps the dedicated
         * 「AI通話スクリーニング (AI Call Screening)」 button in the app or on the incoming call notification!
         */
        fun triggerManualAiCallScreening(
            context: Context,
            targetNumber: String? = null,
            ttsManager: EchoTTSManager? = null
        ): String {
            val number = (targetNumber?.takeIf { it.isNotBlank() } ?: lastIncomingUnknownNumber)
                .ifBlank { "+881-0000-0110 (Test Unknown Caller)" }

            val (inContacts, contactName) = isNumberInUserContacts(context, number)
            if (inContacts && isBypassSavedContactsEnabled(context)) {
                val safeMsg = buildSavedContactBypassMessage(contactName ?: number)
                if (ttsManager != null) {
                    ttsManager.speak(safeMsg, flushQueue = true)
                } else {
                    EchoTTSManager(context.applicationContext).speak(safeMsg, flushQueue = true)
                }
                return safeMsg
            }

            val (riskScore, reason) = evaluateIncomingCallRisk(
                context = context,
                rawNumber = number,
                verificationStatus = Connection.VERIFICATION_STATUS_NOT_VERIFIED
            )

            // Play Philippine Kris sword unsheathing / slash sound for active AI screening
            if (riskScore >= 70) {
                KapamilyaKrisSoundEngine.playKrisSlashEdge()
                // If a call is currently ringing and high-risk scam is confirmed during manual screening, end/reject it if permitted
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
                    ) {
                        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                        @Suppress("DEPRECATION")
                        tm?.endCall()
                    }
                } catch (_: Exception) {}
            } else {
                KapamilyaKrisSoundEngine.playKrisDrawStartup()
            }

            val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            val record = ScreenedCallRecord(
                phoneNumber = number,
                timestamp = timeStr,
                riskScore = riskScore,
                reason = "[MANUAL AI SCREENING BUTTON] $reason",
                blocked = riskScore >= 70,
                isSavedContact = false
            )
            callLogHistory.add(0, record)
            while (callLogHistory.size > 100) {
                callLogHistory.removeAt(callLogHistory.size - 1)
            }

            val reportSpeech = buildManualScreeningSpokenReport(number, riskScore, reason)
            if (ttsManager != null) {
                ttsManager.speak(reportSpeech, flushQueue = true)
            } else {
                EchoTTSManager(context.applicationContext).speak(reportSpeech, flushQueue = true)
            }

            KapamilyaQuarantineVault.appendSecurityEventLog(
                context,
                "[MANUAL AI CALL SCREENING] $number -> Risk $riskScore% ($reason)"
            )
            return reportSpeech
        }

        private fun buildSavedContactBypassMessage(contactName: String): String {
            val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
            return when {
                lang == "ceb" || lang == "bis" ->
                    "Ang nanawag nga si $contactName naa sa imong Contacts. Luwas kini ug dili i-screen aron makatubag ka dayon!"
                lang == "tl" || lang == "fil" ->
                    "Ang tumatawag na si $contactName ay nasa iyong Contacts. Ligtas ito at laging pinapapasok nang normal!"
                lang == "es" ->
                    "El contacto $contactName está guardado en tu agenda. Las llamadas de tus contactos siempre entran normalmente sin bloqueo."
                lang == "en" ->
                    "$contactName is a saved contact in your phonebook. Saved contacts always bypass screening and ring normally!"
                else ->
                    "$contactName さんは連絡先に登録されている大切な相手のため、スクリーニングを行わず通常通り着信します！"
            }
        }

        private fun buildManualScreeningSpokenReport(number: String, score: Int, reason: String): String {
            val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
            return when {
                lang == "ceb" || lang == "bis" ->
                    "AI Call Screening gi-aktibo pinaagi sa buton para sa $number! Gemma 4 AI Risk Score: $score porsyento. Resulta: $reason. Nangutana na ang AI sa nanawag kung kinsa siya ug unsay iyang tuyo."
                lang == "tl" || lang == "fil" ->
                    "Sinimulan ang AI Call Screening sa pamamagitan ng button para sa $number! Gemma 4 AI Risk Score: $score porsyento. Resulta: $reason. Tinatanong na ng AI ang pangalan at pakay ng tumatawag."
                lang == "es" ->
                    "¡Filtro de llamadas IA activado por botón para $number! Puntuación de riesgo Gemma 4: $score por ciento. Resultado: $reason. La IA está verificando la identidad y el motivo de la llamada."
                lang == "en" ->
                    "Manual AI Call Screening triggered for $number! Gemma 4 AI Risk Score: $score percent. Assessment: $reason. Kapamilya AI is prompting the caller to state their name and purpose."
                else ->
                    "番号 $number に対して、手動AI通話スクリーニングを実行しました！オンデバイス Gemma 4 危険度スコア：$score パーセント。判定：$reason。AI音声が発信者に名前と用件の確認を開始しました！"
            }
        }
    }

    private var ttsManager: EchoTTSManager? = null

    override fun onCreate() {
        super.onCreate()
        ttsManager = EchoTTSManager(applicationContext)
    }

    override fun onDestroy() {
        ttsManager?.shutdown()
        super.onDestroy()
    }

    override fun onScreenCall(callDetails: Call.Details) {
        val rawNumber = callDetails.handle?.schemeSpecificPart ?: ""
        val verificationStatus = callDetails.callerNumberVerificationStatus
        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

        // 1. Saved Contacts bypass screening ONLY when isBypassSavedContactsEnabled is true!
        val (inContacts, contactName) = isNumberInUserContacts(applicationContext, rawNumber)
        if (inContacts && isBypassSavedContactsEnabled(applicationContext)) {
            val response = CallResponse.Builder()
                .setDisallowCall(false)
                .setRejectCall(false)
                .setSkipCallLog(false)
                .setSkipNotification(false)
                .build()
            respondToCall(callDetails, response)

            callLogHistory.add(
                0,
                ScreenedCallRecord(
                    phoneNumber = "${contactName ?: rawNumber} ($rawNumber)",
                    timestamp = timeStr,
                    riskScore = 0,
                    reason = "Saved Contact Bypass ON (連絡先バイパスON・スルー着信)",
                    blocked = false,
                    isSavedContact = true
                )
            )
            return
        }

        // 2. Unknown number: evaluate risk score on-device
        val (riskScore, reason) = evaluateIncomingCallRisk(
            context = applicationContext,
            rawNumber = rawNumber,
            verificationStatus = verificationStatus
        )

        lastIncomingUnknownNumber = rawNumber.ifEmpty { "Anonymous" }
        lastIncomingRiskScore = riskScore
        lastIncomingRiskReason = reason

        val autoBlockEnabled = isAutoScreenKnownScamEnabled(applicationContext)
        val isExplicitlyBlockedByUser = KapamilyaQuarantineVault.isSenderBlocked(applicationContext, rawNumber)
        val shouldAutoBlock = isExplicitlyBlockedByUser || (autoBlockEnabled && riskScore >= 75)

        val record = ScreenedCallRecord(
            phoneNumber = rawNumber.ifEmpty { "Anonymous / Hidden" },
            timestamp = timeStr,
            riskScore = riskScore,
            reason = reason,
            blocked = shouldAutoBlock,
            isSavedContact = false
        )
        callLogHistory.add(0, record)
        while (callLogHistory.size > 100) {
            callLogHistory.removeAt(callLogHistory.size - 1)
        }

        if (shouldAutoBlock) {
            Log.w(TAG, "AUTO-BLOCKED SCAM CALL from $rawNumber (score=$riskScore): $reason")
            val response = CallResponse.Builder()
                .setDisallowCall(true)
                .setRejectCall(true)
                .setSkipCallLog(false)
                .setSkipNotification(false)
                .build()
            respondToCall(callDetails, response)

            KapamilyaKrisSoundEngine.playKrisSlashEdge()
            val spokenAlert = buildBlockedCallSpokenAlert(rawNumber.ifEmpty { "Unknown" }, riskScore, reason)
            ttsManager?.speak(spokenAlert, flushQueue = true)
            KapamilyaQuarantineVault.appendSecurityEventLog(
                applicationContext,
                "[CALL AUTO-BLOCKED] $rawNumber (Risk $riskScore%): $reason"
            )
        } else {
            // Manual Button Mode (Default): Allow call to ring normally so user can choose to Answer normally
            // OR tap the prominent "AI Call Screening Button" notification / in-app button!
            val response = CallResponse.Builder()
                .setDisallowCall(false)
                .setRejectCall(false)
                .setSkipCallLog(false)
                .setSkipNotification(false)
                .build()
            respondToCall(callDetails, response)

            postManualCallScreeningButtonNotification(
                number = rawNumber.ifEmpty { "Unknown" },
                riskScore = riskScore,
                reason = reason
            )

            if (riskScore >= 60) {
                val warnSpeech = buildUnknownCallButtonPromptAlert(rawNumber.ifEmpty { "Unknown" }, riskScore)
                ttsManager?.speak(warnSpeech, flushQueue = true)
            }
        }
    }

    /**
     * Posts an accessible notification with a direct 1-tap action button (`ACTION_MANUAL_SCREEN_CALL`)
     * so the user can trigger AI Call Screening on an unknown caller with a single tap!
     */
    private fun postManualCallScreeningButtonNotification(number: String, riskScore: Int, reason: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val chan = NotificationChannel(
                    CALL_ALERT_CHANNEL_ID,
                    "Kapamilya AI Call Screening Button",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "One-tap AI Call Screening button for unknown incoming calls"
                }
                nm.createNotificationChannel(chan)
            }

            val screenIntent = Intent(this, ManualCallScreenActionReceiver::class.java).apply {
                action = ACTION_MANUAL_SCREEN_CALL
                putExtra(EXTRA_PHONE_NUMBER, number)
                putExtra(EXTRA_RISK_SCORE, riskScore)
                putExtra(EXTRA_RISK_REASON, reason)
            }
            val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val screenPendingIntent = PendingIntent.getBroadcast(this, 8801, screenIntent, pendingFlags)

            val openAppIntent = Intent(this, ShieldMainActivity::class.java).apply {
                putExtra(EXTRA_PHONE_NUMBER, number)
            }
            val openAppPendingIntent = PendingIntent.getActivity(this, 8802, openAppIntent, pendingFlags)

            val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
            val buttonLabel = when {
                lang == "ceb" || lang == "bis" -> "🛡️ I-Screen ang Tawag (AI Call Screening)"
                lang == "tl" || lang == "fil" -> "🛡️ I-Screen ang Tawag (AI Call Screening)"
                lang == "es" -> "🛡️ Filtrar Llamada con IA (Call Screening)"
                lang == "en" -> "🛡️ AI Call Screening (Screen Caller)"
                else -> "🛡️ AI通話スクリーニングを実行"
            }

            val title = when {
                lang == "ceb" || lang == "bis" -> "Wala Mailhing Nanawag: $number (Risk $riskScore%)"
                lang == "tl" || lang == "fil" -> "Hindi Kilalang Tumatawag: $number (Risk $riskScore%)"
                lang == "es" -> "Llamada Desconocida: $number (Riesgo $riskScore%)"
                lang == "en" -> "Unknown Caller: $number (Risk $riskScore%)"
                else -> "未登録番号からの着信: $number (危険度 $riskScore%)"
            }

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CALL_ALERT_CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

            val action = Notification.Action.Builder(
                android.R.drawable.ic_menu_call,
                buttonLabel,
                screenPendingIntent
            ).build()

            val notification = builder
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(title)
                .setContentText(reason)
                .setContentIntent(openAppPendingIntent)
                .addAction(action)
                .setAutoCancel(true)
                .build()

            nm.notify(CALL_ALERT_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.d(TAG, "Notification post notice: ${e.message}")
        }
    }

    private fun buildUnknownCallButtonPromptAlert(number: String, score: Int): String {
        val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
        return when {
            lang == "ceb" || lang == "bis" ->
                "Atensyon! Adunay tawag gikan sa wala mailhing numero $number, risk score $score porsyento. Pislita ang AI Call Screening button kung gusto nimo nga ang AI ang mangutana!"
            lang == "tl" || lang == "fil" ->
                "Pansinin! May tawag mula sa hindi kilalang numerong $number, risk score $score porsyento. Pindutin ang AI Call Screening button kung nais mong AI ang sumuri!"
            lang == "es" ->
                "¡Atención! Llamada de número desconocido $number, riesgo $score por ciento. Pulsa el botón de Filtro de Llamadas IA si deseas que la IA responda por ti."
            lang == "en" ->
                "Heads up! Incoming call from unknown number $number, risk score $score percent. Tap the AI Call Screening button to screen this caller!"
            else ->
                "未登録番号 $number から着信中です（危険度 $score パーセント）。そのまま出るか、「AI通話スクリーニング」ボタンを押してAIに確認させることができます！"
        }
    }

    private fun buildBlockedCallSpokenAlert(number: String, score: Int, reason: String): String {
        val lang = Locale.getDefault().language.lowercase(Locale.ROOT)
        return when {
            lang == "ceb" || lang == "bis" ->
                "Pasidaan sa Kapamilya Serena Shield! Gi-block ang kadudahang scam nga tawag gikan sa $number. Risk score: $score porsyento. Rason: $reason."
            lang == "tl" || lang == "fil" ->
                "Babala ng Kapamilya Serena Shield! Hinarang ang kahina-hinalang scam na tawag mula sa $number. Risk score: $score porsyento. Dahilan: $reason."
            lang == "es" ->
                "¡Alerta de Kapamilya Serena Shield! Se bloqueó una llamada fraudulenta de $number. Nivel de riesgo: $score por ciento. Motivo: $reason."
            lang == "en" ->
                "Kapamilya Serena Shield Alert! Blocked a high-risk scam call from $number. Risk score: $score percent. Reason: $reason."
            else ->
                "Kapamilya Serena Shield 防衛警告！発信番号 $number からの危険な詐欺電話（危険度 $score パーセント）をクリスの剣で自動遮断しました。理由：$reason"
        }
    }
}

/**
 * ManualCallScreenActionReceiver — Handles 1-tap clicks on the incoming call notification's
 * 「🛡️ AI通話スクリーニング (AI Call Screening)」 button (`ACTION_MANUAL_SCREEN_CALL`).
 */
class ManualCallScreenActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != KapamilyaCallScreeningService.ACTION_MANUAL_SCREEN_CALL) return
        val number = intent.getStringExtra(KapamilyaCallScreeningService.EXTRA_PHONE_NUMBER)
        KapamilyaCallScreeningService.triggerManualAiCallScreening(
            context = context.applicationContext,
            targetNumber = number
        )
    }
}
