package com.kapamilya.serena.maps.nav

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.kapamilya.serena.maps.core.Fix
import com.kapamilya.serena.maps.core.LatLng

/** Positions from the phone, without Google Play services. */
class LocationSource(private val context: Context, private val onFix: (Fix) -> Unit) : LocationListener {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var last: Location? = null
    private var running = false

    /** false when location is switched off on the phone. */
    @SuppressLint("MissingPermission")
    fun start(intervalMs: Long = 1000L): Boolean {
        if (running) return true
        if (!hasPermission(context)) return false
        var any = false
        for (p in providers(manager)) {
            try {
                if (!manager.isProviderEnabled(p)) continue
                manager.requestLocationUpdates(p, intervalMs, 0f, this, Looper.getMainLooper())
                any = true
            } catch (_: IllegalArgumentException) {
            } catch (_: SecurityException) {
            }
        }
        running = any
        return any
    }

    fun stop() {
        running = false
        manager.removeUpdates(this)
    }

    override fun onLocationChanged(location: Location) {
        val old = last
        // The network position is far rougher than GPS; ignore it while a fresh better one is there.
        if (old != null && location.provider != old.provider) {
            val ageMs = (location.elapsedRealtimeNanos - old.elapsedRealtimeNanos) / 1_000_000
            if (ageMs < 8_000 && location.accuracy > old.accuracy * 1.5f) return
        }
        last = location
        onFix(toFix(location))
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    companion object {
        fun hasPermission(c: Context): Boolean =
            c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** Approximate location only: good enough to look around, not to navigate. */
        fun hasCoarseOnly(c: Context): Boolean = !hasPermission(c) &&
            c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun isEnabled(c: Context): Boolean {
            val m = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            return providers(m).any { p -> try { m.isProviderEnabled(p) } catch (_: IllegalArgumentException) { false } }
        }

        private fun providers(m: LocationManager): List<String> {
            val all = m.allProviders
            val wanted = ArrayList<String>()
            if (Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in all) wanted.add(LocationManager.FUSED_PROVIDER)
            if (LocationManager.GPS_PROVIDER in all) wanted.add(LocationManager.GPS_PROVIDER)
            if (wanted.isEmpty() || LocationManager.FUSED_PROVIDER !in wanted) {
                if (LocationManager.NETWORK_PROVIDER in all) wanted.add(LocationManager.NETWORK_PROVIDER)
            }
            return wanted
        }

        fun toFix(l: Location): Fix {
            val bearingOk = l.hasBearing() && l.hasSpeed() && l.speed > 0.7f &&
                (!l.hasBearingAccuracy() || l.bearingAccuracyDegrees < 40f)
            return Fix(
                LatLng(l.latitude, l.longitude),
                if (l.hasAccuracy()) l.accuracy.toDouble() else 100.0,
                l.elapsedRealtimeNanos / 1_000_000,
                if (l.hasSpeed()) l.speed.toDouble() else null,
                if (bearingOk) l.bearing.toDouble() else null
            )
        }

        /**
         * One position now. Waits up to [timeoutMs] for a good one and gives back the best it got,
         * or null. [done] runs on the main thread.
         */
        fun once(c: Context, timeoutMs: Long = 15_000, goodAccuracy: Double = 20.0, done: (Fix?) -> Unit): () -> Unit {
            val handler = Handler(Looper.getMainLooper())
            var best: Fix? = null
            var finished = false
            var source: LocationSource? = null
            fun finish() {
                if (finished) return
                finished = true
                handler.removeCallbacksAndMessages(null)
                source?.stop()
                done(best)
            }
            source = LocationSource(c.applicationContext) { fix ->
                // A position the phone remembered from minutes ago is not "now".
                if (SystemClock.elapsedRealtime() - fix.timeMs < 10_000) {
                    if (best == null || fix.accuracy <= best!!.accuracy) best = fix
                    if (fix.accuracy <= goodAccuracy) finish()
                }
            }
            if (!source.start(500)) {
                handler.post { finish() }
            } else {
                handler.postDelayed({ finish() }, timeoutMs)
            }
            return {
                finished = true
                handler.removeCallbacksAndMessages(null)
                source.stop()
            }
        }
    }
}
