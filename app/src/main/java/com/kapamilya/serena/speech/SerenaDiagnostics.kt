package com.kapamilya.serena.speech

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short log of why a voice engine could not load (5.15.1), kept on the phone so the
 * bug report can include it. Holds only engine names and error messages, never what was read aloud.
 */
object SerenaDiagnostics {
    private const val TAG = "SerenaDiagnostics"
    private const val FILE = "serena_engine_errors.txt"
    private const val MAX_LINES = 30

    private fun file(ctx: Context): File {
        val c = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) ctx.applicationContext.createDeviceProtectedStorageContext() else ctx.applicationContext
        return File(c.filesDir, FILE)
    }

    @Synchronized
    fun record(ctx: Context, engine: String, t: Throwable?, note: String? = null) {
        try {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val what = buildString {
                append(time).append(" [").append(appVersion(ctx)).append("] ").append(engine).append(": ")
                if (note != null) append(note).append(' ')
                if (t != null) append(t.javaClass.simpleName).append(": ").append(shorten((t.message ?: "").replace('\n', ' ')))
            }
            Log.w(TAG, what)
            val f = file(ctx)
            val lines = (if (f.isFile) f.readLines() else emptyList()) + what
            f.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
        } catch (_: Throwable) {}
    }

    /**
     * 5.15.5: long native errors (LiteRT-LM nests the real reason at the very end) keep their start
     * and their end, so the innermost reason is never cut off.
     */
    private fun shorten(m: String): String =
        if (m.length <= 1500) m else m.take(400) + " … " + m.takeLast(1100)

    private var versionCache: String? = null
    private fun appVersion(ctx: Context): String = versionCache ?: try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        (pi.versionName ?: "?").also { versionCache = it }
    } catch (_: Throwable) { "?" }

    fun recent(ctx: Context): String = try {
        file(ctx).takeIf { it.isFile }?.readText()?.trim().orEmpty()
    } catch (_: Throwable) { "" }

    /** Android 11+: how Serena's last few processes ended (a crash inside native code shows here). */
    fun lastExits(ctx: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5).joinToString("\n") { e ->
                val reason = when (e.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "crash (Java)"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash (native code)"
                    ApplicationExitInfo.REASON_ANR -> "not responding"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "too much resource use"
                    ApplicationExitInfo.REASON_SIGNALED -> "signal ${e.status}"
                    ApplicationExitInfo.REASON_EXIT_SELF -> "exited itself (status ${e.status})"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "stopped by user"
                    else -> "reason ${e.reason}"
                }
                "${fmt.format(Date(e.timestamp))} ${e.processName}: $reason, pss=${e.pss / 1024} MB${e.description?.let { ", $it" } ?: ""}"
            } + nativeCrashDetails(am, ctx)
        } catch (_: Throwable) { "" }
    }

    /**
     * 5.15.2: for the newest crash inside native code (Android 12+), the readable parts of Android's
     * crash record: the signal, the abort message and which libraries and functions were running.
     * The record is binary, so only text runs are kept; it holds no screen content.
     */
    private fun nativeCrashDetails(am: ActivityManager, ctx: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return ""
        return try {
            val e = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
                .firstOrNull { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE } ?: return ""
            val bytes = e.traceInputStream?.use { it.readBytes() } ?: return ""
            val runs = ArrayList<String>()
            val sb = StringBuilder()
            fun flush() {
                if (sb.length >= 6) runs.add(sb.toString())
                sb.setLength(0)
            }
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                if (c in 0x20..0x7E) sb.append(c.toChar()) else flush()
            }
            flush()
            val keep = runs.filter { r ->
                ".so" in r || "SIG" in r || "abort" in r.lowercase(Locale.ROOT) || "Abort" in r ||
                    r.startsWith("_Z") || "sherpa" in r || "onnx" in r || "jieba" in r || "espeak" in r || "kokoro" in r.lowercase(Locale.ROOT)
            }.distinct().take(40)
            if (keep.isEmpty()) "" else "\nNative crash details (newest):\n" + keep.joinToString("\n").take(2500)
        } catch (_: Throwable) { "" }
    }

    /** True when [t] looks like running out of memory. */
    fun isMemory(t: Throwable): Boolean {
        if (t is OutOfMemoryError) return true
        val m = (t.message ?: "").lowercase(Locale.ROOT)
        return "bad_alloc" in m || "allocate" in m || "out of memory" in m || "oom" in m
    }

    /** True when [t] looks like a missing or damaged model file. */
    fun isBrokenFile(t: Throwable): Boolean {
        val m = (t.message ?: "").lowercase(Locale.ROOT)
        return "protobuf" in m || "no such file" in m || "invalid_protobuf" in m || "failed to load model" in m ||
            "load model" in m || t is java.io.FileNotFoundException || t is org.json.JSONException
    }
}
