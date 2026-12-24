package com.kapamilya.serena.maps.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.kapamilya.serena.maps.R
import com.kapamilya.serena.maps.core.TravelMode
import com.kapamilya.serena.maps.nav.NavService
import com.kapamilya.serena.maps.nav.NavSession

/**
 * The screen while guidance runs. The voice comes from [NavService], also with the screen off,
 * so nothing here moves the screen reader or speaks by itself.
 */
class NavigationActivity : BaseActivity() {
    private lateinit var last: TextView
    private lateinit var next: TextView
    private lateinit var left: TextView
    private lateinit var stop: Button
    private val running = ArrayList<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A driver's or cyclist's phone sits in a holder; on foot the screen may go off.
        if (NavSession.mode != TravelMode.WALK) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        heading(getString(R.string.nav_title, NavSession.destination?.let { phrases.placeName(it) } ?: ""))
        last = text("", 24f)
        next = text("", 21f)
        left = text("")
        running.add(button(getString(R.string.nav_repeat), primary = true) { NavService.send(this, NavService.ACTION_REPEAT) })
        running.add(button(getString(R.string.nav_next)) { NavService.send(this, NavService.ACTION_NEXT) })
        running.add(button(getString(R.string.nav_status)) { NavService.send(this, NavService.ACTION_STATUS) })
        running.add(button(getString(R.string.eye_title)) { startActivity(Intent(this, SignalCameraActivity::class.java)) })
        stop = button(getString(R.string.nav_stop)) {
            if (NavSession.running) NavService.send(this, NavService.ACTION_STOP) else goHome()
        }
        text(getString(R.string.nav_screen_off))
        text(getString(R.string.osm_credit), 15f, 0xFFCBD5E1.toInt())
    }

    override fun onStart() {
        super.onStart()
        NavSession.onChange = { refresh() }
        refresh()
    }

    override fun onStop() {
        NavSession.onChange = null
        super.onStop()
    }

    private fun refresh() {
        set(last, NavSession.lastText.ifBlank { getString(R.string.nav_starting) })
        val e = NavSession.engine
        val on = NavSession.running
        val step = e?.next
        if (on && e != null && step != null) {
            set(next, getString(R.string.nav_next_line, phrases.distance(e.distanceToNext), phrases.action(step)))
            set(left, getString(R.string.nav_remaining, phrases.distance(e.remaining), phrases.duration(e.remainingSeconds)))
        } else {
            set(next, "")
            set(left, "")
        }
        next.visibility = if (next.text.isEmpty()) View.GONE else View.VISIBLE
        left.visibility = if (left.text.isEmpty()) View.GONE else View.VISIBLE
        running.forEach { it.visibility = if (on) View.VISIBLE else View.GONE }
        set(stop, getString(if (on) R.string.nav_stop else R.string.nav_close))
    }

    /** Only real changes, so the screen reader is not kept busy every second. */
    private fun set(v: TextView, text: String) {
        if (v.text.toString() != text) v.text = text
    }

    private fun goHome() {
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
