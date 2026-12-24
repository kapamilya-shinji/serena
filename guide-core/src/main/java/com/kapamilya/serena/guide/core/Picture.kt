package com.kapamilya.serena.guide.core

import java.nio.ByteBuffer
import java.nio.FloatBuffer

/** An upright colour picture, one 0xAARRGGBB value per pixel. Lives only in memory; never written anywhere. */
class Picture(val width: Int, val height: Int, val argb: IntArray) {
    init { require(argb.size >= width * height) }

    fun rotated(turn: Turn): Picture {
        val w = width; val h = height
        return when (turn) {
            Turn.NONE -> this
            Turn.HALF -> { val o = IntArray(w * h); for (i in 0 until w * h) o[w * h - 1 - i] = argb[i]; Picture(w, h, o) }
            Turn.CW90 -> { val o = IntArray(w * h); for (y in 0 until h) for (x in 0 until w) o[x * h + (h - 1 - y)] = argb[y * w + x]; Picture(h, w, o) }
            Turn.CW270 -> { val o = IntArray(w * h); for (y in 0 until h) for (x in 0 until w) o[(w - 1 - x) * h + y] = argb[y * w + x]; Picture(h, w, o) }
        }
    }

    /** Average brightness 0..255 and how much it varies, from a coarse grid: tells a covered or dark camera. */
    fun light(): Pair<Float, Float> {
        var s = 0.0; var ss = 0.0; var n = 0
        val dx = maxOf(1, width / 48); val dy = maxOf(1, height / 48)
        var y = dy / 2
        while (y < height) {
            var x = dx / 2
            while (x < width) {
                val p = argb[y * width + x]
                val v = 0.299 * (p shr 16 and 255) + 0.587 * (p shr 8 and 255) + 0.114 * (p and 255)
                s += v; ss += v * v; n++; x += dx
            }
            y += dy
        }
        val m = s / n
        return m.toFloat() to kotlin.math.sqrt(maxOf(0.0, ss / n - m * m)).toFloat()
    }

    /**
     * Writes the part [sx],[sy],[sw],[sh] of the picture, scaled to [dw] x [dh], into [out] as planar RGB
     * (value/255 - mean) / std at [offset]; the target is [fullW] x [fullH] and anything outside stays as it is.
     * Area averaging when shrinking, linear when enlarging: close to what the models were trained with.
     */
    fun toPlanar(
        out: FloatBuffer, fullW: Int, fullH: Int, dw: Int, dh: Int,
        sx: Float = 0f, sy: Float = 0f, sw: Float = width.toFloat(), sh: Float = height.toFloat(),
        mean: FloatArray = ZERO, std: FloatArray = ONE, bgr: Boolean = false
    ) {
        val xs = Taps(dw, sx, sw, width); val ys = Taps(dh, sy, sh, height)
        val plane = fullW * fullH
        // Horizontal pass for each needed source row, kept in a small ring so memory stays small.
        val need = ys.max
        val rows = Array(need) { FloatArray(dw * 3) }; val rowOf = IntArray(need) { -1 }
        val acc = FloatArray(dw * 3)
        val r0 = if (bgr) 2 else 0; val b0 = if (bgr) 0 else 2
        val lineR = FloatArray(dw); val lineG = FloatArray(dw); val lineB = FloatArray(dw)
        for (y in 0 until dh) {
            acc.fill(0f)
            for (k in 0 until ys.count[y]) {
                val src = ys.start[y] + k
                val slot = src % need
                val row = rows[slot]
                if (rowOf[slot] != src) { shrinkRow(src, xs, dw, row); rowOf[slot] = src }
                val w = ys.weight[y * need + k]
                for (i in acc.indices) acc[i] += row[i] * w
            }
            for (x in 0 until dw) {
                lineR[x] = (acc[x * 3 + r0] / 255f - mean[0]) / std[0]
                lineG[x] = (acc[x * 3 + 1] / 255f - mean[1]) / std[1]
                lineB[x] = (acc[x * 3 + b0] / 255f - mean[2]) / std[2]
            }
            val at = y * fullW
            out.position(at); out.put(lineR, 0, dw)
            out.position(plane + at); out.put(lineG, 0, dw)
            out.position(2 * plane + at); out.put(lineB, 0, dw)
        }
        out.position(0)
    }

    private fun shrinkRow(y: Int, t: Taps, dw: Int, into: FloatArray) {
        val base = y * width
        for (x in 0 until dw) {
            var r = 0f; var g = 0f; var b = 0f
            val s = t.start[x]; val o = x * t.max
            for (k in 0 until t.count[x]) {
                val p = argb[base + s + k]; val w = t.weight[o + k]
                r += (p shr 16 and 255) * w; g += (p shr 8 and 255) * w; b += (p and 255) * w
            }
            into[x * 3] = r; into[x * 3 + 1] = g; into[x * 3 + 2] = b
        }
    }

    /** Triangle filter weights, the same idea as Pillow's BILINEAR resize. */
    private class Taps(n: Int, from: Float, len: Float, limit: Int) {
        val start = IntArray(n); val count = IntArray(n); val max: Int; val weight: FloatArray
        init {
            val scale = len / n; val support = maxOf(1f, scale)
            max = kotlin.math.ceil(support * 2).toInt() + 2
            weight = FloatArray(n * max)
            for (i in 0 until n) {
                val c = from + (i + 0.5f) * scale
                val lo = maxOf(0, kotlin.math.floor(c - support).toInt()).coerceAtMost(limit - 1)
                val hi = minOf(limit, kotlin.math.ceil(c + support).toInt()).coerceAtLeast(lo + 1)
                var k = 0; var sum = 0f
                for (p in lo until minOf(hi, lo + max)) {
                    val w = 1f - kotlin.math.abs((p + 0.5f - c) / support)
                    weight[i * max + k] = if (w > 0f) w else 0f
                    sum += weight[i * max + k]; k++
                }
                if (sum <= 0f) { weight[i * max] = 1f; sum = 1f }
                for (j in 0 until k) weight[i * max + j] /= sum
                start[i] = lo; count[i] = k
            }
        }
    }

    companion object {
        /**
         * Camera picture (YUV 4:2:0, full range, as Android cameras give it) to colours, turned on the way.
         * Done here and not by CameraX, because that needs a native library which :app leaves out.
         */
        fun fromYuv(
            y: ByteBuffer, yStride: Int, u: ByteBuffer, v: ByteBuffer, uvStride: Int, uvStep: Int,
            w: Int, h: Int, turn: Turn
        ): Picture {
            val out = IntArray(w * h)
            val yr = ByteArray(w); val uvLen = ((w + 1) / 2 - 1) * uvStep + 1
            val ur = ByteArray(uvLen); val vr = ByteArray(uvLen)
            val yb = y.duplicate(); val ub = u.duplicate(); val vb = v.duplicate()
            // Where the pixel (x, row) goes: start + x * step.
            for (row in 0 until h) {
                yb.position(row * yStride); yb.get(yr, 0, w)
                if (row and 1 == 0) {
                    ub.position(row / 2 * uvStride); ub.get(ur, 0, uvLen)
                    vb.position(row / 2 * uvStride); vb.get(vr, 0, uvLen)
                }
                var at: Int; val step: Int
                when (turn) {
                    Turn.NONE -> { at = row * w; step = 1 }
                    Turn.CW90 -> { at = h - 1 - row; step = h }
                    Turn.HALF -> { at = (h - 1 - row) * w + w - 1; step = -1 }
                    Turn.CW270 -> { at = (w - 1) * h + row; step = -h }
                }
                for (x in 0 until w) {
                    val l = (yr[x].toInt() and 255) shl 16
                    val c = (x shr 1) * uvStep
                    val cb = (ur[c].toInt() and 255) - 128; val cr = (vr[c].toInt() and 255) - 128
                    var r = (l + 91881 * cr + 32768) shr 16
                    var g = (l - 22554 * cb - 46802 * cr + 32768) shr 16
                    var b = (l + 116130 * cb + 32768) shr 16
                    if (r and -256 != 0) r = if (r < 0) 0 else 255
                    if (g and -256 != 0) g = if (g < 0) 0 else 255
                    if (b and -256 != 0) b = if (b < 0) 0 else 255
                    out[at] = (r shl 16) or (g shl 8) or b
                    at += step
                }
            }
            return if (turn == Turn.CW90 || turn == Turn.CW270) Picture(h, w, out) else Picture(w, h, out)
        }

        val ZERO = floatArrayOf(0f, 0f, 0f)
        val ONE = floatArrayOf(1f, 1f, 1f)
        val IMAGENET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val IMAGENET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
