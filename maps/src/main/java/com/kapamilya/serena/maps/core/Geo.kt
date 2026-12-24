package com.kapamilya.serena.maps.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the map in degrees. */
data class LatLng(val lat: Double, val lon: Double)

/**
 * Directions relative to the way the person faces or moves.
 * Clock positions ("at 3 o'clock") are never used in Kapamilya Serena.
 */
enum class RelativeDirection {
    FRONT, FRONT_RIGHT, RIGHT, BACK_RIGHT, BEHIND, BACK_LEFT, LEFT, FRONT_LEFT;

    companion object {
        /** [degrees] is target bearing minus own heading; positive is clockwise (to the right). */
        fun of(degrees: Double): RelativeDirection {
            val d = Geo.normalize180(degrees)
            return when {
                abs(d) <= 22.5 -> FRONT
                abs(d) > 157.5 -> BEHIND
                d in 22.5..67.5 -> FRONT_RIGHT
                d in 67.5..112.5 -> RIGHT
                d > 112.5 -> BACK_RIGHT
                d >= -67.5 -> FRONT_LEFT
                d >= -112.5 -> LEFT
                else -> BACK_LEFT
            }
        }
    }
}

enum class Cardinal {
    N, NE, E, SE, S, SW, W, NW;

    companion object {
        fun of(bearing: Double): Cardinal =
            entries[(((Geo.normalize360(bearing) + 22.5) / 45.0).toInt()) % 8]
    }
}

object Geo {
    private const val EARTH_RADIUS_M = 6371008.8

    fun normalize360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

    fun normalize180(deg: Double): Double {
        val n = normalize360(deg)
        return if (n > 180.0) n - 360.0 else n
    }

    fun distance(a: LatLng, b: LatLng): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
    }

    /** Bearing from [a] to [b], 0 = north, 90 = east. */
    fun bearing(a: LatLng, b: LatLng): Double {
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(la2)
        val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
        return normalize360(Math.toDegrees(atan2(y, x)))
    }

    /** Point [meters] away from [from] in direction [bearing]. */
    fun offset(from: LatLng, bearing: Double, meters: Double): LatLng {
        val d = meters / EARTH_RADIUS_M
        val b = Math.toRadians(bearing)
        val la1 = Math.toRadians(from.lat)
        val lo1 = Math.toRadians(from.lon)
        val la2 = asin(sin(la1) * cos(d) + cos(la1) * sin(d) * cos(b))
        val lo2 = lo1 + atan2(sin(b) * sin(d) * cos(la1), cos(d) - sin(la1) * sin(la2))
        return LatLng(Math.toDegrees(la2), Math.toDegrees(lo2))
    }

    /** Where a point falls on the segment a-b: [t] in 0..1, and how far off the segment it is. */
    data class SegmentHit(val t: Double, val crossMeters: Double)

    fun projectOnSegment(p: LatLng, a: LatLng, b: LatLng): SegmentHit {
        // Flat approximation around p; segments are short, so this is accurate to centimetres.
        val mPerLat = PI / 180.0 * EARTH_RADIUS_M
        val mPerLon = mPerLat * cos(Math.toRadians(p.lat))
        val ax = (a.lon - p.lon) * mPerLon
        val ay = (a.lat - p.lat) * mPerLat
        val bx = (b.lon - p.lon) * mPerLon
        val by = (b.lat - p.lat) * mPerLat
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / len2))
        return SegmentHit(t, hypot(ax + t * dx, ay + t * dy))
    }

    /** Decodes an encoded polyline. Valhalla uses 6 decimals. */
    fun decodePolyline(encoded: String, precision: Double = 1e6): List<LatLng> {
        val out = ArrayList<LatLng>()
        var i = 0
        var lat = 0L
        var lon = 0L
        fun next(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                require(i < encoded.length) { "truncated polyline" }
                val b = encoded[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        while (i < encoded.length) {
            lat += next()
            lon += next()
            out.add(LatLng(lat / precision, lon / precision))
        }
        return out
    }

    fun encodePolyline(points: List<LatLng>, precision: Double = 1e6): String {
        val sb = StringBuilder()
        var pLat = 0L
        var pLon = 0L
        fun put(value: Long) {
            var v = if (value < 0) (value shl 1).inv() else value shl 1
            while (v >= 0x20) {
                sb.append(((0x20L or (v and 0x1f)) + 63).toInt().toChar())
                v = v shr 5
            }
            sb.append((v + 63).toInt().toChar())
        }
        for (p in points) {
            val la = Math.round(p.lat * precision)
            val lo = Math.round(p.lon * precision)
            put(la - pLat)
            put(lo - pLon)
            pLat = la
            pLon = lo
        }
        return sb.toString()
    }

    /** Douglas-Peucker: fewer points, never more than [toleranceMeters] away from the original line. */
    fun simplify(points: List<LatLng>, toleranceMeters: Double): List<LatLng> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.size - 1)
        while (stack.isNotEmpty()) {
            val (from, to) = stack.removeLast()
            var worst = 0.0
            var worstIndex = -1
            for (i in from + 1 until to) {
                val d = projectOnSegment(points[i], points[from], points[to]).crossMeters
                if (d > worst) {
                    worst = d
                    worstIndex = i
                }
            }
            if (worstIndex > 0 && worst > toleranceMeters) {
                keep[worstIndex] = true
                stack.addLast(from to worstIndex)
                stack.addLast(worstIndex to to)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }
}
