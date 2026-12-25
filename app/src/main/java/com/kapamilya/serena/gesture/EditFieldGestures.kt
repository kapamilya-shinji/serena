package com.kapamilya.serena.gesture

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityNodeInfo
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService
import com.kapamilya.serena.serenaMenuItem

/**
 * 5.15.45 (Shinji's ask, Dec 24): copy, cut and paste gestures in edit fields, as in TalkBack, and text
 * selection. Only while the focus is in an edit field; everywhere else the gestures keep what they did.
 *  - 3-finger double tap: copy the selection
 *  - 3-finger triple tap: cut the selection
 *  - 3-finger double tap and hold: paste
 *  - 2-finger double tap and hold: start or end selecting; while selecting, flick down / up extends the
 *    selection forward / back by the reading unit (characters, words, lines, paragraphs)
 * The Kapamilya menu shows 編集 first when opened in an edit field (select all and the same actions).
 * In a password field nothing typed is read out.
 */
class EditFieldGestures(private val service: SerenaScreenReaderService) {
    var selecting = false
        private set

    /** The edit field the user is in, or null. */
    fun field(): AccessibilityNodeInfo? {
        val a11y = try { service.getAccessibilityFocusedNode() } catch (_: Exception) { null }
        if (a11y?.isEditable == true) return a11y
        if (a11y != null) return null
        val input = try { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Exception) { null }
        return input?.takeIf { it.isEditable }
    }

    /** True when the gesture was an edit action and is done here. */
    fun handle(gestureId: Int): Boolean {
        val f = field()
        if (f == null) { selecting = false; return false }
        return when (gestureId) {
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP -> { copy(f); true }
            AccessibilityService.GESTURE_3_FINGER_TRIPLE_TAP -> { cut(f); true }
            AccessibilityService.GESTURE_3_FINGER_DOUBLE_TAP_AND_HOLD -> { paste(f); true }
            AccessibilityService.GESTURE_2_FINGER_DOUBLE_TAP_AND_HOLD -> { toggleSelecting(); true }
            AccessibilityService.GESTURE_SWIPE_DOWN -> if (selecting) { extend(f, true); true } else false
            AccessibilityService.GESTURE_SWIPE_UP -> if (selecting) { extend(f, false); true } else false
            else -> false
        }
    }

    private fun selected(f: AccessibilityNodeInfo): String? {
        val text = f.text?.toString() ?: return null
        val a = f.textSelectionStart; val b = f.textSelectionEnd
        if (a < 0 || b < 0 || a == b) return null
        val s = minOf(a, b).coerceIn(0, text.length); val e = maxOf(a, b).coerceIn(0, text.length)
        return text.substring(s, e).takeIf { it.isNotEmpty() }
    }

    private fun say(text: String) {
        service.soundHelper?.playActionDone()
        service.speak(text, TextToSpeech.QUEUE_FLUSH)
    }

    /** What to read of [t]: nothing in a password field, and at most 100 characters. */
    private fun shown(f: AccessibilityNodeInfo, t: String) = if (f.isPassword) "" else t.take(100)

    fun copy(f: AccessibilityNodeInfo) {
        val sel = selected(f) ?: return say(service.getString(R.string.edit_nothing_selected))
        if (f.performAction(AccessibilityNodeInfo.ACTION_COPY)) say(service.getString(R.string.edit_copied, shown(f, sel)))
        else say(service.getString(R.string.edit_failed))
    }

    fun cut(f: AccessibilityNodeInfo) {
        val sel = selected(f) ?: return say(service.getString(R.string.edit_nothing_selected))
        if (f.performAction(AccessibilityNodeInfo.ACTION_CUT)) { selecting = false; say(service.getString(R.string.edit_cut, shown(f, sel))) }
        else say(service.getString(R.string.edit_failed))
    }

    fun paste(f: AccessibilityNodeInfo) {
        if (f.performAction(AccessibilityNodeInfo.ACTION_PASTE)) { selecting = false; say(service.getString(R.string.edit_pasted)) }
        else say(service.getString(R.string.edit_failed))
    }

    fun selectAll(f: AccessibilityNodeInfo) {
        val len = f.text?.length ?: 0
        if (len == 0) return say(service.getString(R.string.edit_empty))
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
        }
        if (f.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)) say(service.getString(R.string.edit_selected_all))
        else say(service.getString(R.string.edit_failed))
    }

    fun toggleSelecting() {
        selecting = !selecting
        say(service.getString(if (selecting) R.string.edit_selecting_on else R.string.edit_selecting_off))
    }

    private fun extend(f: AccessibilityNodeInfo, forward: Boolean) {
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, service.editingGranularity())
            putBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN, true)
        }
        val action = if (forward) AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY else AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY
        if (!f.performAction(action, args)) { service.soundHelper?.playEdgeReached(); return }
        f.refresh()
        val sel = selected(f)
        service.speak(if (sel == null) service.getString(R.string.edit_nothing_selected) else service.getString(R.string.edit_selection_now, shown(f, sel)), TextToSpeech.QUEUE_FLUSH)
    }

    /** The menu entry shown first in an edit field. */
    fun menuEntry(f: AccessibilityNodeInfo): serenaMenuItem = serenaMenuItem("✏️", service.getString(R.string.edit_menu)) {
        val items = listOf(
            serenaMenuItem("🔤", service.getString(R.string.edit_menu_select_all)) { selectAll(f) },
            serenaMenuItem("📋", service.getString(R.string.edit_menu_copy)) { copy(f) },
            serenaMenuItem("✂️", service.getString(R.string.edit_menu_cut)) { cut(f) },
            serenaMenuItem("📥", service.getString(R.string.edit_menu_paste)) { paste(f) },
            serenaMenuItem("↔️", service.getString(if (selecting) R.string.edit_menu_selecting_off else R.string.edit_menu_selecting_on)) { toggleSelecting() },
        )
        com.kapamilya.serena.menu.MenuGenres.open(service, service.getString(R.string.edit_menu), items)
    }
}
