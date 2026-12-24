package com.kapamilya.serena.guide.device

import android.content.Context
import android.content.SharedPreferences
import com.kapamilya.serena.guide.core.ReadingLevel
import java.util.Locale

/** The user's choices. Kept in a file of its own, so the host app's settings stay untouched. */
class GuideSettings(context: Context) {
    private val p: SharedPreferences? = try { context.applicationContext.getSharedPreferences("serena_guide", Context.MODE_PRIVATE) } catch (_: Exception) { null }

    var level: ReadingLevel
        get() = ReadingLevel.values().getOrNull(int("level", ReadingLevel.IMPORTANT.ordinal)) ?: ReadingLevel.IMPORTANT
        set(v) = put { putInt("level", v.ordinal) }
    var feet: Boolean
        get() = bool("feet", Locale.getDefault().country in setOf("US", "LR", "MM"))
        set(v) = put { putBoolean("feet", v) }
    var frontCamera: Boolean
        get() = bool("front_camera", true)
        set(v) = put { putBoolean("front_camera", v) }
    /** A soft tick while there is nothing to say, so silence is not taken for "nothing there" or for a crash. */
    var ticking: Boolean
        get() = bool("ticking", true)
        set(v) = put { putBoolean("ticking", v) }
    var vibrate: Boolean
        get() = bool("vibrate", true)
        set(v) = put { putBoolean("vibrate", v) }
    /** The safety note was heard to the end and accepted. */
    var noteHeard: Boolean
        get() = bool("note_heard", false)
        set(v) = put { putBoolean("note_heard", v) }

    /** The note about finger reading was heard. */
    var panelNoteHeard: Boolean
        get() = bool("panel_note_heard", false)
        set(v) = put { putBoolean("panel_note_heard", v) }

    private fun int(k: String, d: Int) = try { p?.getInt(k, d) ?: d } catch (_: Exception) { d }
    private fun bool(k: String, d: Boolean) = try { p?.getBoolean(k, d) ?: d } catch (_: Exception) { d }
    private fun put(f: SharedPreferences.Editor.() -> Unit) { try { p?.edit()?.apply { f(); apply() } } catch (_: Exception) {} }
}
