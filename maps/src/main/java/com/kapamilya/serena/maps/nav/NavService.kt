package com.kapamilya.serena.maps.nav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import com.kapamilya.serena.maps.Lang
import com.kapamilya.serena.maps.Phrases
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.Fix
import com.kapamilya.serena.maps.core.HazardKind
import com.kapamilya.serena.maps.core.ManeuverKind
import com.kapamilya.serena.maps.core.NavEngine
import com.kapamilya.serena.maps.core.NavEvent
import com.kapamilya.serena.maps.core.NoRouteException
import com.kapamilya.serena.maps.core.Route
import com.kapamilya.serena.maps.net.MapServices
import com.kapamilya.serena.maps.ui.NavigationActivity
import java.util.concurrent.Executors

/** Keeps the guidance going with the screen off. Runs only while a route is being followed. */
class NavService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var words: Context
    private lateinit var phrases: Phrases
    private lateinit var services: MapServices
    private var speaker: Speaker? = null
    private var source: LocationSource? = null
    private var compass: Compass? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastFixAt = 0L
    private var gpsLostSaid = false
    private var placeSet = false
    private var rerouting = false
    private var lastRerouteAt = 0L
    private var rerouteFailures = 0
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        words = Lang.wrap(this)
        phrases = Phrases(words)
        services = MapServices(this)
        speaker = Speaker(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin()
            // The system expects the notification quickly after every foreground start, whatever the action.
            ACTION_STOP -> end(sayIt = true)
            ACTION_REPEAT -> repeat()
            ACTION_STATUS -> status()
            ACTION_NEXT -> sayNext()
            else -> if (!NavSession.running) stopSelf()
        }
        // After being killed there is no route to continue with, so do not come back silently.
        return START_NOT_STICKY
    }

    private fun begin() {
        val route = NavSession.preview
        createChannel()
        val n = notification(words.getString(R.string.nav_starting))
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTE_ID, n)
        if (route == null || !LocationSource.hasPermission(this)) {
            end(sayIt = false)
            return
        }
        source?.stop()
        compass?.stop()
        main.removeCallbacksAndMessages(null)
        stopped = false
        NavSession.engine = NavEngine(route, if (Prefs.reassure(this)) 120_000L else 0L)
        NavSession.mode = route.mode
        NavSession.running = true
        NavSession.voice = speaker
        NavSession.finished = false
        placeSet = false
        gpsLostSaid = false
        rerouting = false
        rerouteFailures = 0
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KapamilyaSerenaMaps:nav")
        }
        wakeLock?.let { if (!it.isHeld) it.acquire(6 * 60 * 60 * 1000L) }
        compass = Compass(this).also { it.start() }
        lastFixAt = SystemClock.elapsedRealtime()
        source = LocationSource(this) { onFix(it) }.also {
            if (!it.start(if (route.mode == com.kapamilya.serena.maps.core.TravelMode.WALK) 1000L else 700L)) say(words.getString(R.string.err_location_off), true)
        }
        main.postDelayed(watch, 5_000)
        NavSession.changed()
    }

    private fun onFix(fix: Fix) {
        val engine = NavSession.engine ?: return
        if (stopped) return
        lastFixAt = SystemClock.elapsedRealtime()
        NavSession.lastFix = fix
        if (gpsLostSaid) {
            gpsLostSaid = false
            say(words.getString(R.string.say_gps_back), false)
        }
        if (!placeSet) {
            placeSet = true
            compass?.setPlace(fix.position)
        }
        for (e in engine.onFix(fix)) handle(e, engine)
        updateNotification()
        NavSession.changed()
    }

    private fun handle(e: NavEvent, engine: NavEngine) {
        val signals = e is NavEvent.HazardAhead && e.hazard.hasSignals && Prefs.signals(this)
        if (e is NavEvent.HazardAhead && !signals && !Prefs.crossings(this) &&
            (e.hazard.kind == HazardKind.CROSSING_NEAR || e.hazard.kind == HazardKind.JUNCTION)
        ) return
        // With the signals switched off, a crosswalk beside the way is said once, as before.
        if (e is NavEvent.HazardAhead && !signals && e.imminent && e.hazard.hasSignals && e.hazard.kind != HazardKind.CROSSING_ON_ROUTE) return
        val heading = NavSession.lastFix?.bearing ?: compass?.heading
        if (e is NavEvent.Started) {
            val first = engine.next ?: return
            say(phrases.start(engine.route, heading, first, engine.distanceToNext, engine.along), false)
            return
        }
        when (e) {
            is NavEvent.Now -> vibrateFor(e.maneuver.kind)
            is NavEvent.Arrived, is NavEvent.OffRoute, NavEvent.WrongWay -> vibrate(longArrayOf(0, 400, 150, 400))
            is NavEvent.HazardAhead -> if (e.imminent) vibrate(longArrayOf(0, 80, 80, 80, 80, 80))
            else -> Unit
        }
        val text = if (signals) phrases.signals(e as NavEvent.HazardAhead, Prefs.crossings(this)) else phrases.event(e, engine.route.mode, heading)
        say(text, e is NavEvent.Now || e is NavEvent.OffRoute || e is NavEvent.WrongWay)
        if (e is NavEvent.OffRoute) reroute()
        if (e is NavEvent.Arrived) {
            NavSession.finished = true
            finishSoon()
        }
    }

    // ------------------------------------------------------------ new route

    private fun reroute() {
        val fix = NavSession.lastFix ?: return
        val engine = NavSession.engine ?: return
        if (rerouting || stopped) return
        val now = SystemClock.elapsedRealtime()
        // At least 15 seconds between two requests, more after failures, to go easy on the free servers.
        val pause = minOf(15_000L shl rerouteFailures.coerceAtMost(3), 120_000L)
        val wait = lastRerouteAt + pause - now
        rerouting = true
        val task = Runnable {
            val from = NavSession.lastFix ?: fix
            lastRerouteAt = SystemClock.elapsedRealtime()
            val options = Prefs.options(this)
            worker.execute {
                var route: Route? = null
                var none = false
                try {
                    route = services.route(from.position, engine.route.destination, engine.route.mode, options, from.bearing)
                } catch (_: NoRouteException) {
                    none = true
                } catch (_: Exception) {
                }
                main.post { onRerouted(route, none) }
                val r = route
                if (r != null) {
                    val h = services.hazards(r)
                    if (h != null) main.post { addHazards(r, r.withHazards(h, true)) }
                }
            }
        }
        if (wait > 0 && lastRerouteAt > 0) main.postDelayed(task, wait) else task.run()
    }

    private fun onRerouted(route: Route?, none: Boolean) {
        rerouting = false
        if (stopped) return
        if (route == null) {
            rerouteFailures++
            if (rerouteFailures == 1 || rerouteFailures % 4 == 0) {
                say(words.getString(if (none) R.string.err_no_route else R.string.say_reroute_failed), false)
            }
            // Still away from the route: try again later. The old route stays usable meanwhile.
            if (NavSession.engine?.offRoute == true && !none) reroute()
            return
        }
        rerouteFailures = 0
        val e = NavEngine(route, if (Prefs.reassure(this)) 120_000L else 0L)
        NavSession.engine = e
        // Which way to go follows with the next position, one second later.
        say(words.getString(R.string.say_new_route), true)
        NavSession.changed()
    }

    /** Crosswalk data comes a little later than the route itself; put it in without starting over. */
    private fun addHazards(old: Route, better: Route) {
        val e = NavSession.engine ?: return
        if (stopped || e.route !== old) return
        val fresh = NavEngine(better, if (Prefs.reassure(this)) 120_000L else 0L)
        if (e.isJoined) fresh.resumeAt(e.along, NavSession.lastFix?.timeMs ?: SystemClock.elapsedRealtime())
        NavSession.engine = fresh
        NavSession.changed()
    }

    // ------------------------------------------------------------ GPS watch

    private val watch = object : Runnable {
        override fun run() {
            if (stopped) return
            val silent = SystemClock.elapsedRealtime() - lastFixAt
            if (silent > 20_000 && !gpsLostSaid) {
                gpsLostSaid = true
                say(words.getString(if (LocationSource.isEnabled(this@NavService)) R.string.say_gps_lost else R.string.err_location_off), false)
            }
            main.postDelayed(this, 5_000)
        }
    }

    // ------------------------------------------------------------ asked by the person

    private fun repeat() = speaker?.say(NavSession.lastText.ifBlank { words.getString(R.string.nav_starting) }, true)

    private fun sayNext() {
        val e = NavSession.engine ?: return
        val next = e.next ?: return
        say(phrases.event(NavEvent.GoOn(e.distanceToNext, next), e.route.mode), true, remember = false)
    }

    private fun status() {
        val e = NavSession.engine ?: return
        val fix = NavSession.lastFix
        if (fix == null) {
            say(words.getString(R.string.say_no_position_yet), true, remember = false)
            return
        }
        val gap = words.getString(R.string.sentence_gap)
        val text = StringBuilder(words.getString(R.string.nav_remaining, phrases.distance(e.remaining), phrases.duration(e.remainingSeconds)))
        text.append(gap).append(words.getString(R.string.accuracy_line, phrases.distance(fix.accuracy)))
        say(text.toString(), true, remember = false)
        worker.execute {
            val address = try {
                services.address(fix.position, Lang.locale(this))
            } catch (_: Exception) {
                ""
            }
            if (address.isNotBlank()) main.post { say(words.getString(R.string.here_address, address), false, remember = false) }
        }
    }

    // ------------------------------------------------------------ voice, vibration, notification

    private fun say(text: String, urgent: Boolean, remember: Boolean = true) {
        if (remember) NavSession.lastText = text
        speaker?.say(text, urgent)
        NavSession.changed()
    }

    /** One long buzz for left, two short ones for right. */
    private fun vibrateFor(kind: ManeuverKind) = when (kind) {
        ManeuverKind.RIGHT, ManeuverKind.SLIGHT_RIGHT, ManeuverKind.SHARP_RIGHT, ManeuverKind.KEEP_RIGHT,
        ManeuverKind.RAMP_RIGHT, ManeuverKind.EXIT_RIGHT -> vibrate(longArrayOf(0, 150, 150, 150))
        ManeuverKind.LEFT, ManeuverKind.SLIGHT_LEFT, ManeuverKind.SHARP_LEFT, ManeuverKind.KEEP_LEFT,
        ManeuverKind.RAMP_LEFT, ManeuverKind.EXIT_LEFT -> vibrate(longArrayOf(0, 600))
        else -> Unit
    }

    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray) {
        if (!Prefs.vibrate(this)) return
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        val attributes = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).build()
        if (v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(pattern, -1), attributes)
    }

    private fun createChannel() {
        val c = NotificationChannel(CHANNEL, words.getString(R.string.nav_channel), NotificationManager.IMPORTANCE_LOW)
        c.setSound(null, null)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(c)
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, NavigationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE
        )
        fun act(a: String, label: Int): Notification.Action {
            val pi = PendingIntent.getService(this, a.hashCode(), Intent(this, NavService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Action.Builder(null, words.getString(label), pi).build()
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_nav)
            .setContentTitle(words.getString(R.string.nav_title, NavSession.destination?.let { phrases.placeName(it) } ?: ""))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(act(ACTION_REPEAT, R.string.nav_repeat))
            .addAction(act(ACTION_STATUS, R.string.nav_status))
            .addAction(act(ACTION_STOP, R.string.nav_stop))
            .build()
    }

    private var noteText = ""
    private fun updateNotification() {
        val e = NavSession.engine ?: return
        val text = words.getString(R.string.nav_remaining, phrases.distance(e.remaining), phrases.duration(e.remainingSeconds))
        // Only when the words change; a screen reader would otherwise find a new notification every second.
        if (text == noteText) return
        noteText = text
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTE_ID, notification(text))
    }

    // ------------------------------------------------------------ end

    private fun finishSoon() {
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        speaker?.shutdownWhenDone()
        speaker = null
        stopSelf()
    }

    private fun end(sayIt: Boolean) {
        val was = NavSession.running
        release()
        speaker?.stop()
        if (sayIt && was) {
            NavSession.lastText = words.getString(R.string.nav_stopped)
            speaker?.say(NavSession.lastText, true)
            speaker?.shutdownWhenDone()
        } else {
            speaker?.shutdown()
        }
        speaker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        NavSession.changed()
    }

    private fun release() {
        stopped = true
        NavSession.running = false
        NavSession.voice = null
        main.removeCallbacksAndMessages(null)
        source?.stop()
        source = null
        compass?.stop()
        compass = null
        wakeLock?.let { if (it.isHeld) it.release() }
        NavSession.changed()
    }

    override fun onDestroy() {
        if (!stopped) release()
        speaker?.shutdown()
        speaker = null
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "navigation"
        private const val NOTE_ID = 1
        const val ACTION_START = "com.kapamilya.serena.maps.START"
        const val ACTION_STOP = "com.kapamilya.serena.maps.STOP"
        const val ACTION_REPEAT = "com.kapamilya.serena.maps.REPEAT"
        const val ACTION_STATUS = "com.kapamilya.serena.maps.STATUS"
        const val ACTION_NEXT = "com.kapamilya.serena.maps.NEXT"

        /** Needs the precise location; without it Android would not let the service run. */
        fun start(c: Context) {
            if (!LocationSource.hasPermission(c)) return
            c.startForegroundService(Intent(c, NavService::class.java).setAction(ACTION_START))
        }

        /** Only while guidance is running, so a plain service call is enough. */
        fun send(c: Context, action: String) {
            if (!NavSession.running) return
            c.startService(Intent(c, NavService::class.java).setAction(action))
        }
    }
}
