package com.kapamilya.serena.timer

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService

/**
 * 5.15.63: reads only the clock app's counting-down timer notifications (its end time, never other apps'
 * notifications, nothing kept), to say 「タイマー、残り1分です」 and to answer "how long is left on the timer".
 * Works once the user turns on notification access for Serena.
 */
class SerenaTimerListener : NotificationListenerService() {

    private val main = Handler(Looper.getMainLooper())
    private val tick = Runnable { check() }

    override fun onListenerConnected() {
        instance = this
        watch.clear()
        try { activeNotifications?.forEach { onNotificationPosted(it) } } catch (_: Exception) {}
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        main.removeCallbacks(tick)
        watch.clear()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in CLOCK_PACKAGES) return
        val n = sbn.notification
        val counting = n.extras?.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false) == true &&
            n.extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true && n.`when` > System.currentTimeMillis()
        if (counting) watch.running(sbn.key, n.`when`, System.currentTimeMillis()) else watch.gone(sbn.key)
        schedule()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName !in CLOCK_PACKAGES) return
        watch.gone(sbn.key)
        schedule()
    }

    private fun schedule() {
        main.removeCallbacks(tick)
        val now = System.currentTimeMillis()
        check()
        val next = watch.nextCheckAtMs(now) ?: return
        main.postDelayed(tick, (next - now).coerceAtLeast(500L))
    }

    private fun check() {
        val now = System.currentTimeMillis()
        if (watch.dueOneMinute(now).isNotEmpty()) {
            val s = SerenaScreenReaderService.instance
            s?.speak(getString(R.string.timer_one_minute_left), TextToSpeech.QUEUE_ADD)
        }
        val next = watch.nextCheckAtMs(now)
        if (next != null) { main.removeCallbacks(tick); main.postDelayed(tick, (next - now).coerceAtLeast(500L)) }
    }

    companion object {
        /** Clock apps whose timer notifications are read: Google's, AOSP's, Samsung's. */
        val CLOCK_PACKAGES = setOf("com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage")
        @Volatile var instance: SerenaTimerListener? = null
        private val watch = TimerWatch()

        /** Seconds left on running clock timers, soonest first; null when Serena can't see the clock app's timers. */
        fun secondsLeft(): List<Long>? = if (instance == null) null else watch.secondsLeft(System.currentTimeMillis())

        fun isEnabled(ctx: android.content.Context): Boolean = try {
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        } catch (_: Exception) { false }
    }
}
