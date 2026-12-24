package com.kapamilya.serena.guide.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** What is under the finger. */
sealed class UnderFinger {
    /** @param sure false = say "maybe". */
    data class Label(val text: String, val sure: Boolean) : UnderFinger()
    /** Between two labels that are about equally near. */
    data class Between(val a: String, val b: String) : UnderFinger()
    /** The finger is on the panel, but no writing is near: an unmarked key or a symbol. */
    object NoWriting : UnderFinger()
    /** The panel is not known well enough here. */
    object PanelLost : UnderFinger()
}

/**
 * Remembers the writing on a flat panel (microwave, water heater, lift ...) and tells which of it a finger points at,
 * also when the finger or hand covers it. The labels themselves are used to find the panel again in each picture, so
 * phone and hand may move.
 */
class PanelMemory {
    private class Mark(var text: String, var score: Float, var x: Float, var y: Float, var w: Float, var h: Float, var seen: Int) {
        /** Other readings of the same mark, so one bad reading does not stick. */
        val votes = HashMap<String, Float>()
    }
    private var marks = ArrayList<Mark>()
    private var pose: Pose? = null
    private var poseAge = 0
    private var failed = 0

    val size: Int get() = marks.count { it.seen >= 2 }
    val known: Boolean get() = size >= 2 && pose != null && poseAge <= 2
    val labels: List<String> get() = marks.filter { it.seen >= 2 }.sortedWith(compareBy({ (it.y / max(1f, typicalHeight() * 1.5f)).toInt() }, { it.x })).map { it.text }

    fun forget() { marks.clear(); pose = null; poseAge = 0; failed = 0 }

    /**
     * Takes the writing found in one picture. Call it for every picture, also while the finger is on the panel.
     * @param hand when known, writing under the hand is not learned (it is cut off).
     */
    fun see(lines: List<TextLine>, hand: Fingertip? = null) {
        val good = lines.filter { l -> hand == null || hypot(l.cx - hand.x, l.cy - hand.y) > min(l.w, l.h) * 0.8f }
        if (marks.isEmpty()) { good.forEach { add(it, Pose.SAME) }; if (marks.size >= 2) { pose = Pose.SAME; poseAge = 0 }; return }
        val found = locate(good)
        if (found == null) {
            poseAge++
            // Clearly another panel: start again. A few misses are normal (hand in front, blur).
            if (good.size >= 3) { failed++; if (failed >= 4) { forget(); good.forEach { add(it, Pose.SAME) }; pose = Pose.SAME } }
            return
        }
        failed = 0; pose = found; poseAge = 0
        val back = found.inverse() ?: return
        val scale = back.scale()
        for (l in good) {
            val (x, y) = back.map(l.cx, l.cy)
            val m = marks.filter { overlap(it, x, y, l.w * scale, l.h * scale) }.minByOrNull { hypot(it.x - x, it.y - y) }
            if (m == null) { add(l, back); continue }
            m.seen++
            m.votes[l.text] = (m.votes[l.text] ?: 0f) + l.confidence * l.confidence
            val best = m.votes.maxByOrNull { it.value }!!
            m.text = best.key; m.score = max(m.score * 0.98f, if (best.key == l.text) l.confidence else 0f)
            if (l.text == m.text) { val k = 1f / min(m.seen, 8); m.x += (x - m.x) * k; m.y += (y - m.y) * k; m.w += (l.w * scale - m.w) * k; m.h += (l.h * scale - m.h) * k }
        }
    }

    fun under(tip: Fingertip): UnderFinger {
        val back = pose?.inverse()
        if (back == null || !known) return UnderFinger.PanelLost
        val (x, y) = back.map(tip.x, tip.y)
        // A mark read only once still counts as "something else is written here", so its neighbour is not named instead.
        val near = marks.map { it to distance(it, x, y) }.sortedBy { it.second }
        val (m, d) = near.firstOrNull() ?: return UnderFinger.PanelLost
        if (d > REACH) return UnderFinger.NoWriting
        val second = near.getOrNull(1)
        if (second != null && second.second <= REACH && second.second - d < 0.35f && d > ON_LABEL) return UnderFinger.Between(m.text, second.first.text)
        // Only a finger on the writing itself, on writing that was read the same way several times, is said without "maybe":
        // beside it there may be a key whose own writing was never readable.
        val agreed = m.votes.values.sum().let { it > 0f && m.votes.getValue(m.text) >= it * 0.6f }
        return UnderFinger.Label(m.text, d <= ON_LABEL && m.seen >= 2 && agreed && m.score >= 0.85f && poseAge == 0)
    }

    /** From a point to a label, in label heights; 0 on the label. The key is usually a little larger than its writing. */
    private fun distance(m: Mark, x: Float, y: Float): Float {
        val hh = min(m.w, m.h)
        val dx = max(0f, abs(x - m.x) - m.w / 2 - hh * 0.25f); val dy = max(0f, abs(y - m.y) - m.h / 2 - hh * 0.25f)
        return hypot(dx, dy) / hh
    }

    private fun typicalHeight(): Float = marks.map { min(it.w, it.h) }.sorted().let { if (it.isEmpty()) 1f else it[it.size / 2] }

    private fun overlap(m: Mark, x: Float, y: Float, w: Float, h: Float): Boolean =
        abs(m.x - x) < (m.w + w) * 0.3f + 2f && abs(m.y - y) < (m.h + h) * 0.3f + 2f

    private fun add(l: TextLine, toPanel: Pose) {
        val (x, y) = toPanel.map(l.cx, l.cy); val s = toPanel.scale()
        marks.add(Mark(l.text, l.confidence, x, y, l.w * s, l.h * s, 1).also { it.votes[l.text] = l.confidence * l.confidence })
        if (marks.size > 80) marks.removeAt(marks.indices.minByOrNull { marks[it].seen }!!)
    }

    /** Where the remembered panel is in this picture, from labels that read the same. */
    private fun locate(lines: List<TextLine>): Pose? {
        class Pair2(val m: Mark, val l: TextLine)
        val pairs = ArrayList<Pair2>()
        for (l in lines) for (m in marks) if (l.text == m.text || (l.text.length >= 4 && Surroundings.similar(l.text, m.text))) pairs.add(Pair2(m, l))
        if (pairs.size < 2) return null
        var best: List<Pair2> = emptyList(); var bestErr = Float.MAX_VALUE
        fun inliers(p: Pose): List<Pair2> {
            val used = HashSet<Any>()
            return pairs.filter { q ->
                val (x, y) = p.map(q.m.x, q.m.y)
                hypot(x - q.l.cx, y - q.l.cy) < max(q.l.h, q.l.w * 0.15f) * 0.7f + 3f && used.add(q.m) && used.add(q.l)
            }
        }
        for (i in pairs.indices) for (j in i + 1 until pairs.size) {
            val a = pairs[i]; val b = pairs[j]
            if (a.m === b.m || a.l === b.l) continue
            val p = Pose.fromTwo(a.m.x, a.m.y, b.m.x, b.m.y, a.l.cx, a.l.cy, b.l.cx, b.l.cy) ?: continue
            if (p.scale() !in 0.25f..4f || abs(p.turn()) > 60f) continue
            val inl = inliers(p)
            val err = inl.sumOf { q -> val (x, y) = p.map(q.m.x, q.m.y); hypot(x - q.l.cx, y - q.l.cy).toDouble() }.toFloat()
            if (inl.size > best.size || (inl.size == best.size && err < bestErr)) { best = inl; bestErr = err }
        }
        // Two labels could match by chance on a big panel; ask for a third when there are enough to choose from.
        if (best.size < (if (min(size, lines.size) >= 5) 3 else 2)) return null
        var fit = Pose.fit(best.map { floatArrayOf(it.m.x, it.m.y, it.l.cx, it.l.cy) }) ?: return null
        val again = inliers(fit)
        if (again.size >= best.size) fit = Pose.fit(again.map { floatArrayOf(it.m.x, it.m.y, it.l.cx, it.l.cy) }) ?: fit
        return fit
    }

    /** x' = a x + b y + c ; y' = d x + e y + f */
    internal class Pose(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
        fun map(x: Float, y: Float) = Pair(a * x + b * y + c, d * x + e * y + f)
        fun scale(): Float = kotlin.math.sqrt(abs(a * e - b * d))
        fun turn(): Float = Angles.deg(kotlin.math.atan2(d.toDouble(), a.toDouble()))
        fun inverse(): Pose? {
            val det = a * e - b * d
            if (abs(det) < 1e-6f) return null
            val ia = e / det; val ib = -b / det; val id = -d / det; val ie = a / det
            return Pose(ia, ib, -(ia * c + ib * f), id, ie, -(id * c + ie * f))
        }

        companion object {
            val SAME = Pose(1f, 0f, 0f, 0f, 1f, 0f)

            fun fromTwo(x0: Float, y0: Float, x1: Float, y1: Float, u0: Float, v0: Float, u1: Float, v1: Float): Pose? {
                val dx = x1 - x0; val dy = y1 - y0; val n = dx * dx + dy * dy
                if (n < 16f) return null
                val du = u1 - u0; val dv = v1 - v0
                val p = (dx * du + dy * dv) / n; val q = (dx * dv - dy * du) / n
                return Pose(p, -q, u0 - p * x0 + q * y0, q, p, v0 - q * x0 - p * y0)
            }

            /** Least squares: a full affine fit when the points are spread enough, else shift, turn and size only. */
            fun fit(pts: List<FloatArray>): Pose? {
                val n = pts.size; if (n < 2) return null
                val mx = pts.map { it[0] }.average(); val my = pts.map { it[1] }.average()
                val mu = pts.map { it[2] }.average(); val mv = pts.map { it[3] }.average()
                var sxx = 0.0; var sxy = 0.0; var syy = 0.0; var sxu = 0.0; var syu = 0.0; var sxv = 0.0; var syv = 0.0
                for (p in pts) {
                    val x = p[0] - mx; val y = p[1] - my; val u = p[2] - mu; val v = p[3] - mv
                    sxx += x * x; sxy += x * y; syy += y * y; sxu += x * u; syu += y * u; sxv += x * v; syv += y * v
                }
                val det = sxx * syy - sxy * sxy; val all = sxx + syy
                if (all < 1e-3) return null
                val a: Double; val b: Double; val d: Double; val e: Double
                if (n >= 5 && det > 0.02 * all * all) {
                    a = (sxu * syy - syu * sxy) / det; b = (syu * sxx - sxu * sxy) / det
                    d = (sxv * syy - syv * sxy) / det; e = (syv * sxx - sxv * sxy) / det
                } else { a = (sxu + syv) / all; d = (sxv - syu) / all; b = -d; e = a }
                return Pose(a.toFloat(), b.toFloat(), (mu - a * mx - b * my).toFloat(), d.toFloat(), e.toFloat(), (mv - d * mx - e * my).toFloat())
            }
        }
    }

    private companion object {
        /** In label heights: farther than this, the writing does not belong to what the finger is on. */
        const val REACH = 1.0f
        const val ON_LABEL = 0.15f
    }
}

/** Tells how to move the phone until the whole panel is in view. */
enum class Framing { GOOD, NO_WRITING, TOO_SMALL, MOVE_LEFT, MOVE_RIGHT, MOVE_UP, MOVE_DOWN, MOVE_BACK;
    companion object {
        fun of(lines: List<TextLine>, width: Int, height: Int): Framing {
            if (lines.isEmpty()) return NO_WRITING
            val mx = width * 0.015f; val my = height * 0.015f
            // Writing cut by an edge means the panel goes on there.
            val l = lines.any { it.left < mx }; val r = lines.any { it.right > width - mx }
            val t = lines.any { it.top < my }; val b = lines.any { it.bottom > height - my }
            if ((l && r) || (t && b)) return MOVE_BACK
            if (l) return MOVE_LEFT
            if (r) return MOVE_RIGHT
            if (t) return MOVE_UP
            if (b) return MOVE_DOWN
            val tallest = lines.maxOf { min(it.w, it.h) }
            return if (tallest < height * 0.012f) TOO_SMALL else GOOD
        }
    }
}
