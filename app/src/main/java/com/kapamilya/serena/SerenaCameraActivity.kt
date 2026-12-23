/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 * Licensed under the Apache License, Version 2.0
 */

package com.kapamilya.serena

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.speech.tts.TextToSpeech
import android.util.Log
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.kapamilya.serena.speech.KapamilyaPiperSynthesizer
import com.kapamilya.serena.speech.KapamilyaTtsDispatcher
import java.io.File
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.kapamilya.serena.ai.local.GemmaOnDevice
import com.kapamilya.serena.ai.local.LocalAiSettings
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Kapamilya Serena Camera
 *
 * 写真を撮り、その場でオンデバイス ML Kit 解析（日本語・ラテン文字 OCR、
 * 画像ラベル／物体検出、顔検出＝人数・笑顔・目の開閉、バーコード）を実行し、
 * 結果を Serena の既存 TTS 経路で読み上げ、画面にも表示するカメラ画面。
 * リアルタイム実況の LiveVisionActivity とは別に、「撮って、説明してもらう」
 * ことに特化した追加機能として実装する。
 */
class SerenaCameraActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "SerenaCameraActivity"
        private const val REQUEST_CODE_PERMISSIONS = 202
    }

    private lateinit var viewFinder: PreviewView
    private lateinit var tvStatus: TextView
    private lateinit var btnCapture: Button
    private lateinit var btnDescribe: Button
    private lateinit var btnClose: Button

    private var imageCapture: ImageCapture? = null
    private var lastPhotoFile: File? = null

    private lateinit var cameraExecutor: ExecutorService
    private val speechExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private val japaneseTextRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }
    private val latinTextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val imageLabeler by lazy {
        ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
    }
    private val objectDetector by lazy {
        ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .enableMultipleObjects()
                .enableClassification()
                .build()
        )
    }
    private val faceDetector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .build()
        )
    }
    private val barcodeScanner by lazy { BarcodeScanning.getClient() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_serena_camera)

        viewFinder = findViewById(R.id.viewFinder)
        tvStatus = findViewById(R.id.tvStatus)
        btnCapture = findViewById(R.id.btnCapture)
        btnDescribe = findViewById(R.id.btnDescribe)
        btnClose = findViewById(R.id.btnClose)

        cameraExecutor = Executors.newSingleThreadExecutor()

        btnCapture.setOnClickListener { takePhoto() }
        btnDescribe.setOnClickListener { describeLatest() }
        btnClose.setOnClickListener { finish() }

        tvStatus.text = getString(R.string.camera_status_ready)
        speak(getString(R.string.camera_start_announce))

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

    /**
     * Serena の既存 TTS 経路で読み上げる。
     * スクリーンリーダーサービス稼働中はサービス側の発声（内部で
     * KapamilyaTtsDispatcher 経由のエンジン選択を使う）に一本化し、
     * 非稼働時は KapamilyaTtsDispatcher で PCM を合成して再生する。
     */
    private fun speak(text: String) {
        if (text.isBlank()) return
        Log.i(TAG, "SerenaCamera speak: $text")
        val service = SerenaScreenReaderService.instance
        if (service != null) {
            try {
                service.speak(text, TextToSpeech.QUEUE_FLUSH)
                return
            } catch (e: Exception) {
                Log.e(TAG, "Service speech failed: ${e.message}")
            }
        }
        speechExecutor.execute {
            try {
                val result = KapamilyaTtsDispatcher.synthesize(this, text, "ja")
                if (result != null && result.pcm.isNotEmpty()) {
                    KapamilyaPiperSynthesizer.playPcm16(result.pcm, result.sampleRate)
                } else {
                    Log.w(TAG, "Dispatcher returned no PCM for: $text")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Dispatcher speech failed: ${e.message}")
            }
        }
    }

    private fun showStatus(text: String) {
        runOnUiThread {
            tvStatus.text = text
            tvStatus.contentDescription = text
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
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageCapture)
                showStatus(getString(R.string.camera_status_ready))
            } catch (e: Exception) {
                Log.e(TAG, "CameraX binding failed: ${e.message}")
                speak(getString(R.string.eyes_camera_start_failed))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        val capture = imageCapture
        if (capture == null) {
            speak(getString(R.string.eyes_camera_start_failed))
            return
        }
        val dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: cacheDir
        val file = File(dir, "serena_camera_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        showStatus(getString(R.string.camera_status_capturing))
        capture.takePicture(
            options,
            cameraExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    lastPhotoFile = file
                    analyzePhoto(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed: ${exception.message}")
                    showStatus(getString(R.string.camera_capture_failed))
                    speak(getString(R.string.camera_capture_failed))
                }
            }
        )
    }

    private fun describeLatest() {
        val file = lastPhotoFile
        if (file != null && file.exists()) {
            analyzePhoto(file)
        } else {
            speak(getString(R.string.camera_no_photo_yet))
            takePhoto()
        }
    }

    private fun analyzePhoto(file: File) {
        // 5.14.0: with Gemma 4 on the phone, the photo is really looked at by AI.
        if (GemmaOnDevice.isModelInstalled(this)) {
            showStatus(getString(R.string.camera_analyzing))
            speak(getString(R.string.camera_analyzing))
            lifecycleScope.launch {
                val bmp = try { android.graphics.BitmapFactory.decodeFile(file.absolutePath) } catch (_: Throwable) { null }
                val answer = if (bmp != null) GemmaOnDevice.describeImage(
                    this@SerenaCameraActivity, bmp,
                    "Describe this photo for a blind person: the main subject, where things are, colors, and any readable text or barcode numbers, in three or four short sentences. " +
                        "Do not guess anyone's gender, age, ethnicity or identity. " + LocalAiSettings.answerLanguageInstruction()
                ) else null
                bmp?.recycle()
                if (!answer.isNullOrBlank()) {
                    showStatus(answer); speak(answer)
                } else analyzePhotoWithMlKit(file)
            }
            return
        }
        analyzePhotoWithMlKit(file)
    }

    private fun analyzePhotoWithMlKit(file: File) {
        val image = try {
            InputImage.fromFilePath(this, Uri.fromFile(file))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load photo: ${e.message}")
            showStatus(getString(R.string.camera_capture_failed))
            speak(getString(R.string.camera_capture_failed))
            return
        }
        showStatus(getString(R.string.camera_analyzing))
        speak(getString(R.string.camera_analyzing))

        val textJaTask = japaneseTextRecognizer.process(image)
        val textLatinTask = latinTextRecognizer.process(image)
        val labelsTask = imageLabeler.process(image)
        val objectsTask = objectDetector.process(image)
        val facesTask = faceDetector.process(image)
        val barcodesTask = barcodeScanner.process(image)

        val all: List<Task<*>> = listOf(
            textJaTask, textLatinTask, labelsTask, objectsTask, facesTask, barcodesTask
        )
        Tasks.whenAllComplete(all).addOnCompleteListener(ContextCompat.getMainExecutor(this)) {
            val summary = buildSummary(
                barcodeText = if (barcodesTask.isSuccessful) {
                    barcodesTask.result?.firstOrNull()?.rawValue
                        ?: barcodesTask.result?.firstOrNull()?.displayValue
                } else null,
                japaneseText = if (textJaTask.isSuccessful) textJaTask.result?.text else null,
                latinText = if (textLatinTask.isSuccessful) textLatinTask.result?.text else null,
                labels = if (labelsTask.isSuccessful) {
                    labelsTask.result
                        ?.filter { it.confidence >= 0.55f }
                        ?.sortedByDescending { it.confidence }
                        ?.take(3)
                        ?.map { it.text }
                        ?: emptyList()
                } else emptyList(),
                objects = if (objectsTask.isSuccessful) {
                    objectsTask.result?.mapNotNull { obj ->
                        obj.labels.maxByOrNull { it.confidence }?.text
                    }?.distinct()?.take(4) ?: emptyList()
                } else emptyList(),
                faces = if (facesTask.isSuccessful) facesTask.result ?: emptyList() else emptyList()
            )
            showStatus(summary)
            speak(summary)
        }
    }

    private fun buildSummary(
        barcodeText: String?,
        japaneseText: String?,
        latinText: String?,
        labels: List<String>,
        objects: List<String>,
        faces: List<com.google.mlkit.vision.face.Face>
    ): String {
        val parts = mutableListOf<String>()

        if (!barcodeText.isNullOrBlank()) {
            parts.add(getString(R.string.camera_result_barcode_fmt, barcodeText))
        }

        val mergedText = mergeRecognizedText(japaneseText, latinText)
        if (mergedText.isNotEmpty()) {
            parts.add(getString(R.string.camera_result_text_fmt, mergedText))
        }

        val things = (labels + objects).distinct()
        if (things.isNotEmpty()) {
            val named = things.joinToString(getString(R.string.status_separator)) { translateObjectLabel(it) }
            parts.add(getString(R.string.camera_result_labels_fmt, named))
        }

        if (faces.isNotEmpty()) {
            parts.add(getString(R.string.camera_result_faces_fmt, faces.size))
            faces.take(3).forEachIndexed { index, face ->
                val traits = mutableListOf<String>()
                val smile = face.smilingProbability
                if (smile != null) {
                    when {
                        smile >= 0.7f -> traits.add(getString(R.string.camera_result_face_smiling))
                        smile >= 0.4f -> traits.add(getString(R.string.camera_result_face_smiling_maybe))
                    }
                }
                val leftEye = face.leftEyeOpenProbability
                val rightEye = face.rightEyeOpenProbability
                if (leftEye != null && rightEye != null) {
                    val avg = (leftEye + rightEye) / 2f
                    when {
                        avg >= 0.7f -> traits.add(getString(R.string.camera_result_face_eyes_open))
                        avg <= 0.3f -> traits.add(getString(R.string.camera_result_face_eyes_closed))
                    }
                }
                if (traits.isNotEmpty()) {
                    parts.add(
                        getString(
                            R.string.camera_result_face_fmt,
                            index + 1,
                            traits.joinToString(getString(R.string.status_separator))
                        )
                    )
                }
            }
        }

        return if (parts.isEmpty()) {
            getString(R.string.camera_result_nothing)
        } else {
            parts.joinToString(" ")
        }
    }

    private fun mergeRecognizedText(japaneseText: String?, latinText: String?): String {
        val lines = mutableListOf<String>()
        for (source in listOf(japaneseText, latinText)) {
            if (source.isNullOrBlank()) continue
            for (line in source.split("\n")) {
                val t = line.trim()
                if (t.isNotEmpty() && t !in lines) lines.add(t)
            }
        }
        val joined = lines.joinToString(" ")
        return if (joined.length > 400) joined.substring(0, 400) else joined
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
        super.onDestroy()
        try { cameraExecutor.shutdown() } catch (_: Exception) {}
        try { speechExecutor.shutdown() } catch (_: Exception) {}
        try { japaneseTextRecognizer.close() } catch (_: Exception) {}
        try { latinTextRecognizer.close() } catch (_: Exception) {}
        try { imageLabeler.close() } catch (_: Exception) {}
        try { objectDetector.close() } catch (_: Exception) {}
        try { faceDetector.close() } catch (_: Exception) {}
        try { barcodeScanner.close() } catch (_: Exception) {}
    }
}
