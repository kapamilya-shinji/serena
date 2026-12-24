package com.kapamilya.serena.launcher

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kapamilya.serena.launcher.core.NotificationTally
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** The latest number of notifications per app, or null when it is not known. Main thread only. */
object NotificationCounts {
    var perApp: Map<String, Int>? = null
        private set
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    val total: Int get() = perApp?.values?.sum() ?: 0
    fun of(packageName: String): Int = perApp?.get(packageName) ?: 0

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun update(new: Map<String, Int>?) {
        if (new == perApp) return
        perApp = new
        for (l in listeners) quietly { l() }
    }

    fun isAllowed(context: Context): Boolean = quietly {
        val me = ComponentName(context, NotificationCountService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(me)
        } else {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    } ?: false
}

/**
 * Counts notifications. It looks at which app each one belongs to and whether it is an ongoing one or
 * a group summary. It never reads a title or a text, stores nothing, and the app cannot go online.
 */
class NotificationCountService : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var connected = false
    private var waiting = false
    private val recount = Runnable {
        waiting = false
        quietly { worker.execute { quietly { countNow() } } }
    }

    override fun onListenerConnected() {
        connected = true
        soon()
    }

    override fun onListenerDisconnected() {
        connected = false
        main.post { NotificationCounts.update(null) }
        quietly { requestRebind(ComponentName(this, NotificationCountService::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = soon()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = soon()

    override fun onDestroy() {
        connected = false
        main.removeCallbacks(recount)
        quietly { worker.shutdown() }
        super.onDestroy()
    }

    /** At most about one count a second, however many notifications come in. */
    private fun soon() {
        main.post {
            if (!waiting) {
                waiting = true
                main.postDelayed(recount, 800)
            }
        }
    }

    private fun countNow() {
        if (!connected) return
        val items = activeNotifications.orEmpty().mapNotNull { sbn ->
            quietly {
                val flags = sbn.notification?.flags ?: 0
                NotificationTally.Item(
                    packageName = sbn.packageName,
                    isGroupSummary = flags and Notification.FLAG_GROUP_SUMMARY != 0,
                    groupKey = sbn.groupKey,
                    isOngoing = sbn.isOngoing
                )
            }
        }
        val counts = NotificationTally.count(items, packageName)
        main.post { if (connected) NotificationCounts.update(counts) }
    }
}
