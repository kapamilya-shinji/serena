package com.kapamilya.serena.navigation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityManager

/**
 * 5.15.25 (Shinji, after trying another screen reader that does this: "入れよう入れよう"): while another screen
 * reader (TalkBack, Accessimind and the like) is running and wants touch exploration, Serena pauses its own
 * touch exploration so the two don't fight over every touch, and says so; when the other one stops, Serena takes
 * it back at once and says so.
 *
 * Only a service that both speaks (spoken feedback) and asks for touch exploration counts, and never one of
 * Serena's own; password managers, switch access and the like never pause Serena. The other one must have asked
 * for 3 seconds in a row. If the other one lets go within 15 seconds of Serena pausing (both stepping back at
 * once), Serena takes touch back and doesn't pause for that app again for 10 minutes, so nobody is left without
 * touch exploration for more than a moment.
 */
class ScreenReaderCoexistence(
    private val service: AccessibilityService,
    private val onPaused: (String) -> Unit,
    private val onResumed: () -> Unit,
    private val enabled: () -> Boolean,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var otherSince = 0L
    private var paused = false
    private var pausedFor = ""
    private var pausedAt = 0L
    private val noPauseUntil = HashMap<String, Long>()
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            try { check() } catch (_: Throwable) {}
            if (running) handler.postDelayed(this, 3000L)
        }
    }

    fun start() { if (!running) { running = true; handler.postDelayed(tick, 5000L) } }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        if (paused) resume(announce = false)
    }

    /** Other screen readers that are on and want touch exploration right now. */
    fun otherReaders(): List<AccessibilityServiceInfo> {
        val am = service.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return emptyList()
        val own = service.packageName
        return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).filter { info ->
            val pkg = info.resolveInfo?.serviceInfo?.packageName ?: return@filter false
            pkg != own && !pkg.startsWith("com.kapamilya") &&
                (info.feedbackType and AccessibilityServiceInfo.FEEDBACK_SPOKEN) != 0 &&
                (info.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE) != 0
        }
    }

    private fun check() {
        val now = System.currentTimeMillis()
        val others = otherReaders()
        if (paused) {
            if (others.none { it.resolveInfo?.serviceInfo?.packageName == pausedFor } || !enabled()) {
                if (now - pausedAt < 15_000L) noPauseUntil[pausedFor] = now + 10 * 60_000L
                resume(announce = true)
            }
            return
        }
        if (!enabled()) { otherSince = 0L; return }
        val other = others.firstOrNull { (noPauseUntil[it.resolveInfo?.serviceInfo?.packageName] ?: 0L) < now }
        if (other == null) { otherSince = 0L; return }
        if (otherSince == 0L) { otherSince = now; return }
        if (now - otherSince < 3000L) return
        pause(other)
    }

    private fun setTouchExploration(on: Boolean): Boolean = try {
        val info = service.serviceInfo ?: return false
        info.flags = if (on) info.flags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
            else info.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE.inv()
        service.serviceInfo = info
        true
    } catch (_: Throwable) { false }

    private fun pause(other: AccessibilityServiceInfo) {
        val pkg = other.resolveInfo?.serviceInfo?.packageName ?: return
        if (!setTouchExploration(false)) return
        paused = true
        pausedFor = pkg
        pausedAt = System.currentTimeMillis()
        val name = try { other.resolveInfo.loadLabel(service.packageManager).toString() } catch (_: Throwable) { pkg }
        onPaused(name)
    }

    private fun resume(announce: Boolean) {
        setTouchExploration(true)
        paused = false
        pausedFor = ""
        otherSince = 0L
        if (announce) onResumed()
    }

    val isPaused: Boolean get() = paused
}
