package com.kapamilya.serena.ai.local

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Screenshot helpers for the on-device AI (Android 11+). Images never leave the phone. */
object ScreenCapture {

    /** Result: the bitmap, or null with [lastFailureWasSecure] telling whether the app forbids capture. */
    @Volatile var lastFailureWasSecure: Boolean = false
        private set

    suspend fun capture(service: AccessibilityService): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            lastFailureWasSecure = false
                            val bmp = try {
                                val hw = screenshot.hardwareBuffer
                                val wrapped = Bitmap.wrapHardwareBuffer(hw, screenshot.colorSpace)
                                val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                wrapped?.recycle()
                                hw.close()
                                copy
                            } catch (_: Throwable) { null }
                            if (cont.isActive) cont.resume(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            lastFailureWasSecure = errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                            if (cont.isActive) cont.resume(null)
                        }
                    })
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    /** Crops the area of [node] out of [screen]; returns null when the area is too small. */
    fun crop(screen: Bitmap, node: AccessibilityNodeInfo, padding: Int = 6): Bitmap? {
        val r = Rect()
        node.getBoundsInScreen(r)
        r.inset(-padding, -padding)
        val left = r.left.coerceIn(0, screen.width - 1)
        val top = r.top.coerceIn(0, screen.height - 1)
        val right = r.right.coerceIn(left + 1, screen.width)
        val bottom = r.bottom.coerceIn(top + 1, screen.height)
        if (right - left < 8 || bottom - top < 8) return null
        return try { Bitmap.createBitmap(screen, left, top, right - left, bottom - top) } catch (_: Throwable) { null }
    }

    suspend fun captureNode(service: AccessibilityService, node: AccessibilityNodeInfo): Bitmap? {
        val screen = capture(service) ?: return null
        val c = crop(screen, node)
        if (c !== screen) screen.recycle()
        return c
    }
}
