package com.kapamilya.serena.maps.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import com.kapamilya.serena.maps.Prefs
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.Fix
import com.kapamilya.serena.maps.core.Geo
import com.kapamilya.serena.maps.core.NoRouteException
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.Route
import com.kapamilya.serena.maps.core.TravelMode
import com.kapamilya.serena.maps.nav.NavService
import com.kapamilya.serena.maps.nav.NavSession
import org.json.JSONObject

/** Works out the way and shows it before setting off. */
class RouteActivity : LocatingActivity() {
    private lateinit var status: TextView
    private lateinit var place: Place
    private lateinit var mode: TravelMode

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            place = Prefs.fromJson(JSONObject(intent.getStringExtra(EXTRA_PLACE) ?: ""))
            mode = TravelMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: "")
        } catch (_: Exception) {
            finish()
            return
        }
        heading(getString(R.string.route_title, phrases.placeName(place), phrases.mode(mode)))
        status = text("")
        calculate()
    }

    private fun calculate() = locate(status) { fix -> calculate(fix) }

    private fun calculate(fix: Fix) {
        val straight = Geo.distance(fix.position, place.position)
        val limit = when (mode) {
            TravelMode.WALK -> 60_000.0
            TravelMode.BICYCLE -> 200_000.0
            TravelMode.CAR -> 1_200_000.0
        }
        if (straight > limit) {
            tell(status, getString(R.string.err_too_far, phrases.distance(straight), phrases.mode(mode)))
            return
        }
        tell(status, getString(R.string.route_calculating))
        val options = Prefs.options(this)
        background({
            val r = services.route(fix.position, place.position, mode, options, null)
            services.hazards(r)?.let { r.withHazards(it, true) } ?: r
        }) { result ->
            result.onSuccess { show(it) }.onFailure { e ->
                tell(status, getString(if (e is NoRouteException) R.string.err_no_route else R.string.err_route))
                button(getString(R.string.try_again)) { recreate() }
            }
        }
    }

    private fun show(route: Route) {
        button(getString(R.string.route_start), primary = true) { start(route) }
        if (route.mode != TravelMode.CAR) text(getString(R.string.route_warning))
        heading(getString(R.string.route_steps), isTitle = false)
        // Turns and things on the way in one list, in the order they come.
        val lines = route.maneuvers.map { it.along to phrases.step(it) } + route.hazards.map { it.along + 0.1 to phrases.hazard(it) }
        for ((_, line) in lines.sortedBy { it.first }.take(300)) text(line)
        text(getString(R.string.osm_credit), 15f, 0xFFCBD5E1.toInt())
        tell(status, phrases.summary(route))
    }

    private var waiting: Route? = null

    private fun start(route: Route) {
        // The guidance also runs without the notification; asking once is enough.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && waiting == null) {
            waiting = route
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTE)
            return
        }
        NavSession.preview = route
        NavSession.destination = place
        NavSession.engine = null
        NavSession.lastFix = null
        NavSession.lastText = ""
        Prefs.addRecent(this, place)
        NavService.start(this)
        startActivity(Intent(this, NavigationActivity::class.java))
        finish()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTE) waiting?.let { start(it) }
    }

    companion object {
        private const val EXTRA_PLACE = "place"
        private const val EXTRA_MODE = "mode"
        private const val REQ_NOTE = 12
        fun open(c: Context, p: Place, mode: TravelMode) = c.startActivity(
            Intent(c, RouteActivity::class.java).putExtra(EXTRA_PLACE, Prefs.toJson(p).toString()).putExtra(EXTRA_MODE, mode.name)
        )
    }
}
