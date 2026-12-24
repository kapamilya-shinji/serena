package com.kapamilya.serena.launcher

import android.util.Log

internal const val TAG = "SerenaLauncher"

/** Runs an extra that the home screen can live without. Whatever goes wrong, the screen stays up. */
internal inline fun <T> quietly(block: () -> T): T? = try {
    block()
} catch (e: Throwable) {
    // Only the kind of error and the place, never app names or anything from a notification.
    Log.w(TAG, "skipped: ${e.javaClass.simpleName} at ${e.stackTrace.firstOrNull()}")
    null
}
