package com.kapamilya.serena

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.speech.tts.TextToSpeech
import android.util.Log
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.kapamilya.serena.ai.FoodAndExpirationScannerHelper
import com.kapamilya.serena.navigation.WalkAndTransitVisionHelper
import com.kapamilya.serena.navigation.SpatialSonarEngine
import android.graphics.RectF
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * リアルタイムAIカメラ実況アクティビティ
 * CameraX + ML Kit (日本語OCR & 顔・服装・年代認識 & バーコード & 物体検出) + Gemini Nano を用いて、
 * カメラに映った世界をリアルタイムに音声実況します。
 * 音声ガイドが途中で遮られず最後まで落ち着いて聞けるよう、発声中は待機制御を行います。
 */
class LiveVisionActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    companion object {
        private const val TAG = "LiveVisionActivity"
        private const val REQUEST_CODE_PERMISSIONS = 101
        const val EXTRA_LIVE_COMMENTARY = "LIVE_COMMENTARY"
        /** How long the last camera picture took Gemma 4 to describe, for the bug report. */
        @Volatile var lastDescribeMs: Long = -1L
        @Volatile private var liveCommentaryRef: java.lang.ref.WeakReference<LiveVisionActivity>? = null

        /** 5.15.6: closes the camera commentary if it is open; true when it was. */
        fun closeLiveCommentaryIfOpen(): Boolean {
            val a = liveCommentaryRef?.get() ?: return false
            if (a.isFinishing || a.isDestroyed) return false
            a.runOnUiThread { try { a.finish() } catch (_: Exception) {} }
            return true
        }
    }

    private lateinit var viewFinder: PreviewView
    private lateinit var tvStatus: TextView
    private lateinit var btnClose: Button
    private lateinit var cameraExecutor: ExecutorService
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    private val textRecognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    private val barcodeScanner = BarcodeScanning.getClient()
    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .enableTracking()
            .build()
    )
    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableClassification()
            .enableMultipleObjects()
            .build()
    )

    private var mode = "LIVE"
    private var lastSpokenText = ""
    private var lastSpokenTime = 0L
    private val soundHelper by lazy { SoundAndHapticHelper(this) }
    private val spatialSonarEngine by lazy { SpatialSonarEngine(this, soundHelper) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live_vision)

        mode = intent.getStringExtra("MODE") ?: "LIVE"
        if (intent.getBooleanExtra(EXTRA_LIVE_COMMENTARY, false)) liveCommentaryRef = java.lang.ref.WeakReference(this)
        viewFinder = findViewById(R.id.viewFinder)
        tvStatus = findViewById(R.id.tvStatus)
        btnClose = findViewById(R.id.btnClose)

        cameraExecutor = Executors.newSingleThreadExecutor()
        tts = TextToSpeech(this, this)

        btnClose.setOnClickListener {
            finish()
        }

        // 5.15.14: change how much the live commentary says while it runs; the next description uses it.
        val btnLevel = findViewById<Button>(R.id.btnCommentaryLevel)
        if (mode == "LIVE") {
            fun showLevel() {
                val name = SerenaScreenReaderService.commentaryLevelName(this, SerenaScreenReaderService.commentaryLevel(this))
                btnLevel.text = getString(R.string.commentary_level_button, name)
                btnLevel.contentDescription = getString(R.string.commentary_level_button_desc, name)
            }
            showLevel()
            btnLevel.setOnClickListener {
                val next = (SerenaScreenReaderService.commentaryLevel(this) + 1) % 4
                SerenaScreenReaderService.setCommentaryLevel(this, next)
                showLevel()
                speak(getString(R.string.commentary_level_now, SerenaScreenReaderService.commentaryLevelName(this, next)))
            }
        } else {
            btnLevel.visibility = android.view.View.GONE
        }

        val modeTitle = when (mode) {
            "OCR" -> getString(R.string.eyes_mode_ocr)
            "FACE" -> getString(R.string.eyes_mode_face)
            "INDOOR" -> getString(R.string.eyes_mode_indoor)
            "FOOD_EXPIRATION" -> getString(R.string.eyes_mode_food)
            "WALK_TRANSIT" -> getString(R.string.eyes_mode_walk)
            "BARCODE_DOC" -> getString(R.string.eyes_mode_barcode_doc)
            "FASHION" -> getString(R.string.eyes_mode_fashion)
            "SONAR" -> getString(R.string.eyes_mode_sonar)
            "SURROUNDINGS" -> getString(R.string.surroundings_title)
            else -> getString(R.string.eyes_mode_live)
        }
        tvStatus.text = getString(R.string.eyes_starting_status_fmt, modeTitle)
        val startAnnounce = when (mode) {
            "INDOOR" -> getString(R.string.eyes_start_indoor)
            "FOOD_EXPIRATION" -> getString(R.string.eyes_start_food)
            "WALK_TRANSIT" -> getString(R.string.eyes_start_walk) + " " + getString(R.string.walk_no_traffic_light)
            "BARCODE_DOC" -> getString(R.string.eyes_start_barcode_doc)
            "FASHION" -> getString(R.string.eyes_start_fashion)
            "SONAR" -> getString(R.string.eyes_start_sonar)
            "OCR" -> getString(R.string.eyes_start_ocr)
            "FACE" -> getString(R.string.eyes_start_face)
            "SURROUNDINGS" -> getString(R.string.surroundings_start)
            else -> com.kapamilya.serena.ai.KapamilyaFivePillarAiEngine.GREETING_LIVE_ON
        }
        if (!intent.getBooleanExtra("ALREADY_SPOKEN_TAGALOG", false)) {
            speak(startAnnounce)
        }

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                REQUEST_CODE_PERMISSIONS
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
            tts?.setSpeechRate(1.05f)
            isTtsReady = true
        }
    }

    private fun speak(text: String, queueMode: Int = TextToSpeech.QUEUE_FLUSH) {
        if (text.isEmpty()) return
        Log.i(TAG, "LiveVision speak: $text")

        // サービス稼働中はサービス側TTSで1本化、非稼働時のみActivityローカルTTSで発声（2重発声を完全防止）
        val service = SerenaScreenReaderService.instance
        if (service != null) {
            service.speak(text, queueMode)
            service.fivePillarAiEngine?.onCameraOcrOrObjectResult(text)
        } else if (isTtsReady && tts != null) {
            tts?.speak(text, queueMode, null, "live_vision_${System.currentTimeMillis()}")
        }
    }

    private fun allPermissionsGranted() = ContextCompat.checkSelfPermission(
        baseContext, Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                startCamera()
            } else {
                speak(getString(R.string.eyes_permission_camera_required))
                finish()
            }
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(viewFinder.surfaceProvider)
                }

                val imageAnalyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also {
                        it.setAnalyzer(cameraExecutor) { imageProxy ->
                            processImageProxy(imageProxy)
                        }
                    }

                val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageAnalyzer
                )
            } catch (e: Exception) {
                Log.e(TAG, "CameraX binding failed: ${e.message}")
                speak(getString(R.string.eyes_camera_start_failed))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private val geminiNanoEngine by lazy { com.kapamilya.serena.ai.GeminiNanoEngine(this) }

    private val fastSight by lazy { LiveFastSight(this) }
    @Volatile private var gemmaBusy = false
    private var lastGemmaTime = 0L
    private var gemmaFailSpoken = false
    private var gemmaNotInstalledSpoken = false

    /** What Gemma 4 is asked to look for in each camera mode. */
    private fun gemmaPromptFor(mode: String): String {
        // 5.15.6 (Shinji): people are described from what the picture shows: how many, where, their
        // expression, roughly how old and which gender they look (said as an impression), hair, face and
        // clothes. Never who they are, and never ethnicity, religion or health.
        // 5.15.8: people come first (Shinji heard the face's color but not how many or how old), and a short
        // tip on how to move the phone when the picture could be better, in the distance unit from settings.
        val feet = SerenaScreenReaderService.distanceInFeet(this)
        val unitWord = if (feet) "feet or inches" else "centimeters"
        val people = " If any person is visible, START with them: first how many people there are, then for each person: " +
            "roughly how old they look and which gender they appear to be (always as an impression, for example " +
            "'looks like a man in his thirties'; if it can't be told, say so), " +
            "their facial expression (choose the closest of: happy, enjoying themselves, smiling, angry, sad, surprised, afraid, disgusted, " +
            "troubled, neutral; say 'smiling' when happy and enjoying can't be told apart, and say the expression is unclear when it is), " +
            "where they are (left, center, right), their hair, and what they are wearing and doing. If no one is visible, don't talk about people."
        val framing = " Then, only if the picture could be better, add ONE short tip for a blind user on how to move the phone: " +
            "if the main subject is cut off, too close, too far, too dark, blurred or near an edge, say which way to move or turn the phone, " +
            "with a rough distance in $unitWord as an estimate (for example 'move the phone about 30 centimeters back to fit the whole face', " +
            "'turn the phone a little to the left'). Left and right are from the point of view of the person holding the phone. " +
            "If the picture is fine, give no tip."
        val rules = " Never say what colour a traffic light or pedestrian signal shows, and never say it is safe to cross, go or walk on;" +
            " if asked, say that the camera can't tell that reliably and suggest listening for the crossing sound or asking someone nearby." +
            " Say only what can be seen in the picture. Never name or identify anyone, and never guess ethnicity, religion, " +
            "health or disability. Keep it short, most important first. " +
            com.kapamilya.serena.ai.local.LocalAiSettings.answerLanguageInstruction()
        return when (mode) {
            "FACE" -> "Describe the people in front of the camera for a blind person." + people + framing + rules
            "FOOD_EXPIRATION" -> "Identify the food or product in front of the camera, read the expiry or best-before date exactly as printed, and mention allergens if they are visible. Say if the date cannot be read." + rules
            "INDOOR" -> "For a blind person walking indoors, list the obstacles, doors, steps, furniture and people in front of the camera, each with a clock direction such as 12 o'clock or 2 o'clock. Mention anything at foot level first." + rules
            "SURROUNDINGS" -> "A blind person is standing still and wants to know what is around them. Say what is in front, " +
                "to the left and to the right, nearest first, each in a few words with a rough distance (as an estimate). " +
                "Mention steps, edges, poles, doors, vehicles and people when you see them. Never say that a way is clear, open or safe, " +
                "and never tell the user to go, walk on, step or avoid something. If you can't see anything clearly, say that you couldn't " +
                "find anything, never that there is nothing. Left and right are from the point of view of the person holding the phone." + rules
            "FASHION" -> "Describe the clothing or item in front of the camera: colors, pattern, material as it looks, and whether the colors go well together." + rules
            "LIVE" -> livePrompt(SerenaScreenReaderService.commentaryLevel(this), people, framing, rules)
            else -> "Describe what is in front of the camera for a blind person." + people +
                " Then the main other things and where they are (left, center, right), any readable text, and any hazard, in one or two short sentences." + framing + rules
        }
    }

    /** 5.15.14 (Shinji): the user picks how much the live commentary says, everything included. Whatever the
     *  level, it never says a way is clear or safe and never tells the user to go. */
    private fun livePrompt(level: Int, people: String, framing: String, rules: String): String {
        val noGo = " Never say that a way is clear, open or safe, and never tell the user to go, walk on, step or avoid something."
        return when (level) {
            0 -> "Describe only the people in front of the camera for a blind person." +
                people.replace(" If no one is visible, don't talk about people.", "") +
                " If no one is visible, say only that you don't see anyone. Don't describe anything else." + framing + rules
            2 -> "Describe what is in front of the camera for a blind person walking or moving around." + people +
                " Then mention only the things that matter for getting around: things close to the camera, steps, edges, " +
                "poles, doors, vehicles and things in the way, each with where it is (left, center, right) and a rough distance as an estimate. " +
                "Skip decoration and the far background. If you see none of these, don't make any up." + noGo + rules
            3 -> "Describe everything in front of the camera for a blind person." + people +
                " Then every other thing you can see, nearest first, each with where it is (left, center, right) and a rough distance " +
                "as an estimate, then the background and the place, any readable text, and the colors and light if they stand out." +
                noGo + framing + rules
            else -> "Describe what is in front of the camera for a blind person." + people +
                " Then add only ONE short phrase about the background or the place (for example 'a desk behind them' or " +
                "'looks like a kitchen'), and mention a hazard only if it is very close." + noGo + framing + rules
        }
    }
    private val embeddingGemma2 by lazy { com.kapamilya.serena.ai.EmbeddingGemma2Engine.getInstance(this) }
    private val gemma4Engine by lazy { com.kapamilya.serena.ai.Gemma4EdgeEngine.getInstance(this) }

    private fun enrichVisionWithEmbeddingGemma2AndGemma4(
        modeTag: String,
        rawSceneSignature: String,
        baseDescription: String
    ): String {
        return try {
            val matryoshkaVec = embeddingGemma2.embedMultimodalElement(
                text = baseDescription,
                contentDesc = modeTag,
                className = "LiveVisionCamera.$modeTag",
                viewId = rawSceneSignature,
                spatialNormX = 0.5f,
                spatialNormY = 0.5f,
                useFast128D = true
            )
            val normScore = matryoshkaVec.take(8).map { kotlin.math.abs(it) }.average().toFloat()
            embeddingGemma2.memorizeKnowledgeChunk(
                id = "live_vision_${modeTag.lowercase(Locale.ROOT)}",
                category = "vision_$modeTag",
                title = "Kapamilya Serena LiveVision ($modeTag)",
                content = "$baseDescription [EmbeddingGemma2-128D norm=${String.format(Locale.US, "%.2f", normScore)}]"
            )
            // Ensure Gemma 4 natural language synthesizer has context registered
            gemma4Engine.isModelDownloaded()
            baseDescription
        } catch (_: Exception) {
            baseDescription
        }
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun processImageProxy(imageProxy: androidx.camera.core.ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        // 音声ガイドを発声中の場合、前の読み上げを遮らずに最後まで聞かせる！
        if (tts?.isSpeaking == true || SerenaScreenReaderService.instance?.isSpeaking() == true) {
            imageProxy.close()
            return
        }

        val currentTime = System.currentTimeMillis()
        // 落ち着いて聞き取れるスキャン間隔（最低3秒待機）
        if (currentTime - lastSpokenTime < 3000) {
            imageProxy.close()
            return
        }

        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        val imgWidth = image.width
        val imgHeight = image.height

        // 明るさの計算
        val planes = mediaImage.planes
        val brightnessLevel = if (planes.isNotEmpty()) {
            val buffer = planes[0].buffer
            var sum = 0L
            val step = (buffer.remaining() / 200).coerceAtLeast(1)
            var count = 0
            for (i in 0 until buffer.remaining() step step) {
                sum += (buffer.get(i).toInt() and 0xFF)
                count++
            }
            val avg = if (count > 0) sum / count else 128
            when {
                avg >= 150 -> getString(R.string.eyes_brightness_bright)
                avg in 60..149 -> getString(R.string.eyes_brightness_cozy)
                avg in 20..59 -> getString(R.string.eyes_brightness_dim)
                else -> getString(R.string.eyes_brightness_dark)
            }
        } else {
            getString(R.string.eyes_brightness_bright)
        }

        // 5.14.0: the AI camera modes look at the picture with Gemma 4 on the phone.
        val gemmaModes = mode !in setOf("OCR", "WALK_TRANSIT", "SONAR", "BARCODE_DOC")
        if (gemmaModes) {
            if (com.kapamilya.serena.ai.local.GemmaOnDevice.isModelInstalled(this)) {
                if (gemmaBusy || currentTime - lastGemmaTime < 6000L) {
                    // 5.15.59: between Gemma's descriptions, levels 大事なもんだけ and 全部 hear the Guide's fast detector.
                    val level = SerenaScreenReaderService.commentaryLevel(this)
                    if (mode == "LIVE" && fastSight.wantsFrame(level, currentTime) && SerenaScreenReaderService.instance?.isAnySpeaking() != true) {
                        try {
                            val rot = imageProxy.imageInfo.rotationDegrees
                            val b = imageProxy.toBitmap()
                            val up = if (rot != 0) android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height,
                                android.graphics.Matrix().apply { postRotate(rot.toFloat()) }, true).also { if (it !== b) b.recycle() } else b
                            val line = fastSight.look(up, level, currentTime)
                            up.recycle()
                            if (!line.isNullOrBlank()) { runOnUiThread { tvStatus.text = line }; speak(line, TextToSpeech.QUEUE_ADD) }
                        } catch (_: Throwable) {}
                    }
                    imageProxy.close(); return
                }
                val rotation = imageProxy.imageInfo.rotationDegrees
                val bmp = try { imageProxy.toBitmap() } catch (_: Throwable) { null }
                imageProxy.close()
                if (bmp == null) return
                val frame = if (rotation != 0) {
                    val m = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
                    android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { if (it !== bmp) bmp.recycle() }
                } else bmp
                // 5.15.59: facial movements (MediaPipe) also with Gemma, in the person mode.
                val faceMoves = if (mode == "FACE" && com.kapamilya.serena.ai.FaceLandmarkerBridge.wantsFrame(this))
                    try { com.kapamilya.serena.ai.FaceLandmarkerBridge.describe(this, frame) } catch (_: Throwable) { "" } else ""
                gemmaBusy = true
                lastGemmaTime = currentTime
                lifecycleScope.launch {
                    // 5.15.6: Gemma 4 alone (Shinji chose to try it without ML Kit first); one picture at a time,
                    // and the time each one takes goes into the bug report.
                    val t0 = android.os.SystemClock.elapsedRealtime()
                    val answer = com.kapamilya.serena.ai.local.GemmaOnDevice.describeImage(this@LiveVisionActivity, frame, gemmaPromptFor(mode))
                        ?.let { if (faceMoves.isNotEmpty()) "$it $faceMoves" else it }
                    lastDescribeMs = android.os.SystemClock.elapsedRealtime() - t0
                    frame.recycle()
                    gemmaBusy = false
                    if (!answer.isNullOrBlank() && answer != lastSpokenText) {
                        gemmaFailSpoken = false
                        lastSpokenText = answer
                        lastSpokenTime = System.currentTimeMillis()
                        tvStatus.text = answer
                        speak(answer, TextToSpeech.QUEUE_ADD)
                    } else if (answer == null && !gemmaFailSpoken) {
                        // 5.15.4: say once that the AI could not answer, and why, instead of staying silent.
                        gemmaFailSpoken = true
                        val msg = com.kapamilya.serena.ai.local.GemmaOnDevice.failureMessage(this@LiveVisionActivity)
                        tvStatus.text = msg
                        speak(msg, TextToSpeech.QUEUE_ADD)
                    }
                }
                return
            } else if (!gemmaNotInstalledSpoken) {
                gemmaNotInstalledSpoken = true
                speak(getString(R.string.lai_not_installed, com.kapamilya.serena.ai.local.GemmaOnDevice.selectedModelName(this)), TextToSpeech.QUEUE_ADD)
            }
        }

        when (mode) {
            "OCR" -> {
                textRecognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val text = OcrCameraHelper.formatVisionTextInReadingOrder(visionText).replace("\n", " ")
                        if (text.isNotEmpty() && text != lastSpokenText) {
                            val spoken = enrichVisionWithEmbeddingGemma2AndGemma4(
                                "OCR",
                                "ocr_${text.hashCode()}",
                                getString(R.string.eyes_text_detected_fmt, text)
                            )
                            lastSpokenText = text
                            lastSpokenTime = currentTime
                            runOnUiThread {
                                tvStatus.text = "📝 $spoken"
                            }
                            speak(spoken, TextToSpeech.QUEUE_FLUSH)
                        }
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }
            "FACE" -> {
                // 5.15.46: facial movements from MediaPipe (every 1.5 s at most, if on and the model is there).
                val moves = if (!com.kapamilya.serena.ai.FaceLandmarkerBridge.wantsFrame(this)) "" else try {
                    val bmp = imageProxy.toBitmap()
                    val rot = imageProxy.imageInfo.rotationDegrees
                    val upright = if (rot != 0) android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height,
                        android.graphics.Matrix().apply { postRotate(rot.toFloat()) }, true).also { if (it !== bmp) bmp.recycle() } else bmp
                    com.kapamilya.serena.ai.FaceLandmarkerBridge.describe(this, upright).also { upright.recycle() }
                } catch (_: Throwable) { "" }
                faceDetector.process(image)
                    .addOnSuccessListener { faces ->
                        if (faces.isNotEmpty()) {
                            val face = faces[0]
                            val centerXRatio = face.boundingBox.centerX().toFloat() / imgWidth
                            val dirStr = when {
                                centerXRatio < 0.25f -> getString(R.string.dir_left)
                                centerXRatio in 0.25f..0.40f -> getString(R.string.dir_front_left)
                                centerXRatio in 0.40f..0.60f -> getString(R.string.dir_front)
                                centerXRatio in 0.60f..0.75f -> getString(R.string.dir_front_right)
                                else -> getString(R.string.dir_right)
                            }
                            val attrs = com.kapamilya.serena.ai.AiVisionFeatureHelper.analyzePersonAttributes(
                                face = face,
                                imageWidth = imgWidth,
                                imageHeight = imgHeight,
                                mediaImage = mediaImage,
                                bitmap = null,
                                context = this
                            )
                            val rawDesc = getString(R.string.eyes_person_desc_fmt, dirStr, attrs.estimatedDistanceMeters, attrs.clothingDescription, attrs.genderAndAge, attrs.emotion.fullDescription) +
                                (if (moves.isNotEmpty()) " $moves" else "")
                            val desc = enrichVisionWithEmbeddingGemma2AndGemma4("FACE", "${dirStr}_${attrs.genderAndAge}", rawDesc)
                            if (desc != lastSpokenText || currentTime - lastSpokenTime > 4000) {
                                lastSpokenText = desc
                                lastSpokenTime = currentTime
                                runOnUiThread {
                                    tvStatus.text = "👤 $desc"
                                }
                                speak(desc, TextToSpeech.QUEUE_FLUSH)
                            }
                        }
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }
            "FOOD_EXPIRATION" -> {
                textRecognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        val rawText = OcrCameraHelper.formatVisionTextInReadingOrder(visionText)
                        if (rawText.isNotEmpty()) {
                            val foodResult = FoodAndExpirationScannerHelper.analyzeFoodItem(rawText, this)
                            val expirationResult = FoodAndExpirationScannerHelper.extractExpirationDate(rawText, this)

                            val rawAnnouncement = when {
                                foodResult != null && foodResult.expiration != null -> {
                                    getString(R.string.food_detected_with_expiry_fmt, foodResult.category, foodResult.estimatedItemName, foodResult.expiration.spokenMessage)
                                }
                                foodResult != null -> {
                                    getString(R.string.food_detected_fmt, foodResult.category, foodResult.estimatedItemName)
                                }
                                expirationResult != null -> {
                                    expirationResult.spokenMessage
                                }
                                else -> {
                                    val topText = visionText.textBlocks.firstOrNull()?.text?.trim() ?: ""
                                    if (topText.isNotEmpty()) getString(R.string.eyes_text_detected_fmt, topText) else ""
                                }
                            }
                            val announcement = if (rawAnnouncement.isNotEmpty()) {
                                enrichVisionWithEmbeddingGemma2AndGemma4("FOOD_EXPIRATION", "food_${rawText.hashCode()}", rawAnnouncement)
                            } else ""

                            if (announcement.isNotEmpty() && (announcement != lastSpokenText || currentTime - lastSpokenTime > 4000)) {
                                lastSpokenText = announcement
                                lastSpokenTime = currentTime
                                runOnUiThread {
                                    tvStatus.text = "🥫 $announcement"
                                }
                                speak(announcement, TextToSpeech.QUEUE_FLUSH)
                            }
                        }
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }
            "WALK_TRANSIT" -> {
                val bitmap = try {
                    imageProxy.toBitmap()
                } catch (e: Exception) {
                    null
                }
                val walkState = try {
                    WalkAndTransitVisionHelper.analyzeWalkingScene(
                        bitmap = bitmap,
                        imageWidth = imgWidth,
                        imageHeight = imgHeight,
                        context = this
                    )
                } finally {
                    try { bitmap?.recycle() } catch (_: Exception) {}
                }

                faceDetector.process(image)
                    .addOnSuccessListener { faces ->
                        val faceRects = faces.map { it.boundingBox }
                        val pedGuide = WalkAndTransitVisionHelper.calculatePedestrianGuideFromFaces(
                            faceRects = faceRects,
                            imageWidth = imgWidth,
                            imageHeight = imgHeight,
                            context = this
                        )

                        val parts = mutableListOf<String>()
                        if (walkState.trafficLightMessage != null) {
                            parts.add(walkState.trafficLightMessage)
                        }
                        if (pedGuide != null && pedGuide.isVeryClose) {
                            parts.add(pedGuide.message)
                        }
                        if (walkState.brailleBlockMessage != null) {
                            parts.add(walkState.brailleBlockMessage)
                        }
                        if (pedGuide != null && !pedGuide.isVeryClose) {
                            parts.add(pedGuide.message)
                        }

                        if (parts.isNotEmpty()) {
                            val rawAnnouncement = parts.joinToString(" ")
                            val announcement = enrichVisionWithEmbeddingGemma2AndGemma4(
                                "WALK_TRANSIT",
                                "${walkState.trafficLight}_${walkState.brailleBlockDirection}",
                                rawAnnouncement
                            )
                            if (announcement != lastSpokenText || currentTime - lastSpokenTime > 3500) {
                                lastSpokenText = announcement
                                lastSpokenTime = currentTime
                                runOnUiThread {
                                    tvStatus.text = "🚦 $announcement"
                                }
                                speak(announcement, TextToSpeech.QUEUE_FLUSH)
                            }
                        }
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "Walk transit pedestrian detection error: ${e.message}")
                        val parts = mutableListOf<String>()
                        if (walkState.trafficLightMessage != null) {
                            parts.add(walkState.trafficLightMessage)
                        }
                        if (walkState.brailleBlockMessage != null) {
                            parts.add(walkState.brailleBlockMessage)
                        }
                        if (parts.isNotEmpty()) {
                            val rawAnnouncement = parts.joinToString(" ")
                            val announcement = enrichVisionWithEmbeddingGemma2AndGemma4(
                                "WALK_TRANSIT",
                                "${walkState.trafficLight}_${walkState.brailleBlockDirection}",
                                rawAnnouncement
                            )
                            if (announcement != lastSpokenText || currentTime - lastSpokenTime > 3500) {
                                lastSpokenText = announcement
                                lastSpokenTime = currentTime
                                runOnUiThread {
                                    tvStatus.text = "🚦 $announcement"
                                }
                                speak(announcement, TextToSpeech.QUEUE_FLUSH)
                            }
                        }
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }
            "BARCODE_DOC" -> {
                barcodeScanner.process(image)
                    .addOnSuccessListener { barcodes ->
                        if (barcodes.isNotEmpty()) {
                            val bc = barcodes[0]
                            val rawValue = bc.rawValue ?: ""
                            val formatName = when (bc.format) {
                                Barcode.FORMAT_QR_CODE -> getString(R.string.sel_qr_code)
                                Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E -> getString(R.string.sel_product_barcode)
                                else -> getString(R.string.sel_barcode)
                            }
                            val rawMsg = com.kapamilya.serena.translation.SerenaLocalizationBridge.select(
                                ja = "📌 $formatName を検出: $rawValue",
                                en = "📌 $formatName detected: $rawValue",
                                tl = "📌 Na-detect ang $formatName: $rawValue",
                                es = "📌 $formatName detectado: $rawValue",
                                nl = "📌 $formatName gedetecteerd: $rawValue"
                            )
                            val msg = enrichVisionWithEmbeddingGemma2AndGemma4("BARCODE_DOC", "bc_$rawValue", rawMsg)
                            if (msg != lastSpokenText || currentTime - lastSpokenTime > 4000) {
                                lastSpokenText = msg
                                lastSpokenTime = currentTime
                                runOnUiThread {
                                    tvStatus.text = msg
                                }
                                speak(msg, TextToSpeech.QUEUE_FLUSH)
                            }
                            imageProxy.close()
                        } else {
                            // バーコードがない場合は書類・レシートOCR解析
                            textRecognizer.process(image)
                                .addOnSuccessListener { visionText ->
                                    val rawText = OcrCameraHelper.formatVisionTextInReadingOrder(visionText)
                                    if (rawText.isNotEmpty()) {
                                        val docSummary = FoodAndExpirationScannerHelper.summarizeDocument(rawText, this)
                                        val msg = enrichVisionWithEmbeddingGemma2AndGemma4(
                                            "BARCODE_DOC",
                                            "doc_${docSummary.docType}",
                                            docSummary.summarySpokenText
                                        )
                                        if (msg != lastSpokenText || currentTime - lastSpokenTime > 4000) {
                                            lastSpokenText = msg
                                            lastSpokenTime = currentTime
                                            runOnUiThread {
                                                tvStatus.text = "📄 $msg"
                                            }
                                            speak(msg, TextToSpeech.QUEUE_FLUSH)
                                        }
                                    }
                                }
                                .addOnCompleteListener {
                                    imageProxy.close()
                                }
                        }
                    }
                    .addOnFailureListener {
                        imageProxy.close()
                    }
            }
            "INDOOR" -> {
                val indoorHelper = IndoorNavigationHelper(this)
                val straightGazeStr = getString(R.string.face_gaze_straight)

                faceDetector.process(image)
                    .addOnSuccessListener { faces ->
                        val peopleList = faces.map { face ->
                            val box = face.boundingBox
                            val (dir, dist) = indoorHelper.calculateDirectionAndDistance(
                                centerX = box.centerX().toFloat() / imgWidth.coerceAtLeast(1),
                                centerY = box.centerY().toFloat() / imgHeight.coerceAtLeast(1),
                                boxWidth = box.width().toFloat() / imgWidth.coerceAtLeast(1),
                                boxHeight = box.height().toFloat() / imgHeight.coerceAtLeast(1)
                            )
                            val attrs = com.kapamilya.serena.ai.AiVisionFeatureHelper.analyzePersonAttributes(
                                face = face,
                                imageWidth = imgWidth,
                                imageHeight = imgHeight,
                                mediaImage = mediaImage,
                                bitmap = null,
                                context = this
                            )
                            IndoorNavigationHelper.PersonState(
                                direction = dir,
                                distanceMeter = -1f, // the camera cannot measure distance; do not state one
                                genderAndAge = attrs.genderAndAge,
                                clothingColor = attrs.clothingDescription,
                                expression = "${attrs.emotion.category} (${attrs.emotion.emotionalVibe})",
                                isLookingAtCamera = attrs.emotion.gazeAndHeadPose == straightGazeStr || attrs.emotion.gazeAndHeadPose.contains("こちらを見ています"),
                                poseDescription = attrs.emotion.gazeAndHeadPose
                            )
                        }

                        textRecognizer.process(image)
                            .addOnSuccessListener { visionText ->
                                val detectedTexts = visionText.textBlocks.mapNotNull { it.text.trim().takeIf { t -> t.isNotEmpty() } }
                                val indoorObjects = detectedTexts.take(2).mapIndexed { idx, label ->
                                    val translated = indoorHelper.translateIndoorLabel(label)
                                    val dir = if (idx == 0) IndoorNavigationHelper.Direction.FRONT else IndoorNavigationHelper.Direction.FRONT_RIGHT
                                    IndoorNavigationHelper.IndoorObject(
                                        name = translated,
                                        direction = dir,
                                        distanceMeter = -1f // was an invented 1.5 m / 2.3 m; no distance without a real measurement
                                    )
                                }

                                val rawAnnouncement = if (peopleList.isEmpty() && indoorObjects.isEmpty()) {
                                    getString(R.string.eyes_front_clear_checking, brightnessLevel)
                                } else {
                                    indoorHelper.buildIndoorAnnouncement(
                                        roomName = "",
                                        objects = indoorObjects,
                                        people = peopleList,
                                        isPathClear = true
                                    )
                                }
                                val announcement = enrichVisionWithEmbeddingGemma2AndGemma4(
                                    "INDOOR",
                                    "indoor_p${peopleList.size}_o${indoorObjects.size}",
                                    rawAnnouncement
                                )

                                if (announcement.isNotEmpty() && (announcement != lastSpokenText || currentTime - lastSpokenTime > 5000)) {
                                    lastSpokenText = announcement
                                    lastSpokenTime = currentTime
                                    val indoorPrefix = getString(R.string.sel_indoor_live)
                                    runOnUiThread {
                                        tvStatus.text = "$indoorPrefix $announcement"
                                    }
                                    speak(announcement, TextToSpeech.QUEUE_FLUSH)
                                }
                            }
                            .addOnCompleteListener {
                                imageProxy.close()
                            }
                    }
                    .addOnFailureListener {
                        imageProxy.close()
                    }
            }
            "FASHION" -> {
                var bitmap: android.graphics.Bitmap? = null
                try {
                    bitmap = imageProxy.toBitmap()
                    val centerX = imgWidth / 2
                    val centerY = imgHeight / 2
                    val sampleRadius = (imgWidth * 0.15f).toInt().coerceAtLeast(10)

                    var totalR = 0L
                    var totalG = 0L
                    var totalB = 0L
                    var count = 0

                    val step = (sampleRadius / 4).coerceAtLeast(1)
                    for (y in (centerY - sampleRadius).coerceAtLeast(0) until (centerY + sampleRadius).coerceAtMost(imgHeight - 1) step step) {
                        for (x in (centerX - sampleRadius).coerceAtLeast(0) until (centerX + sampleRadius).coerceAtMost(imgWidth - 1) step step) {
                            val pixel = bitmap.getPixel(x, y)
                            totalR += android.graphics.Color.red(pixel)
                            totalG += android.graphics.Color.green(pixel)
                            totalB += android.graphics.Color.blue(pixel)
                            count++
                        }
                    }

                    if (count > 0) {
                        val avgR = (totalR / count).toInt()
                        val avgG = (totalG / count).toInt()
                        val avgB = (totalB / count).toInt()

                        val mood = com.kapamilya.serena.ai.FashionMoodHelper.describeColorFromRgb(avgR, avgG, avgB)
                        val spokenFashion = enrichVisionWithEmbeddingGemma2AndGemma4(
                            "FASHION",
                            "rgb_${avgR}_${avgG}_${avgB}",
                            mood.fullSpokenDescription
                        )
                        val announcement = "👗 $spokenFashion"

                        if (announcement != lastSpokenText || currentTime - lastSpokenTime > 3500) {
                            lastSpokenText = announcement
                            lastSpokenTime = currentTime
                            runOnUiThread {
                                tvStatus.text = announcement
                            }
                            speak(spokenFashion, TextToSpeech.QUEUE_FLUSH)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Fashion analysis error: ${e.message}")
                } finally {
                    try { bitmap?.recycle() } catch (_: Exception) {}
                    imageProxy.close()
                }
            }
            "SONAR" -> {
                objectDetector.process(image)
                    .addOnSuccessListener { detectedObjects ->
                        if (detectedObjects.isNotEmpty()) {
                            val primary = detectedObjects.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                            if (primary != null) {
                                val box = primary.boundingBox
                                val rectF = RectF(
                                    box.left.toFloat() / imgWidth.coerceAtLeast(1),
                                    box.top.toFloat() / imgHeight.coerceAtLeast(1),
                                    box.right.toFloat() / imgWidth.coerceAtLeast(1),
                                    box.bottom.toFloat() / imgHeight.coerceAtLeast(1)
                                )
                                val label = primary.labels.firstOrNull()?.text ?: getString(R.string.sonar_target_obstacle)
                                val areaRatio = (rectF.width() * rectF.height()).coerceIn(0.01f, 1.0f)
                                val dist = ((1.0f - kotlin.math.sqrt(areaRatio)) * 3.0f + 0.3f).coerceIn(0.3f, 3.5f)

                                val sonarRes = spatialSonarEngine.processDetectedTarget(rectF, label, dist)
                                val announcement = enrichVisionWithEmbeddingGemma2AndGemma4(
                                    "SONAR",
                                    "sonar_${sonarRes.type}_${sonarRes.directionText}",
                                    sonarRes.guideMessage
                                )

                                if (announcement != lastSpokenText || currentTime - lastSpokenTime > 3000) {
                                    lastSpokenText = announcement
                                    lastSpokenTime = currentTime
                                    runOnUiThread {
                                        tvStatus.text = "🦇 $announcement"
                                    }
                                    speak(announcement, TextToSpeech.QUEUE_FLUSH)
                                }
                            }
                        } else {
                            if (currentTime - lastSpokenTime > 4000) {
                                lastSpokenTime = currentTime
                                val clearMsg = getString(R.string.eyes_front_clear)
                                runOnUiThread {
                                    tvStatus.text = "🦇 $clearMsg"
                                }
                                speak(clearMsg, TextToSpeech.QUEUE_FLUSH)
                            }
                        }
                    }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }
            else -> {
                // LIVE リアルタイムAI環境実況モード (EmbeddingGemma 2 + Gemma 4 + Gemini Nano + ML Kit Vision)
                val straightGazeStr = getString(R.string.face_gaze_straight)
                val defaultBottomsStr = getString(R.string.sel_bottoms)
                faceDetector.process(image)
                    .addOnSuccessListener { faces ->
                        val persons = faces.map { face ->
                            val box = face.boundingBox
                            val centerX = box.centerX().toFloat() / imgWidth.coerceAtLeast(1)
                            val pos = when {
                                centerX < 0.25f -> getString(R.string.dir_left)
                                centerX in 0.25f..0.40f -> getString(R.string.dir_front_left)
                                centerX in 0.40f..0.60f -> getString(R.string.dir_front)
                                centerX in 0.60f..0.75f -> getString(R.string.dir_front_right)
                                else -> getString(R.string.dir_right)
                            }
                            val attrs = com.kapamilya.serena.ai.AiVisionFeatureHelper.analyzePersonAttributes(
                                face = face,
                                imageWidth = imgWidth,
                                imageHeight = imgHeight,
                                mediaImage = mediaImage,
                                bitmap = null,
                                context = this
                            )

                            com.kapamilya.serena.ai.GeminiNanoEngine.PersonAnalysisDetail(
                                position = pos,
                                distanceMeters = attrs.estimatedDistanceMeters,
                                genderAndAge = attrs.genderAndAge,
                                clothingColor = attrs.clothingDescription,
                                pantsColor = defaultBottomsStr,
                                expression = attrs.emotion.category,
                                emotionalMeaning = attrs.emotion.emotionalVibe,
                                gazeAndPose = attrs.emotion.gazeAndHeadPose,
                                isLookingAtCamera = attrs.emotion.gazeAndHeadPose == straightGazeStr || attrs.emotion.gazeAndHeadPose.contains("こちらを見ています")
                            )
                        }

                        objectDetector.process(image)
                            .addOnSuccessListener { detectedObjects ->
                                val objectDetails = detectedObjects.mapNotNull { obj ->
                                    val box = obj.boundingBox
                                    val centerX = box.centerX().toFloat() / imgWidth.coerceAtLeast(1)
                                    val pos = when {
                                        centerX < 0.25f -> getString(R.string.dir_left)
                                        centerX in 0.25f..0.40f -> getString(R.string.dir_front_left)
                                        centerX in 0.40f..0.60f -> getString(R.string.dir_front)
                                        centerX in 0.60f..0.75f -> getString(R.string.dir_front_right)
                                        else -> getString(R.string.dir_right)
                                    }
                                    val widthRatio = box.width().toFloat() / imgWidth.coerceAtLeast(1)
                                    val dist = when {
                                        widthRatio > 0.45f -> getString(R.string.face_distance_close_60cm)
                                        widthRatio > 0.25f -> getString(R.string.face_distance_1m_short)
                                        widthRatio > 0.12f -> getString(R.string.face_distance_1_5m)
                                        else -> getString(R.string.face_distance_2_5m)
                                    }
                                    val labelText = obj.labels.firstOrNull()?.text ?: ""
                                    val name = translateObjectLabel(labelText)
                                    if (name.isNotEmpty()) {
                                        com.kapamilya.serena.translation.SerenaLocalizationBridge.select(
                                            ja = "${pos} ${dist}に${name}",
                                            en = "$name at $pos ($dist)",
                                            tl = "$name sa $pos ($dist)",
                                            es = "$name en $pos ($dist)",
                                            nl = "$name op $pos ($dist)"
                                        )
                                    } else null
                                }

                                textRecognizer.process(image)
                                    .addOnSuccessListener { visionText ->
                                        val recognizedTexts = visionText.textBlocks.mapNotNull { it.text.trim().takeIf { t -> t.isNotEmpty() } }
                                        val sceneSummary = geminiNanoEngine.describeSceneComprehensive(
                                            lightingLevel = brightnessLevel,
                                            persons = persons,
                                            objects = objectDetails,
                                            texts = recognizedTexts
                                        )

                                        val rawFinalAnnouncement = if (sceneSummary.isNotEmpty()) {
                                            sceneSummary
                                        } else if (persons.isNotEmpty()) {
                                            val p = persons[0]
                                            getString(
                                                R.string.eyes_person_desc_fmt,
                                                p.position,
                                                p.distanceMeters,
                                                p.clothingColor,
                                                p.genderAndAge,
                                                "${p.gazeAndPose}. ${p.expression} (${p.emotionalMeaning})"
                                            )
                                        } else if (objectDetails.isNotEmpty()) {
                                            getString(R.string.eyes_surrounding_objects_fmt, objectDetails.take(2).joinToString(getString(R.string.status_separator)))
                                        } else if (recognizedTexts.isNotEmpty()) {
                                            getString(R.string.eyes_text_detected_fmt, recognizedTexts.take(2).joinToString(getString(R.string.status_separator)))
                                        } else {
                                            getString(R.string.eyes_front_clear_checking, brightnessLevel)
                                        }

                                        val finalAnnouncement = enrichVisionWithEmbeddingGemma2AndGemma4(
                                            "LIVE",
                                            "live_p${persons.size}_o${objectDetails.size}_t${recognizedTexts.size}",
                                            rawFinalAnnouncement
                                        )

                                        if (finalAnnouncement.isNotEmpty() && (finalAnnouncement != lastSpokenText || currentTime - lastSpokenTime > 3500)) {
                                            lastSpokenText = finalAnnouncement
                                            lastSpokenTime = currentTime
                                            val livePrefix = getString(R.string.sel_live_narration)
                                            runOnUiThread {
                                                tvStatus.text = "$livePrefix $finalAnnouncement"
                                            }
                                            speak(finalAnnouncement, TextToSpeech.QUEUE_FLUSH)
                                        }
                                    }
                                    .addOnCompleteListener {
                                        imageProxy.close()
                                    }
                            }
                            .addOnFailureListener {
                                imageProxy.close()
                            }
                    }
                    .addOnFailureListener {
                        imageProxy.close()
                    }
            }
        }
    }

    private fun translateObjectLabel(label: String): String {
        val lower = label.lowercase()
        return when {
            lower.contains("food") -> getString(R.string.eyes_obj_food)
            lower.contains("beverage") || lower.contains("drink") || lower.contains("bottle") -> getString(R.string.eyes_obj_drink)
            lower.contains("cup") || lower.contains("mug") -> getString(R.string.eyes_obj_cup)
            lower.contains("home good") || lower.contains("furniture") -> getString(R.string.eyes_obj_furniture)
            lower.contains("chair") || lower.contains("seat") -> getString(R.string.eyes_obj_chair)
            lower.contains("table") || lower.contains("desk") -> getString(R.string.eyes_obj_table)
            lower.contains("couch") || lower.contains("sofa") -> getString(R.string.eyes_obj_sofa)
            lower.contains("door") -> getString(R.string.eyes_obj_door)
            lower.contains("plant") || lower.contains("flower") -> getString(R.string.eyes_obj_plant)
            lower.contains("electronic") || lower.contains("gadget") -> getString(R.string.eyes_obj_electronics)
            lower.contains("laptop") || lower.contains("computer") -> getString(R.string.eyes_obj_laptop)
            lower.contains("phone") || lower.contains("mobile") -> getString(R.string.eyes_obj_phone)
            lower.contains("book") || lower.contains("magazine") -> getString(R.string.eyes_obj_book)
            lower.contains("bag") || lower.contains("backpack") -> getString(R.string.eyes_obj_bag)
            lower.contains("shoe") || lower.contains("footwear") -> getString(R.string.eyes_obj_shoe)
            lower.contains("clock") || lower.contains("watch") -> getString(R.string.eyes_obj_clock)
            lower.contains("glasses") -> getString(R.string.eyes_obj_glasses)
            lower.contains("key") -> getString(R.string.eyes_obj_key)
            lower.contains("pen") || lower.contains("pencil") -> getString(R.string.eyes_obj_pen)
            lower.isNotEmpty() -> label
            else -> getString(R.string.eyes_obj_item)
        }
    }

    override fun onDestroy() {
        if (liveCommentaryRef?.get() === this) liveCommentaryRef = null
        try {
            val endMsg = when (mode) {
                "OCR" -> getString(R.string.eyes_end_ocr)
                "FACE" -> getString(R.string.eyes_end_face)
                "INDOOR" -> getString(R.string.eyes_end_indoor)
                "FOOD_EXPIRATION" -> getString(R.string.eyes_end_food)
                "WALK_TRANSIT" -> getString(R.string.eyes_end_walk)
                "BARCODE_DOC" -> getString(R.string.eyes_end_barcode_doc)
                else -> getString(R.string.eyes_end_live)
            }
            SerenaScreenReaderService.instance?.speak("🌸 $endMsg", TextToSpeech.QUEUE_FLUSH)
        } catch (_: Exception) {}

        super.onDestroy()
        try {
            tts?.stop()
            tts?.shutdown()
            tts = null
        } catch (_: Exception) {}
        cameraExecutor.shutdown()
        textRecognizer.close()
        barcodeScanner.close()
        faceDetector.close()
        try { fastSight.close() } catch (_: Throwable) {}
        objectDetector.close()
    }
}
