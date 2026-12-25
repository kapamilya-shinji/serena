package com.kapamilya.serena

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 5.15.22 (Shinji: the phone could no longer be controlled at all, "操縦不能"): while Serena runs, Android
 * sends every touch to Serena. If Serena's main thread stops answering, the phone goes dead, and Android
 * shows no "not responding" box for a screen reader. This watchdog asks the main thread to answer every two
 * seconds (starting 30 s after Serena starts); if it has not answered for 20 s, it writes what the main thread was doing to the crash log
 * (so the next bug report shows it) and closes Serena, at most once in 10 minutes. Android then takes the touch back and starts Serena
 * again.
 */
object MainThreadWatchdog {
    private const val LIMIT_MS = 20_000L
    /** Serena may be busy while it starts; the watch begins a little later. */
    private const val START_DELAY_MS = 30_000L
    /** Never close Serena twice within this time, so a slow phone can't end up in a loop. */
    private const val QUIET_AFTER_KILL_MS = 10 * 60_000L
    private const val PREFS = "serena_watchdog"
    @Volatile private var lastAnswer = SystemClock.uptimeMillis()
    @Volatile private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext ?: ctx
        val main = Handler(Looper.getMainLooper())
        Thread({
            try { Thread.sleep(START_DELAY_MS) } catch (_: InterruptedException) { return@Thread }
            lastAnswer = SystemClock.uptimeMillis()
            var recorded = false
            while (true) {
                try {
                    main.post { lastAnswer = SystemClock.uptimeMillis() }
                    Thread.sleep(2000)
                    val silent = SystemClock.uptimeMillis() - lastAnswer
                    if (silent > LIMIT_MS) {
                        val prefs = SafeContextUtils.getSafeSharedPreferences(app, PREFS)
                        val lastKill = prefs.getLong("last_kill", 0L)
                        val now = System.currentTimeMillis()
                        if (!recorded) { record(app, silent); recorded = true }
                        if (now - lastKill > QUIET_AFTER_KILL_MS || now < lastKill) {
                            prefs.edit().putLong("last_kill", now).commit()
                            android.os.Process.killProcess(android.os.Process.myPid())
                        }
                    } else recorded = false
                } catch (_: InterruptedException) {
                    return@Thread
                } catch (_: Throwable) {}
            }
        }, "serena-main-watchdog").apply { isDaemon = true; start() }
    }

    private fun record(ctx: Context, silentMs: Long) {
        try {
            val stack = Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "    at $it" }
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.JAPAN).format(Date())
            val report = "=== Serena: the main thread stopped answering ===\n日時: $time\n" +
                "版: ${try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Throwable) { "?" }}\n" +
                "答えなかった時間: ${silentMs / 1000}秒\n--- main thread ---\n$stack\n"
            val safe = SafeContextUtils.getSafeContext(ctx)
            File(safe.filesDir, SerenaApp.CRASH_REPORT_FILE).writeText(report)
            SafeContextUtils.getSafeSharedPreferences(ctx, SerenaApp.PREFS_CRASH).edit().putBoolean(SerenaApp.KEY_HAS_CRASH, true).commit()
        } catch (_: Throwable) {}
    }
}
