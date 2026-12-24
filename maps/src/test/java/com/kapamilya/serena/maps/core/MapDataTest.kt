package com.kapamilya.serena.maps.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDataTest {
    private val a = LatLng(35.17, 136.88)

    @Test fun polylineRoundTrip() {
        val pts = listOf(LatLng(35.170915, 136.881537), LatLng(35.1711, 136.8799), LatLng(-3.5, -120.2))
        assertEquals(pts, Geo.decodePolyline(Geo.encodePolyline(pts)))
        // Example from Google's description of the format, 5 decimals.
        val g = Geo.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 1e5)
        assertEquals(LatLng(38.5, -120.2), g[0])
        assertEquals(LatLng(43.252, -126.453), g[2])
    }

    @Test fun directionsAreNeverOffByOne() {
        assertEquals(RelativeDirection.FRONT, RelativeDirection.of(0.0))
        assertEquals(RelativeDirection.FRONT, RelativeDirection.of(359.0))
        assertEquals(RelativeDirection.FRONT_RIGHT, RelativeDirection.of(45.0))
        assertEquals(RelativeDirection.RIGHT, RelativeDirection.of(90.0))
        assertEquals(RelativeDirection.BACK_RIGHT, RelativeDirection.of(135.0))
        assertEquals(RelativeDirection.BEHIND, RelativeDirection.of(180.0))
        assertEquals(RelativeDirection.BEHIND, RelativeDirection.of(-170.0))
        assertEquals(RelativeDirection.BACK_LEFT, RelativeDirection.of(-135.0))
        assertEquals(RelativeDirection.LEFT, RelativeDirection.of(270.0))
        assertEquals(RelativeDirection.FRONT_LEFT, RelativeDirection.of(-45.0))
        assertEquals(Cardinal.N, Cardinal.of(350.0))
        assertEquals(Cardinal.NW, Cardinal.of(-45.0))
    }

    @Test fun offsetAndBearingAgree() {
        val b = Geo.offset(a, 90.0, 100.0)
        assertEquals(100.0, Geo.distance(a, b), 0.01)
        assertEquals(90.0, Geo.bearing(a, b), 0.01)
    }

    private fun valhalla(vararg m: JSONObject, pts: List<LatLng>) = JSONObject().put(
        "trip", JSONObject()
            .put("summary", JSONObject().put("time", 120).put("length", 0.3))
            .put("legs", JSONArray().put(JSONObject().put("shape", Geo.encodePolyline(pts)).put("maneuvers", JSONArray(m.toList()))))
    ).toString()

    private fun man(type: Int, index: Int, text: String = "", street: String? = null) = JSONObject()
        .put("type", type).put("begin_shape_index", index).put("instruction", text)
        .also { if (street != null) it.put("street_names", JSONArray().put(street)) }

    @Test fun valhallaTurnNumbers() {
        assertEquals(ManeuverKind.SLIGHT_RIGHT, Valhalla.kindOf(9))
        assertEquals(ManeuverKind.RIGHT, Valhalla.kindOf(10))
        assertEquals(ManeuverKind.SHARP_RIGHT, Valhalla.kindOf(11))
        assertEquals(ManeuverKind.SHARP_LEFT, Valhalla.kindOf(14))
        assertEquals(ManeuverKind.LEFT, Valhalla.kindOf(15))
        assertEquals(ManeuverKind.SLIGHT_LEFT, Valhalla.kindOf(16))
        assertEquals(ManeuverKind.ARRIVE, Valhalla.kindOf(5))
    }

    @Test fun valhallaBlindInstructionsBecomeFacts() {
        val pts = (0..5).map { Geo.offset(a, 0.0, it * 50.0) }
        val r = Valhalla.parse(
            valhalla(
                man(1, 0, "Walk north on 名駅通.", "名駅通"),
                man(8, 1, "Pass traffic signals on 桜通.", "名駅通"),
                man(8, 2, "Pass the bollards.", "名駅通"),
                man(8, 3, "Pass 錦通.", "名駅通"),
                man(10, 4, "Turn right onto the stairs."),
                man(4, 5, "You have arrived."),
                pts = pts
            ), TravelMode.WALK, pts.last()
        )
        assertEquals(listOf(HazardKind.JUNCTION, HazardKind.BOLLARD, HazardKind.JUNCTION, HazardKind.STEPS), r.hazards.map { it.kind })
        assertEquals("桜通", r.hazards[0].name)
        assertEquals(SignalInfo.SIGNALS, r.hazards[0].signals)
        assertEquals(SignalInfo.UNKNOWN, r.hazards[2].signals)
        // The three "pass" steps are joined into the first one.
        assertEquals(listOf(ManeuverKind.START, ManeuverKind.RIGHT, ManeuverKind.ARRIVE), r.maneuvers.map { it.kind })
        assertEquals(200.0, r.maneuvers[0].length, 1.0)
    }

    @Test fun requestAsksForBlindWalkingWithoutPersonalData() {
        val q = Valhalla.request(a, Geo.offset(a, 0.0, 500.0), TravelMode.WALK, RouteOptions(avoidStairs = true), 90.0)
        assertEquals("blind", q.getJSONObject("costing_options").getJSONObject("pedestrian").getString("type"))
        assertNull(q.getJSONArray("locations").getJSONObject(0).opt("heading"))
        val car = Valhalla.request(a, a, TravelMode.CAR, RouteOptions(avoidTolls = true), -90.0)
        assertEquals(270, car.getJSONArray("locations").getJSONObject(0).getInt("heading"))
        assertEquals(0.0, car.getJSONObject("costing_options").getJSONObject("auto").getDouble("use_tolls"), 0.0)
    }

    private fun line(length: Double) = Route(
        TravelMode.WALK, (0..10).map { Geo.offset(a, 0.0, it * length / 10) },
        listOf(Maneuver(ManeuverKind.START, 0.0, length), Maneuver(ManeuverKind.ARRIVE, length, 0.0)), 60.0, Geo.offset(a, 0.0, length)
    )

    private var id = 0
    private fun node(along: Double, side: Double, vararg t: Pair<String, String>): OsmElement {
        val p = Geo.offset(Geo.offset(a, 0.0, along), 90.0, side)
        return OsmElement("node/${id++}", t.toMap(), listOf(p), p)
    }

    private fun way(from: Pair<Double, Double>, to: Pair<Double, Double>, vararg t: Pair<String, String>): OsmElement {
        fun p(x: Pair<Double, Double>) = Geo.offset(Geo.offset(a, 0.0, x.first), 90.0, x.second)
        return OsmElement("way/${id++}", t.toMap(), listOf(p(from), p(to)), p(from))
    }

    @Test fun crosswalksOfOneJunctionAreJoinedAndStayHonest() {
        val h = HazardMatcher.match(
            line(400.0), listOf(
                node(100.0, 0.0, "highway" to "crossing", "crossing" to "traffic_signals", "traffic_signals:sound" to "yes"),
                node(112.0, 10.0, "highway" to "crossing"),
                node(200.0, 2.0, "highway" to "crossing", "crossing" to "uncontrolled"),
                node(300.0, 0.0, "highway" to "crossing", "crossing" to "marked"),
                node(350.0, 40.0, "highway" to "crossing", "crossing" to "traffic_signals")
            )
        )
        assertEquals(3, h.size)
        assertEquals(2, h[0].count)
        assertEquals(SignalInfo.SIGNALS, h[0].signals)
        assertEquals(true, h[0].signalSound)
        assertEquals(SignalInfo.NO_SIGNALS, h[1].signals)
        // "marked" says nothing about signals, so neither do we.
        assertEquals(SignalInfo.UNKNOWN, h[2].signals)
    }

    @Test fun junctionNameComesWithTheCrosswalk() {
        val h = HazardMatcher.match(
            line(400.0), listOf(
                node(100.0, 0.0, "highway" to "traffic_signals", "name" to "笹島"),
                node(108.0, 0.0, "highway" to "crossing"),
                node(250.0, 0.0, "highway" to "traffic_signals")
            )
        )
        assertEquals(2, h.size)
        assertEquals("笹島", h[0].name)
        assertTrue(h[0].junctionSignals)
        assertEquals(SignalInfo.UNKNOWN, h[0].signals)
        assertEquals(HazardKind.JUNCTION, h[1].kind)
    }

    @Test fun signalsInTheMiddleOfAWideStreetCount() {
        val h = HazardMatcher.match(
            line(400.0), listOf(
                node(100.0, 22.0, "highway" to "traffic_signals"),
                node(200.0, 0.0, "highway" to "crossing", "crossing" to "uncontrolled"),
                node(300.0, 45.0, "highway" to "traffic_signals")
            )
        )
        assertEquals(listOf(true, false), h.map { it.hasSignals })
    }

    @Test fun onlyStairsOnTheRouteCountAndUpDownFollowsTheWalk() {
        val h = HazardMatcher.match(
            line(400.0), listOf(
                way(120.0 to 0.0, 110.0 to 0.0, "highway" to "steps", "incline" to "up", "step_count" to "20"),
                way(200.0 to 0.0, 200.0 to 9.0, "highway" to "steps"),
                way(250.0 to 10.0, 260.0 to 10.0, "highway" to "steps")
            )
        )
        assertEquals(1, h.size)
        assertEquals(20, h[0].stepCount)
        // Drawn upwards from 120 to 110, walked from 110 to 120: going down.
        assertEquals(false, h[0].goingUp)
        assertEquals(110.0, h[0].along, 0.5)
    }

    @Test fun levelCrossingBesideTheRouteIsLeftOut() {
        val h = HazardMatcher.match(line(400.0), listOf(node(50.0, 0.0, "railway" to "level_crossing"), node(90.0, 12.0, "railway" to "level_crossing")))
        assertEquals(1, h.size)
        assertEquals(HazardKind.LEVEL_CROSSING, h[0].kind)
    }

    @Test fun crosswalkWalkedOverIsMarkedAsSuch() {
        val h = HazardMatcher.match(
            line(400.0), listOf(
                way(100.0 to 0.0, 112.0 to 0.0, "highway" to "footway", "footway" to "crossing"),
                node(106.0, 0.0, "highway" to "crossing", "crossing" to "traffic_signals")
            )
        )
        assertEquals(1, h.size)
        assertEquals(HazardKind.CROSSING_ON_ROUTE, h[0].kind)
        assertEquals(SignalInfo.SIGNALS, h[0].signals)
    }

    @Test fun incompleteOverpassAnswerIsAnError() {
        try {
            Overpass.parse("""{"elements":[],"remark":"runtime error: Query timed out in \"query\" at line 1"}""")
            org.junit.Assert.fail()
        } catch (_: IllegalStateException) {
        }
    }

    @Test fun placesAreNamedInTheAskedLanguageAndNotDoubled() {
        val e = listOf(
            node(30.0, 0.0, "shop" to "convenience", "name" to "ローソン", "name:en" to "Lawson", "branch" to "駅前店"),
            node(31.0, 5.0, "shop" to "convenience", "name" to "ローソン", "name:en" to "Lawson", "branch" to "駅前店")
        )
        assertEquals(listOf("ローソン 駅前店"), Overpass.places(e, a, "ja").map { it.name })
        assertEquals("Lawson 駅前店", Overpass.places(e, a, "en")[0].name)
    }

    @Test fun hazardQueryStaysSmall() {
        val zig = (0..2000).map { Geo.offset(Geo.offset(a, 0.0, it * 5.0), 90.0, if (it % 2 == 0) 0.0 else 3.0) }
        val r = Route(TravelMode.WALK, zig, emptyList(), 0.0, zig.last())
        val q = Overpass.hazardQuery(r)!!
        assertTrue(q.length < 20_000)
        assertNull(Overpass.hazardQuery(Route(TravelMode.CAR, zig, emptyList(), 0.0, zig.last())))
    }

    @Test fun aStepToTheSideIsNotTwoTurns() {
        fun m(k: ManeuverKind, a: Double, l: Double) = Maneuver(k, a, l)
        val l = Jogs.join(
            listOf(
                m(ManeuverKind.START, 0.0, 50.0), m(ManeuverKind.RIGHT, 50.0, 6.0), m(ManeuverKind.LEFT, 56.0, 100.0),
                m(ManeuverKind.LEFT, 156.0, 6.0), m(ManeuverKind.LEFT, 162.0, 40.0), m(ManeuverKind.ARRIVE, 202.0, 0.0)
            ), TravelMode.WALK
        )
        assertEquals(listOf(ManeuverKind.START, ManeuverKind.SHIFT_RIGHT, ManeuverKind.LEFT, ManeuverKind.LEFT, ManeuverKind.ARRIVE), l.map { it.kind })
        assertEquals(106.0, l[1].length, 0.01)
    }

    @Test fun routerAndMapDoNotNameTheSameJunctionTwice() {
        val router = listOf(
            Hazard(HazardKind.JUNCTION, 100.0, SignalInfo.SIGNALS, name = "桜通"),
            Hazard(HazardKind.JUNCTION, 200.0, name = "錦通"), Hazard(HazardKind.JUNCTION, 212.0, name = "錦通")
        )
        val map = listOf(Hazard(HazardKind.CROSSING_NEAR, 90.0, SignalInfo.SIGNALS, junctionSignals = true, name = "笹島"))
        assertEquals(listOf(90.0, 200.0), HazardMatcher.merge(router, map).map { it.along })
    }
}
