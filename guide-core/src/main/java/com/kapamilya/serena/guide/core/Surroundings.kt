package com.kapamilya.serena.guide.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/** Which part of the library saw it. */
enum class Eye { DETECTOR, SCENE, READER, DEPTH }

/** One thing in one picture, already turned into world directions. */
data class Observation(
    val thing: Thing,
    val azimuthDeg: Float,
    val halfWidthDeg: Float,
    /** Angular height in the picture, used to notice that something is coming closer. */
    val heightDeg: Float,
    val confidence: Float,
    val roughMeters: Float? = null,
    /** Only when a distance was really measured (depth), never the rough guess. */
    val measuredMeters: Float? = null,
    val text: String? = null
)

/** A stretch of directions that a camera could really see, in world degrees. */
data class SeenArc(val centerDeg: Float, val halfWidthDeg: Float)

/** Everything one model said about one picture. */
class Look(
    val eye: Eye,
    val facing: Facing,
    val timeMs: Long,
    val steps: Int,
    val seen: List<SeenArc>,
    val observations: List<Observation>
)

enum class Collision {
    NONE,
    /** Close and in the way ahead. */
    IN_THE_WAY,
    /** Getting bigger fast: it, or the user, is moving towards the other. */
    COMING_CLOSER
}

/**
 * One thing around the user, ready to be put into words by the library or by the host app.
 */
data class Sighting(
    val id: Long,
    val thing: Thing,
    val direction: Direction,
    /** 0 = ahead, positive = right. */
    val relativeDeg: Float,
    val halfWidthDeg: Float,
    /** null = the library cannot tell. Do not make one up. */
    val nearness: Nearness?,
    /** null unless really measured. */
    val measuredMeters: Float?,
    /** 0..1, the model's own score. */
    val confidence: Float,
    val collision: Collision,
    /** False when it is out of view now and only remembered. */
    val inView: Boolean,
    val ageMs: Long,
    val stepsSince: Int,
    val text: String?
)

/** How well a side is known right now. */
enum class SideView { SEEN_NOW, SEEN_BEFORE, NOT_SEEN }

/**
 * Remembers what was seen in which direction, so things to the side and behind can still be named after the
 * camera turned away, and forgets it again before it is likely to be wrong.
 *
 * Not thread safe on purpose: call it from one thread (the engine does).
 */
class Surroundings(
    private val movingKeepMs: Long = 5_000,
    private val stillKeepMs: Long = 60_000,
    private val stillKeepSteps: Int = 8,
    private val textKeepMs: Long = 20_000
) {
    private class Track(val id: Long, var thing: Thing, val eye: Eye) {
        var az = 0f; var half = 0f; var conf = 0f
        var rough: Float? = null; var measured: Float? = null
        var text: String? = null
        var lastMs = 0L; var lastSteps = 0
        var hits = 0; var misses = 0
        val sizes = ArrayDeque<Pair<Long, Float>>()
    }

    private val tracks = ArrayList<Track>()
    private var nextId = 1L
    private val binMs = LongArray(BINS) { NEVER }
    private val binSteps = IntArray(BINS)

    fun clear() { tracks.clear(); binMs.fill(NEVER) }

    fun add(look: Look) {
        // Remember which directions were looked at (scene and detector see everything; the reader only writing).
        if (look.eye == Eye.DETECTOR || look.eye == Eye.DEPTH) for (b in 0 until BINS) {
            val c = binCenter(b)
            if (look.seen.any { abs(Angles.wrap(c - it.centerDeg)) <= it.halfWidthDeg }) {
                binMs[b] = look.timeMs; binSteps[b] = look.steps
            }
        }
        val free = tracks.filter { it.eye == look.eye }.toMutableList()
        for (o in look.observations.sortedByDescending { it.confidence }) {
            val t = free.filter { matches(it, o) }.minByOrNull { abs(Angles.wrap(it.az - o.azimuthDeg)) }
            if (t != null) free.remove(t)
            val track = t ?: Track(nextId++, o.thing, look.eye).also { tracks.add(it) }
            val fresh = t == null || look.timeMs - track.lastMs > 2_000
            track.thing = o.thing
            track.az = if (fresh) o.azimuthDeg else Angles.wrap(track.az + 0.6f * Angles.wrap(o.azimuthDeg - track.az))
            track.half = if (fresh) o.halfWidthDeg else track.half * 0.4f + o.halfWidthDeg * 0.6f
            track.conf = if (fresh) o.confidence else max(o.confidence, track.conf * 0.7f + o.confidence * 0.3f)
            track.rough = blend(track.rough, o.roughMeters, fresh)
            track.measured = o.measuredMeters
            if (o.text != null) track.text = o.text
            if (fresh) track.sizes.clear()
            track.sizes.addLast(look.timeMs to o.heightDeg)
            while (track.sizes.size > 24 || look.timeMs - track.sizes.first().first > 1_600) track.sizes.removeFirst()
            track.lastMs = look.timeMs; track.lastSteps = look.steps
            track.hits++; track.misses = 0
        }
        // Not found again although the camera was looking right there: it is gone (or was a mistake).
        for (t in free) if (look.seen.any { abs(Angles.wrap(t.az - it.centerDeg)) <= it.halfWidthDeg - 4f }) t.misses++
        tracks.removeAll { gone(it, look.timeMs, look.steps) }
    }

    /** Everything known now, nearest and most important first. */
    fun list(nowMs: Long, headingDeg: Float, steps: Int): List<Sighting> {
        tracks.removeAll { gone(it, nowMs, steps) }
        val out = ArrayList<Sighting>()
        for (t in tracks) {
            if (!confirmed(t)) continue
            val rel = Angles.wrap(t.az - headingDeg)
            val metres = t.measured ?: t.rough
            val near = metres?.let { Nearness.ofMeters(it) }
            val age = nowMs - t.lastMs
            val inView = age <= (if (t.eye == Eye.DETECTOR) 1_200 else 6_000) && t.misses == 0
            out.add(Sighting(
                t.id, t.thing, Direction.of(rel), rel, t.half, near, t.measured, t.conf,
                collision(t, rel, metres, inView), inView, age, steps - t.lastSteps, t.text
            ))
        }
        dropDoubles(out)
        out.sortWith(compareByDescending<Sighting> { it.collision.ordinal }
            .thenByDescending { it.thing.weight * 10 - (it.nearness?.ordinal ?: 2) * 4 }
            .thenBy { abs(it.relativeDeg) })
        return out
    }

    /** Whether the user can trust silence about this side at all. */
    fun view(side: Side, nowMs: Long, headingDeg: Float, steps: Int): SideView {
        var now = 0; var before = 0; var all = 0
        for (b in 0 until BINS) {
            val rel = Angles.wrap(binCenter(b) - headingDeg)
            // The camera is narrower than a quarter circle, so ahead is judged by its middle part.
            val wide = if (side == Side.FRONT) 25f else 45f
            if (abs(Angles.wrap(rel - side.centerDeg)) > wide) continue
            all++
            val age = nowMs - binMs[b]
            if (binMs[b] == NEVER) continue
            if (age <= 1_500) now++
            if (age <= stillKeepMs && steps - binSteps[b] <= stillKeepSteps) before++
        }
        return when {
            now * 2 >= all -> SideView.SEEN_NOW
            before * 2 >= all -> SideView.SEEN_BEFORE
            else -> SideView.NOT_SEEN
        }
    }

    private fun confirmed(t: Track): Boolean = when (t.eye) {
        // One lucky frame is not enough for the fast detector, unless the model is very sure.
        Eye.DETECTOR -> t.hits >= 3 || (t.hits >= 2 && t.conf >= 0.6f) || t.conf >= 0.85f
        Eye.SCENE -> t.hits >= 2 || t.conf >= 0.8f
        Eye.READER -> true
        Eye.DEPTH -> t.hits >= 2
    }

    private fun gone(t: Track, now: Long, steps: Int): Boolean {
        val allowed = when (t.eye) { Eye.DETECTOR -> 4; Eye.SCENE -> 1; Eye.READER -> 2; Eye.DEPTH -> 2 }
        if (t.misses > allowed) return true
        val age = now - t.lastMs
        return when {
            t.thing == Thing.TEXT -> age > textKeepMs
            t.thing.moving -> age > movingKeepMs
            else -> age > stillKeepMs || steps - t.lastSteps > stillKeepSteps
        }
    }

    private fun matches(t: Track, o: Observation): Boolean {
        if (t.thing != o.thing && !(t.thing in VEHICLES && o.thing in VEHICLES)) return false
        if (o.thing == Thing.TEXT && !similar(t.text ?: "", o.text ?: "")) return false
        return abs(Angles.wrap(t.az - o.azimuthDeg)) <= max(9f, (t.half + o.halfWidthDeg) * 0.6f)
    }

    /** The detector and the scene model can both report a door, stairs or a table: keep one. */
    private fun dropDoubles(l: MutableList<Sighting>) {
        val byThing = l.groupBy { it.thing }
        for ((thing, same) in byThing) {
            if (same.size < 2 || thing == Thing.TEXT || thing == Thing.PERSON) continue
            val kept = ArrayList<Sighting>()
            for (s in same.sortedByDescending { it.confidence }) {
                val twin = kept.any { abs(Angles.wrap(it.relativeDeg - s.relativeDeg)) < max(it.halfWidthDeg, s.halfWidthDeg) &&
                    eyeOf(it.id) != eyeOf(s.id) }
                if (twin) l.remove(s) else kept.add(s)
            }
        }
    }

    private fun eyeOf(id: Long): Eye? = tracks.firstOrNull { it.id == id }?.eye

    private fun collision(t: Track, rel: Float, metres: Float?, inView: Boolean): Collision {
        if (!inView) return Collision.NONE
        if (t.eye == Eye.DETECTOR && t.thing.weight >= 2) {
            val tau = secondsToReach(t.sizes)
            if (tau != null && tau < 3.5f && (metres == null || metres < 14f)) return Collision.COMING_CLOSER
        }
        val inFront = abs(rel) <= 90f
        val solidOrDrop = t.thing.solid || t.thing == Thing.PLATFORM || t.thing == Thing.RAILWAY || t.thing == Thing.WATER ||
            t.thing == Thing.ROAD
        if (inFront && solidOrDrop && metres != null && metres < 4f) {
            // Does it reach into a path one metre wide?
            val edge = max(0f, abs(rel) - t.half)
            val sideways = metres * kotlin.math.sin(Angles.rad(edge.coerceAtMost(90f))).toFloat()
            if (sideways < 0.5f && (t.thing.solid && metres < 2.6f || !t.thing.solid && metres < 2.6f)) return Collision.IN_THE_WAY
        }
        return Collision.NONE
    }

    private fun blend(old: Float?, new: Float?, fresh: Boolean): Float? =
        if (new == null) (if (fresh) null else old) else if (old == null || fresh) new else old * 0.5f + new * 0.5f

    companion object {
        private const val BINS = 36
        private const val NEVER = Long.MIN_VALUE / 2
        private val VEHICLES = setOf(Thing.CAR, Thing.TRUCK, Thing.BUS)
        private fun binCenter(b: Int) = Angles.wrap(b * 10f + 5f)

        /**
         * Seconds until something reaches the camera, from how fast its picture grows (no distance needed),
         * or null when it is not clearly growing.
         */
        fun secondsToReach(sizes: Collection<Pair<Long, Float>>): Float? {
            if (sizes.size < 4) return null
            val t0 = sizes.first().first
            val span = sizes.last().first - t0
            if (span < 500) return null
            var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            val n = sizes.size
            for ((t, h) in sizes) {
                val x = (t - t0) / 1000.0; val y = ln(max(h, 0.1f).toDouble())
                sx += x; sy += y; sxx += x * x; sxy += x * y; syy += y * y
            }
            val dx = n * sxx - sx * sx
            if (dx <= 0) return null
            val slope = (n * sxy - sx * sy) / dx
            if (slope < 0.18) return null
            // The growth has to be steady, not a jittery box.
            val dy = n * syy - sy * sy
            val r2 = if (dy <= 0) 0.0 else (n * sxy - sx * sy).let { it * it } / (dx * dy)
            if (r2 < 0.75) return null
            return (1.0 / slope).toFloat()
        }

        /** Same writing, allowing for a few wrongly read characters. */
        fun similar(a: String, b: String): Boolean {
            val x = a.filter { it.isLetterOrDigit() }; val y = b.filter { it.isLetterOrDigit() }
            if (x == y) return true
            val longest = max(x.length, y.length)
            if (longest < 3) return false
            var prev = IntArray(y.length + 1) { it }
            for (i in 1..x.length) {
                val cur = IntArray(y.length + 1); cur[0] = i
                for (j in 1..y.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
                prev = cur
            }
            return prev[y.length] <= longest * 0.34
        }
    }
}
