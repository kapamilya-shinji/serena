package com.shinji.serena.recorder

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Kapamilya Serena Recorder v5.5.0 — Main Accessible Studio Activity
 * Features:
 * - Forcibly Embedded Google DeepMind "EmbeddingGemma 2 + Gemma 4" Dual-Core AI Engine
 *   (256-dim L2 Acoustic-Semantic Vector Matcher + AI Vocal Producer Review + 3-Language Liner Notes)
 * - 48kHz Background Vocal Recording with Screen-Reader Silence Sync
 * - ITU-R BS.1770-4 / EBU R128 Integrated Loudness Normalization (-14.0 LUFS & -1.0 dBTP True-Peak Limiter)
 * - On-Device Vocal Pitch (F0) & Register Spectrum Analyzer (Chest / Mix / Head / Whistle boundaries & H1-H2)
 * - Lossless RFC 9639 FLAC (.flac), WAV (.wav), and M4A (.m4a) Encoding + Universal Decoder
 * - 3000 x 3000 px RGB JPEG Random & AI-Guided Store-Ready Cover Art Generator
 * Exclusive Copyright & IP Owner: Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 */
class RecorderMainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var recorderService: KapamilyaRecorderForegroundService? = null
    private var serviceBound = false

    private lateinit var tvStatusBanner: TextView
    private lateinit var tvPermissionStatus: TextView
    private lateinit var tvVocalReportBox: TextView
    private lateinit var etSongTitle: EditText
    private lateinit var etArtistName: EditText
    private lateinit var spinnerCodec: Spinner
    private lateinit var cbAutoTrimTts: CheckBox
    private lateinit var cbRemoveClicks: CheckBox
    private lateinit var cbItuLoudnessNormalize: CheckBox
    private lateinit var cbHallReverb: CheckBox
    private lateinit var cbCoverTitleOverlay: CheckBox

    private lateinit var btnRecordToggle: Button
    private lateinit var btnImportAndMaster: Button
    private lateinit var btnGenerateCover: Button
    private lateinit var btnSpeakVocalAnalysis: Button
    private lateinit var btnSpeakGemmaProducer: Button
    private lateinit var btnPreviewToggle: Button
    private lateinit var btnShareLatest: Button

    private var lastSavedAudioResult: KapamilyaStorageAndPermissionManager.SavedMediaResult? = null
    private var lastSavedCoverResult: KapamilyaStorageAndPermissionManager.SavedMediaResult? = null
    private var lastVocalAnalysisSpoken: String = ""
    private var lastGemmaResult: KapamilyaRecorderGemmaDualCoreEngine.GemmaDualCoreVocalResult? = null
    private var previewPlayer: MediaPlayer? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? KapamilyaRecorderForegroundService.LocalBinder
            recorderService = binder?.getService()
            serviceBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            recorderService = null
            serviceBound = false
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        refreshPermissionStatusUI(announce = true)
    }

    private val allFilesAccessLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshPermissionStatusUI(announce = true)
    }

    private val openAudioDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            processImportedAudioUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        buildAccessibleStudioUI()

        if (!KapamilyaStorageAndPermissionManager.hasAllRuntimePermissions(this)) {
            permissionLauncher.launch(KapamilyaStorageAndPermissionManager.getRequiredRuntimePermissions())
        } else {
            refreshPermissionStatusUI(announce = false)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.JAPANESE
            ttsReady = true
            speakPolite(
                "Kapamilya Serena Recorder バージョン 5.5.0 へようこそ！" +
                "Google DeepMind の Gemma 4 と EmbeddingGemma 2 二刀流コア、" +
                "国際標準 ITU-R BS.1770-4 ラウドネスノーマライズ、" +
                "基本周波数とチェスト・ミックス・ヘッド・ホイッスル限界のスペクトラム解析、" +
                "そしてFLAC書き出しと3000ピクセルJPGジャケット生成が全部ワンタップで使えるよ！"
            )
        }
    }

    private fun speakPolite(text: String) {
        runOnUiThread {
            tvStatusBanner.text = text
            tvStatusBanner.contentDescription = text
            if (ttsReady && !KapamilyaRecorderForegroundService.isCurrentlyRecording()) {
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "kapamilya_recorder_utt")
            }
        }
    }

    private fun buildAccessibleStudioUI() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(8, 12, 24))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, pad, pad, pad)
        }

        val tvHeader = TextView(this).apply {
            text = "Kapamilya Serena Recorder v5.5.0\nGemma 4 ＋ EmbeddingGemma 2 搭載・ITU-R BS.1770-4 ラウドネス・音域レジスター解析・FLAC＆3000pxジャケット生成"
            setTextColor(Color.rgb(255, 222, 115))
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(tvHeader)

        tvStatusBanner = TextView(this).apply {
            text = "準備完了：Gemma 4 ＋ EmbeddingGemma 2 二刀流コア＆48kHzロスレス録音スタジオ待機中。"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(20, 34, 66))
            textSize = 16f
            val p = dp(14)
            setPadding(p, p, p, p)
        }
        root.addView(tvStatusBanner, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })

        tvPermissionStatus = TextView(this).apply {
            text = KapamilyaStorageAndPermissionManager.getPermissionStatusSummary(this@RecorderMainActivity)
            setTextColor(Color.rgb(165, 245, 210))
            textSize = 15f
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(tvPermissionStatus)

        val btnGrantPermissions = createAccessibleButton(
            label = "1. マイク・音楽・画像・通知権限を一括確認＆許可する",
            bgColor = Color.rgb(24, 92, 145),
            textColor = Color.WHITE
        ) {
            if (!KapamilyaStorageAndPermissionManager.hasAllRuntimePermissions(this)) {
                permissionLauncher.launch(KapamilyaStorageAndPermissionManager.getRequiredRuntimePermissions())
            } else {
                refreshPermissionStatusUI(announce = true)
            }
        }
        root.addView(btnGrantPermissions, buttonLayoutParams())

        val btnAllFilesAccess = createAccessibleButton(
            label = "オプション：全ファイルアクセス権限（SDカード直接読み書き）設定を開く",
            bgColor = Color.rgb(36, 62, 98),
            textColor = Color.rgb(255, 232, 155)
        ) {
            if (KapamilyaStorageAndPermissionManager.hasAllFilesAccess()) {
                speakPolite("全ファイルアクセス権限はすでに有効だよ！MusicフォルダとPicturesフォルダへ直接保存できます。")
            } else {
                speakPolite("全ファイルアクセス権限の設定画面を開くよ。スイッチをオンにして戻ってきてね。")
                allFilesAccessLauncher.launch(KapamilyaStorageAndPermissionManager.buildAllFilesAccessIntent(this))
            }
        }
        root.addView(btnAllFilesAccess, buttonLayoutParams())

        val tvMetaLabel = createSectionLabel("曲タイトル・アーティスト名・出力コーデック・ラウドネス設定")
        root.addView(tvMetaLabel)

        etSongTitle = EditText(this).apply {
            hint = "曲名を入力（例：スルメビジョウ / マグナカルタのつぎびと）"
            setHintTextColor(Color.rgb(160, 175, 200))
            setText("Vocal_Master_Take")
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(22, 30, 52))
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT
            val p = dp(12)
            setPadding(p, p, p, p)
        }
        root.addView(etSongTitle, buttonLayoutParams())

        etArtistName = EditText(this).apply {
            hint = "アーティスト名"
            setHintTextColor(Color.rgb(160, 175, 200))
            setText("Shinji Sakiyama")
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(22, 30, 52))
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT
            val p = dp(12)
            setPadding(p, p, p, p)
        }
        root.addView(etArtistName, buttonLayoutParams())

        val codecOptions = arrayOf(
            "FLAC (.flac) — 48kHz ロスレス可逆圧縮（一番おすすめ・配信ストア対応）",
            "WAV (.wav) — 48kHz 16-bit 非圧縮リニアPCM",
            "M4A (.m4a) — AAC 256kbps 高音質圧縮"
        )
        spinnerCodec = Spinner(this).apply {
            setBackgroundColor(Color.rgb(28, 42, 74))
            adapter = ArrayAdapter(
                this@RecorderMainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                codecOptions
            )
            setSelection(0)
        }
        root.addView(spinnerCodec, buttonLayoutParams())

        cbAutoTrimTts = createAccessibleCheckBox(
            label = "録音開始・停止時のスクリーンリーダー読み上げ声＆ボタン打鍵音を自動トリミング消去する",
            checked = true
        )
        root.addView(cbAutoTrimTts)

        cbRemoveClicks = createAccessibleCheckBox(
            label = "歌唱中のキーボード打鍵音・クリックノイズ除去＆80Hzローカット＋ボーカルコンプレッサーを適用",
            checked = true
        )
        root.addView(cbRemoveClicks)

        cbItuLoudnessNormalize = createAccessibleCheckBox(
            label = "国際標準規格 ITU-R BS.1770-4 / EBU R128 ラウドネスノーマライズ（-14.0 LUFS ＆ -1.0 dBTP トゥルーピーク制限）を適用",
            checked = true
        )
        root.addView(cbItuLoudnessNormalize)

        cbHallReverb = createAccessibleCheckBox(
            label = "ナチュラル・アコースティックホールリバーブ（軽い響き）を追加する",
            checked = false
        )
        root.addView(cbHallReverb)

        cbCoverTitleOverlay = createAccessibleCheckBox(
            label = "3000×3000px ジャケット画像に曲名と Shinji Sakiyama の文字を入れる",
            checked = true
        )
        root.addView(cbCoverTitleOverlay)

        val tvActionLabel = createSectionLabel("レコーディング・マスタリング・Gemma 4 / EmbeddingGemma 2 解析・3000pxジャケット生成")
        root.addView(tvActionLabel)

        btnRecordToggle = createAccessibleButton(
            label = "2. アカペラ録音開始（読み上げ終了待ち＋バックグラウンド48kHz録音）",
            bgColor = Color.rgb(185, 28, 52),
            textColor = Color.WHITE
        ) {
            onRecordToggleClicked()
        }
        root.addView(btnRecordToggle, buttonLayoutParams())

        btnImportAndMaster = createAccessibleButton(
            label = "3. 既存の音声ファイル（FLAC / WAV / MP3 / M4A / OGG / OPUS）を選んでノイズ除去・ラウドネス調整＆Gemma 4音域解析",
            bgColor = Color.rgb(22, 118, 92),
            textColor = Color.WHITE
        ) {
            speakPolite("マスタリングとGemma 4音域解析をしたい音声ファイルを選んでね。FLAC、WAV、MP3、M4A、OGG、OPUSすべて対応してるよ！")
            openAudioDocumentLauncher.launch(arrayOf("audio/*"))
        }
        root.addView(btnImportAndMaster, buttonLayoutParams())

        btnGenerateCover = createAccessibleButton(
            label = "4. 3000×3000ピクセル JPGジャケット生成（EmbeddingGemma 2 音響テーマ連動＋ランダム生成・音声解説付き）",
            bgColor = Color.rgb(142, 88, 16),
            textColor = Color.WHITE
        ) {
            generateAndSaveRandom3000Cover()
        }
        root.addView(btnGenerateCover, buttonLayoutParams())

        btnSpeakVocalAnalysis = createAccessibleButton(
            label = "5. ボーカル音域（チェスト／ミックス／ヘッド／ホイッスル限界）＆ラウドネス解析レポートを読み上げる",
            bgColor = Color.rgb(16, 108, 128),
            textColor = Color.WHITE
        ) {
            if (lastVocalAnalysisSpoken.isBlank()) {
                speakPolite("まだ解析レポートがないよ。先に録音するか、既存の音声ファイルを読み込んでマスタリングを実行してね！")
            } else {
                speakPolite(lastVocalAnalysisSpoken)
            }
        }
        root.addView(btnSpeakVocalAnalysis, buttonLayoutParams())

        btnSpeakGemmaProducer = createAccessibleButton(
            label = "6. Gemma 4 ＋ EmbeddingGemma 2 ボーカルディレクター講評＆3言語ライナーノーツを読み上げ＆クリップボードへコピー",
            bgColor = Color.rgb(112, 36, 138),
            textColor = Color.WHITE
        ) {
            val gemma = lastGemmaResult
            if (gemma == null) {
                speakPolite("まだGemma 4のボーカルディレクター講評がないよ。先に録音するか既存の音声ファイルを読み込んでね！")
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clipText = "${gemma.linerNotesJa}\n\n${gemma.linerNotesEn}\n\n${gemma.linerNotesTl}"
                cm.setPrimaryClip(ClipData.newPlainText("Kapamilya Liner Notes", clipText))
                speakPolite("${gemma.spokenProducerSummaryJa} 日本語・英語・タガログ語の3言語ライナーノーツをクリップボードにコピーしたよ！")
            }
        }
        root.addView(btnSpeakGemmaProducer, buttonLayoutParams())

        btnPreviewToggle = createAccessibleButton(
            label = "7. マスタリング済み音源をプレビュー再生 / 停止",
            bgColor = Color.rgb(54, 72, 128),
            textColor = Color.WHITE
        ) {
            togglePreviewPlayback()
        }
        root.addView(btnPreviewToggle, buttonLayoutParams())

        btnShareLatest = createAccessibleButton(
            label = "8. 完成した音源・3000pxジャケットを共有（DistroKid / Drive / メール等へ送る）",
            bgColor = Color.rgb(88, 42, 138),
            textColor = Color.WHITE
        ) {
            shareLatestOutputs()
        }
        root.addView(btnShareLatest, buttonLayoutParams())

        tvVocalReportBox = TextView(this).apply {
            text = "【Gemma 4 × EmbeddingGemma 2 ＆ ボーカルスペクトラム・ITU-R BS.1770-4 ラウドネス解析レポート欄】\n録音または音声ファイル読み込みを行うと、ここに基本周波数（F0）、チェスト／ミックス／ヘッド／ホイッスル限界音域、倍音比（H1-H2）、ラウドネス（LUFS / dBTP）、および Gemma 4 ボーカル講評＆3言語ライナーノーツが表示されます。"
            setTextColor(Color.rgb(220, 240, 255))
            setBackgroundColor(Color.rgb(16, 24, 44))
            textSize = 14f
            typeface = Typeface.MONOSPACE
            val p = dp(12)
            setPadding(p, p, p, p)
        }
        root.addView(tvVocalReportBox, buttonLayoutParams())

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun refreshPermissionStatusUI(announce: Boolean) {
        val summary = KapamilyaStorageAndPermissionManager.getPermissionStatusSummary(this)
        tvPermissionStatus.text = summary
        tvPermissionStatus.contentDescription = summary
        if (announce) {
            speakPolite("権限ステータスを更新したよ。$summary")
        }
    }

    private fun onRecordToggleClicked() {
        if (!KapamilyaRecorderForegroundService.isCurrentlyRecording()) {
            if (!KapamilyaStorageAndPermissionManager.hasMicrophonePermission(this)) {
                speakPolite("録音するにはマイク権限が必要だよ。権限許可ダイアログを出すね！")
                permissionLauncher.launch(KapamilyaStorageAndPermissionManager.getRequiredRuntimePermissions())
                return
            }

            stopPreviewPlayback()

            val svcIntent = Intent(this, KapamilyaRecorderForegroundService::class.java)
            ContextCompat.startForegroundService(this, svcIntent)
            bindService(svcIntent, serviceConnection, Context.BIND_AUTO_CREATE)

            btnRecordToggle.text = "■ 録音停止 ＆ 自動ノイズ除去・ラウドネス調整・Gemma 4音域解析実行"
            btnRecordToggle.setBackgroundColor(Color.rgb(220, 120, 12))
            tvStatusBanner.text = "録音開始待機中（スクリーンリーダーの読み上げが止まってから自動でマイクを開きます）..."

            Thread {
                var waitCount = 0
                while (recorderService == null && waitCount < 30) {
                    Thread.sleep(50)
                    waitCount++
                }
                recorderService?.startVocalRecording(delayMsForScreenReaderSilence = 1100L) {
                    runOnUiThread {
                        tvStatusBanner.text = "● 48kHz ロスレス録音中！画面をロックしても裏でそのまま歌えます。歌い終わったら「録音停止」を押してね。"
                    }
                }
            }.start()
        } else {
            btnRecordToggle.isEnabled = false
            tvStatusBanner.text = "録音を停止し、打鍵音除去・ITU-R BS.1770-4 ラウドネス調整・Gemma 4音域解析を行っています..."
            Thread {
                val rawSamples = recorderService?.stopVocalRecording()
                    ?: KapamilyaRecorderForegroundService.getLastRecordedSamples()
                if (serviceBound) {
                    try {
                        unbindService(serviceConnection)
                    } catch (_: Exception) {}
                    serviceBound = false
                }
                runOnUiThread {
                    btnRecordToggle.text = "2. アカペラ録音開始（読み上げ終了待ち＋バックグラウンド48kHz録音）"
                    btnRecordToggle.setBackgroundColor(Color.rgb(185, 28, 52))
                    btnRecordToggle.isEnabled = true
                }
                if (rawSamples.isEmpty()) {
                    speakPolite("録音データが空だったよ。もう一度録音してみてね。")
                    return@Thread
                }
                masterAndExportSamples(rawSamples, sourceLabel = "マイク録音テイク")
            }.start()
        }
    }

    private fun processImportedAudioUri(uri: Uri) {
        stopPreviewPlayback()
        speakPolite("音声ファイルを読み込んで、48キロヘルツデコード・ノイズ除去・ITU-R BS.1770-4 ラウドネス調整・Gemma 4音域解析を開始するよ。少し待っててね！")
        Thread {
            try {
                val rawSamples = KapamilyaFlacAndCodecEngine.decodeAudioUriToMono48kHz(this, uri)
                if (rawSamples.isEmpty()) {
                    speakPolite("音声ファイルのデコードに失敗したか、データが空だったよ。")
                    return@Thread
                }
                masterAndExportSamples(rawSamples, sourceLabel = "読み込み音声ファイル")
            } catch (e: Exception) {
                speakPolite("音声ファイルの読み込み中にエラーが起きたよ：${e.message}")
            }
        }.start()
    }

    private fun masterAndExportSamples(rawSamples: FloatArray, sourceLabel: String) {
        try {
            val trimTts = cbAutoTrimTts.isChecked
            val removeClicks = cbRemoveClicks.isChecked
            val lufsNorm = cbItuLoudnessNormalize.isChecked
            val hallReverb = cbHallReverb.isChecked
            val songTitle = etSongTitle.text?.toString()?.trim().orEmpty().ifBlank { "Vocal_Master_Take" }
            val artistName = etArtistName.text?.toString()?.trim().orEmpty().ifBlank { "Shinji Sakiyama" }
            val safeFileStem = songTitle.replace(Regex("[^a-zA-Z0-9_\\-\\p{L}\\p{N}]"), "_").ifBlank { "Vocal_Take" }
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

            // Save raw backup WAV first
            KapamilyaStorageAndPermissionManager.saveAudioToPublicMusic(
                context = this,
                fileName = "${safeFileStem}_RAW_${timestamp}.wav",
                mimeType = "audio/wav",
                title = "$songTitle (Raw)"
            ) { out ->
                KapamilyaFlacAndCodecEngine.writeWav(rawSamples, KapamilyaFlacAndCodecEngine.SAMPLE_RATE, out)
            }

            // Run Vocal Mastering + ITU-R BS.1770-4 Loudness Normalizer + Pitch/Register Spectrum Analyzer
            val mastered = KapamilyaVocalMasteringEngine.masterVocalTake(
                rawSamples = rawSamples,
                sampleRate = KapamilyaFlacAndCodecEngine.SAMPLE_RATE,
                trimStartEnd = trimTts,
                removeClicksAndNoise = removeClicks,
                applyHallReverb = hallReverb,
                enableLufsNormalize = lufsNorm,
                targetLufs = -14.0
            )

            // Run Google DeepMind EmbeddingGemma 2 + Gemma 4 Dual-Core Vocal Producer & Liner Notes Engine
            val gemmaResult = KapamilyaRecorderGemmaDualCoreEngine.analyzeWithGemma4AndEmbeddingGemma2(
                context = this,
                songTitle = songTitle,
                artistName = artistName,
                pitchReport = mastered.pitchReport,
                inputLufs = mastered.inputIntegratedLufs,
                outputLufs = mastered.outputIntegratedLufs,
                outputDbtp = mastered.outputTruePeakDbtp
            )
            lastGemmaResult = gemmaResult

            val codecChoice = spinnerCodec.selectedItemPosition
            val savedResult = when (codecChoice) {
                0 -> {
                    KapamilyaStorageAndPermissionManager.saveAudioToPublicMusic(
                        context = this,
                        fileName = "${safeFileStem}_MASTER_${timestamp}.flac",
                        mimeType = "audio/flac",
                        title = songTitle
                    ) { out ->
                        KapamilyaFlacAndCodecEngine.writeFlac(
                            samples = mastered.samples,
                            sampleRate = KapamilyaFlacAndCodecEngine.SAMPLE_RATE,
                            title = songTitle,
                            artist = artistName,
                            out = out
                        )
                    }
                }
                1 -> {
                    KapamilyaStorageAndPermissionManager.saveAudioToPublicMusic(
                        context = this,
                        fileName = "${safeFileStem}_MASTER_${timestamp}.wav",
                        mimeType = "audio/wav",
                        title = songTitle
                    ) { out ->
                        KapamilyaFlacAndCodecEngine.writeWav(
                            samples = mastered.samples,
                            sampleRate = KapamilyaFlacAndCodecEngine.SAMPLE_RATE,
                            out = out
                        )
                    }
                }
                else -> {
                    val tempM4a = File(cacheDir, "temp_master_${timestamp}.m4a")
                    KapamilyaFlacAndCodecEngine.writeM4aFile(
                        samples = mastered.samples,
                        sampleRate = KapamilyaFlacAndCodecEngine.SAMPLE_RATE,
                        outputFile = tempM4a
                    )
                    val res = KapamilyaStorageAndPermissionManager.saveAudioToPublicMusic(
                        context = this,
                        fileName = "${safeFileStem}_MASTER_${timestamp}.m4a",
                        mimeType = "audio/mp4",
                        title = songTitle
                    ) { out ->
                        tempM4a.inputStream().use { it.copyTo(out) }
                    }
                    tempM4a.delete()
                    res
                }
            }

            lastSavedAudioResult = savedResult
            val extLabel = when (codecChoice) {
                0 -> "ロスレスFLAC"
                1 -> "リニアPCM WAV"
                else -> "高音質M4A"
            }
            val origSecStr = String.format(Locale.US, "%.1f", mastered.originalDurationSec)
            val mastSecStr = String.format(Locale.US, "%.1f", mastered.masteredDurationSec)
            val inLufsStr = String.format(Locale.US, "%.1f", mastered.inputIntegratedLufs)
            val outLufsStr = String.format(Locale.US, "%.1f", mastered.outputIntegratedLufs)
            val peakDbtpStr = String.format(Locale.US, "%.1f", mastered.outputTruePeakDbtp)

            val fullReportText = buildString {
                appendLine("【ITU-R BS.1770-4 / EBU R128 ラウドネス＆トゥルーピーク計測結果】")
                appendLine("・処理前ラウドネス: $inLufsStr LUFS  ->  マスタリング後: $outLufsStr LUFS (True Peak: $peakDbtpStr dBTP)")
                appendLine("・保存先: ${savedResult.displayPath}")
                appendLine()
                appendLine(mastered.pitchReport.detailedTextReport)
                appendLine(gemmaResult.fullFormattedReport)
            }

            try {
                val appDir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir, KapamilyaStorageAndPermissionManager.PUBLIC_SUBFOLDER)
                if (!appDir.exists()) appDir.mkdirs()
                File(appDir, "${safeFileStem}_VocalAnalysis_${timestamp}.txt").writeText(fullReportText, Charsets.UTF_8)
            } catch (_: Exception) {}

            val spokenSummary = "${sourceLabel}のマスタリングと${extLabel}書き出しが完了したよ！" +
                "長さは${origSecStr}秒から不要ノイズを除去して${mastSecStr}秒。" +
                "ラウドネスは${inLufsStr} LUFS から、配信基準の ${outLufsStr} LUFS（トゥルーピーク ${peakDbtpStr} dBTP）に調整したよ。" +
                mastered.pitchReport.spokenSummaryJa + " " +
                gemmaResult.spokenProducerSummaryJa

            lastVocalAnalysisSpoken = spokenSummary
            runOnUiThread {
                tvVocalReportBox.text = fullReportText
                tvVocalReportBox.contentDescription = spokenSummary
            }
            speakPolite(spokenSummary)
        } catch (e: Exception) {
            speakPolite("マスタリング中にエラーが発生したよ：${e.message}")
        }
    }

    private fun generateAndSaveRandom3000Cover() {
        speakPolite("EmbeddingGemma 2 の音響ベクトルと暗号乱数シードを使って、3000×3000ピクセルの配信ストア用JPGジャケットを生成してるよ。少し待っててね！")
        Thread {
            try {
                val songTitle = etSongTitle.text?.toString()?.trim().orEmpty()
                val artistName = etArtistName.text?.toString()?.trim().orEmpty().ifBlank { "Shinji Sakiyama" }
                val includeOverlay = cbCoverTitleOverlay.isChecked
                val safeStem = songTitle.replace(Regex("[^a-zA-Z0-9_\\-\\p{L}\\p{N}]"), "_").ifBlank { "Cover" }
                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val fileName = "${safeStem}_Cover_3000x3000_${timestamp}.jpg"

                // Use EmbeddingGemma 2 matched theme on first generation if available, or random
                val preferredTheme = if (lastSavedCoverResult == null) lastGemmaResult?.matchedCoverThemeId else null

                var coverInfo: KapamilyaCoverArtGenerator.GeneratedCoverInfo? = null
                val savedCover = KapamilyaStorageAndPermissionManager.saveCoverJpegToPublicPictures(
                    context = this,
                    fileName = fileName
                ) { out ->
                    coverInfo = KapamilyaCoverArtGenerator.generateRandomCoverJpeg3000(
                        outStream = out,
                        songTitle = songTitle,
                        artistName = artistName,
                        includeTextOverlay = includeOverlay,
                        preferredThemeId = preferredTheme
                    )
                }

                lastSavedCoverResult = savedCover
                val info = coverInfo
                speakPolite(
                    "3000×3000ピクセルのJPGジャケットが完成したよ！" +
                    (info?.descriptionJa ?: "") +
                    " 保存先は ${savedCover.displayPath} だよ！"
                )
            } catch (e: Exception) {
                speakPolite("ジャケット画像の生成中にエラーが起きたよ：${e.message}")
            }
        }.start()
    }

    private fun togglePreviewPlayback() {
        val current = previewPlayer
        if (current != null && current.isPlaying) {
            stopPreviewPlayback()
            speakPolite("プレビュー再生を停止したよ。")
            return
        }
        val audioRes = lastSavedAudioResult
        if (audioRes == null || !audioRes.localCacheFile.exists()) {
            speakPolite("まだマスタリング済みの音源がないよ。先に録音するか、既存の音声ファイルを読み込んでね！")
            return
        }
        try {
            tts?.stop()
            val mp = MediaPlayer().apply {
                setDataSource(audioRes.localCacheFile.absolutePath)
                setOnCompletionListener {
                    runOnUiThread {
                        tvStatusBanner.text = "プレビュー再生が完了しました。"
                    }
                }
                prepare()
                start()
            }
            previewPlayer = mp
            tvStatusBanner.text = "♪ マスタリング済み音源をプレビュー再生中: ${audioRes.localCacheFile.name}"
        } catch (e: Exception) {
            speakPolite("プレビュー再生を開始できなかったよ：${e.message}")
        }
    }

    private fun stopPreviewPlayback() {
        try {
            previewPlayer?.stop()
        } catch (_: Exception) {}
        try {
            previewPlayer?.release()
        } catch (_: Exception) {}
        previewPlayer = null
    }

    private fun shareLatestOutputs() {
        val uris = ArrayList<Uri>()
        lastSavedAudioResult?.contentUri?.let { uris.add(it) }
        lastSavedCoverResult?.contentUri?.let { uris.add(it) }

        if (uris.isEmpty()) {
            speakPolite("共有できる音源またはジャケットがまだ作られていないよ。先に録音・マスタリングかジャケット生成を実行してね！")
            return
        }

        val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "マスタリング音源＆3000pxジャケットを共有"))
    }

    private fun createSectionLabel(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.rgb(255, 215, 100))
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(14), 0, dp(6))
        }
    }

    private fun createAccessibleCheckBox(label: String, checked: Boolean): CheckBox {
        return CheckBox(this).apply {
            text = label
            isChecked = checked
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
    }

    private fun createAccessibleButton(
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            contentDescription = label
            setBackgroundColor(bgColor)
            setTextColor(textColor)
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            val p = dp(14)
            setPadding(p, p, p, p)
            setOnClickListener { onClick() }
        }
    }

    private fun buttonLayoutParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(10)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        stopPreviewPlayback()
        if (serviceBound) {
            try {
                unbindService(serviceConnection)
            } catch (_: Exception) {}
            serviceBound = false
        }
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
