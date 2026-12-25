package com.kapamilya.serena.gesture

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService

/**
 * 5.15.49 (Shinji's five extras: 3. gesture practice). While practising, each gesture is named with what it
 * does, and nothing is done. Ends with two three-finger single taps in a row, or by itself two minutes after
 * the last gesture.
 */
class GesturePractice(private val service: SerenaScreenReaderService) {
    private var active = false
    private var lastAt = 0L
    private var lastExitTapAt = 0L

    val isActive: Boolean get() {
        if (active && SystemClock.uptimeMillis() - lastAt > IDLE_END_MS) { active = false; service.speak(service.getString(R.string.practice_ended), TextToSpeech.QUEUE_FLUSH) }
        return active
    }

    fun start() {
        active = true; lastAt = SystemClock.uptimeMillis(); lastExitTapAt = 0L
        service.soundHelper?.playMenuOpen()
        service.speak(service.getString(R.string.practice_started), TextToSpeech.QUEUE_FLUSH)
    }

    /** True when the gesture was taken by practice (named, not done). */
    fun handle(gestureId: Int): Boolean {
        if (!isActive) return false
        val now = SystemClock.uptimeMillis()
        lastAt = now
        if (gestureId == AccessibilityService.GESTURE_3_FINGER_SINGLE_TAP) {
            if (now - lastExitTapAt < 2000L) { active = false; service.soundHelper?.playActionDone(); service.speak(service.getString(R.string.practice_ended), TextToSpeech.QUEUE_FLUSH); return true }
            lastExitTapAt = now
        }
        val res = NAMES[gestureId] ?: R.string.practice_unknown
        service.soundHelper?.playClick()
        service.speak(service.getString(res), TextToSpeech.QUEUE_FLUSH)
        return true
    }

    companion object {
        private const val IDLE_END_MS = 120_000L
        val NAMES: Map<Int, Int> = mapOf(
            AccessibilityService.GESTURE_SWIPE_RIGHT to R.string.practice_swipe_right,
            AccessibilityService.GESTURE_SWIPE_LEFT to R.string.practice_swipe_left,
            AccessibilityService.GESTURE_SWIPE_UP to R.string.practice_swipe_up,
            AccessibilityService.GESTURE_SWIPE_DOWN to R.string.practice_swipe_down,
            AccessibilityService.GESTURE_DOUBLE_TAP to R.string.practice_double_tap,
            AccessibilityService.GESTURE_DOUBLE_TAP_AND_HOLD to R.string.practice_double_tap_hold,
            AccessibilityService.GESTURE_SWIPE_RIGHT_AND_DOWN to R.string.practice_right_down,
            AccessibilityService.GESTURE_SWIPE_UP_AND_LEFT to R.string.practice_up_left,
            AccessibilityService.GESTURE_SWIPE_LEFT_AND_UP to R.string.practice_left_up,
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_LEFT to R.string.practice_down_left,
            AccessibilityService.GESTURE_SWIPE_UP_AND_RIGHT to R.string.practice_up_right,
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_RIGHT to R.string.practice_down_right,
            AccessibilityService.GESTURE_2_FINGER_SINGLE_TAP to R.string.practice_2f_tap,
            AccessibilityService.GESTURE_2_FINGER_DOUBLE_TAP to R.string.practice_2f_double_tap,
            AccessibilityService.GESTURE_2_FINGER_TRIPLE_TAP to R.string.practice_2f_triple_tap,
            AccessibilityService.GESTURE_2_FINGER_DOUBLE_TAP_AND_HOLD to R.string.practice_2f_double_tap_hold,
            AccessibilityService.GESTURE_2_FINGER_SWIPE_LEFT to R.string.practice_2f_left,
            AccessibilityService.GESTURE_2_FINGER_SWIPE_RIGHT to R.string.practice_2f_right,
            AccessibilityService.GESTURE_2_FINGER_SWIPE_UP to R.string.practice_2f_up,
            AccessibilityService.GESTURE_2_FINGER_SWIPE_DOWN to R.string.practice_2f_down,
            AccessibilityService.GESTURE_3_FINGER_SINGLE_TAP to R.string.practice_3f_tap,
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP to R.string.practice_3f_double_tap,
            AccessibilityService.GESTURE_3_FINGER_TRIPLE_TAP to R.string.practice_3f_triple_tap,
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP_AND_HOLD to R.string.practice_3f_double_tap_hold,
            AccessibilityService.GESTURE_3_FINGER_SWIPE_UP to R.string.practice_3f_up,
            AccessibilityService.GESTURE_3_FINGER_SWIPE_DOWN to R.string.practice_3f_down,
            AccessibilityService.GESTURE_3_FINGER_SWIPE_LEFT to R.string.practice_3f_left,
            AccessibilityService.GESTURE_3_FINGER_SWIPE_RIGHT to R.string.practice_3f_right,
        )
    }
}
