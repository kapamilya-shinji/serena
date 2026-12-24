package com.kapamilya.serena.maps.core

import kotlin.math.abs

/**
 * A traffic light the camera shows right now. [relativeDeg] is seen from the way the phone points; right is positive.
 * [pictureMs] is when the picture was taken, so one picture never counts twice.
 */
data class SeenLight(val id: Long, val relativeDeg: Double, val confidence: Double, val pictureMs: Long)

/** Traffic lights on the map near the user. [relativeDeg] is null when the phone does not know which way it points. */
data class MappedLight(val distance: Double, val relativeDeg: Double?)

/**
 * What may be said about the camera's traffic lights.
 * [sure] is only true when the map has traffic lights in the same direction; otherwise it has to be said as "maybe".
 * [mapDistance] comes from the map. The camera alone cannot tell a distance.
 */
data class EyeSighting(val directions: List<RelativeDirection>, val sure: Boolean, val mapDistance: Double?)

/** How long and how clearly a light has to be seen. Set from the measurements in maps/README.md. */
data class EyeLimits(
    /** Where the map has traffic lights in that direction. */
    val mapLooks: Int = 3, val mapMs: Long = 600, val mapConfidence: Double = 0.45,
    /** Where it has none, or no map answer. */
    val aloneLooks: Int = 6, val aloneMs: Long = 1_500, val aloneConfidence: Double = 0.60
)

/**
 * Turns shaky single looks of the camera into few, careful announcements. Pure logic without Android.
 *
 * A single look is wrong too often, so a light has to stay in view for a while. Where the map knows traffic lights
 * in that direction a shorter look is enough. There is never a colour here, and nothing that means "go".
 */
class SignalEye(private val limits: EyeLimits = EyeLimits()) {
    private class Watched(val since: Long) {
        var last = NEVER
        var looks = 0
        var sum = 0.0
        var deg = 0.0
        val mean: Double get() = sum / looks
    }

    private val watched = HashMap<Long, Watched>()
    private var saidDirections: Set<RelativeDirection> = emptySet()
    private var saidSure = false
    private var saidAt = NEVER
    private var seenAt = NEVER

    /** What can be said now, for "what do you see". null means "not found", which is not "none there". */
    var current: EyeSighting? = null
        private set

    /** Call for every look, a few times a second, with only the lights that are in the picture now. */
    fun look(nowMs: Long, lights: List<SeenLight>, map: List<MappedLight>) {
        watched.values.removeAll { nowMs - it.last > GAP_MS }
        for (l in lights) {
            val w = watched.getOrPut(l.id) { Watched(l.pictureMs) }
            if (l.pictureMs <= w.last) continue
            w.last = l.pictureMs
            w.looks++
            w.sum += l.confidence
            w.deg = l.relativeDeg
        }
        current = judge(watched.filterKeys { id -> lights.any { it.id == id } }.values, map)
        if (current != null) seenAt = nowMs
        else if (nowMs - seenAt > FORGET_MS) saidDirections = emptySet()
    }

    /** What should be said without being asked, or null. Call [said] once it is really spoken. */
    fun news(nowMs: Long): EyeSighting? {
        val c = current ?: return null
        if (nowMs - saidAt < CHANGE_MS) return null
        // The same lights are said once, and once more when the map has confirmed them.
        val known = saidDirections.isNotEmpty() && c.directions.first() in saidDirections
        return if (known && (saidSure || !c.sure)) null else c
    }

    fun said(what: EyeSighting, nowMs: Long) {
        saidDirections = what.directions.toSet()
        saidSure = what.sure
        saidAt = nowMs
    }

    /** Before the camera starts again, so nothing old is taken for new. */
    fun clear() {
        watched.clear()
        current = null
        saidDirections = emptySet()
        saidSure = false
        saidAt = NEVER
        seenAt = NEVER
    }

    private fun judge(now: Collection<Watched>, map: List<MappedLight>): EyeSighting? {
        val confirmed = ArrayList<Pair<Watched, MappedLight>>()
        val alone = ArrayList<Watched>()
        for (w in now) {
            val time = w.last - w.since
            val m = map.filter { agrees(it, w.deg) }.minByOrNull { it.distance }
            if (m != null && w.looks >= limits.mapLooks && time >= limits.mapMs && w.mean >= limits.mapConfidence) confirmed.add(w to m)
            else if (w.looks >= limits.aloneLooks && time >= limits.aloneMs && w.mean >= limits.aloneConfidence) alone.add(w)
        }
        if (confirmed.isNotEmpty()) return EyeSighting(directions(confirmed.map { it.first }), true, confirmed.minOf { it.second.distance })
        if (alone.isNotEmpty()) return EyeSighting(directions(alone), false, null)
        return null
    }

    /** Straight ahead first, then further to the side; each direction once. */
    private fun directions(l: List<Watched>): List<RelativeDirection> =
        l.sortedBy { abs(it.deg) }.map { RelativeDirection.of(it.deg) }.distinct().take(3)

    companion object {
        /** Lights can be recognised from about this far; mapped ones further away confirm nothing. */
        const val MAP_RANGE_M = 80.0
        /** So close, a few metres of GPS error turn the direction round, so it is not compared. */
        private const val NEXT_TO_M = 15.0
        /** Without a compass only lights that are really near count. */
        private const val NO_COMPASS_M = 40.0
        private const val AGREE_DEG = 40.0
        private const val NEVER = Long.MIN_VALUE / 2
        private const val GAP_MS = 1_600L
        private const val CHANGE_MS = 4_000L
        private const val FORGET_MS = 10_000L

        fun agrees(m: MappedLight, deg: Double): Boolean = when {
            m.distance > MAP_RANGE_M -> false
            m.relativeDeg == null -> m.distance <= NO_COMPASS_M
            m.distance <= NEXT_TO_M -> true
            else -> abs(Geo.normalize180(m.relativeDeg - deg)) <= AGREE_DEG
        }

        /** The mapped traffic lights as seen from [at], looking to [heading]. */
        fun fromMap(at: LatLng, heading: Double?, lights: List<LatLng>): List<MappedLight> = lights.map { p ->
            MappedLight(Geo.distance(at, p), heading?.let { Geo.normalize180(Geo.bearing(at, p) - it) })
        }.filter { it.distance <= MAP_RANGE_M }.sortedBy { it.distance }
    }
}
