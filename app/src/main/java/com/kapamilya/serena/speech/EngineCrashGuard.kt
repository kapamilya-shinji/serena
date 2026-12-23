package com.kapamilya.serena.speech

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log

/**
 * Keeps a broken voice engine from crashing Serena again and again (5.14.2).
 *
 * Before an offline engine (Kokoro, Meta MMS, Piper, Open JTalk) speaks, Serena writes down
 * which engine is running; when it finishes, the note is removed. If the app dies while an
 * engine is speaking (a crash in the engine's native code cannot be caught), the note is still
 * there at the next start, so Serena switches to Google's voice before speaking anything and
 * says once what happened. An engine error that can be caught does the same at once.
 */
object EngineCrashGuard {
    private const val TAG = "EngineCrashGuard"
    private const val PREFS = "serena_engine_guard"
    private const val KEY_RUNNING = "running_engine"
    private const val KEY_NOTICE = "fallback_notice_engine"
    private const val KEY_DISABLED = "disabled_engines"
    @Volatile private var checkedThisProcess = false

    /** Called (once per start) when Serena switched to Google; the service speaks the notice. */
    @Volatile var onFallback: ((String) -> Unit)? = null

    private fun prefs(ctx: Context): SharedPreferences {
        val c = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) ctx.applicationContext.createDeviceProtectedStorageContext() else ctx.applicationContext
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /**
     * Once per process: an engine that was still running when the last process died is put on a
     * skip list, so the TTS service doesn't crash on it again. Cleared when the user picks a mode.
     */
    private fun checkProcessStart(ctx: Context) {
        if (checkedThisProcess) return
        checkedThisProcess = true
        try {
            val p = prefs(ctx)
            val crashed = p.getString(KEY_RUNNING, null) ?: return
            val set = HashSet(p.getStringSet(KEY_DISABLED, emptySet()) ?: emptySet())
            set.add(crashed)
            p.edit().putStringSet(KEY_DISABLED, set).putString(KEY_NOTICE, crashed).commit()
        } catch (_: Throwable) {}
    }

    fun isDisabled(ctx: Context, engine: String): Boolean {
        checkProcessStart(ctx)
        return try { prefs(ctx).getStringSet(KEY_DISABLED, emptySet())?.contains(engine) == true } catch (_: Throwable) { false }
    }

    /** The user chose an engine mode themselves: give every engine another chance. */
    fun clearDisabled(ctx: Context) {
        try { prefs(ctx).edit().remove(KEY_DISABLED).commit() } catch (_: Throwable) {}
    }

    fun begin(ctx: Context, engine: String) {
        try { prefs(ctx).edit().putString(KEY_RUNNING, engine).commit() } catch (_: Throwable) {}
    }

    fun end(ctx: Context) {
        try { prefs(ctx).edit().remove(KEY_RUNNING).commit() } catch (_: Throwable) {}
    }

    /**
     * At startup: if the last run died inside an engine, switch the saved mode to Google.
     * Returns the engine that crashed, or null.
     */
    fun recoverAtStartup(ctx: Context, bridgePrefs: SharedPreferences): String? {
        return try {
            val p = prefs(ctx)
            val crashed = p.getString(KEY_RUNNING, null) ?: return null
            Log.w(TAG, "Last run ended inside the $crashed engine; switching to Google TTS.")
            val set = HashSet(p.getStringSet(KEY_DISABLED, emptySet()) ?: emptySet())
            set.add(crashed)
            p.edit().remove(KEY_RUNNING).putString(KEY_NOTICE, crashed).putStringSet(KEY_DISABLED, set).commit()
            checkedThisProcess = true
            switchToGoogle(bridgePrefs)
            crashed
        } catch (_: Throwable) { null }
    }

    /** A caught engine error: switch to Google now and tell the user. */
    fun failedNow(ctx: Context, bridgePrefs: SharedPreferences, engine: String) {
        try {
            switchToGoogle(bridgePrefs)
            prefs(ctx).edit().putString(KEY_NOTICE, engine).commit()
            consumeNotice(ctx)?.let { e -> onFallback?.invoke(e) }
        } catch (_: Throwable) {}
    }

    /** The engine to mention in a one-time notice, if any; clears it. */
    fun consumeNotice(ctx: Context): String? = try {
        val p = prefs(ctx)
        p.getString(KEY_NOTICE, null)?.also { p.edit().remove(KEY_NOTICE).apply() }
    } catch (_: Throwable) { null }

    private fun switchToGoogle(bridgePrefs: SharedPreferences) {
        bridgePrefs.edit().putString(KapamilyaVoiceBridge.KEY_ENGINE_MODE, KapamilyaEngineMode.GOOGLE.id).commit()
        // The TTS service (KapamilyaTtsDispatcher) reads its own copy of the mode.
    }
}
