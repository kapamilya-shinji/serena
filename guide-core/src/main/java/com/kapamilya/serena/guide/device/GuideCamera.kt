package com.kapamilya.serena.guide.device

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.kapamilya.serena.guide.core.CameraView
import com.kapamilya.serena.guide.core.Facing
import com.kapamilya.serena.guide.core.Picture
import com.kapamilya.serena.guide.core.Turn
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The back camera, and at the same time the selfie camera where the phone allows it, to see part of what is behind.
 * Has its own lifecycle, so it also works where there is no activity. All public calls are for the main thread.
 */
internal class GuideCamera(
    private val context: Context,
    /** Asked before a picture is copied, so pictures nobody needs cost nothing. */
    private val wanted: (Facing) -> Boolean,
    private val onPicture: (Picture, CameraView, Long) -> Unit,
    private val onProblem: (Problem) -> Unit
) : LifecycleOwner {
    enum class Problem { TAKEN_BY_OTHER_APP, NOT_ALLOWED, FAILED }

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private var provider: ProcessCameraProvider? = null
    private var executor: ExecutorService? = null
    private val uses = ArrayList<ImageAnalysis>()
    private var closed = false

    /** True once both cameras deliver pictures side by side. */
    @Volatile var seesBehind = false
        private set

    fun start(tryBoth: Boolean, onReady: () -> Unit) {
        registry.currentState = Lifecycle.State.CREATED
        val future = ProcessCameraProvider.getInstance(context.applicationContext)
        future.addListener({
            if (closed) return@addListener
            try {
                val p = future.get()
                provider = p
                executor = Executors.newSingleThreadExecutor { r -> Thread(r, "guide-camera") }
                registry.currentState = Lifecycle.State.RESUMED
                if (!(tryBoth && bindBoth(p))) bindBack(p)
                onReady()
            } catch (e: SecurityException) {
                onProblem(Problem.NOT_ALLOWED)
            } catch (e: Exception) {
                Log.w(TAG, "camera start failed", e)
                onProblem(Problem.FAILED)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        closed = true
        try { if (uses.isNotEmpty()) provider?.unbind(*uses.toTypedArray()) } catch (e: Exception) { Log.w(TAG, "unbind", e) }
        uses.clear()
        seesBehind = false
        if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
        executor?.shutdown(); executor = null
    }

    private fun bindBack(p: ProcessCameraProvider) {
        val a = analysis(Size(1280, 960))
        val cam = p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, a)
        uses.add(a)
        connect(a, cam.cameraInfo, Facing.BACK)
        watch(cam.cameraInfo)
        // The wide lens shows more of the left, the right and the ground in front of the feet.
        try {
            val min = cam.cameraInfo.zoomState.value?.minZoomRatio ?: 1f
            if (min < 1f) cam.cameraControl.setZoomRatio(maxOf(min, WIDE))
        } catch (e: Exception) { Log.w(TAG, "zoom", e) }
    }

    private fun bindBoth(p: ProcessCameraProvider): Boolean {
        return try {
            val pair = p.availableConcurrentCameraInfos.firstOrNull { combo ->
                combo.any { it.lensFacing == CameraSelector.LENS_FACING_BACK } && combo.any { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
            } ?: return false
            val back = pair.first { it.lensFacing == CameraSelector.LENS_FACING_BACK }
            val front = pair.first { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
            val a = analysis(Size(1280, 960)); val b = analysis(Size(640, 480))
            val both = p.bindToLifecycle(listOf(
                ConcurrentCamera.SingleCameraConfig(back.cameraSelector, UseCaseGroup.Builder().addUseCase(a).build(), this),
                ConcurrentCamera.SingleCameraConfig(front.cameraSelector, UseCaseGroup.Builder().addUseCase(b).build(), this)
            ))
            uses.add(a); uses.add(b)
            for (c in both.cameras) {
                val isBack = c.cameraInfo.lensFacing == CameraSelector.LENS_FACING_BACK
                connect(if (isBack) a else b, c.cameraInfo, if (isBack) Facing.BACK else Facing.FRONT)
                watch(c.cameraInfo)
            }
            seesBehind = true
            true
        } catch (e: Exception) {
            Log.w(TAG, "both cameras at once not possible here", e)
            try { p.unbind(*uses.toTypedArray()) } catch (_: Exception) {}
            uses.clear(); seesBehind = false
            false
        }
    }

    private fun analysis(size: Size): ImageAnalysis = ImageAnalysis.Builder()
        .setResolutionSelector(ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
            .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build())
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        .setTargetRotation(Surface.ROTATION_0)
        .build()

    private fun connect(a: ImageAnalysis, info: CameraInfo, facing: Facing) {
        val ratio = focalToLongSide(info, facing)
        a.setAnalyzer(executor ?: return) { image ->
            try {
                if (!closed && wanted(facing)) {
                    val pic = picture(image)
                    val zoom = info.zoomState.value?.zoomRatio ?: 1f
                    val focal = ratio * maxOf(pic.width, pic.height) * zoom
                    onPicture(pic, CameraView(pic.width, pic.height, focal, facing), image.imageInfo.timestamp)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "picture skipped", e)
            } finally { image.close() }
        }
    }

    private fun watch(info: CameraInfo) {
        info.cameraState.observe(this) { s ->
            val e = s.error ?: return@observe
            if (closed) return@observe
            when (e.code) {
                CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> onProblem(Problem.TAKEN_BY_OTHER_APP)
                CameraState.ERROR_CAMERA_DISABLED -> onProblem(Problem.NOT_ALLOWED)
                CameraState.ERROR_CAMERA_FATAL_ERROR, CameraState.ERROR_STREAM_CONFIG -> onProblem(Problem.FAILED)
                else -> {} // CameraX recovers from the others by itself; the engine notices missing pictures.
            }
        }
    }

    /** Focal length divided by the long side of the picture, from what the phone says about its lens. */
    @SuppressLint("UnsafeOptInUsageError")
    @OptIn(ExperimentalCamera2Interop::class)
    private fun focalToLongSide(info: CameraInfo, facing: Facing): Float {
        val usual = if (facing == Facing.BACK) 0.72f else 0.75f
        return try {
            val c = Camera2CameraInfo.from(info)
            val f = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return usual
            val s = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return usual
            val r = f / maxOf(s.width, s.height)
            if (r in 0.3f..3f) r else usual
        } catch (_: Exception) { usual }
    }

    private fun picture(image: ImageProxy): Picture {
        val w = image.width; val h = image.height
        val plane = image.planes[0]
        val buf = plane.buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
        val row = IntArray(w); val stride = plane.rowStride
        val turn = when (image.imageInfo.rotationDegrees) { 90 -> Turn.CW90; 180 -> Turn.HALF; 270 -> Turn.CW270; else -> Turn.NONE }
        val out = IntArray(w * h)
        for (y in 0 until h) {
            buf.position(y * stride)
            buf.slice().order(ByteOrder.BIG_ENDIAN).asIntBuffer().get(row, 0, w)
            when (turn) {
                Turn.NONE -> for (x in 0 until w) out[y * w + x] = row[x] ushr 8
                Turn.CW90 -> for (x in 0 until w) out[x * h + (h - 1 - y)] = row[x] ushr 8
                Turn.HALF -> for (x in 0 until w) out[(h - 1 - y) * w + (w - 1 - x)] = row[x] ushr 8
                Turn.CW270 -> for (x in 0 until w) out[(w - 1 - x) * h + y] = row[x] ushr 8
            }
        }
        return if (turn == Turn.CW90 || turn == Turn.CW270) Picture(h, w, out) else Picture(w, h, out)
    }

    private companion object {
        const val TAG = "SerenaGuideCamera"
        /** Not wider than this: things get too small and the edges too bent. */
        const val WIDE = 0.6f
    }
}
