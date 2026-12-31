package com.kapamilya.serena

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 5.15.50 (Shinji's five extras: 5. settings backup). Writes Serena's settings to a file the user picks, and
 * reads them back, for a new phone or after reinstalling. Only settings: never the clipboard history, the
 * assistant's memory, bug reports, crash logs, keys, tokens or passwords.
 */
object SettingsBackup {
    /** The settings files that are backed up; anything else is left out. */
    val FILES = listOf(
        "serena_prefs", "kapamilya_voice_prefs", "serena_piper_voices", "serena_menu_layout",
        "serena_notification_filter_prefs", "serena_sound_recognition_prefs", "serena_translation_prefs",
        "serena_morning_summary_prefs", "serena_progress_sounds", "serena_face_movements", "serena_local_ai",
        "serena_custom_kanji_details", "serena_voicevox", "serena_news_prefs", "serena_sticker_prefs"
    )
    /** Kept in device storage (read before the first unlock). */
    val DEVICE_FILES = listOf("serena_sound_styles")

    private val SECRET_WORDS = listOf("api_key", "apikey", "token", "password", "passwd", "secret", "credential", "pin_code", "signing")

    /** Whether a setting's name may go in the file. */
    fun allowed(key: String): Boolean = SECRET_WORDS.none { key.lowercase().contains(it) }

    private fun dump(ctx: Context, name: String): JSONObject {
        val o = JSONObject()
        for ((k, v) in ctx.getSharedPreferences(name, Context.MODE_PRIVATE).all) {
            if (!allowed(k) || v == null) continue
            val e = JSONObject()
            when (v) {
                is Boolean -> e.put("t", "b").put("v", v)
                is Int -> e.put("t", "i").put("v", v)
                is Long -> e.put("t", "l").put("v", v)
                is Float -> e.put("t", "f").put("v", v.toDouble())
                is String -> e.put("t", "s").put("v", v)
                is Set<*> -> e.put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            o.put(k, e)
        }
        return o
    }

    fun export(ctx: Context): String {
        val prefs = JSONObject()
        FILES.forEach { prefs.put(it, dump(ctx, it)) }
        val dev = ctx.createDeviceProtectedStorageContext()
        DEVICE_FILES.forEach { prefs.put("device:$it", dump(dev, it)) }
        return JSONObject().put("app", "Kapamilya Serena").put("format", 1)
            .put("version", try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" })
            .put("prefs", prefs).toString(2)
    }

    /** Returns how many settings were restored; throws when the file isn't a Serena settings file. */
    fun import(ctx: Context, text: String): Int {
        val root = JSONObject(text)
        require(root.optString("app") == "Kapamilya Serena") { "not a Serena settings file" }
        val prefs = root.getJSONObject("prefs")
        var count = 0
        val dev = ctx.createDeviceProtectedStorageContext()
        for (file in prefs.keys()) {
            val device = file.startsWith("device:")
            val name = file.removePrefix("device:")
            if (if (device) name !in DEVICE_FILES else name !in FILES) continue
            val ed = (if (device) dev else ctx).getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            val o = prefs.getJSONObject(file)
            for (k in o.keys()) {
                if (!allowed(k)) continue
                val e = o.getJSONObject(k)
                when (e.optString("t")) {
                    "b" -> ed.putBoolean(k, e.getBoolean("v"))
                    "i" -> ed.putInt(k, e.getInt("v"))
                    "l" -> ed.putLong(k, e.getLong("v"))
                    "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                    "s" -> ed.putString(k, e.getString("v"))
                    "ss" -> ed.putStringSet(k, e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
                    else -> continue
                }
                count++
            }
            ed.apply()
        }
        return count
    }
}
