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
    private val onProblem: (Problem) -> Unit,
    private val wide: Boolean = true,
    /** Nothing else in this app has CameraX bound, so all of it may be let go of first. */
    private val onlyUser: Boolean = false,
    /** The two cameras did not get on after all; only the back one goes on. */
    private val onRearLost: () -> Unit = {}
) : LifecycleOwner {
    enum class Problem { TAKEN_BY_OTHER_APP, NOT_ALLOWED, FAILED }

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private var provider: ProcessCameraProvider? = null
    private var executor: ExecutorService? = null
    private val uses = ArrayList<ImageAnalysis>()
    private var closed = false
    /** Goes up with every binding, so late messages from an earlier one are not taken for new ones. */
    private var round = 0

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
                // CameraX stays in "one camera" mode after unbind(), and then refuses two at once.
                if (onlyUser) p.unbindAll()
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
        provider?.let { letGo(it) }
        if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
        executor?.shutdown(); executor = null
    }

    private fun letGo(p: ProcessCameraProvider) {
        round++
        for (u in uses) try { u.clearAnalyzer() } catch (_: Exception) {}
        // With two cameras bound CameraX only knows unbindAll(); nobody else can have bound one meanwhile.
        try { if (p.isConcurrentCameraModeOn) p.unbindAll() else if (uses.isNotEmpty()) p.unbind(*uses.toTypedArray()) } catch (e: Exception) { Log.w(TAG, "unbind", e) }
        uses.clear(); seesBehind = false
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
            if (wide && min < 1f) cam.cameraControl.setZoomRatio(maxOf(min, WIDE))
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
            uses.add(a); uses.add(b)
            val both = p.bindToLifecycle(listOf(
                ConcurrentCamera.SingleCameraConfig(back.cameraSelector, UseCaseGroup.Builder().addUseCase(a).build(), this),
                ConcurrentCamera.SingleCameraConfig(front.cameraSelector, UseCaseGroup.Builder().addUseCase(b).build(), this)
            ))
            for (c in both.cameras) {
                val isBack = c.cameraInfo.lensFacing == CameraSelector.LENS_FACING_BACK
                connect(if (isBack) a else b, c.cameraInfo, if (isBack) Facing.BACK else Facing.FRONT)
                watch(c.cameraInfo)
            }
            seesBehind = true
            true
        } catch (e: Exception) {
            Log.w(TAG, "both cameras at once not possible here", e)
            letGo(p)
            false
        }
    }

    private fun analysis(size: Size): ImageAnalysis = ImageAnalysis.Builder()
        .setResolutionSelector(ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
            .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build())
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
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
        val mine = round
        info.cameraState.observe(this) { s ->
            val e = s.error ?: return@observe
            if (closed || mine != round) return@observe
            if (seesBehind && e.type == CameraState.ErrorType.CRITICAL || seesBehind && e.code == CameraState.ERROR_MAX_CAMERAS_IN_USE) {
                // Some phones promise two cameras and then fail. One is much better than none.
                Log.w(TAG, "two cameras failed (${e.code}), going on with one")
                val p = provider ?: return@observe
                letGo(p)
                try { bindBack(p); onRearLost() } catch (x: Exception) { Log.w(TAG, "back camera", x); onProblem(Problem.FAILED) }
                return@observe
            }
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
        val turn = when (image.imageInfo.rotationDegrees) { 90 -> Turn.CW90; 180 -> Turn.HALF; 270 -> Turn.CW270; else -> Turn.NONE }
        val (y, u, v) = image.planes
        return Picture.fromYuv(y.buffer, y.rowStride, u.buffer, v.buffer, u.rowStride, u.pixelStride, image.width, image.height, turn)
    }

    private companion object {
        const val TAG = "SerenaGuideCamera"
        /** Not wider than this: things get too small and the edges too bent. */
        const val WIDE = 0.6f
    }
}
