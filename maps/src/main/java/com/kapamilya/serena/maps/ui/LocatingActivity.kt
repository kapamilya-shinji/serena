package com.kapamilya.serena.maps.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.TextView
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.Fix
import com.kapamilya.serena.maps.nav.Compass
import com.kapamilya.serena.maps.nav.LocationSource

/** A screen that needs to know where the phone is and which way it points. */
abstract class LocatingActivity : BaseActivity() {
    private var cancel: (() -> Unit)? = null
    private var afterPermission: ((Boolean) -> Unit)? = null
    protected val compass by lazy { Compass(this) }

    override fun onStart() {
        super.onStart()
        compass.start()
    }

    override fun onStop() {
        compass.stop()
        super.onStop()
    }

    override fun onDestroy() {
        cancel?.invoke()
        super.onDestroy()
    }

    /**
     * Asks for permission when needed, waits for a position and tells every obstacle in [status].
     * [use] only runs with a position.
     */
    protected fun locate(status: TextView, use: (Fix) -> Unit) {
        withPermission { ok ->
            if (!ok) {
                tell(status, getString(if (LocationSource.hasCoarseOnly(this)) R.string.err_location_coarse else R.string.err_location_permission))
                return@withPermission
            }
            if (!LocationSource.isEnabled(this)) {
                tell(status, getString(R.string.err_location_off))
                return@withPermission
            }
            tell(status, getString(R.string.locating))
            cancel?.invoke()
            cancel = LocationSource.once(this) { fix ->
                cancel = null
                if (isDestroyed || isFinishing) return@once
                if (fix == null) {
                    tell(status, getString(R.string.err_no_position))
                } else {
                    compass.setPlace(fix.position)
                    use(fix)
                }
            }
        }
    }

    protected fun withPermission(done: (Boolean) -> Unit) {
        if (LocationSource.hasPermission(this)) {
            done(true)
            return
        }
        afterPermission = done
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_LOCATION) return
        val done = afterPermission
        afterPermission = null
        val i = permissions.indexOf(Manifest.permission.ACCESS_FINE_LOCATION)
        done?.invoke(i >= 0 && grantResults.getOrNull(i) == PackageManager.PERMISSION_GRANTED)
    }

    private companion object {
        const val REQ_LOCATION = 11
    }
}
