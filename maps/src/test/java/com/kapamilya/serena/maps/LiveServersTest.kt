package com.kapamilya.serena.maps

import com.kapamilya.serena.maps.core.LatLng
import com.kapamilya.serena.maps.core.Osrm
import com.kapamilya.serena.maps.core.PlaceCategory
import com.kapamilya.serena.maps.core.RouteOptions
import com.kapamilya.serena.maps.core.TravelMode
import com.kapamilya.serena.maps.net.Http
import com.kapamilya.serena.maps.net.MapServices
import com.kapamilya.serena.maps.net.ServiceConfig
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

/**
 * Asks the real public servers a handful of questions between two well-known sights.
 * Only runs when MAPS_LIVE=1 is set by hand, never in ordinary builds, to go easy on the free servers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveServersTest {
    @Test fun askTheRealServers() {
        assumeTrue(System.getenv("MAPS_LIVE") == "1")
        val app = RuntimeEnvironment.getApplication()
        Prefs.setPhoneGeocoder(app, false)
        Prefs.setLanguage(app, "ja")
        Prefs.setFeet(app, false)
        val s = MapServices(app)
        val p = Phrases(Lang.wrap(app))
        val out = File("build/reports/maps").apply { mkdirs() }.resolve("live.txt").printWriter()
        fun step(name: String, f: () -> String) {
            val t = System.currentTimeMillis()
            val r = try { f() } catch (e: Exception) { "FAILED $e" }
            out.println("== $name (${System.currentTimeMillis() - t} ms)\n$r")
            out.flush()
        }
        val station = LatLng(35.1706, 136.8830) // Nagoya Station, Sakura-dori side
        val castle = LatLng(35.1813, 136.9003) // Nagoya Castle, east side
        step("search") { s.search("名古屋城", station, Locale.JAPAN).take(5).joinToString("\n") }
        step("address") { s.address(castle, Locale.JAPAN) }
        for (m in TravelMode.entries) step("route $m") {
            val r = s.route(station, castle, m, RouteOptions(), null)
            val h = s.hazards(r)
            val x = if (h != null) r.withHazards(h, true) else r
            p.summary(x) + "\nrouter only: " + r.hazards.joinToString { it.toString() } + "\n" +
                (x.steps.map { it.along to p.step(it) } + x.hazards.map { it.along + 0.1 to "   " + p.hazard(it) })
                    .sortedBy { it.first }.joinToString("\n") { "${it.first.toInt()} m: ${it.second}" }
        }
        step("osrm") {
            val c = ServiceConfig.DEFAULT.osrm
            val r = Osrm.parse(Http.request(c.url + Osrm.path(station, castle, TravelMode.WALK), c.minIntervalMs), TravelMode.WALK, castle)
            p.summary(r) + "\n" + r.steps.joinToString("\n") { p.step(it) }
        }
        step("signals around") { s.around(station, PlaceCategory.SIGNALS, 300, "ja").take(8).joinToString("\n").ifEmpty { throw IllegalStateException("none") } }
        step("around") { s.around(station, PlaceCategory.CONVENIENCE, 400, "ja").take(8).joinToString("\n") }
        out.close()
    }
}
