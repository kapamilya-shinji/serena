package com.kapamilya.serena.maps.core

import org.json.JSONArray
import org.json.JSONObject

/** What the person asked to avoid. */
data class RouteOptions(
    val avoidStairs: Boolean = false,
    val avoidTolls: Boolean = false,
    val avoidHighways: Boolean = false,
    val avoidFerries: Boolean = false
)

class NoRouteException(message: String) : Exception(message)

/** Request and answer of a Valhalla routing server (https://valhalla.github.io/valhalla/). */
object Valhalla {

    fun request(
        from: LatLng, to: LatLng, mode: TravelMode, options: RouteOptions, headingDegrees: Double? = null
    ): JSONObject {
        val start = JSONObject().put("lat", round6(from.lat)).put("lon", round6(from.lon))
        // While driving or riding, start in the direction already travelled instead of asking for a U-turn.
        if (headingDegrees != null && mode != TravelMode.WALK) {
            start.put("heading", Geo.normalize360(headingDegrees).toInt()).put("heading_tolerance", 60)
        }
        val end = JSONObject().put("lat", round6(to.lat)).put("lon", round6(to.lon))
        val costing = when (mode) {
            TravelMode.WALK -> "pedestrian"
            TravelMode.BICYCLE -> "bicycle"
            TravelMode.CAR -> "auto"
        }
        val o = JSONObject()
        if (options.avoidFerries) o.put("use_ferry", 0.0)
        when (mode) {
            TravelMode.WALK -> {
                // "blind" adds crossed streets, stairs, bridges, tunnels, gates and bollards.
                o.put("type", "blind")
                o.put("max_hiking_difficulty", 1)
                if (options.avoidStairs) o.put("step_penalty", 600)
            }
            TravelMode.BICYCLE -> o.put("bicycle_type", "City")
            TravelMode.CAR -> {
                if (options.avoidTolls) o.put("use_tolls", 0.0)
                if (options.avoidHighways) o.put("use_highways", 0.0)
            }
        }
        return JSONObject()
            .put("locations", JSONArray().put(start).put(end))
            .put("costing", costing)
            .put("costing_options", JSONObject().put(costing, o))
            .put("units", "kilometers")
            // The sentences are only used to recognise what is passed; the app speaks its own words.
            .put("language", "en-US")
    }

    fun parse(json: String, mode: TravelMode, destination: LatLng): Route {
        val trip = JSONObject(json).optJSONObject("trip") ?: throw NoRouteException("no trip")
        val points = ArrayList<LatLng>()
        val raw = ArrayList<Raw>()
        val legs = trip.optJSONArray("legs") ?: throw NoRouteException("no legs")
        for (l in 0 until legs.length()) {
            val leg = legs.getJSONObject(l)
            val offset = points.size
            points.addAll(Geo.decodePolyline(leg.getString("shape")))
            val ms = leg.optJSONArray("maneuvers") ?: continue
            for (m in 0 until ms.length()) {
                val o = ms.getJSONObject(m)
                raw.add(
                    Raw(
                        type = o.optInt("type"),
                        index = offset + o.optInt("begin_shape_index"),
                        instruction = o.optString("instruction"),
                        streets = strings(o.optJSONArray("street_names")),
                        toward = signTexts(o.optJSONObject("sign"), "exit_toward_elements") +
                            signTexts(o.optJSONObject("sign"), "exit_branch_elements"),
                        exitNumber = signTexts(o.optJSONObject("sign"), "exit_number_elements").firstOrNull() ?: "",
                        roundaboutExit = o.optInt("roundabout_exit_count", 0)
                    )
                )
            }
        }
        if (points.size < 2 || raw.isEmpty()) throw NoRouteException("empty route")
        val time = trip.optJSONObject("summary")?.optDouble("time", 0.0) ?: 0.0
        val line = Route(mode, points, emptyList(), time, destination)
        val total = line.length

        val maneuvers = ArrayList<Maneuver>()
        val hazards = ArrayList<Hazard>()
        for ((i, r) in raw.withIndex()) {
            val along = line.cumulative[r.index.coerceIn(0, points.size - 1)]
            val next = raw.getOrNull(i + 1)?.let { line.cumulative[it.index.coerceIn(0, points.size - 1)] } ?: total
            hazardFrom(r, along)?.let { hazards.add(it) }
            maneuvers.add(
                Maneuver(
                    kind = kindOf(r.type),
                    along = along,
                    length = (next - along).coerceAtLeast(0.0),
                    streetNames = r.streets,
                    toward = r.toward.distinct(),
                    exitNumber = r.exitNumber,
                    roundaboutExit = r.roundaboutExit
                )
            )
        }
        return Route(mode, points, Jogs.join(joinStraight(maneuvers), mode), time, destination, hazards.sortedBy { it.along })
    }

    private class Raw(
        val type: Int, val index: Int, val instruction: String, val streets: List<String>,
        val toward: List<String>, val exitNumber: String, val roundaboutExit: Int
    )

    /** "Go on" steps on the same street only split the route; join them so distances are to the next real turn. */
    private fun joinStraight(list: List<Maneuver>): List<Maneuver> {
        val out = ArrayList<Maneuver>()
        for (m in list) {
            val last = out.lastOrNull()
            if (last != null && m.kind == ManeuverKind.STRAIGHT) {
                val sameStreet = m.streetNames.isEmpty() || m.streetNames.any { it in last.streetNames }
                if (sameStreet) {
                    out[out.size - 1] = last.copy(length = last.length + m.length)
                    continue
                }
            }
            out.add(m)
        }
        return out
    }

    /** Numbers from the Valhalla API reference, "maneuver types". */
    fun kindOf(type: Int): ManeuverKind = when (type) {
        1, 2, 3 -> ManeuverKind.START
        4, 5, 6 -> ManeuverKind.ARRIVE
        9 -> ManeuverKind.SLIGHT_RIGHT
        10 -> ManeuverKind.RIGHT
        11 -> ManeuverKind.SHARP_RIGHT
        12, 13 -> ManeuverKind.U_TURN
        14 -> ManeuverKind.SHARP_LEFT
        15 -> ManeuverKind.LEFT
        16 -> ManeuverKind.SLIGHT_LEFT
        17 -> ManeuverKind.RAMP_STRAIGHT
        18 -> ManeuverKind.RAMP_RIGHT
        19 -> ManeuverKind.RAMP_LEFT
        20 -> ManeuverKind.EXIT_RIGHT
        21 -> ManeuverKind.EXIT_LEFT
        22 -> ManeuverKind.KEEP_STRAIGHT
        23 -> ManeuverKind.KEEP_RIGHT
        24 -> ManeuverKind.KEEP_LEFT
        25, 37, 38 -> ManeuverKind.MERGE
        26 -> ManeuverKind.ROUNDABOUT_ENTER
        27 -> ManeuverKind.ROUNDABOUT_EXIT
        28 -> ManeuverKind.FERRY_ENTER
        29 -> ManeuverKind.FERRY_EXIT
        39 -> ManeuverKind.ELEVATOR
        40 -> ManeuverKind.STEPS
        41 -> ManeuverKind.ESCALATOR
        42 -> ManeuverKind.BUILDING_ENTER
        43 -> ManeuverKind.BUILDING_EXIT
        else -> ManeuverKind.STRAIGHT
    }

    private val PASS_SIGNALS = Regex("""^Pass traffic signals on (.+)\.$""")
    private val PASS = Regex("""^Pass (.+)\.$""")

    private fun hazardFrom(r: Raw, along: Double): Hazard? {
        val text = r.instruction
        PASS_SIGNALS.find(text)?.let {
            return Hazard(HazardKind.JUNCTION, along, signals = SignalInfo.SIGNALS, name = junctionName(it.groupValues[1]))
        }
        PASS.find(text)?.let {
            return when (val what = it.groupValues[1]) {
                "the gate" -> Hazard(HazardKind.GATE, along)
                "the bollards" -> Hazard(HazardKind.BOLLARD, along)
                // Valhalla does not say "no signals"; it only leaves the signals out.
                else -> Hazard(HazardKind.JUNCTION, along, name = junctionName(what))
            }
        }
        return when {
            // STEPS as a manoeuvre of its own is announced as such.
            kindOf(r.type) == ManeuverKind.STEPS -> null
            text.contains("the stairs") -> Hazard(HazardKind.STEPS, along)
            text.contains("the bridge") -> Hazard(HazardKind.BRIDGE, along)
            text.contains("the tunnel") -> Hazard(HazardKind.TUNNEL, along)
            else -> null
        }
    }

    private fun junctionName(s: String): String = if (s == "ways intersection") "" else s

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }

    private fun signTexts(sign: JSONObject?, key: String): List<String> {
        val a = sign?.optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("text") }.filter { it.isNotBlank() }
    }
}

internal fun round6(v: Double): Double = Math.round(v * 1e6) / 1e6
