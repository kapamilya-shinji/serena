package com.kapamilya.serena.guide.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Counts steps from the accelerometer, without the "physical activity" permission. Only used to forget old things. */
class StepCounter {
    private var gravity = 9.81f
    private var smooth = 0f
    private var armed = true
    private var lastStepMs = 0L
    var steps = 0
        private set

    fun add(timeMs: Long, x: Float, y: Float, z: Float) {
        val m = sqrt(x * x + y * y + z * z)
        gravity += 0.02f * (m - gravity)
        smooth += 0.35f * ((m - gravity) - smooth)
        if (armed && smooth > 1.0f && timeMs - lastStepMs > 280) { steps++; lastStepMs = timeMs; armed = false }
        if (smooth < 0.2f) armed = true
    }
}

/** How hot or busy the phone is; the work is slowed down before Android has to do it. */
enum class Heat { COOL, WARM, HOT }

/** When each eye should look again. Times in ms. */
data class Pace(val detectorMs: Long, val rearMs: Long, val sceneMs: Long, val readerMs: Long) {
    companion object {
        fun of(heat: Heat, level: ReadingLevel): Pace {
            val reader = if (level == ReadingLevel.ALL) 3_000L else NEVER
            val scene = if (level == ReadingLevel.PEOPLE) NEVER else 2_500L
            return when (heat) {
                Heat.COOL -> Pace(180, 700, scene, reader)
                Heat.WARM -> Pace(350, 1_400, if (scene == NEVER) NEVER else 5_000, if (reader == NEVER) NEVER else 8_000)
                Heat.HOT -> Pace(700, 3_000, NEVER, NEVER)
            }
        }
        const val NEVER = Long.MAX_VALUE / 4
    }
}

/** Turns what the models found in a picture into directions around the user. */
object Lookout {
    /** The camera cannot tell directions when it looks almost straight down or up. */
    const val MAX_TILT = 60f

    fun observe(found: List<Found>, view: CameraView, att: Attitude): List<Observation> = found.map { f ->
        val my = (f.top + f.bottom) / 2f
        val l = view.azimuth(att, f.left, my); val r = view.azimuth(att, f.right, my)
        val flat = f.thing in Thing.FLAT || f.thing == Thing.STAIRS
        val x = if (flat) f.footX else (f.left + f.right) / 2f
        Observation(
            thing = f.thing,
            azimuthDeg = view.azimuth(att, x, if (flat) f.bottom else my),
            halfWidthDeg = abs(Angles.wrap(r - l)) / 2f,
            heightDeg = abs(view.elevation(att, (f.left + f.right) / 2f, f.top) - view.elevation(att, (f.left + f.right) / 2f, f.bottom)),
            confidence = f.confidence,
            roughMeters = if (f.thing == Thing.TEXT) null else RoughDistance.estimate(f.thing, view, att, f.left, f.top, f.right, f.bottom),
            text = f.text
        )
    }

    /** Directions this picture covers; none when it looks at the floor or the ceiling. */
    fun arc(view: CameraView, att: Attitude, fromX: Float = 0f, toX: Float = view.width.toFloat()): SeenArc? {
        val y = view.height / 2f
        if (abs(view.elevation(att, view.width / 2f, y)) > MAX_TILT) return null
        val a = view.azimuth(att, fromX, y); val b = view.azimuth(att, toX, y)
        val w = abs(Angles.wrap(b - a))
        return SeenArc(Angles.wrap(a + Angles.wrap(b - a) / 2f), w / 2f)
    }

    /**
     * The selfie camera mostly sees the user. The person filling the picture is taken to be the user and left out,
     * and only what is visible beside them counts as seen.
     * @return the other things, and the parts of the picture (x from/to) that really show what is behind.
     */
    fun withoutUser(found: List<Found>, width: Int, height: Int): Pair<List<Found>, List<Pair<Float, Float>>> {
        val user = found.filter { it.thing == Thing.PERSON }.maxByOrNull { it.area }
            ?.takeIf { it.area > 0.18f * width * height || (it.bottom - it.top) > 0.65f * height }
        if (user == null) return found to listOf(0f to width.toFloat())
        val rest = found.filter { it !== user && !(inside(it, user) > 0.7f) }
        val open = listOf(0f to user.left, user.right to width.toFloat()).filter { it.second - it.first > width * 0.12f }
        return rest to open
    }

    private fun inside(a: Found, b: Found): Float {
        val w = min(a.right, b.right) - max(a.left, b.left); val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        return if (w <= 0 || h <= 0 || a.area <= 0f) 0f else w * h / a.area
    }

    /** Lines of one sign, joined top to bottom so it is read as one. */
    fun joinLines(lines: List<TextLine>): List<Found> {
        val left = lines.sortedBy { it.cy }.toMutableList()
        val out = ArrayList<Found>()
        while (left.isNotEmpty()) {
            val block = arrayListOf(left.removeAt(0))
            var grew = true
            while (grew) {
                grew = false
                val it = left.iterator()
                while (it.hasNext()) {
                    val n = it.next()
                    val close = block.any { b ->
                        val tallB = b.h > b.w * 1.5f; val tallN = n.h > n.w * 1.5f
                        val sizeB = min(b.w, b.h); val sizeN = min(n.w, n.h)
                        tallB == tallN && max(sizeB, sizeN) < 2.2f * min(sizeB, sizeN) &&
                            if (!tallB) {
                                val gap = max(n.top - b.bottom, b.top - n.bottom)
                                gap < 0.7f * min(sizeB, sizeN) && min(b.right, n.right) - max(b.left, n.left) > 0.3f * min(b.right - b.left, n.right - n.left)
                            } else {
                                val gap = max(n.left - b.right, b.left - n.right)
                                gap < 0.7f * min(sizeB, sizeN) && min(b.bottom, n.bottom) - max(b.top, n.top) > 0.3f * min(b.bottom - b.top, n.bottom - n.top)
                            }
                    }
                    if (close && block.size < 6) { block.add(n); it.remove(); grew = true }
                }
            }
            // Upright Japanese is read from the right column to the left.
            val tall = block[0].h > block[0].w * 1.5f
            val order = if (tall) block.sortedByDescending { it.cx } else block.sortedBy { it.cy }
            out.add(Found(Thing.TEXT, block.map { it.confidence }.average().toFloat(),
                block.minOf { it.left }, block.minOf { it.top }, block.maxOf { it.right }, block.maxOf { it.bottom },
                text = order.joinToString(" ") { it.text }))
        }
        return out.sortedByDescending { it.area }
    }
}
