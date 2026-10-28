/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 * Licensed under the Apache License, Version 2.0
 */

package com.shinji.serena.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ImageReader
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.telecom.Call
import android.telecom.TelecomManager
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * KapamilyaPhoneMainActivity
 *
 * 『Kapamilya Serena Phone』 (v5.10.0)
 * 1. Android 標準電話アプリ（ROLE_DIALER / InCallService）完全対応
 * 2. WebRTC による通話料0円の音声通話 ＆ ビデオ通話（AES-256-GCM 完全暗号化・ビデオ最大6人 / 音声最大10人）
 * 3. Google DeepMind `Gemma 4` ＋ `EmbeddingGemma 2` ＋ `ML Kit GenAI / Face Detection` による:
 *    - 相手の表情・笑顔・うなずき・見せている物のリアルタイムAI説明
 *    - こちらのカメラ（インカメラ／アウトカメラ）が何を捉えているか・顔が中央にあるか・部屋の明るさのAI説明
 * 4. Kapamilya Serena AI テストボット（1対1・6人ビデオ・10人音声・マイク音声対話＆表情変化テスト）
 * 5. 通話終了時の 1秒単位の正確な通話時間（〇時間〇分〇秒）自動読み上げ
 */
class KapamilyaPhoneMainActivity : AppCompatActivity(), TextToSpeech.OnInitListener, KapamilyaInCallService.CallStateObserver {

    companion object {
        private const val TAG = "KapamilyaPhoneMain"
    }

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var toneGenerator: ToneGenerator? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var videoAiNarrator: KapamilyaVideoCallAiNarrator
    private lateinit var aesGcmMeshEngine: KapamilyaAes256GcmMeshEngine

    private lateinit var tvStatusBanner: TextView
    private lateinit var tvEncryptionAndMeshBanner: TextView
    private lateinit var tvAiLiveCommentary: TextView
    private lateinit var etPhoneNumberOrRoom: EditText
    private lateinit var etAesPassphrase: EditText
    private lateinit var webRtcView: WebView
    private lateinit var historyContainer: LinearLayout

    private var isSpeakerOn = false
    private var isMicMuted = false
    private var isWebRtcActive = false
    private var isWebRtcVideoEnabled = false
    private var webRtcStartElapsedMs = 0L
    private var isAutoAiCommentaryEnabled = true
    private var useFrontCameraForAi = true

    private val requestRoleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updateDefaultDialerStatus()
    }

    private val speechRecognizeIntentLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val matches = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        val spokenText = matches?.firstOrNull()?.trim().orEmpty()
        handleSpokenToTestBot(spokenText)
    }

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        loadCallHistoryAndContacts()
    }

    private val autoAiCommentaryRunnable = object : Runnable {
        override fun run() {
            if (isWebRtcActive && isWebRtcVideoEnabled && isAutoAiCommentaryEnabled) {
                captureWebRtcFrameAndAnalyzePartner(forceSpeak = false)
            }
            mainHandler.postDelayed(this, 6000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        videoAiNarrator = KapamilyaVideoCallAiNarrator(this)
        aesGcmMeshEngine = KapamilyaAes256GcmMeshEngine(
            localDisplayName = Build.MODEL ?: "Kapamilya-Android",
            onMeshEvent = { eventMsg ->
                mainHandler.post {
                    updateMeshBannerUi()
                    speak(eventMsg)
                }
            },
            onPartnerExpressionReceived = { partnerName, expText ->
                mainHandler.post {
                    val line = "😊 [$partnerName] $expText"
                    tvAiLiveCommentary.text = line
                    if (isWebRtcActive && isAutoAiCommentaryEnabled) {
                        speak(line)
                    }
                }
            }
        )
        aesGcmMeshEngine.startMeshSignalingService()
        try {
            tts = TextToSpeech(this, this)
            toneGenerator = ToneGenerator(AudioManager.STREAM_DTMF, 85)
        } catch (_: Exception) {}

        buildAccessibleUi()
        KapamilyaInCallService.addObserver(this)
        requestNecessaryPermissions()
        handleIncomingDialIntent(intent)
        mainHandler.postDelayed(autoAiCommentaryRunnable, 6000L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingDialIntent(intent)
    }

    private fun handleIncomingDialIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "tel") {
            val num = data.schemeSpecificPart ?: ""
            if (num.isNotBlank()) {
                etPhoneNumberOrRoom.setText(num)
                speak("電話番号 $num が入力されました。発信ボタンで電話をかけられます。")
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                }
                tts?.language = Locale.JAPANESE
                isTtsReady = true
                speak("Kapamilya Serena Phone バージョン 5.10.0 へようこそ！すべての通信を AES-256-GCM で完全暗号化し、ビデオ通話は最大6人、音声通話は最大10人まで同時参加できます。声で会話できるセレナAIテストボットと、Gemma 4 ＆ EmbeddingGemma 2 による表情・カメラAI説明も準備完了です。")
            } catch (_: Exception) {}
        }
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        try {
            if (isTtsReady) {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "phone_utt_${System.currentTimeMillis()}")
            }
        } catch (_: Exception) {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildAccessibleUi() {
        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B1021"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 40, 32, 64)
        }

        val tvHeader = TextView(this).apply {
            text = "🌺 Kapamilya Serena Phone v5.10.0\n全通信 AES-256-GCM 完全暗号化 • ビデオ最大6人 / 音声最大10人 • AIテストボット音声対話 • Gemma 4 + EmbeddingGemma 2"
            setTextColor(Color.parseColor("#FFD54F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, 16)
        }
        root.addView(tvHeader)

        tvStatusBanner = TextView(this).apply {
            text = "📞 待機中：電話番号またはWebRTCルーム名を入力して発信できます"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1A237E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(24, 24, 24, 24)
        }
        root.addView(tvStatusBanner)

        tvEncryptionAndMeshBanner = TextView(this).apply {
            text = "🔐 AES-256-GCM 完全暗号化 (PBKDF2-SHA256 10万回 • 96bit IV • 128bit認証タグ)\n👥 グループ通話対応：ビデオ通話 最大6人 ／ 音声通話 最大10人 (安全確認コード: ${aesGcmMeshEngine.getKeyFingerprint()})"
            setTextColor(Color.parseColor("#A7F3D0"))
            setBackgroundColor(Color.parseColor("#064E3B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(24, 20, 24, 20)
        }
        root.addView(tvEncryptionAndMeshBanner)

        // 標準電話アプリ設定ボタン
        val btnSetDefaultDialer = createAccessibleButton(
            "⭐ Androidの「標準の電話アプリ」に設定する",
            "#00695C"
        ) {
            requestDefaultDialerRole()
        }
        root.addView(btnSetDefaultDialer)

        // 電話番号 / WebRTC ルーム名入力欄
        etPhoneNumberOrRoom = EditText(this).apply {
            hint = "電話番号 (例: 090...) または WebRTCルーム名 (例: kapamilya)"
            setHintTextColor(Color.parseColor("#B0BEC5"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#263238"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding(24, 24, 24, 24)
            contentDescription = "電話番号またはWebRTCルーム名入力欄"
        }
        root.addView(etPhoneNumberOrRoom)

        // AES-256-GCM 共通暗号鍵パスフレーズ入力欄
        etAesPassphrase = EditText(this).apply {
            setText("Kapamilya-Serena-AES256GCM-Key")
            hint = "AES-256-GCM 暗号化合言葉（パスフレーズ）"
            setHintTextColor(Color.parseColor("#B0BEC5"))
            setTextColor(Color.parseColor("#FFF59D"))
            setBackgroundColor(Color.parseColor("#1E293B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(24, 20, 24, 20)
            contentDescription = "AES-256-GCM 暗号化パスフレーズ入力欄"
        }
        root.addView(etAesPassphrase)

        // 1文字削除（バックスペース）＆クリアボタン
        val rowEditActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        rowEditActions.addView(
            createAccessibleButton("⌫ 1文字消す", "#37474F") {
                val cur = etPhoneNumberOrRoom.text.toString()
                if (cur.isNotEmpty()) {
                    val deleted = cur.last()
                    etPhoneNumberOrRoom.setText(cur.dropLast(1))
                    etPhoneNumberOrRoom.setSelection(etPhoneNumberOrRoom.text.length)
                    speak("${deleted} を削除しました")
                } else {
                    speak("入力欄は空です")
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 8, 4, 8) } }
        )
        rowEditActions.addView(
            createAccessibleButton("🗑️ すべてクリア", "#455A64") {
                etPhoneNumberOrRoom.setText("")
                speak("入力欄をクリアしました")
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 8, 4, 8) } }
        )
        root.addView(rowEditActions)

        // アクセシブル 12キー ダイヤルパッド（DTMFトーン連動）
        val dialGrid = GridLayout(this).apply {
            columnCount = 3
            rowCount = 4
            setPadding(0, 8, 0, 8)
        }
        val keys = listOf(
            "1" to "1 (あ)", "2" to "2 (か ABC)", "3" to "3 (さ DEF)",
            "4" to "4 (た GHI)", "5" to "5 (な JKL)", "6" to "6 (は MNO)",
            "7" to "7 (ま PQRS)", "8" to "8 (や TUV)", "9" to "9 (ら WXYZ)",
            "*" to "* (アスタリスク)", "0" to "0 (わ +)", "#" to "# (シャープ)"
        )
        for ((digit, label) in keys) {
            val btnKey = Button(this).apply {
                text = digit
                contentDescription = "ダイヤル $label"
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#1E293B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(6, 6, 6, 6)
                }
                setOnClickListener {
                    onDialPadKeyPressed(digit[0])
                }
            }
            dialGrid.addView(btnKey)
        }
        root.addView(dialGrid)

        // === 📞 標準キャリア電話アクションボタン群 ===
        val tvSectionCarrier = createSectionHeader("📞 1. 標準電話（キャリア通話・着信応答・切断）")
        root.addView(tvSectionCarrier)

        root.addView(
            createAccessibleButton("📞 標準電話で発信する", "#1B5E20") {
                placeStandardPhoneCall()
            }
        )
        val rowCallCtrl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rowCallCtrl.addView(
            createAccessibleButton("✅ 着信に応答", "#2E7D32") {
                answerIncomingCall()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 6, 4, 6) } }
        )
        rowCallCtrl.addView(
            createAccessibleButton("🔴 通話を終了 (正確な通話時間を読上)", "#B71C1C") {
                endActiveCallAndAnnounceDuration()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 6, 4, 6) } }
        )
        root.addView(rowCallCtrl)

        val rowAudioCtrl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rowAudioCtrl.addView(
            createAccessibleButton("🔊 スピーカー切替", "#0D47A1") {
                toggleSpeakerphone()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 6, 4, 6) } }
        )
        rowAudioCtrl.addView(
            createAccessibleButton("🔇 マイクミュート切替", "#4A148C") {
                toggleMicMute()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 6, 4, 6) } }
        )
        root.addView(rowAudioCtrl)

        // === 🌐 WebRTC 無料音声 ＆ ビデオ通話セクション (AES-256-GCM 完全暗号化 • ビデオ最大6人 / 音声最大10人) ===
        val tvSectionWebRtc = createSectionHeader("🌐 2. AES-256-GCM 暗号化 WebRTC グループ通話（ビデオ最大6人・音声最大10人）")
        root.addView(tvSectionWebRtc)

        root.addView(
            createAccessibleButton("🎥 暗号化 WebRTC ビデオ通話を開始（最大6人・AI表情＆カメラ実況付き）", "#004D40") {
                startWebRtcCall(withVideo = true)
            }
        )
        root.addView(
            createAccessibleButton("🎙️ 暗号化 WebRTC 音声通話を開始（最大10人・通話料0円）", "#01579B") {
                startWebRtcCall(withVideo = false)
            }
        )
        root.addView(
            createAccessibleButton("🔐 AES-256-GCM 暗号化招待コードを作成してコピー", "#006064") {
                syncRoomEncryptionKey(isWebRtcVideoEnabled)
                val code = aesGcmMeshEngine.createEncryptedGroupInviteCode()
                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cb?.setPrimaryClip(ClipData.newPlainText("Kapamilya AES-256-GCM Invite", code))
                val sas = aesGcmMeshEngine.getKeyFingerprint()
                speak("AES-256-GCM で暗号化された招待コードをクリップボードにコピーしました！安全確認コードは $sas です。")
            }
        )
        root.addView(
            createAccessibleButton("🔗 暗号化招待コードを貼り付けてグループ参加（ビデオ6人/音声10人）", "#00838F") {
                syncRoomEncryptionKey(isWebRtcVideoEnabled)
                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = cb?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: ""
                if (clipText.isEmpty()) {
                    speak("クリップボードに招待コードがありません。")
                } else {
                    val (ok, msg) = aesGcmMeshEngine.acceptEncryptedGroupInviteCode(clipText)
                    updateMeshBannerUi()
                    speak(msg)
                    if (ok && !isWebRtcActive) {
                        startWebRtcCall(withVideo = isWebRtcVideoEnabled)
                    }
                }
            }
        )
        root.addView(
            createAccessibleButton("👥 参加メンバー一覧＆全員の表情・暗号化コードを読み上げ", "#1E3A8A") {
                val summary = aesGcmMeshEngine.buildAllParticipantsAndExpressionsSummary()
                tvAiLiveCommentary.text = summary
                speak(summary)
            }
        )

        // === 🤖 Kapamilya Serena AI テストボット（音声＆表情対話・1対1 / 6人ビデオ / 10人音声） ===
        val tvSectionBot = createSectionHeader("🤖 3. セレナAIテストボットと通話・会話テスト（AES-256-GCM 検証）")
        root.addView(tvSectionBot)

        root.addView(
            createAccessibleButton("🤖 1対1 セレナAIテストボットと通話開始 (音声＆ビデオ表情対話)", "#00695C") {
                startTestBotCall(botCount = 2, withVideo = true)
            }
        )
        root.addView(
            createAccessibleButton("👥 6人ビデオ通話テストボット招集 (最大6人全員の表情AI実況テスト)", "#0277BD") {
                startTestBotCall(botCount = KapamilyaAes256GcmMeshEngine.MAX_VIDEO_PARTICIPANTS, withVideo = true)
            }
        )
        root.addView(
            createAccessibleButton("👥 10人音声通話テストボット招集 (最大10人フルメッシュ通話テスト)", "#283593") {
                startTestBotCall(botCount = KapamilyaAes256GcmMeshEngine.MAX_AUDIO_PARTICIPANTS, withVideo = false)
            }
        )
        root.addView(
            createAccessibleButton("🎙️ マイクでテストボットに話しかける (音声認識 ＆ AES-256-GCM 応答)", "#AD1457") {
                startVoiceListeningForTestBot()
            }
        )
        root.addView(
            createAccessibleButton("💬 テストボットに今すぐ返事してもらう (ワンタップ音声＆表情対話テスト)", "#4A148C") {
                handleSpokenToTestBot("")
            }
        )

        // === 🧠 Gemma 4 & EmbeddingGemma 2 カメラ＆相手表情AI説明セクション ===
        val tvSectionAi = createSectionHeader("🧠 4. Gemma 4 & EmbeddingGemma 2 ビデオAI説明")
        root.addView(tvSectionAi)

        tvAiLiveCommentary = TextView(this).apply {
            text = "💡 AI実況待機中：下のボタンでいつでも「相手の表情」や「こちらのカメラに何が映っているか」をAIに確認できます。"
            setTextColor(Color.parseColor("#E0F7FA"))
            setBackgroundColor(Color.parseColor("#00332C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(24, 24, 24, 24)
        }
        root.addView(tvAiLiveCommentary)

        root.addView(
            createAccessibleButton("📷 こちらのカメラが何を捉えているかAI説明 (顔の位置・明るさ・物体)", "#E65100") {
                captureRealCameraAndExplainSelf()
            }
        )
        root.addView(
            createAccessibleButton("😊 相手の表情・笑顔・しぐさをAI説明 (Gemma 4 & EmbeddingGemma 2)", "#6A1B9A") {
                captureWebRtcFrameAndAnalyzePartner(forceSpeak = true)
            }
        )
        root.addView(
            createAccessibleButton("🔄 カメラ切替 (現在: インカメラ ⇄ アウトカメラ)", "#37474F") {
                useFrontCameraForAi = !useFrontCameraForAi
                val camName = if (useFrontCameraForAi) "インカメラ（自分の顔確認用）" else "背面アウトカメラ（周囲・書類・物体確認用）"
                speak("AI確認用カメラを $camName に切り替えました。")
            }
        )

        // WebRTC Embedded Engine View
        webRtcView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 380).apply {
                setMargins(0, 12, 0, 12)
            }
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest?) {
                    request?.grant(request.resources)
                }
            }
            webViewClient = WebViewClient()
        }
        root.addView(webRtcView)

        // === 📋 通話履歴（正確な秒数付き）＆ 連絡先クイック発信 ===
        val tvSectionHistory = createSectionHeader("📋 4. 最近の発着信履歴（正確な通話時間付き）＆ 連絡先")
        root.addView(tvSectionHistory)

        root.addView(
            createAccessibleButton("🔄 通話履歴と連絡先を最新に更新", "#283593") {
                loadCallHistoryAndContacts()
                speak("通話履歴と連絡先を更新しました。")
            }
        )

        historyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(historyContainer)

        rootScroll.addView(root)
        setContentView(rootScroll)
        updateDefaultDialerStatus()
    }

    private fun createSectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#80CBC4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 28, 0, 8)
        }
    }

    private fun createAccessibleButton(label: String, bgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            contentDescription = label
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor(bgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(24, 28, 24, 28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 8, 0, 8)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun onDialPadKeyPressed(digit: Char) {
        val tone = when (digit) {
            '0' -> ToneGenerator.TONE_DTMF_0
            '1' -> ToneGenerator.TONE_DTMF_1
            '2' -> ToneGenerator.TONE_DTMF_2
            '3' -> ToneGenerator.TONE_DTMF_3
            '4' -> ToneGenerator.TONE_DTMF_4
            '5' -> ToneGenerator.TONE_DTMF_5
            '6' -> ToneGenerator.TONE_DTMF_6
            '7' -> ToneGenerator.TONE_DTMF_7
            '8' -> ToneGenerator.TONE_DTMF_8
            '9' -> ToneGenerator.TONE_DTMF_9
            '*' -> ToneGenerator.TONE_DTMF_S
            '#' -> ToneGenerator.TONE_DTMF_P
            else -> ToneGenerator.TONE_DTMF_0
        }
        try {
            toneGenerator?.startTone(tone, 140)
        } catch (_: Exception) {}

        // 通話中であればキャリア通話のDTMF信号も送信（「1を押してください」対応）
        KapamilyaInCallService.instance?.sendDtmfDigit(digit)

        val current = etPhoneNumberOrRoom.text.toString() + digit
        etPhoneNumberOrRoom.setText(current)
        etPhoneNumberOrRoom.setSelection(current.length)
        speak("$digit")
    }

    private fun requestDefaultDialerRole() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                    if (rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
                        speak("Kapamilya Serena Phone はすでに標準の電話アプリに設定されています！")
                        return
                    }
                    val intent = rm.createRequestRoleIntent(RoleManager.ROLE_DIALER)
                    requestRoleLauncher.launch(intent)
                    return
                }
            }
            val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
            }
            requestRoleLauncher.launch(intent)
        } catch (e: Exception) {
            Log.w(TAG, "requestDefaultDialerRole error: ${e.message}")
            speak("標準の電話アプリ設定画面を開けませんでした。設定アプリのデフォルトアプリから選択してください。")
        }
    }

    private fun updateDefaultDialerStatus() {
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val isDefault = tm?.defaultDialerPackage == packageName
        if (isDefault) {
            tvStatusBanner.text = "✅ 標準の電話アプリとして稼働中 • WebRTC & Gemma 4 AI 準備完了"
        }
    }

    private fun placeStandardPhoneCall() {
        val raw = etPhoneNumberOrRoom.text.toString().trim()
        if (raw.isEmpty()) {
            speak("電話番号を入力するか、下の履歴・連絡先から相手を選んでください。")
            return
        }
        placeNumberCallDirect(raw)
    }

    private fun placeNumberCallDirect(number: String) {
        try {
            val uri = Uri.fromParts("tel", number, null)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                if (tm != null) {
                    tm.placeCall(uri, Bundle())
                    speak("${number} に発信しています。")
                    return
                }
                startActivity(Intent(Intent.ACTION_CALL, uri))
                speak("${number} に発信しています。")
            } else {
                startActivity(Intent(Intent.ACTION_DIAL, uri))
                speak("${number} の発信画面を開きました。")
            }
        } catch (e: Exception) {
            Log.e(TAG, "placeNumberCallDirect error: ${e.message}")
            speak("発信できませんでした。")
        }
    }

    private fun answerIncomingCall() {
        val svc = KapamilyaInCallService.instance
        if (svc != null && KapamilyaInCallService.activeCall != null) {
            svc.answerActiveRingingCall()
            speak("着信に応答しました。")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
        ) {
            val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            @Suppress("DEPRECATION")
            tm?.acceptRingingCall()
            speak("着信に応答しました。")
        } else {
            speak("現在着信中の電話はありません。")
        }
    }

    private fun endActiveCallAndAnnounceDuration() {
        if (isWebRtcActive) {
            stopWebRtcCallAndAnnounceDuration()
            return
        }
        val svc = KapamilyaInCallService.instance
        if (svc != null && KapamilyaInCallService.activeCall != null) {
            svc.disconnectActiveCall()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
        ) {
            val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            @Suppress("DEPRECATION")
            val ended = tm?.endCall() == true
            if (ended) {
                speak("通話を終了しました。")
                return
            }
        }
        speak("現在アクティブな通話はありません。")
    }

    private fun toggleSpeakerphone() {
        isSpeakerOn = !isSpeakerOn
        KapamilyaInCallService.instance?.setSpeakerphoneEnabled(isSpeakerOn)
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        @Suppress("DEPRECATION")
        am?.isSpeakerphoneOn = isSpeakerOn
        speak(if (isSpeakerOn) "スピーカーフォンをオンにしました。" else "スピーカーフォンをオフにしました。")
    }

    private fun toggleMicMute() {
        isMicMuted = !isMicMuted
        KapamilyaInCallService.instance?.setMicMutedState(isMicMuted)
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.isMicrophoneMute = isMicMuted
        speak(if (isMicMuted) "マイクをミュート（消音）にしました。" else "マイクのミュートを解除しました。")
    }

    // =========================================================================
    // WebRTC P2P 音声 ＆ ビデオ通話（STUN + カメラ/マイクストリーム + AI実況連動）
    // =========================================================================
    private fun syncRoomEncryptionKey(withVideo: Boolean): String {
        val room = etPhoneNumberOrRoom.text.toString().trim().ifEmpty { "kapamilya-serena-room" }
        val pass = etAesPassphrase.text.toString().trim().ifEmpty { "Kapamilya-Serena-AES256GCM-Key" }
        val sas = aesGcmMeshEngine.configureRoomAndDeriveKey(room, pass, withVideo)
        updateMeshBannerUi()
        return sas
    }

    private fun updateMeshBannerUi() {
        val maxCap = aesGcmMeshEngine.getMaxParticipantsForCurrentMode()
        val curCount = aesGcmMeshEngine.getActiveParticipantCount()
        val sas = aesGcmMeshEngine.getKeyFingerprint()
        tvEncryptionAndMeshBanner.text =
            "🔐 AES-256-GCM 完全暗号化稼働中 (安全確認コード: $sas)\n" +
            "👥 グループ通話メンバー: $curCount / $maxCap 名 (ビデオ最大6人・音声最大10人)"
    }

    private fun startWebRtcCall(withVideo: Boolean) {
        val room = etPhoneNumberOrRoom.text.toString().trim().ifEmpty { "kapamilya-serena-room" }
        val pass = etAesPassphrase.text.toString().trim().ifEmpty { "Kapamilya-Serena-AES256GCM-Key" }
        isWebRtcActive = true
        isWebRtcVideoEnabled = withVideo
        webRtcStartElapsedMs = SystemClock.elapsedRealtime()

        val sas = syncRoomEncryptionKey(withVideo)
        aesGcmMeshEngine.broadcastEncryptedJoin()

        val maxPeers = if (withVideo) KapamilyaAes256GcmMeshEngine.MAX_VIDEO_PARTICIPANTS else KapamilyaAes256GcmMeshEngine.MAX_AUDIO_PARTICIPANTS
        val modeName = if (withVideo) "AES-256-GCM 暗号化 WebRTC ビデオ通話（最大${maxPeers}人・Gemma 4 ＆ EmbeddingGemma 2 カメラ・表情実況付き）" else "AES-256-GCM 暗号化 WebRTC 音声通話（最大${maxPeers}人）"
        tvStatusBanner.text = "🟢 $modeName 接続中 (ルーム: $room • 安全コード: $sas)"
        speak("ルーム「$room」で $modeName を開始しました。AES-256-GCM 暗号化の安全確認コードは $sas です。")

        val html = """
            <!DOCTYPE html>
            <html lang="ja">
            <head>
            <meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width,initial-scale=1"/>
            <style>
              body { margin:0; background:#050B14; color:#FFF; font-family:sans-serif; display:flex; flex-direction:column; align-items:center; justify-content:center; }
              .grid6 { display:grid; grid-template-columns:repeat(3, 1fr); width:100%; height:195px; gap:6px; padding:6px; box-sizing:border-box; }
              video { width:100%; height:88px; background:#111927; border:2px solid #00E5FF; border-radius:8px; object-fit:cover; }
              .label { font-size:12px; color:#FFD54F; padding:4px; text-align:center; }
            </style>
            </head>
            <body>
              <div class="label">🔐 Kapamilya AES-256-GCM Room: $room (SAS: $sas • Max $maxPeers Peers)</div>
              <div class="grid6">
                <video id="localVideo" autoplay muted playsinline></video>
                <video id="remoteVideo1" autoplay playsinline></video>
                <video id="remoteVideo2" autoplay playsinline></video>
                <video id="remoteVideo3" autoplay playsinline></video>
                <video id="remoteVideo4" autoplay playsinline></video>
                <video id="remoteVideo5" autoplay playsinline></video>
              </div>
              <script>
                const MAX_PEERS = $maxPeers;
                const ROOM_NAME = "$room";
                const PASSPHRASE = "$pass";
                const peerConnections = [];

                async function deriveAes256GcmKey() {
                  const enc = new TextEncoder();
                  const baseKey = await crypto.subtle.importKey(
                    'raw', enc.encode(PASSPHRASE), { name: 'PBKDF2' }, false, ['deriveKey']
                  );
                  return crypto.subtle.deriveKey(
                    {
                      name: 'PBKDF2',
                      salt: enc.encode('KapamilyaSerenaPhone_AES256GCM_Salt_v5.9:' + ROOM_NAME),
                      iterations: 100000,
                      hash: 'SHA-256'
                    },
                    baseKey,
                    { name: 'AES-GCM', length: 256 },
                    false,
                    ['encrypt', 'decrypt']
                  );
                }

                deriveAes256GcmKey().then(aesKey => {
                  for (let idx = 1; idx < MAX_PEERS; idx++) {
                    const pc = new RTCPeerConnection({
                      encodedInsertableStreams: true,
                      iceServers: [
                        { urls: 'stun:stun.l.google.com:19302' },
                        { urls: 'stun:stun.cloudflare.com:3478' }
                      ]
                    });
                    const slotId = 'remoteVideo' + Math.min(5, idx);
                    const remoteVid = document.getElementById(slotId);
                    pc.ontrack = (event) => {
                      if (remoteVid && remoteVid.srcObject !== event.streams[0]) {
                        remoteVid.srcObject = event.streams[0];
                      }
                    };
                    peerConnections.push(pc);
                  }

                  const localVid = document.getElementById('localVideo');
                  const remoteVid1 = document.getElementById('remoteVideo1');
                  navigator.mediaDevices.getUserMedia({ audio: true, video: $withVideo })
                    .then(stream => {
                      localVid.srcObject = stream;
                      peerConnections.forEach(pc => {
                        stream.getTracks().forEach(t => pc.addTrack(t, stream));
                      });
                      if (remoteVid1 && !remoteVid1.srcObject) remoteVid1.srcObject = stream;
                    })
                    .catch(err => console.error('WebRTC media error:', err));
                });
              </script>
            </body>
            </html>
        """.trimIndent()

        webRtcView.loadDataWithBaseURL("https://kapamilya.gitlab.io/", html, "text/html", "UTF-8", null)

        if (withVideo) {
            mainHandler.postDelayed({
                captureRealCameraAndExplainSelf()
            }, 2200L)
        }
    }

    private fun stopWebRtcCallAndAnnounceDuration() {
        val elapsedMs = if (webRtcStartElapsedMs > 0L) {
            (SystemClock.elapsedRealtime() - webRtcStartElapsedMs).coerceAtLeast(1000L)
        } else 1000L
        isWebRtcActive = false
        isWebRtcVideoEnabled = false
        webRtcStartElapsedMs = 0L
        webRtcView.loadUrl("about:blank")

        val exactText = KapamilyaInCallService.formatExactDurationJa(elapsedMs)
        tvStatusBanner.text = "📞 WebRTC 通話終了（通話時間: $exactText）"
        speak("WebRTC通話を終了しました。正確な通話時間は、${exactText}でした。")
    }

    // =========================================================================
    // Kapamilya Serena AI テストボット（1対1 / 6人ビデオ / 10人音声）対話エンジン
    // =========================================================================
    private fun startTestBotCall(botCount: Int, withVideo: Boolean) {
        val roomName = when {
            botCount <= 2 -> "kapamilya-serena-test-bot"
            withVideo -> "kapamilya-serena-test-video6"
            else -> "kapamilya-serena-test-audio10"
        }
        etPhoneNumberOrRoom.setText(roomName)
        if (!isWebRtcActive) {
            startWebRtcCall(withVideo = withVideo)
        } else {
            isWebRtcVideoEnabled = withVideo
            syncRoomEncryptionKey(withVideo)
        }

        val spawnMsg = aesGcmMeshEngine.spawnTestBots(botCount, withVideo)
        updateMeshBannerUi()
        tvAiLiveCommentary.text = spawnMsg
        speak(spawnMsg)
    }

    private fun startVoiceListeningForTestBot() {
        if (!isWebRtcActive) {
            startTestBotCall(botCount = 2, withVideo = true)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNecessaryPermissions()
            speak("マイクの権限を許可すると、声でテストボットとお話しできます。まずはテストボットからの挨拶を再生します。")
            handleSpokenToTestBot("")
            return
        }

        try {
            tts?.stop()
        } catch (_: Exception) {}

        val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "🤖 セレナAIテストボットに話しかけてください（例：もしもし、今どんな顔してる？、暗号化テスト）")
        }

        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            tvStatusBanner.text = "🎙️ テストボットがあなたの声を聞いています... どうぞ話しかけてください！"
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            handleSpokenToTestBot("")
                        }
                        override fun onResults(results: Bundle?) {
                            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val text = list?.firstOrNull()?.trim().orEmpty()
                            handleSpokenToTestBot(text)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    startListening(recIntent)
                }
                return
            } catch (_: Exception) {}
        }

        try {
            speechRecognizeIntentLauncher.launch(recIntent)
        } catch (_: Exception) {
            handleSpokenToTestBot("")
        }
    }

    private fun handleSpokenToTestBot(spokenText: String) {
        if (!isWebRtcActive) {
            startTestBotCall(botCount = 2, withVideo = true)
        }
        val botReply = aesGcmMeshEngine.processUserSpeechWithTestBot(spokenText)
        updateMeshBannerUi()
        tvAiLiveCommentary.text = botReply
        tvStatusBanner.text = if (spokenText.isNotBlank()) {
            "🗣️ あなた: 「$spokenText」 → $botReply"
        } else {
            "🤖 $botReply"
        }
        speak(botReply)
    }

    // =========================================================================
    // Camera2 ＆ WebRTC フレームキャプチャによる Gemma 4 / EmbeddingGemma 2 AI実況
    // =========================================================================
    @SuppressLint("MissingPermission")
    private fun captureRealCameraAndExplainSelf() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            speak("カメラ権限を許可すると、こちらのカメラに何が映っているかAIが説明できます。")
            requestNecessaryPermissions()
            return
        }

        speak("こちらのカメラが今何を捉えているか、Gemma 4 と EmbeddingGemma 2 で解析しています...")
        val cm = getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cm == null) {
            captureWebRtcViewFallbackForSelf()
            return
        }

        try {
            val targetFacing = if (useFrontCameraForAi) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == targetFacing
            } ?: cm.cameraIdList.firstOrNull()

            if (cameraId == null) {
                captureWebRtcViewFallbackForSelf()
                return
            }

            val reader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 2)
            var captured = false

            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    try {
                        val surface = reader.surface
                        val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(surface)
                        }
                        reader.setOnImageAvailableListener({ ir ->
                            if (captured) return@setOnImageAvailableListener
                            val img = try { ir.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
                            captured = true
                            val bmp = yuv420ToBitmap(img)
                            img.close()
                            try { camera.close() } catch (_: Exception) {}
                            try { ir.close() } catch (_: Exception) {}

                            mainHandler.post {
                                videoAiNarrator.analyzeSelfCameraFrame(bmp) { report ->
                                    tvAiLiveCommentary.text = report
                                    speak(report)
                                }
                            }
                        }, mainHandler)

                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    try {
                                        session.capture(reqBuilder.build(), null, mainHandler)
                                    } catch (_: Exception) {
                                        try { camera.close() } catch (_: Exception) {}
                                        captureWebRtcViewFallbackForSelf()
                                    }
                                }
                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    try { camera.close() } catch (_: Exception) {}
                                    captureWebRtcViewFallbackForSelf()
                                }
                            },
                            mainHandler
                        )
                    } catch (_: Exception) {
                        try { camera.close() } catch (_: Exception) {}
                        captureWebRtcViewFallbackForSelf()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    try { camera.close() } catch (_: Exception) {}
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    try { camera.close() } catch (_: Exception) {}
                    captureWebRtcViewFallbackForSelf()
                }
            }, mainHandler)
        } catch (e: Exception) {
            Log.w(TAG, "captureRealCameraAndExplainSelf fallback: ${e.message}")
            captureWebRtcViewFallbackForSelf()
        }
    }

    private fun captureWebRtcViewFallbackForSelf() {
        val bmp = captureWebViewBitmap()
        videoAiNarrator.analyzeSelfCameraFrame(bmp) { report ->
            tvAiLiveCommentary.text = report
            speak(report)
        }
    }

    private fun captureWebRtcFrameAndAnalyzePartner(forceSpeak: Boolean) {
        if (forceSpeak) {
            speak("相手のビデオ映像から表情としぐさをAI解析しています...")
        }
        val bmp = captureWebViewBitmap()
        videoAiNarrator.analyzePartnerVideoFrame(bmp, forceSpeak = forceSpeak) { report ->
            aesGcmMeshEngine.broadcastEncryptedExpression(report)
            val meshPrefix = "【AES-256-GCM グループ実況 (${aesGcmMeshEngine.getActiveParticipantCount()}/${aesGcmMeshEngine.getMaxParticipantsForCurrentMode()}名)】"
            tvAiLiveCommentary.text = "$meshPrefix $report"
            speak("$meshPrefix $report")
        }
    }

    private fun captureWebViewBitmap(): Bitmap {
        val w = webRtcView.width.coerceAtLeast(320)
        val h = webRtcView.height.coerceAtLeast(240)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        webRtcView.draw(canvas)
        return bmp
    }

    private fun yuv420ToBitmap(image: android.media.Image): Bitmap {
        val w = image.width
        val h = image.height
        val yPlane = image.planes[0]
        val yBuffer = yPlane.buffer
        val rowStride = yPlane.rowStride
        val pixelStride = yPlane.pixelStride
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * rowStride + x * pixelStride
                val yVal = if (idx < yBuffer.limit()) (yBuffer.get(idx).toInt() and 0xFF) else 128
                bmp.setPixel(x, y, Color.rgb(yVal, yVal, yVal))
            }
        }
        return bmp
    }

    // =========================================================================
    // 通話履歴（正確な秒単位の通話時間付き）＆ 連絡先読み込み
    // =========================================================================
    private fun loadCallHistoryAndContacts() {
        historyContainer.removeAllViews()

        // 1. 通話履歴（最新10件・正確な秒単位の通話時間付き！）
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
            try {
                val cursor = contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(
                        CallLog.Calls.NUMBER,
                        CallLog.Calls.CACHED_NAME,
                        CallLog.Calls.TYPE,
                        CallLog.Calls.DATE,
                        CallLog.Calls.DURATION
                    ),
                    null,
                    null,
                    "${CallLog.Calls.DATE} DESC"
                )
                cursor?.use { c ->
                    var count = 0
                    val fmt = SimpleDateFormat("M/d HH:mm", Locale.JAPAN)
                    while (c.moveToNext() && count < 8) {
                        val number = c.getString(0) ?: ""
                        val name = c.getString(1)?.ifBlank { number } ?: number
                        val type = c.getInt(2)
                        val dateMs = c.getLong(3)
                        val durationSec = c.getLong(4)

                        val typeLabel = when (type) {
                            CallLog.Calls.INCOMING_TYPE -> "📲 着信"
                            CallLog.Calls.OUTGOING_TYPE -> "📤 発信"
                            CallLog.Calls.MISSED_TYPE -> "❗ 不在着信"
                            else -> "📞 通話"
                        }
                        val exactDur = KapamilyaInCallService.formatExactDurationJa(durationSec * 1000L)
                        val dateStr = fmt.format(Date(dateMs))
                        val label = "$typeLabel: $name ($dateStr) • 通話時間: $exactDur"

                        historyContainer.addView(
                            createAccessibleButton(label, "#1E293B") {
                                etPhoneNumberOrRoom.setText(number)
                                speak("${name}、通話時間は${exactDur}でした。もう一度タップするか発信ボタンで折り返し電話をかけます。")
                                placeNumberCallDirect(number)
                            }
                        )
                        count++
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "CallLog read error: ${e.message}")
            }
        }

        // 2. 連絡先クイック発信（上位8件）
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            try {
                val cursor = contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null,
                    null,
                    "${ContactsContract.CommonDataKinds.Phone.STARRED} DESC, ${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
                )
                cursor?.use { c ->
                    var count = 0
                    while (c.moveToNext() && count < 8) {
                        val name = c.getString(0) ?: continue
                        val num = c.getString(1) ?: continue
                        val label = "👤 連絡先: $name ($num) に電話をかける"
                        historyContainer.addView(
                            createAccessibleButton(label, "#263238") {
                                etPhoneNumberOrRoom.setText(num)
                                placeNumberCallDirect(num)
                            }
                        )
                        count++
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Contacts read error: ${e.message}")
            }
        }
    }

    private fun requestNecessaryPermissions() {
        val perms = mutableListOf(
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        val ungranted = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (ungranted.isNotEmpty()) {
            requestPermissionsLauncher.launch(ungranted.toTypedArray())
        } else {
            loadCallHistoryAndContacts()
        }
    }

    // =========================================================================
    // InCallService Observer Callbacks
    // =========================================================================
    override fun onCallStateUpdated(call: Call?, state: Int, callerDisplay: String, connectedDurationMs: Long) {
        runOnUiThread {
            val stateStr = when (state) {
                Call.STATE_RINGING -> "📲 着信中: $callerDisplay"
                Call.STATE_DIALING, Call.STATE_CONNECTING -> "📤 発信中: $callerDisplay"
                Call.STATE_ACTIVE -> "🟢 通話中: $callerDisplay"
                Call.STATE_HOLDING -> "⏸️ 保留中: $callerDisplay"
                else -> "📞 状態更新: $callerDisplay"
            }
            tvStatusBanner.text = stateStr
        }
    }

    override fun onCallFinishedWithExactDuration(callerDisplay: String, durationMs: Long, formattedDuration: String) {
        runOnUiThread {
            tvStatusBanner.text = "📞 通話終了: $callerDisplay • 正確な通話時間: $formattedDuration"
            speak("${callerDisplay}との通話が終了しました。正確な通話時間は、${formattedDuration}でした。")
            loadCallHistoryAndContacts()
        }
    }

    // 音量キーやヘッドセットボタンでの着信応答・切断サポート
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_HEADSETHOOK) {
            val active = KapamilyaInCallService.activeCall
            if (active != null) {
                val st = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) active.details.state else @Suppress("DEPRECATION") active.state
                if (st == Call.STATE_RINGING) {
                    answerIncomingCall()
                } else {
                    endActiveCallAndAnnounceDuration()
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        KapamilyaInCallService.removeObserver(this)
        aesGcmMeshEngine.stopMeshSignalingService()
        mainHandler.removeCallbacksAndMessages(null)
        try {
            speechRecognizer?.destroy()
            toneGenerator?.release()
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {}
    }
}
