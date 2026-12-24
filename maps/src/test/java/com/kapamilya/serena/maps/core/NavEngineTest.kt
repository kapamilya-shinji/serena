package com.kapamilya.serena.maps.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class NavEngineTest {
    private val start = LatLng(35.17, 136.88)

    /** 200 m north, 40 m east, 160 m north. */
    private fun route(
        mode: TravelMode = TravelMode.WALK, legs: List<Pair<Double, Double>> = listOf(0.0 to 200.0, 90.0 to 40.0, 0.0 to 160.0),
        hazards: List<Hazard> = emptyList()
    ): Route {
        val pts = arrayListOf(start)
        for ((b, d) in legs) pts.add(Geo.offset(pts.last(), b, d))
        val ms = arrayListOf(Maneuver(ManeuverKind.START, 0.0, legs[0].second))
        var a = 0.0
        for (i in 1 until legs.size) {
            a += legs[i - 1].second
            val turn = Geo.normalize180(legs[i].first - legs[i - 1].first)
            ms.add(Maneuver(if (turn > 0) ManeuverKind.RIGHT else ManeuverKind.LEFT, a, legs[i].second))
        }
        ms.add(Maneuver(ManeuverKind.ARRIVE, a + legs.last().second, 0.0))
        return Route(mode, pts, ms, 300.0, pts.last(), hazards)
    }

    private fun drive(
        engine: NavEngine, speed: Double, from: Double = 0.0, to: Double = engine.route.length,
        noise: Double = 0.0, accuracy: Double = 5.0, stepMs: Long = 1000, startMs: Long = 0, side: Double = 0.0
    ): List<Pair<Double, NavEvent>> {
        val rnd = Random(7)
        val out = ArrayList<Pair<Double, NavEvent>>()
        var a = from
        var t = startMs
        val dir = if (to >= from) 1 else -1
        while (if (dir > 0) a <= to else a >= to) {
            var p = engine.route.pointAt(a)
            if (side != 0.0) p = Geo.offset(p, engine.route.bearingAt(a) + 90, side)
            if (noise > 0) p = Geo.offset(p, rnd.nextDouble() * 360, Math.abs(rnd.nextGaussian()) * noise)
            engine.onFix(Fix(p, accuracy, t, speed, engine.route.bearingAt(a))).forEach { out.add(a to it) }
            a += dir * speed * stepMs / 1000.0
            t += stepMs
        }
        return out
    }

    @Test fun walkSaysEachTurnBeforeAndAtTheCorner() {
        val e = NavEngine(route())
        e.startAnnounced(0)
        val ev = drive(e, 1.2)
        val right = ev.filter { (_, x) -> x is NavEvent.Approach && x.maneuver.kind == ManeuverKind.RIGHT }
        assertEquals(listOf(150, 180), right.map { it.first.toInt() / 10 * 10 })
        assertEquals(1, ev.count { (_, x) -> x is NavEvent.Now && x.maneuver.kind == ManeuverKind.RIGHT })
        assertEquals(1, ev.count { (_, x) -> x is NavEvent.Now && x.maneuver.kind == ManeuverKind.LEFT })
        val now = ev.first { (_, x) -> x is NavEvent.Now }.first
        assertTrue("at the corner, was $now", now in 190.0..200.0)
        assertEquals(1, ev.count { it.second is NavEvent.Arrived })
        assertTrue(ev.last().second is NavEvent.Arrived)
        assertFalse(ev.any { it.second is NavEvent.OffRoute || it.second is NavEvent.WrongWay })
    }

    @Test fun afterATurnItSaysHowFarToGoOn() {
        val ev = drive(NavEngine(route()), 1.2)
        val go = ev.map { it.second }.filterIsInstance<NavEvent.GoOn>()
        assertEquals(ManeuverKind.LEFT, go[0].next.kind)
        assertEquals(ManeuverKind.ARRIVE, go[1].next.kind)
        assertTrue(go[1].distance in 145.0..160.0)
    }

    @Test fun twoTurnsCloseTogetherAreSaidTogether() {
        val ev = drive(NavEngine(route(legs = listOf(0.0 to 100.0, 90.0 to 20.0, 0.0 to 100.0))), 1.2)
        val now = ev.map { it.second }.filterIsInstance<NavEvent.Now>().first()
        assertEquals(ManeuverKind.LEFT, now.then?.kind)
        assertEquals(20.0, now.thenIn, 0.5)
    }

    @Test fun noisyGpsDoesNotRepeatOrLoseTheRoute() {
        val ev = drive(NavEngine(route()), 1.2, noise = 4.0, accuracy = 8.0)
        assertEquals(1, ev.count { (_, x) -> x is NavEvent.Now && x.maneuver.kind == ManeuverKind.RIGHT })
        assertEquals(1, ev.count { (_, x) -> x is NavEvent.Now && x.maneuver.kind == ManeuverKind.LEFT })
        assertFalse(ev.any { it.second is NavEvent.OffRoute || it.second is NavEvent.WrongWay })
        assertTrue(ev.any { it.second is NavEvent.Arrived })
    }

    @Test fun walkingPastTheCornerIsNoticed() {
        val e = NavEngine(route())
        drive(e, 1.2, to = 200.0)
        var a = 0.0
        var t = 200_000L
        var said: Double? = null
        while (a < 80 && said == null) {
            a += 1.2
            t += 1000
            val p = Geo.offset(e.route.pointAt(200.0), 0.0, a)
            if (e.onFix(Fix(p, 5.0, t, 1.2, 0.0)).any { it is NavEvent.OffRoute }) said = a
        }
        assertNotNull(said)
        assertTrue("noticed after $said m", said!! in 20.0..32.0)
    }

    @Test fun badGpsIsNotCalledOffRoute() {
        val e = NavEngine(route())
        val out = ArrayList<NavEvent>()
        for (i in 0..20) {
            val p = Geo.offset(e.route.pointAt(50.0 + i), 90.0, 70.0)
            out.addAll(e.onFix(Fix(p, 80.0, i * 1000L, 1.0, null)))
        }
        assertEquals(1, out.count { it is NavEvent.WeakGps })
        assertFalse(out.any { it is NavEvent.OffRoute })
    }

    @Test fun gpsRecoveryIsSaidOnce() {
        val e = NavEngine(route())
        drive(e, 1.2, to = 10.0, accuracy = 60.0)
        val ev = drive(e, 1.2, from = 10.0, to = 60.0, accuracy = 5.0, startMs = 20_000)
        assertEquals(1, ev.count { it.second is NavEvent.GpsGood })
    }

    @Test fun turningBackIsNoticed() {
        val e = NavEngine(route())
        drive(e, 1.2, to = 120.0)
        val ev = drive(e, 1.2, from = 120.0, to = 60.0, startMs = 200_000)
        assertEquals(1, ev.count { it.second is NavEvent.WrongWay })
        // And after turning round again the corner is announced as before.
        val again = drive(e, 1.2, from = 60.0, to = 230.0, startMs = 400_000)
        assertEquals(1, again.count { (_, x) -> x is NavEvent.Now && x.maneuver.kind == ManeuverKind.RIGHT })
    }

    @Test fun hazardsAreSaidOnceAndStairsTwice() {
        val h = listOf(
            Hazard(HazardKind.CROSSING_NEAR, 60.0, SignalInfo.SIGNALS),
            Hazard(HazardKind.STEPS, 120.0, stepCount = 12, goingUp = true),
            Hazard(HazardKind.CROSSING_NEAR, 160.0, SignalInfo.NO_SIGNALS)
        )
        val ev = drive(NavEngine(route(hazards = h)), 1.2).map { it.second }.filterIsInstance<NavEvent.HazardAhead>()
        assertEquals(listOf(false, true), ev.filter { it.hazard.hasSignals }.map { it.imminent })
        assertEquals(1, ev.count { it.hazard.signals == SignalInfo.NO_SIGNALS })
        assertEquals(listOf(false, true), ev.filter { it.hazard.kind == HazardKind.STEPS }.map { it.imminent })
    }

    @Test fun signalsAreSaidOneAfterTheOther() {
        // Both sides of one junction, then the next street.
        val h = listOf(
            Hazard(HazardKind.CROSSING_NEAR, 80.0, SignalInfo.SIGNALS), Hazard(HazardKind.CROSSING_NEAR, 110.0, junctionSignals = true),
            Hazard(HazardKind.JUNCTION, 115.0), Hazard(HazardKind.JUNCTION, 145.0, SignalInfo.SIGNALS)
        )
        val ev = drive(NavEngine(route(hazards = h)), 1.2).mapNotNull { (at, e) -> (e as? NavEvent.HazardAhead)?.takeIf { it.hazard.hasSignals }?.let { at to it } }
        assertEquals(listOf(80.0, 80.0, 110.0, 110.0, 145.0, 145.0), ev.map { it.second.hazard.along })
        assertEquals(listOf(false, true, false, true, false, true), ev.map { it.second.imminent })
        assertEquals(50.0, ev[0].second.distance, 2.0)
        // The far side is only announced once the near side is behind.
        assertTrue(ev[2].first >= 80.0)
        for ((at, e) in ev) assertEquals(e.hazard.along - at, e.distance, 3.0)
    }

    @Test fun carGetsEarlyCallOnFastRoad() {
        val e = NavEngine(route(TravelMode.CAR, listOf(0.0 to 3000.0, 90.0 to 2000.0)))
        e.startAnnounced(0)
        val ev = drive(e, 25.0).filter { (_, x) -> x is NavEvent.Approach && x.maneuver.kind == ManeuverKind.RIGHT }
        // At this speed the last call and "turn now" fall together, so two or three calls are right.
        assertTrue(ev.size in 2..3)
        assertTrue(ev[0].first in 2000.0..2030.0)
        assertTrue(ev[1].first in 2700.0..2730.0)
    }

    @Test fun sparsePositionsStillNameTheTurn() {
        val e = NavEngine(route(TravelMode.BICYCLE))
        val ev = drive(e, 6.0, stepMs = 5000)
        assertEquals(1, ev.count { (_, x) -> x is NavEvent.Now && x.maneuver.kind == ManeuverKind.RIGHT })
    }

    @Test fun destinationSideIsRelativeToWalking() {
        val r = route()
        val real = Geo.offset(r.points.last(), 90.0, 18.0)
        val e = NavEngine(Route(r.mode, r.points, r.maneuvers, r.durationSeconds, real))
        val a = drive(e, 1.2).last().second as NavEvent.Arrived
        assertTrue(a.direction == RelativeDirection.RIGHT || a.direction == RelativeDirection.FRONT_RIGHT)
        assertTrue(a.distance in 15.0..28.0)
    }

    @Test fun sameStreetTwiceDoesNotSkipAhead() {
        // Out along a street and back on a parallel one 12 m away.
        val e = NavEngine(route(legs = listOf(0.0 to 150.0, 90.0 to 12.0, 180.0 to 150.0)))
        val ev = drive(e, 1.2, noise = 3.0)
        assertTrue(ev.first { it.second is NavEvent.Arrived }.first > 280)
    }

    @Test fun longStraightIsReassured() {
        val e = NavEngine(route(legs = listOf(0.0 to 1000.0, 90.0 to 50.0)))
        e.startAnnounced(0)
        val ev = drive(e, 1.2, to = 600.0)
        assertTrue(ev.count { it.second is NavEvent.GoOn } in 3..4)
        assertNull(ev.firstOrNull { it.second is NavEvent.Approach })
    }

    @Test fun startingAwayFromTheStreetIsNotOffRoute() {
        // The front door is 45 m from the street where the route begins.
        val e = NavEngine(route())
        val door = Geo.offset(start, 270.0, 45.0)
        val out = ArrayList<NavEvent>()
        for (i in 0..60) out.addAll(e.onFix(Fix(Geo.offset(door, 90.0, i * 0.8), 5.0, i * 1000L, 0.8, 90.0)))
        assertFalse(out.any { it is NavEvent.OffRoute })
        assertEquals(1, out.count { it is NavEvent.Started })
        val first = out.first() as NavEvent.ToRoute
        assertEquals(45.0, first.distance, 1.0)
        assertEquals(90.0, first.bearing, 5.0)
    }

    @Test fun walkingOffTheOtherWayFromTheDoorAsksForANewRoute() {
        val e = NavEngine(route())
        val out = ArrayList<NavEvent>()
        for (i in 0..90) out.addAll(e.onFix(Fix(Geo.offset(start, 270.0, 45.0 + i), 5.0, i * 1000L, 1.0, 270.0)))
        assertEquals(1, out.count { it is NavEvent.OffRoute })
    }
}
