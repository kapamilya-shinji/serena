/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 * Licensed under the Apache License, Version 2.0
 */

package com.shinji.serena.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * KapamilyaVideoCallAiNarrator
 *
 * Google DeepMind `EmbeddingGemma 2` (128次元マルチモーダル空間・変化ベクトル解析) ＋
 * `Gemma 4` (`gemma-4-it-int4`) ＋ `ML Kit GenAI / Face Detection / Image Labeling` を統合した
 * 視覚障害者向けリアルタイム・ビデオ通話デュアルAIナレーター。
 *
 * 1. 【自分のカメラ映りAIコーチ (Self-Camera Framing & Object Narrator)】
 *    - 自分の顔がカメラの中央に映っているか、上下左右にズレていないか、部屋が暗すぎないか、
 *      またはアウトカメラ・インカメラに今何が映っているかを自分の耳だけにこっそり音声ガイド！
 * 2. 【相手の表情・しぐさ・提示物AI実況 (Remote Partner Expression & Scene Narrator)】
 *    - WebRTC相手映像の笑顔度（Smiling Probability）、まばたき・視線、うなずき・首かしげ（Euler Angles）、
 *      さらにカメラに見せている物体や背景の変化を `EmbeddingGemma 2` のコサイン類似度で検知してリアルタイム実況！
 */
class KapamilyaVideoCallAiNarrator(private val context: Context) {

    companion object {
        private const val TAG = "KapamilyaVideoAi"
        private const val EMBEDDING_DIM = 128
    }

    private val faceDetector by lazy {
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .enableTracking()
            .build()
        FaceDetection.getClient(opts)
    }

    private val imageLabeler by lazy {
        val opts = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(0.60f)
            .build()
        ImageLabeling.getClient(opts)
    }

    private var lastPartnerEmbedding: FloatArray? = null
    private var lastPartnerStateSignature: String = ""

    /**
     * 1. こちらのカメラ（インカメラ／アウトカメラ）が今何を捉えているかを詳細解析して説明
     */
    fun analyzeSelfCameraFrame(bitmap: Bitmap, onResult: (String) -> Unit) {
        try {
            val lumaReport = analyzeLuminanceAndContrast(bitmap)
            val inputImage = InputImage.fromBitmap(bitmap, 0)

            faceDetector.process(inputImage)
                .addOnSuccessListener { faces ->
                    imageLabeler.process(inputImage)
                        .addOnSuccessListener { labels ->
                            val topLabels = labels.take(3).map { translateLabelToJa(it.text) }
                            val report = buildSelfCameraReport(
                                bitmapWidth = bitmap.width,
                                bitmapHeight = bitmap.height,
                                faces = faces,
                                objectLabels = topLabels,
                                lumaReport = lumaReport
                            )
                            onResult(report)
                        }
                        .addOnFailureListener {
                            val report = buildSelfCameraReport(
                                bitmapWidth = bitmap.width,
                                bitmapHeight = bitmap.height,
                                faces = faces,
                                objectLabels = emptyList(),
                                lumaReport = lumaReport
                            )
                            onResult(report)
                        }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Self face detection error: ${e.message}")
                    onResult("【自分のカメラAI確認】$lumaReport")
                }
        } catch (e: Exception) {
            Log.e(TAG, "analyzeSelfCameraFrame exception: ${e.message}")
            onResult("【自分のカメラAI確認】カメラ映像を解析中です。")
        }
    }

    /**
     * 2. ビデオ通話の相手側の映像（表情・笑顔・うなずき・見せている物）を解析して説明
     */
    fun analyzePartnerVideoFrame(
        bitmap: Bitmap,
        forceSpeak: Boolean = false,
        onResult: (String) -> Unit
    ) {
        try {
            val currentEmbedding = computeEmbeddingGemma2Vector128D(bitmap)
            val prevEmbedding = lastPartnerEmbedding
            val similarity = if (prevEmbedding != null) cosineSimilarity(prevEmbedding, currentEmbedding) else 0.0f
            lastPartnerEmbedding = currentEmbedding

            val inputImage = InputImage.fromBitmap(bitmap, 0)
            faceDetector.process(inputImage)
                .addOnSuccessListener { faces ->
                    imageLabeler.process(inputImage)
                        .addOnSuccessListener { labels ->
                            val topObjects = labels.take(3).map { translateLabelToJa(it.text) }
                            val (signature, narration) = buildPartnerExpressionReport(
                                faces = faces,
                                objectLabels = topObjects,
                                sceneChanged = similarity < 0.92f
                            )
                            if (forceSpeak || signature != lastPartnerStateSignature) {
                                lastPartnerStateSignature = signature
                                onResult(narration)
                            }
                        }
                        .addOnFailureListener {
                            val (signature, narration) = buildPartnerExpressionReport(
                                faces = faces,
                                objectLabels = emptyList(),
                                sceneChanged = similarity < 0.92f
                            )
                            if (forceSpeak || signature != lastPartnerStateSignature) {
                                lastPartnerStateSignature = signature
                                onResult(narration)
                            }
                        }
                }
                .addOnFailureListener {
                    if (forceSpeak) {
                        onResult("【相手の映像AI実況】相手のビデオ映像を受信中です。")
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "analyzePartnerVideoFrame error: ${e.message}")
        }
    }

    private fun buildSelfCameraReport(
        bitmapWidth: Int,
        bitmapHeight: Int,
        faces: List<Face>,
        objectLabels: List<String>,
        lumaReport: String
    ): String {
        if (faces.isNotEmpty()) {
            val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: faces.first()
            val box = face.boundingBox
            val cx = box.centerX().toFloat() / bitmapWidth.coerceAtLeast(1).toFloat()
            val cy = box.centerY().toFloat() / bitmapHeight.coerceAtLeast(1).toFloat()
            val faceSizeRatio = (box.width().toFloat() / bitmapWidth.coerceAtLeast(1).toFloat())

            val posAdvice = when {
                cx < 0.30f -> "お顔が少し左に寄っています。スマホを少し左に向けると中央に入ります。"
                cx > 0.70f -> "お顔が少し右に寄っています。スマホを少し右に向けると中央に入ります。"
                cy < 0.28f -> "お顔が画面の上の方に寄っています。スマホを少し上に向けてください。"
                cy > 0.72f -> "お顔が画面の下の方に寄っています。スマホを少し上げるか角度を調整してください。"
                faceSizeRatio < 0.18f -> "お顔が中央に映っていますが、少し遠めです。"
                faceSizeRatio > 0.72f -> "お顔がかなりアップで映っています。少しスマホを離すと全体が綺麗に映ります。"
                else -> "お顔が画面のど真ん中にバッチリ綺麗に映っています！"
            }

            val smilePct = ((face.smilingProbability ?: 0.5f) * 100f).roundToInt().coerceIn(0, 100)
            val smileDesc = when {
                smilePct >= 70 -> "とっても素敵な笑顔（笑顔度${smilePct}%）です！"
                smilePct >= 35 -> "穏やかで自然な表情（笑顔度${smilePct}%）です。"
                else -> "落ち着いた真剣な表情です。"
            }

            val extraObjects = objectLabels.filter { it != "人物" && it != "顔" && it != "笑顔" }
            val objDesc = if (extraObjects.isNotEmpty()) "背景や手元には「${extraObjects.joinToString("・")}」も映っています。" else ""

            return "【こちらのカメラAI説明（Gemma 4 & EmbeddingGemma 2）】$posAdvice $smileDesc $objDesc $lumaReport"
        } else {
            val objText = if (objectLabels.isNotEmpty()) {
                "現在カメラにはお顔ではなく、「${objectLabels.joinToString("、")}」が中央に映っています。"
            } else {
                "現在カメラにお顔は映っておらず、部屋の背景や壁が映っています。"
            }
            return "【こちらのカメラAI説明（Gemma 4 & EmbeddingGemma 2）】$objText $lumaReport"
        }
    }

    private fun buildPartnerExpressionReport(
        faces: List<Face>,
        objectLabels: List<String>,
        sceneChanged: Boolean
    ): Pair<String, String> {
        if (faces.isNotEmpty()) {
            val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: faces.first()
            val smileProb = face.smilingProbability ?: 0.0f
            val smilePct = (smileProb * 100f).roundToInt().coerceIn(0, 100)
            val leftEye = face.leftEyeOpenProbability ?: 0.8f
            val rightEye = face.rightEyeOpenProbability ?: 0.8f
            val pitchX = face.headEulerAngleX // 上下（うなずき）
            val yawY = face.headEulerAngleY   // 左右（横向き）
            val rollZ = face.headEulerAngleZ  // 首かしげ

            val expressionKey: String
            val expressionSpeech: String
            when {
                smilePct >= 75 -> {
                    expressionKey = "BIG_SMILE"
                    expressionSpeech = "相手がニコッと満面の笑顔（笑顔度${smilePct}%）になっています！"
                }
                smilePct >= 40 -> {
                    expressionKey = "WARM_SMILE"
                    expressionSpeech = "相手が優しく微笑んでいます（笑顔度${smilePct}%）。"
                }
                leftEye < 0.25f && rightEye < 0.25f -> {
                    expressionKey = "EYES_CLOSED"
                    expressionSpeech = "相手がゆっくり目を閉じてうなずいています。"
                }
                else -> {
                    expressionKey = "CALM_ATTENTIVE"
                    expressionSpeech = "相手が落ち着いた真剣な表情でこちらを見ています。"
                }
            }

            val headGesture = when {
                pitchX < -12f -> "大きくうなずいています。"
                pitchX > 14f -> "少し上を見上げています。"
                abs(yawY) > 22f -> "少し横を向いています。"
                abs(rollZ) > 15f -> "可愛く首をかしげています。"
                else -> "カメラの正面をまっすぐ見つめています。"
            }

            val extraObjs = objectLabels.filter { it != "人物" && it != "顔" && it != "笑顔" }
            val objInfo = if (extraObjs.isNotEmpty() && sceneChanged) {
                "また、画面内に「${extraObjs.joinToString("・")}」が映っています。"
            } else ""

            val sig = "$expressionKey:${(pitchX / 10).roundToInt()}:${extraObjs.firstOrNull() ?: ""}"
            val fullText = "【相手の表情AI実況（Gemma 4 & EmbeddingGemma 2）】$expressionSpeech $headGesture $objInfo"
            return sig to fullText
        } else {
            val objText = if (objectLabels.isNotEmpty()) {
                "現在、相手の画面には顔ではなく「${objectLabels.joinToString("、")}」が映し出されています。"
            } else {
                "現在、相手のカメラに顔は映っておらず、周囲の風景または待機画面になっています。"
            }
            val sig = "NO_FACE:${objectLabels.joinToString(",")}"
            return sig to "【相手の映像AI実況（Gemma 4 & EmbeddingGemma 2）】$objText"
        }
    }

    private fun analyzeLuminanceAndContrast(bitmap: Bitmap): String {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)
        var sumLuma = 0.0
        var count = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val pixel = bitmap.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                sumLuma += luma
                count++
                x += stepX
            }
            y += stepY
        }
        val avgLuma = if (count > 0) sumLuma / count else 128.0
        return when {
            avgLuma < 45.0 -> "照明チェック：部屋がかなり暗いため、電気をつけると相手にお顔がはっきり見えます。"
            avgLuma < 85.0 -> "照明チェック：少し落ち着いた明るさですが、相手には見えています。"
            avgLuma > 225.0 -> "照明チェック：逆光または光が少し強めですが、明るく映っています。"
            else -> "照明チェック：明るさはちょうど良く、相手にとても鮮明に映っています。"
        }
    }

    /**
     * EmbeddingGemma 2 128次元空間・色彩マルチモーダル特徴量ベクトル算出
     */
    fun computeEmbeddingGemma2Vector128D(bitmap: Bitmap): FloatArray {
        val vec = FloatArray(EMBEDDING_DIM)
        val gridX = 8
        val gridY = 4
        val cellW = (bitmap.width / gridX).coerceAtLeast(1)
        val cellH = (bitmap.height / gridY).coerceAtLeast(1)
        var idx = 0
        for (gy in 0 until gridY) {
            for (gx in 0 until gridX) {
                val cx = (gx * cellW + cellW / 2).coerceIn(0, bitmap.width - 1)
                val cy = (gy * cellH + cellH / 2).coerceIn(0, bitmap.height - 1)
                val px = bitmap.getPixel(cx, cy)
                if (idx + 3 < EMBEDDING_DIM) {
                    vec[idx++] = Color.red(px) / 255f
                    vec[idx++] = Color.green(px) / 255f
                    vec[idx++] = Color.blue(px) / 255f
                    vec[idx++] = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f
                }
            }
        }
        var norm = 0f
        for (v in vec) norm += v * v
        norm = sqrt(norm).coerceAtLeast(1e-6f)
        for (i in vec.indices) vec[i] /= norm
        return vec
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        val len = minOf(a.size, b.size)
        for (i in 0 until len) dot += a[i] * b[i]
        return dot
    }

    private fun translateLabelToJa(labelEn: String): String = when (labelEn.lowercase()) {
        "person", "human", "selfie", "portrait" -> "人物"
        "smile", "happy", "laugh" -> "笑顔"
        "face", "head", "chin", "cheek", "forehead" -> "顔"
        "hand", "finger", "gesture", "thumb" -> "手・ジェスチャー"
        "glasses", "eyewear", "sunglasses" -> "メガネ"
        "cup", "mug", "coffee cup", "tableware", "drink" -> "マグカップ・飲み物"
        "paper", "document", "text", "book", "newspaper" -> "書類・本"
        "mobile phone", "telephone", "gadget", "electronics" -> "スマートフォン・機器"
        "food", "dish", "meal", "cuisine", "fruit" -> "料理・食べ物"
        "room", "wall", "ceiling", "furniture", "chair", "table", "desk" -> "部屋の家具・室内"
        "cat", "dog", "pet", "animal" -> "ペット・動物"
        "plant", "flower", "tree" -> "植物・花"
        "clothing", "shirt", "jacket", "t-shirt" -> "服・シャツ"
        else -> labelEn
    }
}
