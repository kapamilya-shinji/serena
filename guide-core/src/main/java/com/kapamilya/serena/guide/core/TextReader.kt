package com.kapamilya.serena.guide.core

import ai.onnxruntime.OnnxTensor
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A line of writing: a turned rectangle in picture pixels. */
data class TextLine(
    val text: String, val confidence: Float,
    val cx: Float, val cy: Float, val w: Float, val h: Float, val angle: Float
) {
    val left: Float get() = cx - (abs(cos(angle)) * w + abs(sin(angle)) * h) / 2
    val right: Float get() = cx + (abs(cos(angle)) * w + abs(sin(angle)) * h) / 2
    val top: Float get() = cy - (abs(sin(angle)) * w + abs(cos(angle)) * h) / 2
    val bottom: Float get() = cy + (abs(sin(angle)) * w + abs(cos(angle)) * h) / 2
}

/** Finds and reads writing (PP-OCRv6: Japanese, Chinese and Latin letters in one model). */
class TextReader(findPath: String, readPath: String, private val letters: List<String>, threads: Int = 2) : Closeable {
    private class M(p: String, t: Int) : OnnxModel(p, t) {
        val name: String = session.inputNames.first()
        fun <R> run(buf: FloatBuffer, shape: LongArray, use: (OnnxTensor) -> R): R =
            OnnxTensor.createTensor(env, buf, shape).use { t -> session.run(mapOf(name to t)).use { r -> use(r[0] as OnnxTensor) } }
    }

    private val finder = M(findPath, threads)
    private val reader = M(readPath, threads)
    private var findBuf: FloatBuffer = floats(3 * 960 * 960)
    private val readBuf: FloatBuffer = floats(3 * 48 * MAX_W)

    /**
     * @param longSide the picture is shrunk to this before looking for writing (reading itself uses the full picture).
     * @param minHeightPx smaller writing is skipped, it would only be guessed.
     */
    @Synchronized
    fun read(p: Picture, longSide: Int = 960, minScore: Float = 0.72f, maxLines: Int = 12, minHeightPx: Float = 11f): List<TextLine> {
        val s = min(1f, longSide / max(p.width, p.height).toFloat())
        val w = max(32, ((p.width * s) / 32).roundToInt() * 32); val h = max(32, ((p.height * s) / 32).roundToInt() * 32)
        if (findBuf.capacity() < 3 * w * h) findBuf = floats(3 * w * h)
        p.toPlanar(findBuf, w, h, w, h, mean = Picture.IMAGENET_MEAN, std = Picture.IMAGENET_STD, bgr = true)
        findBuf.position(0); findBuf.limit(3 * w * h)
        val boxes = finder.run(findBuf, longArrayOf(1, 3, h.toLong(), w.toLong())) { boxes(it.floatBuffer, w, h) }
        findBuf.clear()
        val fx = p.width / w.toFloat(); val fy = p.height / h.toFloat()
        val f = (fx + fy) / 2
        return boxes.map { TextLine("", 0f, it.cx * fx, it.cy * fy, it.w * f, it.h * f, it.angle) }
            .filter { min(it.w, it.h) >= minHeightPx }
            .sortedByDescending { it.w * it.h }.take(maxLines)
            .mapNotNull { readLine(p, it, minScore) }
    }

    /** Reads one marked rectangle. */
    @Synchronized
    fun readLine(p: Picture, b: TextLine, minScore: Float): TextLine? {
        // Tall narrow box: Japanese written downwards. Turn it a quarter, as the model was trained.
        val tall = b.h > b.w * 1.5f
        val along = if (tall) b.h else b.w; val across = if (tall) b.w else b.h
        if (across < 2f || along < 2f) return null
        val width = (48f * along / across).roundToInt().coerceIn(16, MAX_W)
        val ca = cos(b.angle); val sa = sin(b.angle)
        // Unit vectors in the picture for the reading direction and for "down" of the letters' row.
        val rx = if (tall) -sa else ca; val ry = if (tall) ca else sa
        val dx = if (tall) -ca else -sa; val dy = if (tall) -sa else ca
        val stepA = along / width; val stepD = across / 48f
        val sub = if (max(stepA, stepD) > 1.6f) 2 else 1
        val plane = 48 * width
        for (y in 0 until 48) for (x in 0 until width) {
            var r = 0f; var g = 0f; var bl = 0f
            for (j in 0 until sub) for (i in 0 until sub) {
                val a = ((x + (i + 0.5f) / sub) / width - 0.5f) * along
                val d = ((y + (j + 0.5f) / sub) / 48f - 0.5f) * across
                val px = (b.cx + rx * a + dx * d - 0.5f).coerceIn(0f, p.width - 1.001f)
                val py = (b.cy + ry * a + dy * d - 0.5f).coerceIn(0f, p.height - 1.001f)
                val ix = px.toInt(); val iy = py.toInt(); val u = px - ix; val v = py - iy
                val i0 = iy * p.width + ix
                val c00 = p.argb[i0]; val c01 = p.argb[min(i0 + 1, p.argb.size - 1)]
                val c10 = p.argb[min(i0 + p.width, p.argb.size - 1)]; val c11 = p.argb[min(i0 + p.width + 1, p.argb.size - 1)]
                val w00 = (1 - u) * (1 - v); val w01 = u * (1 - v); val w10 = (1 - u) * v; val w11 = u * v
                r += (c00 shr 16 and 255) * w00 + (c01 shr 16 and 255) * w01 + (c10 shr 16 and 255) * w10 + (c11 shr 16 and 255) * w11
                g += (c00 shr 8 and 255) * w00 + (c01 shr 8 and 255) * w01 + (c10 shr 8 and 255) * w10 + (c11 shr 8 and 255) * w11
                bl += (c00 and 255) * w00 + (c01 and 255) * w01 + (c10 and 255) * w10 + (c11 and 255) * w11
            }
            val k = 1f / (sub * sub * 127.5f)
            readBuf.put(y * width + x, bl * k - 1f)
            readBuf.put(plane + y * width + x, g * k - 1f)
            readBuf.put(2 * plane + y * width + x, r * k - 1f)
        }
        readBuf.position(0); readBuf.limit(3 * plane)
        val (text, score) = reader.run(readBuf, longArrayOf(1, 3, 48, width.toLong())) { t ->
            decode(t.floatBuffer, t.info.shape[1].toInt(), t.info.shape[2].toInt())
        }
        readBuf.clear()
        val clean = text.trim()
        if (score < minScore || clean.none { it.isLetterOrDigit() }) return null
        return b.copy(text = clean, confidence = score)
    }

    /** Best letter per step, repeats and blanks removed (CTC). */
    private fun decode(f: FloatBuffer, steps: Int, classes: Int): Pair<String, Float> {
        val sb = StringBuilder(); var last = 0; var sum = 0f; var n = 0
        val row = FloatArray(classes)
        for (t in 0 until steps) {
            f.position(t * classes); f.get(row, 0, classes)
            var best = 0; var bs = row[0]
            for (c in 1 until classes) if (row[c] > bs) { bs = row[c]; best = c }
            if (best != 0 && best != last) {
                sb.append(if (best - 1 < letters.size) letters[best - 1] else " ")
                sum += bs; n++
            }
            last = best
        }
        return sb.toString() to (if (n == 0) 0f else sum / n)
    }

    override fun close() { finder.close(); reader.close() }

    companion object {
        private const val MAX_W = 1280

        /** The letters file: one per line, in the model's order. */
        fun letters(file: File): List<String> = file.readText(Charsets.UTF_8).removeSuffix("\n").split("\n")

        /** Turns the "is this writing" map into turned rectangles. */
        internal fun boxes(map: FloatBuffer, w: Int, h: Int): List<TextLine> {
            val v = FloatArray(w * h); map.position(0); map.get(v)
            val seen = BooleanArray(w * h); val stack = IntArray(w * h)
            val out = ArrayList<TextLine>()
            for (s0 in 0 until w * h) {
                if (seen[s0] || v[s0] <= 0.2f) continue
                var n = 0; stack[n++] = s0; seen[s0] = true
                var sum = 0.0; var count = 0
                val edge = ArrayList<Int>()
                while (n > 0) {
                    val i = stack[--n]; sum += v[i]; count++
                    val x = i % w; val y = i / w
                    var border = false
                    for (dy in -1..1) for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx; val ny = y + dy
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) { border = true; continue }
                        val j = ny * w + nx
                        if (v[j] <= 0.2f) { border = true; continue }
                        if (!seen[j]) { seen[j] = true; stack[n++] = j }
                    }
                    if (border) edge.add(i)
                }
                if (count < 12 || sum / count < 0.45) continue
                rect(edge, w)?.let { r ->
                    // Grow it: the map marks only the core of the letters.
                    val grow = r.w * r.h * 1.4f / (2 * (r.w + r.h))
                    out.add(r.copy(w = r.w + 2 * grow, h = r.h + 2 * grow, confidence = (sum / count).toFloat()))
                }
            }
            return out
        }

        /** Smallest rectangle around the points, any angle, with the long direction closest to level kept as width. */
        private fun rect(edge: List<Int>, w: Int): TextLine? {
            val hull = hull(edge.map { floatArrayOf((it % w).toFloat(), (it / w).toFloat()) })
            if (hull.size < 3) return null
            var best: TextLine? = null; var area = Float.MAX_VALUE
            for (i in hull.indices) {
                val a = hull[i]; val b = hull[(i + 1) % hull.size]
                val len = hypot(b[0] - a[0], b[1] - a[1]); if (len < 1e-3f) continue
                val ux = (b[0] - a[0]) / len; val uy = (b[1] - a[1]) / len
                var u0 = Float.MAX_VALUE; var u1 = -Float.MAX_VALUE; var v0 = Float.MAX_VALUE; var v1 = -Float.MAX_VALUE
                for (p in hull) {
                    val u = p[0] * ux + p[1] * uy; val t = -p[0] * uy + p[1] * ux
                    u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, t); v1 = max(v1, t)
                }
                val ww = u1 - u0 + 1; val hh = v1 - v0 + 1
                if (ww * hh < area) {
                    area = ww * hh
                    val mu = (u0 + u1) / 2; val mv = (v0 + v1) / 2
                    var ang = atan2(uy, ux); var rw = ww; var rh = hh
                    // Bring the angle into -45..45 degrees, swapping the sides as needed.
                    while (ang > Math.PI / 4) { ang -= (Math.PI / 2).toFloat(); val t = rw; rw = rh; rh = t }
                    while (ang < -Math.PI / 4) { ang += (Math.PI / 2).toFloat(); val t = rw; rw = rh; rh = t }
                    best = TextLine("", 0f, mu * ux - mv * uy + 0.5f, mu * uy + mv * ux + 0.5f, rw, rh, ang)
                }
            }
            return best
        }

        private fun hull(p: List<FloatArray>): List<FloatArray> {
            val s = p.sortedWith(compareBy({ it[0] }, { it[1] }))
            if (s.size < 3) return s
            fun cross(o: FloatArray, a: FloatArray, b: FloatArray) = (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
            val l = ArrayList<FloatArray>()
            for (q in s) { while (l.size >= 2 && cross(l[l.size - 2], l[l.size - 1], q) <= 0) l.removeAt(l.size - 1); l.add(q) }
            val lower = l.size + 1
            for (i in s.size - 2 downTo 0) {
                val q = s[i]
                while (l.size >= lower && cross(l[l.size - 2], l[l.size - 1], q) <= 0) l.removeAt(l.size - 1); l.add(q)
            }
            l.removeAt(l.size - 1)
            return l
        }
    }
}
