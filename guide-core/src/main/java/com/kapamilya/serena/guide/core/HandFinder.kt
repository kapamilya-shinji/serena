package com.kapamilya.serena.guide.core

import ai.onnxruntime.OnnxTensor
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The tip of the finger the user points with, in picture pixels. */
data class Fingertip(val x: Float, val y: Float, val confidence: Float, /** Length of the hand in the picture, for judging distances. */ val handSize: Float)

/** Finds one hand and its pointing finger (MediaPipe's palm detector and hand landmarks). */
class HandFinder(palmPath: String, handPath: String, threads: Int = 2) : Closeable {
    private class M(p: String, t: Int) : OnnxModel(p, t) {
        val name: String = session.inputNames.first()
        fun <R> run(buf: FloatBuffer, side: Int, use: (List<FloatArray>) -> R): R =
            OnnxTensor.createTensor(env, buf, longArrayOf(1, side.toLong(), side.toLong(), 3)).use { t ->
                session.run(mapOf(name to t)).use { r ->
                    use(r.map { e -> (e.value as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } })
                }
            }
    }

    private val palm = M(palmPath, threads); private val hand = M(handPath, threads)
    private val palmIn = floats(PALM * PALM * 3); private val handIn = floats(HAND * HAND * 3)

    /** A turned square in the picture where the hand is. */
    private class Area(val cx: Float, val cy: Float, val size: Float, val angle: Float)
    private var last: Area? = null

    @Synchronized
    fun find(p: Picture): Fingertip? {
        // Follow the hand from the last picture; search the whole picture only when it got lost.
        last?.let { a -> marks(p, a)?.let { return it } }
        val a = search(p)
        if (a == null) { last = null; return null }
        return marks(p, a).also { if (it == null) last = null }
    }

    private fun search(p: Picture): Area? {
        val side = max(p.width, p.height).toFloat()
        fill(p, palmIn, PALM, Area(p.width / 2f, p.height / 2f, side, 0f))
        return palm.run(palmIn, PALM) { o ->
            val box = o.first { it.size == ANCHORS * 18 }; val sc = o.first { it.size == ANCHORS }
            var best = -1; var bs = 0f // logit 0 = score 0.5
            for (i in 0 until ANCHORS) if (sc[i] > bs) { bs = sc[i]; best = i }
            if (best < 0) return@run null
            val (ax, ay) = anchor(best)
            fun x(k: Int) = p.width / 2f + ((box[best * 18 + k] / PALM + ax) - 0.5f) * side
            fun y(k: Int) = p.height / 2f + ((box[best * 18 + k + 1] / PALM + ay) - 0.5f) * side
            val w = box[best * 18 + 2] / PALM * side; val h = box[best * 18 + 3] / PALM * side
            // From the wrist (point 0) to the base of the middle finger (point 2): that way is "up" of the hand.
            val ang = up(x(4), y(4), x(8), y(8))
            val s = max(w, h)
            val cx = x(0) + sin(ang) * s * 0.5f; val cy = y(0) - cos(ang) * s * 0.5f
            Area(cx, cy, s * 2.6f, ang)
        }
    }

    private fun marks(p: Picture, a: Area): Fingertip? {
        fill(p, handIn, HAND, a)
        return hand.run(handIn, HAND) { o ->
            val pts = o.first { it.size == 63 }; val sure = o.first { it.size == 1 }[0]
            if (sure < 0.6f) return@run null
            val ca = cos(a.angle); val sa = sin(a.angle)
            val xs = FloatArray(21); val ys = FloatArray(21)
            for (i in 0 until 21) {
                val u = (pts[i * 3] / HAND - 0.5f) * a.size; val v = (pts[i * 3 + 1] / HAND - 0.5f) * a.size
                xs[i] = a.cx + u * ca - v * sa; ys[i] = a.cy + u * sa + v * ca
            }
            follow(xs, ys)
            val wrist = 0
            fun d(i: Int, j: Int) = hypot(xs[i] - xs[j], ys[i] - ys[j])
            // The pointing finger: the index finger unless it is folded and the middle finger is not.
            fun stretched(tip: Int, pip: Int, mcp: Int) = d(tip, wrist) > d(pip, wrist) * 1.05f && d(tip, mcp) > d(pip, mcp) * 1.3f
            val tip = if (!stretched(8, 6, 5) && stretched(12, 10, 9)) 12 else 8
            val size = d(0, 9)
            if (xs[tip] < 0 || ys[tip] < 0 || xs[tip] >= p.width || ys[tip] >= p.height) null
            else Fingertip(xs[tip], ys[tip], sure, size)
        }
    }

    /** Next picture's search area from this picture's points (as MediaPipe does while tracking). */
    private fun follow(xs: FloatArray, ys: FloatArray) {
        val ang = up(xs[0], ys[0], (xs[5] + xs[9] * 2 + xs[13]) / 4, (ys[5] + ys[9] * 2 + ys[13]) / 4)
        val ca = cos(ang); val sa = sin(ang)
        var u0 = Float.MAX_VALUE; var u1 = -Float.MAX_VALUE; var v0 = Float.MAX_VALUE; var v1 = -Float.MAX_VALUE
        // The palm and the lower finger joints are steadier than the tips.
        for (i in STEADY) {
            val u = xs[i] * ca + ys[i] * sa; val v = -xs[i] * sa + ys[i] * ca
            u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, v); v1 = max(v1, v)
        }
        val s = max(u1 - u0, v1 - v0)
        val mu = (u0 + u1) / 2; val mv = (v0 + v1) / 2 - 0.1f * s
        last = Area(mu * ca - mv * sa, mu * sa + mv * ca, s * 2f, ang)
    }

    /** Samples a turned square into planar-last RGB 0..1; outside the picture is black. */
    private fun fill(p: Picture, out: FloatBuffer, n: Int, a: Area) {
        val ca = cos(a.angle); val sa = sin(a.angle); val step = a.size / n
        val sub = if (step > 1.6f) min(3, (step / 1.2f).toInt() + 1) else 1
        val row = FloatArray(n * 3)
        for (y in 0 until n) {
            for (x in 0 until n) {
                var r = 0; var g = 0; var b = 0
                for (j in 0 until sub) for (i in 0 until sub) {
                    val u = (x + (i + 0.5f) / sub) * step - a.size / 2; val v = (y + (j + 0.5f) / sub) * step - a.size / 2
                    val px = (a.cx + u * ca - v * sa).toInt(); val py = (a.cy + u * sa + v * ca).toInt()
                    if (px < 0 || py < 0 || px >= p.width || py >= p.height) continue
                    val c = p.argb[py * p.width + px]
                    r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
                }
                val k = 1f / (255f * sub * sub)
                row[x * 3] = r * k; row[x * 3 + 1] = g * k; row[x * 3 + 2] = b * k
            }
            out.position(y * n * 3); out.put(row)
        }
        out.position(0)
    }

    override fun close() { palm.close(); hand.close() }

    private companion object {
        const val PALM = 192; const val HAND = 224; const val ANCHORS = 2016
        val STEADY = intArrayOf(0, 1, 2, 3, 5, 6, 9, 10, 13, 14, 17, 18)

        /** Angle that turns "up in the picture" into the direction from (x0,y0) to (x1,y1). */
        fun up(x0: Float, y0: Float, x1: Float, y1: Float): Float = (PI / 2 - atan2(-(y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()

        /** Centre of the i-th anchor: a 24x24 grid with 2 each, then 12x12 with 6 each. */
        fun anchor(i: Int): Pair<Float, Float> = if (i < 1152) { val c = i / 2; Pair((c % 24 + 0.5f) / 24, (c / 24 + 0.5f) / 24) }
            else { val c = (i - 1152) / 6; Pair((c % 12 + 0.5f) / 12, (c / 12 + 0.5f) / 12) }
    }
}
