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
 * seconds; if it has not answered for [LIMIT_MS], it writes what the main thread was doing to the crash log
 * (so the next bug report shows it) and closes Serena. Android then takes the touch back and starts Serena
 * again.
 */
object MainThreadWatchdog {
    private const val LIMIT_MS = 12_000L
    @Volatile private var lastAnswer = SystemClock.uptimeMillis()
    @Volatile private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext ?: ctx
        val main = Handler(Looper.getMainLooper())
        Thread({
            while (true) {
                try {
                    main.post { lastAnswer = SystemClock.uptimeMillis() }
                    Thread.sleep(2000)
                    val silent = SystemClock.uptimeMillis() - lastAnswer
                    if (silent > LIMIT_MS) {
                        record(app, silent)
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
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
