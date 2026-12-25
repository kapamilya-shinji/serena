package com.kapamilya.serena.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.kapamilya.serena.R
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 5.15.46: MediaPipe Face Landmarker for facial movements, beside ML Kit's face description. On by default and
 * switchable off in the settings. The model (about 3.7 MB, Apache 2.0, from Google's MediaPipe model storage)
 * downloads once, only on Wi-Fi or another unmetered network. Any failure turns it off for this session and the
 * description goes on without it.
 */
object FaceLandmarkerBridge {
    private const val TAG = "FaceLandmarker"
    private const val PREFS = "serena_face_movements"
    private const val KEY_ON = "on"
    private const val MODEL_URL = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task"
    private const val MIN_GAP_MS = 1500L

    @Volatile private var landmarker: com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker? = null
    @Volatile private var broken = false
    @Volatile private var downloading = false
    @Volatile private var lastRunMs = 0L

    fun isOn(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)
    fun setOn(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()

    private fun modelFile(ctx: Context) = File(ctx.filesDir, "models/face_landmarker.task")

    private fun unmetered(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    } catch (_: Exception) { false }

    private fun startDownload(ctx: Context) {
        if (downloading || !unmetered(ctx)) return
        downloading = true
        Thread {
            try {
                val f = modelFile(ctx); f.parentFile?.mkdirs()
                val tmp = File(f.path + ".part")
                val c = URL(MODEL_URL).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 20000
                c.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                if (tmp.length() > 1_000_000) tmp.renameTo(f) else tmp.delete()
                Log.i(TAG, "model downloaded: ${f.length()} bytes")
            } catch (e: Exception) { Log.w(TAG, "model download failed: ${e.message}") } finally { downloading = false }
        }.start()
    }

    private fun get(ctx: Context): com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker? {
        landmarker?.let { return it }
        if (broken) return null
        val f = modelFile(ctx)
        if (!f.isFile) { startDownload(ctx); return null }
        return try {
            val bytes = f.readBytes()
            val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply { put(bytes); rewind() }
            val base = com.google.mediapipe.tasks.core.BaseOptions.builder().setModelAssetBuffer(buf).build()
            val opts = com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(com.google.mediapipe.tasks.vision.core.RunningMode.IMAGE)
                .setNumFaces(1)
                .setOutputFaceBlendshapes(true)
                .build()
            com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker.createFromOptions(ctx, opts).also { landmarker = it }
        } catch (t: Throwable) {
            broken = true
            Log.w(TAG, "Face Landmarker could not start: ${t.message}")
            null
        }
    }

    /** Whether a camera frame is wanted now (on, not broken, not too soon), so frames aren't converted for nothing. */
    fun wantsFrame(ctx: Context): Boolean = isOn(ctx) && !broken && System.currentTimeMillis() - lastRunMs >= MIN_GAP_MS &&
        (landmarker != null || modelFile(ctx).isFile || run { startDownload(ctx); false })

    /** Short phrase about the face's movements, or "" (off, not ready, nothing clear, or too soon after the last). */
    fun describe(ctx: Context, bitmap: Bitmap): String {
        if (!isOn(ctx)) return ""
        val now = System.currentTimeMillis()
        if (now - lastRunMs < MIN_GAP_MS) return ""
        lastRunMs = now
        val lm = get(ctx) ?: return ""
        return try {
            val img = com.google.mediapipe.framework.image.BitmapImageBuilder(bitmap).build()
            val result = lm.detect(img)
            val shapes = result.faceBlendshapes().orElse(null)?.firstOrNull() ?: return ""
            val scores = shapes.associate { it.categoryName() to it.score() }
            val moves = FaceMovements.read(scores)
            if (moves.isEmpty()) "" else ctx.getString(R.string.face_moves_fmt, moves.joinToString(ctx.getString(R.string.face_moves_sep)) { ctx.getString(res(it)) })
        } catch (t: Throwable) {
            broken = true; landmarker = null
            Log.w(TAG, "Face Landmarker failed: ${t.message}")
            ""
        }
    }

    private fun res(m: FaceMovements.Move): Int = when (m) {
        FaceMovements.Move.EYES_CLOSED -> R.string.face_eyes_closed
        FaceMovements.Move.WINK_LEFT -> R.string.face_wink_left
        FaceMovements.Move.WINK_RIGHT -> R.string.face_wink_right
        FaceMovements.Move.EYES_WIDE -> R.string.face_eyes_wide
        FaceMovements.Move.BROWS_UP -> R.string.face_brows_up
        FaceMovements.Move.BROWS_DOWN -> R.string.face_brows_down
        FaceMovements.Move.MOUTH_OPEN -> R.string.face_mouth_open
        FaceMovements.Move.SMILE -> R.string.face_smile
        FaceMovements.Move.FROWN -> R.string.face_frown
        FaceMovements.Move.PUCKER -> R.string.face_pucker
        FaceMovements.Move.CHEEKS_PUFFED -> R.string.face_cheeks_puffed
        FaceMovements.Move.TONGUE_OUT -> R.string.face_tongue_out
    }
}
