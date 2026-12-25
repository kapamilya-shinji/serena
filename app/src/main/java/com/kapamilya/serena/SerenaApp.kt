package com.kapamilya.serena

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SerenaApp
 *
 * アプリケーション全体のライフサイクル管理と、不意のクラッシュ（Uncaught Exception）を
 * 100%捕捉して端末内に詳細診断ログとして自動保存するクラッシュセーフティハブ。
 * Direct Boot (LOCKED_BOOT_COMPLETED) 時も DeviceProtectedStorage で安全に動作。
 */
class SerenaApp : Application() {

    companion object {
        /**
         * Application context for resource lookups from companion objects
         * and other scopes without an instance Context (set in onCreate).
         */
        @Volatile
        lateinit var appContext: Context
            private set

        private const val TAG = "SerenaApp"
        const val CRASH_REPORT_FILE = "serena_last_crash.txt"
        const val PREFS_CRASH = "serena_crash_prefs"
        const val KEY_HAS_CRASH = "has_crash_report"

        fun getLastCrashReport(context: Context): String? {
            return try {
                val safeCtx = context.getSafeContext()
                val file = File(safeCtx.filesDir, CRASH_REPORT_FILE)
                if (file.exists() && file.length() > 0) {
                    file.readText()
                } else null
            } catch (_: Exception) {
                null
            }
        }

        fun clearCrashReport(context: Context) {
            try {
                val safeCtx = context.getSafeContext()
                val file = File(safeCtx.filesDir, CRASH_REPORT_FILE)
                if (file.exists()) file.delete()
                val prefs = context.getSafeSharedPreferences(PREFS_CRASH, Context.MODE_PRIVATE)
                prefs.edit().putBoolean(KEY_HAS_CRASH, false).apply()
            } catch (_: Exception) {}
        }
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        setupGlobalCrashHandler()
    }

    private fun setupGlobalCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // 5.15.1: decided inside the try below. Before, the hand-off to Android's handler sat in a
            // finally block, so it ran even for the worker-thread errors meant to be survived, and
            // Serena closed anyway.
            var survive = false
            try {
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                throwable.printStackTrace(pw)
                val stackTrace = sw.toString()

                val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.JAPAN).format(Date())
                val report = """
                    === Serena 自動クラッシュ診断ログ ===
                    日時: $timeStr
                    端末: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})
                    OS: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, Codename: ${Build.VERSION.CODENAME})
                    スレッド: ${thread.name} (ID: ${thread.id})
                    例外種別: ${throwable.javaClass.name}
                    メッセージ: ${throwable.message ?: "なし"}
                    
                    --- スタックトレース ---
                    $stackTrace
                    =======================================
                """.trimIndent()

                Log.e(TAG, "FATAL CRASH INTERCEPTED:\n$report")

                // クラッシュログをファイルに永続化（Direct Boot 対応 DeviceProtectedStorage 優先）
                try {
                    val safeCtx = getSafeContext()
                    val crashFile = File(safeCtx.filesDir, CRASH_REPORT_FILE)
                    crashFile.writeText(report)
                } catch (_: Exception) {}

                val prefs = getSafeSharedPreferences(PREFS_CRASH, Context.MODE_PRIVATE)
                prefs.edit().putBoolean(KEY_HAS_CRASH, true).apply()

                // SecurityException / ConcurrentModificationException / IPC例外 / ワーカースレッド例外の自己治癒・プロセス生存防衛
                val isSecurity = throwable is SecurityException || (throwable.cause is SecurityException)
                val isConcurrent = throwable is ConcurrentModificationException || (throwable.cause is ConcurrentModificationException)
                val isDeadObject = throwable.javaClass.name.contains("DeadObjectException") || throwable.javaClass.name.contains("RemoteException")
                val isNonMainThread = thread != android.os.Looper.getMainLooper().thread

                // 5.15.22 (Shinji: the phone could no longer be controlled at all): an error that reaches here on
                // the MAIN thread has already ended its message loop. "Surviving" it left Serena alive but deaf:
                // Android kept sending every touch to Serena, and nothing answered. So only errors on other
                // threads are survived now; on the main thread Serena closes, Android takes the touch back and
                // starts Serena again.
                if (isNonMainThread) {
                    Log.w(TAG, "Critical Service Shield: Prevented fatal process death for ${throwable.javaClass.simpleName} on thread ${thread.name}. Serena accessibility service remains fully alive.")
                    survive = true
                    return@setDefaultUncaughtExceptionHandler
                }

                // 真に回避不能なメインスレッド致命的クラッシュ時は終了音＋タガログ語のシャットダウン挨拶を発声
                try {
                    SerenaScreenReaderService.instance?.speakShutdownGreetingOnCrash()
                } catch (_: Exception) {}
            } catch (e: Exception) {
                Log.e(TAG, "Error handling crash log: ${e.message}")
            } finally {
                // デフォルトのハンドラーへ委譲（真に回避不能なメインスレッド例外のみ）
                if (!survive) defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
