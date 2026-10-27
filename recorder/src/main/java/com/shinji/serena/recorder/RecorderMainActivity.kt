package com.shinji.serena.recorder

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
 * Kapamilya Serena Recorder v5.3.0 — Main Accessible Studio Activity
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
    private lateinit var etSongTitle: EditText
    private lateinit var etArtistName: EditText
    private lateinit var spinnerCodec: Spinner
    private lateinit var cbAutoTrimTts: CheckBox
    private lateinit var cbRemoveClicks: CheckBox
    private lateinit var cbHallReverb: CheckBox
    private lateinit var cbCoverTitleOverlay: CheckBox

    private lateinit var btnRecordToggle: Button
    private lateinit var btnImportAndMaster: Button
    private lateinit var btnGenerateCover: Button
    private lateinit var btnPreviewToggle: Button
    private lateinit var btnShareLatest: Button

    private var lastSavedAudioResult: KapamilyaStorageAndPermissionManager.SavedMediaResult? = null
    private var lastSavedCoverResult: KapamilyaStorageAndPermissionManager.SavedMediaResult? = null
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

        // Automatically check & request runtime permissions on first launch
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
                "Kapamilya Serena Recorder バージョン 5.3.0 へようこそ！" +
                "バックグラウンド48キロヘルツ録音、NVDAやスクリーンリーダー読み上げ声・打鍵音の自動消去、" +
                "FLAC・WAV・M4Aマスタリング、そして3000×3000ピクセルJPGジャケット生成がワンタップで使えるよ！"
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
            text = "Kapamilya Serena Recorder v5.3.0\nアカペラ録音・打鍵/読み上げノイズ除去・FLACマスタリング＆3000pxジャケット生成"
            setTextColor(Color.rgb(255, 222, 115))
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(tvHeader)

        tvStatusBanner = TextView(this).apply {
            text = "準備完了：マイク・ストレージ権限を確認して録音またはファイル読み込みを開始できます。"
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

        // Section 1: Android 11-17+ Permissions & Storage Status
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

        // Section 2: Track Metadata & Mastering Settings
        val tvMetaLabel = createSectionLabel("曲タイトル・アーティスト名・出力コーデック設定")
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
            setSelection(0) // Default to FLAC as Shinji requested!
        }
        root.addView(spinnerCodec, buttonLayoutParams())

        cbAutoTrimTts = createAccessibleCheckBox(
            label = "録音開始・停止時のスクリーンリーダー読み上げ声＆ボタン打鍵音を自動トリミング消去する",
            checked = true
        )
        root.addView(cbAutoTrimTts)

        cbRemoveClicks = createAccessibleCheckBox(
            label = "歌の最中のキーボード打鍵音・クリックノイズ除去＆80Hzローカット＋音圧マスタリング（-1.0 dBFS）を適用",
            checked = true
        )
        root.addView(cbRemoveClicks)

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

        // Section 3: Recording & Mastering Actions
        val tvActionLabel = createSectionLabel("レコーディング・既存ファイルマスタリング・3000pxジャケット生成")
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
            label = "3. 既存の音声ファイル（FLAC / WAV / MP3 / M4A / OGG / OPUS）を選んでノイズ除去＆マスタリング",
            bgColor = Color.rgb(22, 118, 92),
            textColor = Color.WHITE
        ) {
            speakPolite("マスタリングしたい音声ファイルを選んでね。FLAC、WAV、MP3、M4A、OGG、OPUSすべて対応してるよ！")
            openAudioDocumentLauncher.launch(arrayOf("audio/*"))
        }
        root.addView(btnImportAndMaster, buttonLayoutParams())

        btnGenerateCover = createAccessibleButton(
            label = "4. 3000×3000ピクセル JPGジャケットをランダム生成（音声解説付き）",
            bgColor = Color.rgb(142, 88, 16),
            textColor = Color.WHITE
        ) {
            generateAndSaveRandom3000Cover()
        }
        root.addView(btnGenerateCover, buttonLayoutParams())

        btnPreviewToggle = createAccessibleButton(
            label = "5. マスタリング済み音源をプレビュー再生 / 停止",
            bgColor = Color.rgb(54, 72, 128),
            textColor = Color.WHITE
        ) {
            togglePreviewPlayback()
        }
        root.addView(btnPreviewToggle, buttonLayoutParams())

        btnShareLatest = createAccessibleButton(
            label = "6. 完成した音源・3000pxジャケットを共有（DistroKid / Drive / メール等へ送る）",
            bgColor = Color.rgb(88, 42, 138),
            textColor = Color.WHITE
        ) {
            shareLatestOutputs()
        }
        root.addView(btnShareLatest, buttonLayoutParams())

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

            // Stop any preview playback first
            stopPreviewPlayback()

            val svcIntent = Intent(this, KapamilyaRecorderForegroundService::class.java)
            ContextCompat.startForegroundService(this, svcIntent)
            bindService(svcIntent, serviceConnection, Context.BIND_AUTO_CREATE)

            btnRecordToggle.text = "■ 録音停止 ＆ 自動ノイズ除去・FLAC/WAVマスタリング実行"
            btnRecordToggle.setBackgroundColor(Color.rgb(220, 120, 12))
            tvStatusBanner.text = "録音開始待機中（スクリーンリーダーの読み上げが止まってから自動でマイクを開きます）..."

            // Wait slightly so TalkBack/Kapamilya Serena finishes reading the button click, then start 48kHz capture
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
            tvStatusBanner.text = "録音を停止し、打鍵音・読み上げ声の除去とマスタリングを行っています..."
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
        speakPolite("音声ファイルを読み込んで、48キロヘルツへのデコードとノイズ除去・マスタリングを開始するよ。少し待っててね！")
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
                title = "${songTitle} (Raw)"
            ) { out ->
                KapamilyaFlacAndCodecEngine.writeWav(rawSamples, KapamilyaFlacAndCodecEngine.SAMPLE_RATE, out)
            }

            // Run Vocal Mastering Engine
            val mastered = KapamilyaVocalMasteringEngine.masterVocalTake(
                rawSamples = rawSamples,
                sampleRate = KapamilyaFlacAndCodecEngine.SAMPLE_RATE,
                trimStartEnd = trimTts,
                removeClicksAndNoise = removeClicks,
                applyHallReverb = hallReverb
            )

            val codecChoice = spinnerCodec.selectedItemPosition
            val savedResult = when (codecChoice) {
                0 -> {
                    // Lossless FLAC (.flac)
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
                    // Lossless WAV (.wav)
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
                    // AAC M4A (.m4a)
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

            speakPolite(
                "${sourceLabel}のマスタリングと${extLabel}書き出しが完了したよ！" +
                "元の長さ${origSecStr}秒から前後の不要ノイズを自動カットして、${mastSecStr}秒のクリアなボーカルに仕上げました。" +
                "保存先は ${savedResult.displayPath} だよ！"
            )
        } catch (e: Exception) {
            speakPolite("マスタリング中にエラーが発生したよ：${e.message}")
        }
    }

    private fun generateAndSaveRandom3000Cover() {
        speakPolite("3000×3000ピクセルの配信ストア用JPGジャケットをランダム生成してるよ。少し待っててね！")
        Thread {
            try {
                val songTitle = etSongTitle.text?.toString()?.trim().orEmpty()
                val artistName = etArtistName.text?.toString()?.trim().orEmpty().ifBlank { "Shinji Sakiyama" }
                val includeOverlay = cbCoverTitleOverlay.isChecked
                val safeStem = songTitle.replace(Regex("[^a-zA-Z0-9_\\-\\p{L}\\p{N}]"), "_").ifBlank { "Cover" }
                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val fileName = "${safeStem}_Cover_3000x3000_${timestamp}.jpg"

                var coverInfo: KapamilyaCoverArtGenerator.GeneratedCoverInfo? = null
                val savedCover = KapamilyaStorageAndPermissionManager.saveCoverJpegToPublicPictures(
                    context = this,
                    fileName = fileName
                ) { out ->
                    coverInfo = KapamilyaCoverArtGenerator.generateRandomCoverJpeg3000(
                        outStream = out,
                        songTitle = songTitle,
                        artistName = artistName,
                        includeTextOverlay = includeOverlay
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
