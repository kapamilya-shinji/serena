package com.kapamilya.serena.maps.core

import org.json.JSONObject

/** Answer of an OSRM routing server. Used when the Valhalla server does not answer. */
object Osrm {

    /** Path after the server address, for example routed-foot/route/v1/foot/lon,lat;lon,lat?... */
    fun path(from: LatLng, to: LatLng, mode: TravelMode): String {
        val (server, profile) = when (mode) {
            TravelMode.WALK -> "routed-foot" to "foot"
            TravelMode.BICYCLE -> "routed-bike" to "bike"
            TravelMode.CAR -> "routed-car" to "driving"
        }
        return "$server/route/v1/$profile/${round6(from.lon)},${round6(from.lat)};${round6(to.lon)},${round6(to.lat)}" +
            "?overview=full&steps=true&geometries=polyline6"
    }

    fun parse(json: String, mode: TravelMode, destination: LatLng): Route {
        val route = JSONObject(json).optJSONArray("routes")?.optJSONObject(0) ?: throw NoRouteException("no route")
        val points = Geo.decodePolyline(route.getString("geometry"))
        if (points.size < 2) throw NoRouteException("empty route")
        val line = Route(mode, points, emptyList(), route.optDouble("duration", 0.0), destination)
        val maneuvers = ArrayList<Maneuver>()
        var travelled = 0.0
        val legs = route.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val steps = legs.getJSONObject(l).optJSONArray("steps") ?: continue
            for (s in 0 until steps.length()) {
                val step = steps.getJSONObject(s)
                val m = step.optJSONObject("maneuver") ?: continue
                val length = step.optDouble("distance", 0.0)
                val name = step.optString("name")
                val kind = kindOf(m.optString("type"), m.optString("modifier"))
                val previous = maneuvers.lastOrNull()
                if (kind == ManeuverKind.STRAIGHT && previous != null && (name.isBlank() || name in previous.streetNames)) {
                    maneuvers[maneuvers.size - 1] = previous.copy(length = previous.length + length)
                } else {
                    maneuvers.add(
                        Maneuver(
                            kind, travelled.coerceAtMost(line.length), length,
                            listOf(name).filter { it.isNotBlank() },
                            toward = step.optString("destinations").split(",").map { it.trim() }.filter { it.isNotEmpty() },
                            exitNumber = step.optString("exits"),
                            roundaboutExit = m.optInt("exit", 0)
                        )
                    )
                }
                travelled += length
            }
        }
        return Route(mode, points, Jogs.join(maneuvers, mode), route.optDouble("duration", 0.0), destination)
    }

    fun kindOf(type: String, modifier: String): ManeuverKind = when (type) {
        "depart" -> ManeuverKind.START
        "arrive" -> ManeuverKind.ARRIVE
        "merge" -> ManeuverKind.MERGE
        "roundabout", "rotary" -> ManeuverKind.ROUNDABOUT_ENTER
        "exit roundabout", "exit rotary" -> ManeuverKind.ROUNDABOUT_EXIT
        "on ramp" -> side(modifier, ManeuverKind.RAMP_RIGHT, ManeuverKind.RAMP_LEFT, ManeuverKind.RAMP_STRAIGHT)
        "off ramp" -> side(modifier, ManeuverKind.EXIT_RIGHT, ManeuverKind.EXIT_LEFT, ManeuverKind.KEEP_STRAIGHT)
        "fork" -> side(modifier, ManeuverKind.KEEP_RIGHT, ManeuverKind.KEEP_LEFT, ManeuverKind.KEEP_STRAIGHT)
        "new name", "notification" -> ManeuverKind.STRAIGHT
        else -> when (modifier) {
            "right" -> ManeuverKind.RIGHT
            "slight right" -> ManeuverKind.SLIGHT_RIGHT
            "sharp right" -> ManeuverKind.SHARP_RIGHT
            "left" -> ManeuverKind.LEFT
            "slight left" -> ManeuverKind.SLIGHT_LEFT
            "sharp left" -> ManeuverKind.SHARP_LEFT
            "uturn" -> ManeuverKind.U_TURN
            else -> ManeuverKind.STRAIGHT
        }
    }

    private fun side(modifier: String, right: ManeuverKind, left: ManeuverKind, straight: ManeuverKind) = when {
        modifier.contains("right") -> right
        modifier.contains("left") -> left
        else -> straight
    }
}
