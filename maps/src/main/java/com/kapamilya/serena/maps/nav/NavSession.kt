package com.kapamilya.serena.maps.nav

import com.kapamilya.serena.maps.core.Fix
import com.kapamilya.serena.maps.core.NavEngine
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.Route
import com.kapamilya.serena.maps.core.TravelMode

/** What the screens and the guidance service share. Main thread only. */
object NavSession {
    /** Route shown before it is started. */
    var preview: Route? = null
    var destination: Place? = null

    var engine: NavEngine? = null
    var mode: TravelMode = TravelMode.WALK
    var lastFix: Fix? = null
    var running = false
    var finished = false

    /** The last thing said, so it can be repeated and read on the screen. */
    var lastText: String = ""

    /** The voice of the running guidance, for other screens that have to speak in turn with it. */
    var voice: Speaker? = null

    var onChange: (() -> Unit)? = null

    fun changed() {
        onChange?.invoke()
    }
}
