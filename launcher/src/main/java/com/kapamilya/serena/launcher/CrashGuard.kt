package com.kapamilya.serena.launcher

import android.annotation.SuppressLint
import android.content.Context
import com.kapamilya.serena.launcher.core.CrashPolicy
import java.io.File

/**
 * Remembers when the home screen stopped by itself, so the next start can be a simpler one.
 *
 * Two signals: the crash handler (ordinary errors) and a small marker file that exists only during
 * the first seconds of the home screen (native crashes and freezes, which no handler sees).
 */
object CrashGuard {
    private const val STORE = "crash_guard"
    private const val KEY = "failures"
    private const val MARKER = "home_starting"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            quietly {
                record(app)
                marker(app).delete()
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    /** Call once when the home screen is created; counts an unfinished earlier start as a failure. */
    fun modeForThisStart(context: Context): CrashPolicy.Mode {
        val app = context.applicationContext
        if (quietly { marker(app).delete() } == true) quietly { record(app) }
        return quietly { CrashPolicy.mode(failures(app), System.currentTimeMillis()) }
            ?: CrashPolicy.Mode.NORMAL
    }

    fun startBegan(context: Context) {
        quietly { marker(context.applicationContext).createNewFile() }
    }

    fun startWentWell(context: Context) {
        quietly { marker(context.applicationContext).delete() }
    }

    fun forget(context: Context) {
        quietly { store(context.applicationContext).edit().remove(KEY).apply() }
    }

    fun failures(context: Context): List<Long> =
        CrashPolicy.decode(store(context).getString(KEY, null))

    @SuppressLint("ApplySharedPref") // The process is about to die; apply() might not reach the disk.
    fun record(context: Context, now: Long = System.currentTimeMillis()) {
        val list = CrashPolicy.recent(failures(context), now) + now
        store(context).edit().putString(KEY, CrashPolicy.encode(list)).commit()
    }

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    private fun marker(context: Context) = File(context.filesDir, MARKER)
}
