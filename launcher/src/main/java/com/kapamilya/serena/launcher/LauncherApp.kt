package com.kapamilya.serena.launcher

import android.app.Application

/** Does almost nothing on purpose: an error here could not be caught by the home screen's own guard. */
class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        quietly { CrashGuard.install(this) }
    }
}
