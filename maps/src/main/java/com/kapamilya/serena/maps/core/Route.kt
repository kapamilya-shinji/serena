package com.kapamilya.serena.maps.core

enum class TravelMode { WALK, BICYCLE, CAR }

/** What to do at a point of the route. */
enum class ManeuverKind {
    START, STRAIGHT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, U_TURN,
    KEEP_RIGHT, KEEP_LEFT, KEEP_STRAIGHT, RAMP_RIGHT, RAMP_LEFT, RAMP_STRAIGHT, EXIT_RIGHT, EXIT_LEFT, MERGE,
    ROUNDABOUT_ENTER, ROUNDABOUT_EXIT, FERRY_ENTER, FERRY_EXIT,
    ELEVATOR, STEPS, ESCALATOR, BUILDING_ENTER, BUILDING_EXIT,
    /** Two opposite turns within a few metres: only a step to the side, then on in the same direction. */
    SHIFT_RIGHT, SHIFT_LEFT, ARRIVE;

    /** A plain "go on" needs no announcement of its own unless something is passed there. */
    val needsAction: Boolean get() = this != START && this != STRAIGHT
}

/** One step of the route. [along] is the distance from the start of the route in metres. */
data class Maneuver(
    val kind: ManeuverKind,
    val along: Double,
    val length: Double,
    val streetNames: List<String> = emptyList(),
    /** Road signs: towns or road numbers the exit or road leads to. */
    val toward: List<String> = emptyList(),
    val exitNumber: String = "",
    val roundaboutExit: Int = 0
)

enum class SignalInfo { SIGNALS, NO_SIGNALS, UNKNOWN }

enum class HazardKind {
    /** A crosswalk mapped near the route. It may cross the street walked along or a side street. */
    CROSSING_NEAR,
    /** The route itself goes over this crosswalk. */
    CROSSING_ON_ROUTE,
    STEPS, ELEVATOR, LEVEL_CROSSING, GATE, BOLLARD,
    /** A junction with a named street that is passed. */
    JUNCTION, BRIDGE, TUNNEL
}

/** Something the map knows about on or beside the route. Only facts from the map data, never guesses. */
data class Hazard(
    val kind: HazardKind,
    val along: Double,
    val signals: SignalInfo = SignalInfo.UNKNOWN,
    /** true / false as mapped, null when the map does not say. */
    val signalSound: Boolean? = null,
    val tactilePaving: Boolean? = null,
    val stepCount: Int? = null,
    val handrail: Boolean? = null,
    /** For steps: true = up in walking direction, false = down, null = not mapped. */
    val goingUp: Boolean? = null,
    val name: String = "",
    /** How many crosswalks were joined into this one announcement. */
    val count: Int = 1,
    /** A crosswalk at a junction that has traffic signals. Whether this crosswalk has its own is [signals]. */
    val junctionSignals: Boolean = false
) {
    /** The map has traffic signals here. Says nothing about their colour, which no map knows. */
    val hasSignals: Boolean
        get() = junctionSignals || signals == SignalInfo.SIGNALS &&
            (kind == HazardKind.CROSSING_NEAR || kind == HazardKind.CROSSING_ON_ROUTE || kind == HazardKind.JUNCTION)
}

/** Joins turns that nobody could follow by GPS. */
object Jogs {
    private const val MAX_M = 10.0
    private val right = setOf(ManeuverKind.SLIGHT_RIGHT, ManeuverKind.RIGHT, ManeuverKind.KEEP_RIGHT)
    private val left = setOf(ManeuverKind.SLIGHT_LEFT, ManeuverKind.LEFT, ManeuverKind.KEEP_LEFT)

    fun join(list: List<Maneuver>, mode: TravelMode): List<Maneuver> {
        if (mode == TravelMode.CAR) return list
        val out = ArrayList<Maneuver>()
        var i = 0
        while (i < list.size) {
            val a = list[i]
            val b = list.getOrNull(i + 1)
            if (b != null && a.length < MAX_M && (a.kind in right && b.kind in left || a.kind in left && b.kind in right)) {
                out.add(
                    Maneuver(
                        if (a.kind in right) ManeuverKind.SHIFT_RIGHT else ManeuverKind.SHIFT_LEFT,
                        a.along, a.length + b.length, b.streetNames
                    )
                )
                i += 2
            } else {
                out.add(a)
                i++
            }
        }
        return out
    }
}

/** Position on the route line. */
data class RoutePosition(val along: Double, val crossTrack: Double, val segment: Int)

class Route(
    val mode: TravelMode,
    val points: List<LatLng>,
    val maneuvers: List<Maneuver>,
    val durationSeconds: Double,
    val destination: LatLng,
    val hazards: List<Hazard> = emptyList(),
    /** false when crosswalk and stairs data could not be fetched, so silence does not mean "none". */
    val hazardDataComplete: Boolean = false
) {
    /** Distance from the start to each point. */
    val cumulative: DoubleArray = DoubleArray(points.size).also { c ->
        for (i in 1 until points.size) c[i] = c[i - 1] + Geo.distance(points[i - 1], points[i])
    }

    val length: Double get() = if (cumulative.isEmpty()) 0.0 else cumulative.last()

    /** Without the stairs that the map data describes better, so nothing is said twice. */
    val steps: List<Maneuver> = maneuvers.filter { m ->
        !(m.kind == ManeuverKind.STEPS && hazards.any { it.kind == HazardKind.STEPS && kotlin.math.abs(it.along - m.along) < 20 })
    }

    fun withHazards(extra: List<Hazard>, complete: Boolean): Route =
        Route(mode, points, maneuvers, durationSeconds, destination, HazardMatcher.merge(hazards, extra), complete)

    /** Nearest place on the line between [from] and [to] metres along. null when that stretch is empty. */
    fun project(p: LatLng, from: Double = 0.0, to: Double = Double.MAX_VALUE): RoutePosition? {
        var best: RoutePosition? = null
        for (i in 0 until points.size - 1) {
            if (cumulative[i + 1] < from || cumulative[i] > to) continue
            val hit = Geo.projectOnSegment(p, points[i], points[i + 1])
            if (best == null || hit.crossMeters < best.crossTrack - 1e-6) {
                val along = cumulative[i] + hit.t * (cumulative[i + 1] - cumulative[i])
                best = RoutePosition(along, hit.crossMeters, i)
            }
        }
        return best
    }

    /** Direction of the route line [along] metres from the start, looking about [ahead] metres forward. */
    fun bearingAt(along: Double, ahead: Double = 10.0): Double {
        val a = pointAt(along.coerceIn(0.0, length))
        val b = pointAt((along + ahead).coerceIn(0.0, length))
        if (Geo.distance(a, b) > 0.5) return Geo.bearing(a, b)
        return Geo.bearing(pointAt((along - ahead).coerceAtLeast(0.0)), a)
    }

    fun pointAt(along: Double): LatLng {
        if (points.isEmpty()) return destination
        if (along <= 0.0) return points.first()
        for (i in 1 until points.size) {
            if (cumulative[i] >= along) {
                val seg = cumulative[i] - cumulative[i - 1]
                val t = if (seg == 0.0) 0.0 else (along - cumulative[i - 1]) / seg
                val a = points[i - 1]
                val b = points[i]
                return LatLng(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
            }
        }
        return points.last()
    }
}
