package com.kapamilya.serena.launcher.home

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.kapamilya.serena.launcher.NotificationCountService
import com.kapamilya.serena.launcher.Prefs
import com.kapamilya.serena.launcher.R
import com.kapamilya.serena.launcher.quietly

/** Asks for notification access: first the reason, then Android's own screen. Saying no is fine. */
internal object NotificationAccess {
    fun explain(activity: Activity, afterNo: () -> Unit): AlertDialog.Builder =
        AlertDialog.Builder(activity)
            .setTitle(R.string.notification_access_title)
            .setMessage(R.string.notification_access_explain)
            .setPositiveButton(R.string.notification_access_open) { _, _ -> open(activity) }
            .setNegativeButton(R.string.notification_access_no) { _, _ ->
                quietly {
                    Prefs(activity).showNotifications = false
                    afterNo()
                    Screens.sayRes(activity, R.string.notification_access_hidden)
                }
            }

    fun open(activity: Activity) {
        val me = ComponentName(activity, NotificationCountService::class.java)
        val direct = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) quietly {
            activity.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString())
            )
            true
        } else null
        if (direct == true) return
        quietly { activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); true }
            ?: Screens.sayRes(activity, R.string.nothing_to_open)
    }
}
