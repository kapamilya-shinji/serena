package com.kapamilya.serena.maps

import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.kapamilya.serena.maps.core.Geo
import com.kapamilya.serena.maps.core.Hazard
import com.kapamilya.serena.maps.core.HazardKind
import com.kapamilya.serena.maps.core.LatLng
import com.kapamilya.serena.maps.core.Maneuver
import com.kapamilya.serena.maps.core.ManeuverKind
import com.kapamilya.serena.maps.core.NavEvent
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.RelativeDirection
import com.kapamilya.serena.maps.core.Route
import com.kapamilya.serena.maps.core.SignalInfo
import com.kapamilya.serena.maps.core.TravelMode
import com.kapamilya.serena.maps.nav.NavService
import com.kapamilya.serena.maps.nav.NavSession
import com.kapamilya.serena.maps.ui.AboutActivity
import com.kapamilya.serena.maps.ui.AroundActivity
import com.kapamilya.serena.maps.ui.HomeActivity
import com.kapamilya.serena.maps.ui.NavigationActivity
import com.kapamilya.serena.maps.ui.PlaceActivity
import com.kapamilya.serena.maps.ui.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs the real screens and the real guidance service on the computer and writes down what is said. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpokenWalkTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val report = File("build/reports/maps").apply { mkdirs() }

    @Before fun allow() {
        shadowOf(app).grantPermissions(
            android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION,
            android.Manifest.permission.POST_NOTIFICATIONS
        )
        Prefs.setNoticeSeen(app)
    }

    private val start = LatLng(35.1709, 136.8815)

    private fun route(mode: TravelMode): Route {
        val b = Geo.offset(start, 0.0, 150.0)
        val c = Geo.offset(b, 90.0, 90.0)
        val end = Geo.offset(c, 0.0, 60.0)
        return Route(
            mode, listOf(start, b, c, end),
            listOf(
                Maneuver(ManeuverKind.START, 0.0, 150.0, listOf("名駅通")),
                Maneuver(ManeuverKind.RIGHT, 150.0, 90.0, listOf("桜通")),
                Maneuver(ManeuverKind.LEFT, 240.0, 60.0),
                Maneuver(ManeuverKind.ARRIVE, 300.0, 0.0)
            ),
            240.0, Geo.offset(end, 90.0, 9.0),
            listOf(
                Hazard(HazardKind.CROSSING_NEAR, 70.0, SignalInfo.SIGNALS, signalSound = true, tactilePaving = true, count = 2, junctionSignals = true, name = "笹島"),
                Hazard(HazardKind.STEPS, 200.0, stepCount = 18, goingUp = true, handrail = true)
            ),
            true
        )
    }

    @Test fun everySentenceInEveryLanguage() {
        val out = StringBuilder()
        val right = Maneuver(ManeuverKind.RIGHT, 100.0, 80.0, listOf("桜通"))
        val left = Maneuver(ManeuverKind.LEFT, 120.0, 80.0)
        val ramp = Maneuver(ManeuverKind.EXIT_LEFT, 100.0, 80.0, toward = listOf("名古屋", "岐阜"), exitNumber = "12")
        val events = listOf(
            NavEvent.Approach(right, 50.0, null, 0.0), NavEvent.Approach(right, 20.0, left, 20.0), NavEvent.Now(right, left, 20.0), NavEvent.Now(left, null, 0.0),
            NavEvent.Approach(ramp, 1000.0, null, 0.0), NavEvent.GoOn(120.0, left), NavEvent.OffRoute(30.0), NavEvent.ToRoute(45.0, 90.0), NavEvent.WrongWay, NavEvent.WeakGps(45.0), NavEvent.GpsGood,
            NavEvent.Arrived(15.0, RelativeDirection.FRONT_RIGHT), NavEvent.Arrived(3.0, null)
        ) + route(TravelMode.WALK).hazards.flatMap { listOf(NavEvent.HazardAhead(it, 25.0, false), NavEvent.HazardAhead(it, 6.0, true)) } +
            HazardKind.entries.map { NavEvent.HazardAhead(Hazard(it, 0.0), 20.0, false) }
        for (code in Lang.SUPPORTED) {
            Prefs.setLanguage(app, code)
            Prefs.setFeet(app, false)
            val p = Phrases(Lang.wrap(app))
            out.append("== $code\n").append(p.summary(route(TravelMode.WALK))).append('\n')
            out.append(p.start(route(TravelMode.WALK), 45.0, right, 100.0)).append('\n')
            out.append(p.start(route(TravelMode.WALK), null, right, 100.0)).append('\n')
            for (k in ManeuverKind.entries) out.append(p.step(Maneuver(k, 0.0, 230.0, roundaboutExit = 2))).append('\n')
            for (e in events) {
                val s = p.event(e, TravelMode.WALK)
                assertFalse("placeholder left in $s", s.contains("%"))
                out.append(s).append('\n')
            }
            for (h in listOf(route(TravelMode.WALK).hazards[0], Hazard(HazardKind.JUNCTION, 0.0, SignalInfo.SIGNALS), Hazard(HazardKind.CROSSING_ON_ROUTE, 0.0, SignalInfo.SIGNALS), Hazard(HazardKind.CROSSING_NEAR, 0.0, SignalInfo.NO_SIGNALS, junctionSignals = true))) {
                for (e in listOf(NavEvent.HazardAhead(h, 38.0, false), NavEvent.HazardAhead(h, 10.0, true))) for (details in listOf(true, false)) {
                    val s = p.signals(e, details)
                    assertFalse("placeholder left in $s", s.contains("%"))
                    out.append(s).append('\n')
                }
            }
            if (code == "ja") {
                val plain = Hazard(HazardKind.JUNCTION, 0.0, SignalInfo.SIGNALS)
                assertEquals("およそ40メートル先、信号があります。ご注意ください。", p.signals(NavEvent.HazardAhead(plain, 38.0, false), true))
                assertEquals("まもなく、信号です。", p.signals(NavEvent.HazardAhead(plain, 10.0, true), true))
            }
            out.append(p.placeLine(Place("ローソン 駅前店", start, kind = "shop=convenience"), 120.0, 90.0, 0.0)).append('\n')
        }
        File(report, "sentences.txt").writeText(out.toString())
        // Never a promise that crossing is safe, in any language.
        for (bad in listOf("渡れます", "渡ってください", "safe to cross now", "you can cross", "puede cruzar", "ligtas na tumawid ngayon")) {
            assertFalse(out.contains(bad))
        }
    }

    @Test fun languagesAreNotMixed() {
        fun texts(code: String): Map<String, String> {
            Prefs.setLanguage(app, code)
            val c = Lang.wrap(app)
            return R.string::class.java.fields.filter { it.type == Int::class.javaPrimitiveType }.associate { it.name to c.getString(it.getInt(null)) }
        }
        val tl = texts("tl")
        val ceb = texts("ceb")
        val en = texts("en")
        // Words that exist in only one of the two languages.
        val cebOnly = Regex("""\b(ug|nga|dili|kung unsa|adunay|unsa|karon|dayon|walay|imong|wala mahibalo|tuo|usab)\b""", RegexOption.IGNORE_CASE)
        val tlOnly = Regex("""\b(at|ng|mga ito|hindi|mayroon|ngayon|pagkatapos|walang|iyong|kanan|kaliwa|ay|ito)\b""", RegexOption.IGNORE_CASE)
        val own = tl.keys.filter { !it.startsWith("abc_") }
        for (k in own) {
            assertFalse("Cebuano word in Tagalog $k: ${tl[k]}", cebOnly.containsMatchIn(tl[k]!!))
            assertFalse("Tagalog word in Cebuano $k: ${ceb[k]}", tlOnly.containsMatchIn(ceb[k]!!))
        }
        assertTrue(own.count { tl[it] == en[it] } < 25)
        assertTrue(own.count { ceb[it] == en[it] } < 25)
    }

    private fun walk(view: View, out: StringBuilder) {
        if (view.visibility != View.VISIBLE) return
        if (view is TextView) {
            val kind = when {
                view is android.widget.Switch -> "[switch] "
                view is android.widget.EditText -> "[edit] "
                view is android.widget.Button -> "[button] "
                view.isAccessibilityHeading -> "[heading] "
                else -> ""
            }
            val label = view.text.toString().ifBlank { view.hint?.toString().orEmpty() }
            if (view.isClickable) assertTrue("control without a name", label.isNotBlank())
            if (view is android.widget.Button || view is android.widget.EditText) assertTrue(view.minimumHeight >= 48 || (view as TextView).minHeight >= 48)
            if (label.isNotBlank()) out.append(kind).append(label).append('\n')
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i), out)
    }

    @Test fun everyScreenOpensInEveryLanguage() {
        val out = StringBuilder()
        val place = Place("名古屋城", LatLng(35.1856, 136.8997), "愛知県名古屋市中区本丸", "tourism=museum", "", "09:00-16:30")
        for (code in Lang.SUPPORTED) {
            Prefs.setLanguage(app, code)
            for (c in listOf(HomeActivity::class.java, AroundActivity::class.java, SettingsActivity::class.java, AboutActivity::class.java, NavigationActivity::class.java)) {
                Robolectric.buildActivity(c).use { a ->
                    a.setup()
                    out.append("== $code ${c.simpleName}\n")
                    walk(a.get().window.decorView, out)
                }
            }
            val i = Intent(app, PlaceActivity::class.java).putExtra("place", Prefs.toJson(place).toString())
            Robolectric.buildActivity(PlaceActivity::class.java, i).use { a ->
                a.setup()
                out.append("== $code PlaceActivity\n")
                walk(a.get().window.decorView, out)
            }
        }
        File(report, "screens.txt").writeText(out.toString())
    }

    @Test fun aWholeWalkIsSpoken() {
        val out = StringBuilder()
        for (code in listOf("ja", "en")) {
            Prefs.setLanguage(app, code)
            Prefs.setFeet(app, false)
            val said = walkOnce(route(TravelMode.WALK), 1.2, code)
            out.append("== $code\n").append(said.joinToString("\n")).append('\n')
            assertTrue("start is said", said.isNotEmpty())
            assertEquals("signals are said ahead and just before", 2, said.count { it.contains("信号があります") || it.contains("信号です") || it.contains("there are traffic lights") || it.contains("raffic lights coming up") })
            assertTrue(NavSession.finished)
            assertFalse(NavSession.running)
        }
        File(report, "walk.txt").writeText(out.toString())
    }

    private fun walkOnce(route: Route, speed: Double, code: String): List<String> {
        val said = ArrayList<String>()
        NavSession.preview = route
        NavSession.destination = Place("名古屋駅", route.destination)
        NavSession.engine = null
        NavSession.lastFix = null
        NavSession.lastText = ""
        NavSession.finished = false
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val shadow = shadowOf(manager)
        shadow.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val controller = Robolectric.buildService(NavService::class.java, Intent(app, NavService::class.java).setAction(NavService.ACTION_START))
        controller.create().startCommand(0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        var last = NavSession.lastText
        var a = 0.0
        while (a <= route.length + 5 && !NavSession.finished) {
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            val p = route.pointAt(a)
            val l = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = p.lat; longitude = p.lon; accuracy = 6f; this.speed = speed.toFloat(); bearing = route.bearingAt(a).toFloat()
                time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            shadow.simulateLocation(l)
            shadowOf(Looper.getMainLooper()).idle()
            if (NavSession.lastText != last) {
                last = NavSession.lastText
                said.add("${a.toInt()} m: $last")
            }
            a += speed
        }
        controller.destroy()
        return said
    }

    @Test fun geoAddressesFromOtherApps() {
        assertEquals(LatLng(35.17, 136.88) to "", HomeActivity.parseGeo("geo:35.17,136.88"))
        assertEquals(LatLng(35.17, 136.88) to "Nagoya", HomeActivity.parseGeo("geo:0,0?q=35.17,136.88(Nagoya)"))
        assertEquals(null to "名古屋城", HomeActivity.parseGeo("geo:0,0?q=%E5%90%8D%E5%8F%A4%E5%B1%8B%E5%9F%8E"))
        assertNull(HomeActivity.parseGeo("https://example.org"))
    }

    @Test fun savedPlacesStayInOrderWithoutDoubles() {
        val a = Place("A", start)
        val b = Place("B", start)
        Prefs.save(app, a); Prefs.save(app, b); Prefs.save(app, a)
        assertEquals(listOf("A", "B"), Prefs.saved(app).map { it.name })
        Prefs.unsave(app, a)
        assertEquals(listOf("B"), Prefs.saved(app).map { it.name })
    }

    @Test fun unitsRoundTheWayPeopleSpeak() {
        Prefs.setLanguage(app, "ja")
        Prefs.setFeet(app, false)
        val p = Phrases(Lang.wrap(app))
        assertEquals("25メートル", p.distance(23.0))
        assertEquals("5メートル", p.distance(1.0))
        assertEquals("120メートル", p.distance(118.0))
        assertEquals("1キロ", p.distance(998.0))
        assertEquals("1.2キロ", p.distance(1234.0))
        Prefs.setFeet(app, true)
        assertEquals("80フィート", p.distance(25.0))
        assertEquals("1マイル", p.distance(1609.0))
    }
}
