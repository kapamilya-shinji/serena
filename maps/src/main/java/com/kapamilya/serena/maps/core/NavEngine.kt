package com.kapamilya.serena.maps.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One position from the phone. [speed] in m/s and [bearing] in degrees only when the phone knows them. */
data class Fix(
    val position: LatLng, val accuracy: Double, val timeMs: Long,
    val speed: Double? = null, val bearing: Double? = null
)

/** What the voice should say now. The engine decides when; words are chosen by the app in five languages. */
sealed class NavEvent {
    /** On the route line for the first time: say which way to set off. */
    object Started : NavEvent()
    /** Not on the route yet, for example inside a building: the line begins [distance] metres away towards [bearing]. */
    data class ToRoute(val distance: Double, val bearing: Double) : NavEvent()
    /** A turn is coming in [distance] metres. */
    data class Approach(val maneuver: Maneuver, val distance: Double, val then: Maneuver?, val thenIn: Double) : NavEvent()
    /** Turn here. [then] is the next turn when it follows at once. */
    data class Now(val maneuver: Maneuver, val then: Maneuver?, val thenIn: Double) : NavEvent()
    /** After a turn: go on for [distance] metres until [next]. */
    data class GoOn(val distance: Double, val next: Maneuver) : NavEvent()
    data class HazardAhead(val hazard: Hazard, val distance: Double, val imminent: Boolean) : NavEvent()
    /** The person left the route; a new one is needed. */
    data class OffRoute(val meters: Double) : NavEvent()
    /** Moving along the route line, but back towards the start. */
    object WrongWay : NavEvent()
    data class WeakGps(val accuracy: Double) : NavEvent()
    object GpsGood : NavEvent()
    /** [direction] of the destination relative to the way walked; null when it is too close to say. */
    data class Arrived(val distance: Double, val direction: RelativeDirection?) : NavEvent()
}

/** Announcement distances for one way of travelling. */
class NavTuning(
    val stages: List<Double>, val nowDistance: Double, val passMargin: Double,
    val offRouteMeters: Double, val weakAccuracy: Double, val arriveDistance: Double,
    val hazardFar: Double, val hazardNear: Double, val wrongWayMeters: Double,
    val signalFar: Double, val signalNear: Double
) {
    companion object {
        fun of(mode: TravelMode) = when (mode) {
            TravelMode.WALK -> NavTuning(listOf(50.0, 20.0), 8.0, 4.0, 20.0, 30.0, 12.0, 25.0, 8.0, 20.0, 50.0, 12.0)
            TravelMode.BICYCLE -> NavTuning(listOf(200.0, 60.0), 18.0, 6.0, 25.0, 40.0, 20.0, 60.0, 20.0, 40.0, 100.0, 25.0)
            TravelMode.CAR -> NavTuning(listOf(300.0, 100.0), 30.0, 10.0, 35.0, 50.0, 35.0, 150.0, 40.0, 80.0, 150.0, 40.0)
        }
    }
}

/**
 * Follows a route from position to position. Pure logic without Android, so it is tested on the computer.
 * All numbers are along the route line, not straight through buildings.
 */
class NavEngine(val route: Route, private val reassureMs: Long = 120_000L) {
    private val tuning = NavTuning.of(route.mode)

    /** Only the points where something has to be done; the last one is always the arrival. */
    private val steps: List<Maneuver> = route.steps.filter { it.kind.needsAction && it.kind != ManeuverKind.ARRIVE } + (route.maneuvers.lastOrNull { it.kind == ManeuverKind.ARRIVE }?.copy(along = route.length)
        ?: Maneuver(ManeuverKind.ARRIVE, route.length, 0.0))

    var along = 0.0
        private set
    private var furthest = 0.0
    var nextStep = 0
        private set
    private var stageSaid = Int.MAX_VALUE
    private var nowSaid = false
    private val hazardFarSaid = BooleanArray(route.hazards.size)
    private val hazardNearSaid = BooleanArray(route.hazards.size)

    private var offCount = 0
    private var offSince = 0L
    private var weakCount = 0
    private var goodCount = 0
    private var weak = false
    private var weakSaidAt = Long.MIN_VALUE / 2
    private var wrongCount = 0
    private var wrongSaidAt = Long.MIN_VALUE / 2
    private var lastSpokeAt = 0L
    private var joined = false
    private var toRouteSaidAt = Long.MIN_VALUE / 2
    private var toRouteFirst = 0.0
    private var lastFix: Fix? = null
    var arrived = false
        private set
    val isJoined: Boolean get() = joined
    var offRoute = false
        private set

    val remaining: Double get() = max(0.0, route.length - along)
    val next: Maneuver? get() = steps.getOrNull(nextStep)
    val distanceToNext: Double get() = next?.let { max(0.0, it.along - along) } ?: remaining

    /** Rough time left, from the server's own estimate. */
    val remainingSeconds: Double
        get() = if (route.length <= 0) 0.0 else route.durationSeconds * (remaining / route.length)

    /** Call after the start has been announced, so the first turn is not repeated at once. */
    fun startAnnounced(timeMs: Long) {
        lastSpokeAt = timeMs
        joined = true
        markStage(distanceToNext)
    }

    /** Takes over from an engine on the same line, for example when crosswalk data arrived later. */
    fun resumeAt(position: Double, timeMs: Long) {
        along = position
        furthest = position
        nextStep = steps.indexOfFirst { it.along > position + 1 }.let { if (it < 0) steps.size - 1 else it }
        route.hazards.forEachIndexed { i, h ->
            if (h.along < position) {
                hazardFarSaid[i] = true
                hazardNearSaid[i] = true
            }
        }
        startAnnounced(timeMs)
    }

    fun onFix(fix: Fix): List<NavEvent> {
        if (arrived) return emptyList()
        val out = ArrayList<NavEvent>()
        checkGps(fix, out)
        if (!joined) {
            join(fix, out)
            lastFix = fix
            return finish(fix, out)
        }
        val previous = lastFix
        lastFix = fix

        val pos = locate(fix) ?: return finish(fix, out)
        val limit = tuning.offRouteMeters + min(fix.accuracy, 30.0)
        if (pos.crossTrack > limit) {
            // With a bad position being "off the route" may only be the GPS. Wait for a better one.
            if (fix.accuracy <= tuning.weakAccuracy * 1.5) {
                if (offCount == 0) offSince = fix.timeMs
                offCount++
                if (!offRoute && offCount >= 3 && fix.timeMs - offSince >= 3_000) {
                    offRoute = true
                    out.add(NavEvent.OffRoute(pos.crossTrack))
                }
            }
            return finish(fix, out)
        }
        offCount = 0
        offRoute = false
        along = pos.along
        checkWrongWay(fix, previous, out)
        furthest = max(furthest, along)

        if (checkArrival(fix, out)) return finish(fix, out)
        checkSteps(fix, out)
        checkHazards(fix, out)
        val nextNow = next
        if (out.isEmpty() && reassureMs > 0 && nextNow != null &&
            fix.timeMs - lastSpokeAt >= reassureMs && distanceToNext > tuning.stages.first() * 1.3
        ) {
            out.add(NavEvent.GoOn(distanceToNext, nextNow))
        }
        return finish(fix, out)
    }

    /**
     * The route begins on the nearest street, which can be some way from a house or a station hall.
     * Until the person gets there they are not "off the route", and asking for a new one would not help.
     */
    private fun join(fix: Fix, out: MutableList<NavEvent>) {
        val pos = route.project(fix.position, 0.0, 80.0) ?: return
        if (pos.crossTrack <= tuning.offRouteMeters / 2 + min(fix.accuracy, 30.0)) {
            along = pos.along
            furthest = along
            nextStep = steps.indexOfFirst { it.along > along + 1 }.let { if (it < 0) steps.size - 1 else it }
            out.add(NavEvent.Started)
            startAnnounced(fix.timeMs)
            return
        }
        if (toRouteFirst == 0.0) toRouteFirst = pos.crossTrack
        if (pos.crossTrack > toRouteFirst + tuning.offRouteMeters * 3 && fix.accuracy <= tuning.weakAccuracy) {
            // Went off in another direction altogether: a route from here makes more sense.
            offRoute = true
            toRouteFirst = pos.crossTrack
            out.add(NavEvent.OffRoute(pos.crossTrack))
        } else if (fix.timeMs - toRouteSaidAt >= 30_000) {
            toRouteSaidAt = fix.timeMs
            out.add(NavEvent.ToRoute(pos.crossTrack, Geo.bearing(fix.position, route.pointAt(pos.along))))
        }
    }

    private fun finish(fix: Fix, out: List<NavEvent>): List<NavEvent> {
        if (out.isNotEmpty()) lastSpokeAt = fix.timeMs
        return out
    }

    /** First looks close to the last position, so a route that passes the same street twice is not mixed up. */
    private fun locate(fix: Fix): RoutePosition? {
        val reach = max(60.0, (fix.speed ?: 0.0) * 15)
        val near = route.project(fix.position, along - 60.0, along + reach)
        val good = tuning.offRouteMeters / 2 + min(fix.accuracy, 30.0)
        if (near != null && near.crossTrack <= good) return near
        val anywhere = route.project(fix.position) ?: return near
        // Only jump ahead (a shortcut), never far back.
        return if (near == null || (anywhere.along > along && anywhere.crossTrack < near.crossTrack - 8)) anywhere else near
    }

    private fun checkGps(fix: Fix, out: MutableList<NavEvent>) {
        if (fix.accuracy > tuning.weakAccuracy) {
            weakCount++
            goodCount = 0
            if (weakCount >= 3 && fix.timeMs - weakSaidAt >= 120_000) {
                weak = true
                weakSaidAt = fix.timeMs
                out.add(NavEvent.WeakGps(fix.accuracy))
            }
        } else {
            weakCount = 0
            if (weak && fix.accuracy <= tuning.weakAccuracy * 0.7) {
                goodCount++
                if (goodCount >= 3) {
                    weak = false
                    goodCount = 0
                    out.add(NavEvent.GpsGood)
                }
            }
        }
    }

    private fun checkWrongWay(fix: Fix, previous: Fix?, out: MutableList<NavEvent>) {
        val back = furthest - along
        val needed = tuning.wrongWayMeters + min(fix.accuracy, 20.0) / 2
        val moving = previous == null || (fix.speed ?: 1.0) > 0.4
        wrongCount = if (back > needed && moving && fix.accuracy <= tuning.weakAccuracy) wrongCount + 1 else 0
        if (wrongCount >= 3 && fix.timeMs - wrongSaidAt >= 30_000) {
            wrongSaidAt = fix.timeMs
            wrongCount = 0
            out.add(NavEvent.WrongWay)
            // Everything from here on is ahead again once the person turns round.
            furthest = along
            nextStep = steps.indexOfFirst { it.along > along + 1 }.let { if (it < 0) steps.size - 1 else it }
            stageSaid = Int.MAX_VALUE
            nowSaid = false
            route.hazards.forEachIndexed { i, h ->
                if (h.along > along) {
                    hazardFarSaid[i] = false
                    hazardNearSaid[i] = false
                }
            }
        }
    }

    private fun checkArrival(fix: Fix, out: MutableList<NavEvent>): Boolean {
        val straight = Geo.distance(fix.position, route.destination)
        // Accuracy widens the circle a little, but never so much that arrival is claimed a street away.
        val reach = tuning.arriveDistance + min(fix.accuracy, 15.0) / 3
        if (remaining > reach) return false
        arrived = true
        val direction = if (straight < 5) null else {
            val heading = if ((fix.speed ?: 0.0) > 0.7 && fix.bearing != null) fix.bearing else route.bearingAt(along)
            RelativeDirection.of(Geo.bearing(fix.position, route.destination) - heading)
        }
        out.add(NavEvent.Arrived(straight, direction))
        return true
    }

    private fun checkSteps(fix: Fix, out: MutableList<NavEvent>) {
        val nowDistance = nowDistance(fix)
        // Turns that are behind now. When positions came too far apart, the turn is still named, late but honest.
        var passedOne = false
        var late: Maneuver? = null
        while (nextStep < steps.size - 1 && along >= steps[nextStep].along + tuning.passMargin) {
            val passed = steps[nextStep]
            late = passed.takeIf { !nowSaid && along - it.along <= tuning.nowDistance * 1.5 }
            nextStep++
            passedOne = true
            stageSaid = Int.MAX_VALUE
            nowSaid = false
        }
        if (late != null) {
            out.add(nowEvent(late, nextStep))
        } else if (passedOne) {
            val distance = steps[nextStep].along - along
            if (distance > tuning.stages.last() * 1.5) {
                out.add(NavEvent.GoOn(distance, steps[nextStep]))
                markStage(distance)
                return
            }
        }
        val step = next ?: return
        val distance = step.along - along
        val then = steps.getOrNull(nextStep + 1)
        val thenIn = then?.let { it.along - step.along } ?: 0.0
        if (step.kind == ManeuverKind.ARRIVE) {
            // The destination itself is announced by checkArrival; on the way only the first stages count.
            approach(step, distance, null, 0.0, fix, out)
            return
        }
        if (distance <= nowDistance) {
            if (!nowSaid) {
                nowSaid = true
                stageSaid = -1
                out.add(nowEvent(step, nextStep + 1))
            }
            return
        }
        approach(step, distance, then, thenIn, fix, out)
    }

    private fun nowEvent(step: Maneuver, thenIndex: Int): NavEvent {
        val then = steps.getOrNull(thenIndex)?.takeIf { it.along - step.along <= tuning.stages.last() * 1.5 }
        return NavEvent.Now(step, then, then?.let { it.along - step.along } ?: 0.0)
    }

    private fun approach(step: Maneuver, distance: Double, then: Maneuver?, thenIn: Double, fix: Fix, out: MutableList<NavEvent>) {
        val list = stages(fix)
        // Index of the smallest stage already reached.
        var reached = -1
        for ((i, d) in list.withIndex()) if (distance <= d) reached = i
        if (reached < 0) return
        val rank = list.size - 1 - reached
        if (rank >= stageSaid) return
        stageSaid = rank
        val close = then?.takeIf { thenIn <= tuning.stages.last() * 1.5 }
        out.add(NavEvent.Approach(step, distance, close, if (close == null) 0.0 else thenIn))
    }

    /** After "go on for 45 metres" the 50 metre call would only repeat it. */
    private fun markStage(distance: Double) {
        val list = tuning.stages
        for ((i, d) in list.withIndex()) if (distance <= d * 1.3) stageSaid = list.size - 1 - i
    }

    /** Cars on fast roads get an extra early call. */
    private fun stages(fix: Fix): List<Double> =
        if (route.mode == TravelMode.CAR && (fix.speed ?: 0.0) > 19) listOf(1000.0) + tuning.stages else tuning.stages

    private fun nowDistance(fix: Fix): Double {
        val bySpeed = (fix.speed ?: 0.0) * when (route.mode) {
            TravelMode.WALK -> 2.0
            TravelMode.BICYCLE -> 3.5
            TravelMode.CAR -> 4.0
        }
        return max(tuning.nowDistance, min(bySpeed, tuning.stages.last() * 0.9))
    }

    private fun checkHazards(fix: Fix, out: MutableList<NavEvent>) {
        var signalsBefore = false
        for ((i, h) in route.hazards.withIndex()) {
            val distance = h.along - along
            if (distance < -tuning.passMargin) continue
            if (distance > max(tuning.hazardFar, tuning.signalFar)) break
            // Only the next signals are announced; those behind them wait until the first ones are passed.
            val signals = h.hasSignals && !signalsBefore
            if (h.hasSignals) signalsBefore = true
            if (distance > (if (signals) tuning.signalFar else tuning.hazardFar)) continue
            if (h.hasSignals && !signals && distance > tuning.signalNear) continue
            val warnTwice = h.hasSignals || h.kind == HazardKind.STEPS || h.kind == HazardKind.LEVEL_CROSSING ||
                h.kind == HazardKind.CROSSING_ON_ROUTE
            if (distance <= (if (h.hasSignals) tuning.signalNear else tuning.hazardNear)) {
                if (!hazardNearSaid[i] && (warnTwice || !hazardFarSaid[i])) {
                    out.add(NavEvent.HazardAhead(h, max(0.0, distance), warnTwice))
                }
                hazardNearSaid[i] = true
                hazardFarSaid[i] = true
            } else if (!hazardFarSaid[i]) {
                hazardFarSaid[i] = true
                out.add(NavEvent.HazardAhead(h, distance, false))
            }
        }
    }

    /** Hazards still ahead, nearest first. */
    fun hazardsAhead(limit: Int): List<Pair<Hazard, Double>> =
        route.hazards.filter { it.along >= along - 1 }.take(limit).map { it to abs(it.along - along) }
}
