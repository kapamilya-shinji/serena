package com.kapamilya.serena.guide.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A box found in a picture, in pixels of that picture. */
data class Found(
    val thing: Thing, val confidence: Float,
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    /** For areas: where the nearest point of the floor contact is (x of it), else the middle. */
    val footX: Float = (left + right) / 2f,
    val text: String? = null
) {
    val area: Float get() = (right - left) * (bottom - top)
}

internal fun floats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

/** One model file opened with ONNX Runtime. All pictures stay on the phone. */
open class OnnxModel(path: String, threads: Int) : Closeable {
    protected val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    protected val session: OrtSession

    init {
        val o = OrtSession.SessionOptions()
        try {
            o.setIntraOpNumThreads(threads)
            o.setInterOpNumThreads(1)
            // Threads must not spin between pictures: that would heat the phone for nothing.
            o.addConfigEntry("session.intra_op.allow_spinning", "0")
            session = env.createSession(path, o)
        } finally { o.close() }
    }

    override fun close() { session.close() }
}

/** The fast detector (D-FINE nano): people, vehicles, furniture ... */
class ThingDetector(path: String, threads: Int = 2) : OnnxModel(path, threads) {
    private val size = 640
    private val input = floats(3 * size * size)
    private val name = session.inputNames.first()

    @Synchronized
    fun detect(p: Picture, floor: Float = 0.30f): List<Found> {
        p.toPlanar(input, size, size, size, size)
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, size.toLong(), size.toLong())).use { t ->
            session.run(mapOf(name to t)).use { r ->
                val scores = (r[0] as OnnxTensor); val boxes = (r[1] as OnnxTensor)
                val n = scores.info.shape[1].toInt(); val c = scores.info.shape[2].toInt()
                val s = scores.floatBuffer; val b = boxes.floatBuffer
                val out = ArrayList<Found>()
                for (i in 0 until n) {
                    var best = -1; var bs = floor
                    for (k in 0 until min(c, Thing.DETECTOR.size)) {
                        val v = s.get(i * c + k)
                        if (v > bs) { bs = v; best = k }
                    }
                    if (best < 0) continue
                    val thing = Thing.DETECTOR[best] ?: continue
                    if (bs < limit(thing)) continue
                    val cx = b.get(i * 4) * p.width; val cy = b.get(i * 4 + 1) * p.height
                    val w = b.get(i * 4 + 2) * p.width; val h = b.get(i * 4 + 3) * p.height
                    out.add(Found(thing, bs, max(0f, cx - w / 2), max(0f, cy - h / 2),
                        min(p.width.toFloat(), cx + w / 2), min(p.height.toFloat(), cy + h / 2)))
                }
                return dropOverlaps(out)
            }
        }
    }

    companion object {
        /** Lowest score that is reported, per kind; set from the measurements in docs/serena-guide.md. */
        fun limit(t: Thing): Float = when (t) {
            Thing.PERSON, Thing.CAR, Thing.BUS, Thing.TRUCK, Thing.TRAIN, Thing.MOTORCYCLE, Thing.BICYCLE -> 0.40f
            else -> 0.45f
        }

        fun dropOverlaps(l: List<Found>, iou: Float = 0.6f): List<Found> {
            val kept = ArrayList<Found>()
            for (f in l.sortedByDescending { it.confidence }) {
                if (kept.none { overlap(it, f) > iou && (it.thing == f.thing || overlap(it, f) > 0.85f) }) kept.add(f)
            }
            return kept
        }

        fun overlap(a: Found, b: Found): Float {
            val w = min(a.right, b.right) - max(a.left, b.left); val h = min(a.bottom, b.bottom) - max(a.top, b.top)
            if (w <= 0 || h <= 0) return 0f
            val i = w * h
            return i / (a.area + b.area - i)
        }
    }
}

/**
 * The slower scene model (EoMT small, COCO panoptic): paints the whole picture into stairs, doors, walls, road,
 * pavement and so on. Used every few seconds.
 */
class SceneReader(path: String, threads: Int = 2) : OnnxModel(path, threads) {
    private val shape = (session.inputInfo.values.first().info as ai.onnxruntime.TensorInfo).shape
    private val h = shape[2].toInt()
    private val w = shape[3].toInt()
    private val input = floats(3 * w * h)
    private val name = session.inputNames.first()

    @Synchronized
    fun read(p: Picture): List<Found> {
        val scale = min(w / p.width.toFloat(), h / p.height.toFloat())
        val dw = (p.width * scale).roundToInt().coerceIn(1, w); val dh = (p.height * scale).roundToInt().coerceIn(1, h)
        if (dw != w || dh != h) { input.position(0); for (i in 0 until 3 * w * h) input.put(i, 0f) }
        p.toPlanar(input, w, h, dw, dh, mean = Picture.IMAGENET_MEAN, std = Picture.IMAGENET_STD)
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            session.run(mapOf(name to t)).use { r ->
                val probs = r[0] as OnnxTensor; val masks = r[1] as OnnxTensor
                val ms = masks.info.shape
                return regions(probs.floatBuffer, probs.info.shape[1].toInt(), probs.info.shape[2].toInt(),
                    masks.floatBuffer, ms[2].toInt(), ms[3].toInt(),
                    // The mask grid is a quarter of the input; only the part covered by the picture counts.
                    (dh / 4f).let { kotlin.math.ceil(it).toInt() }, (dw / 4f).let { kotlin.math.ceil(it).toInt() },
                    p.width.toFloat(), p.height.toFloat())
            }
        }
    }

    companion object {
        private const val KEEP = 0.5f
        /** Missing these is worse than naming them once too often; the limits come from docs/serena-guide.md. */
        private val EAGER: List<Pair<Int, Float>> = Thing.SCENE.indices.mapNotNull { c ->
            when (Thing.SCENE[c]) { Thing.STAIRS, Thing.PLATFORM -> c to 0.10f; Thing.DOOR -> c to 0.20f; else -> null }
        }
        /** Kinds the model mixes up a lot need a higher score. */
        private val STRICT = setOf(Thing.FENCE, Thing.WINDOW, Thing.LIGHT, Thing.MIRROR, Thing.CURTAIN, Thing.WALL, Thing.SHELF,
            Thing.CABINET, Thing.COUNTER, Thing.TENT, Thing.SNOW, Thing.SAND, Thing.GRAVEL, Thing.BRIDGE)

        internal fun regions(
            probs: FloatBuffer, queries: Int, classes: Int, masks: FloatBuffer, gh: Int, gw: Int,
            useH: Int, useW: Int, outW: Float, outH: Float
        ): List<Found> {
            val none = classes - 1
            val q = ArrayList<Int>(); val cls = ArrayList<Int>(); val sc = ArrayList<Float>()
            for (i in 0 until queries) {
                var best = 0; var bs = -1f
                for (c in 0 until classes) { val v = probs.get(i * classes + c); if (v > bs) { bs = v; best = c } }
                if (best != none && bs >= KEEP) { q.add(i); cls.add(best); sc.add(bs) }
            }
            val uh = min(useH, gh); val uw = min(useW, gw)
            // Each cell belongs to the surest region that covers it.
            val owner = ByteArray(uh * uw) { -1 }; val top = FloatArray(uh * uw)
            val covered = IntArray(q.size); val owned = IntArray(q.size)
            val row = FloatArray(gw)
            for (k in 0 until min(q.size, 120)) {
                for (y in 0 until uh) {
                    masks.position((q[k] * gh + y) * gw); masks.get(row, 0, gw)
                    for (x in 0 until uw) if (row[x] >= 0f) {
                        covered[k]++
                        val v = sc[k] / (1f + kotlin.math.exp(-row[x]))
                        if (v > top[y * uw + x]) { top[y * uw + x] = v; owner[y * uw + x] = k.toByte() }
                    }
                }
            }
            masks.position(0)
            for (o in owner) if (o >= 0) owned[o.toInt()]++
            val out = ArrayList<Found>()
            val cells = uh * uw
            fun outline(thing: Thing, score: Float, mine: (Int, Int) -> Boolean): Found? {
                // Trim stray cells: a column or row counts only with a few cells in it.
                val cols = IntArray(uw); val rows = IntArray(uh); val low = IntArray(uw) { -1 }
                for (y in 0 until uh) for (x in 0 until uw) if (mine(y, x)) { cols[x]++; rows[y]++; low[x] = y }
                val l = cols.indexOfFirst { it >= 2 }; val rr = cols.indexOfLast { it >= 2 }
                val t = rows.indexOfFirst { it >= 2 }; val b = rows.indexOfLast { it >= 2 }
                if (l < 0 || t < 0) return null
                // Nearest floor contact: the lowest edge, taken from the lowest tenth of the columns.
                val lows = (l..rr).filter { cols[it] >= 2 }.sortedByDescending { low[it] }
                val pick = lows.take(max(1, lows.size / 10))
                val footY = pick.map { low[it] }.average().toFloat(); val footX = pick.average().toFloat()
                val sx = outW / uw; val sy = outH / uh
                return Found(thing, score, l * sx, t * sy, (rr + 1) * sx, min(outH, max(footY, t + 1f).let { it + 1 } * sy), (footX + 0.5f) * sx)
            }
            for (k in 0 until min(q.size, 120)) {
                val thing = Thing.SCENE.getOrNull(cls[k]) ?: continue
                if (sc[k] < (if (thing in STRICT) 0.8f else KEEP)) continue
                if (owned[k] < cells * 0.006f || owned[k] < covered[k] * 0.6f) continue
                outline(thing, sc[k]) { y, x -> owner[y * uw + x].toInt() == k }?.let { out.add(it) }
            }
            // What must not be missed is also taken when the model is less sure, or thinks more of "nothing".
            for ((c, limit) in EAGER) for (i in 0 until queries) {
                val p = probs.get(i * classes + c)
                if (p < limit) continue
                val thing = Thing.SCENE[c] ?: continue
                val on = BooleanArray(uh * uw); var n = 0
                for (y in 0 until uh) {
                    masks.position((i * gh + y) * gw); masks.get(row, 0, gw)
                    for (x in 0 until uw) if (row[x] >= 0f) { on[y * uw + x] = true; n++ }
                }
                masks.position(0)
                if (n < cells * 0.006f) continue
                val f = outline(thing, p) { y, x -> on[y * uw + x] } ?: continue
                if (out.none { it.thing == thing && ThingDetector.overlap(it, f) > 0.3f }) out.add(f)
            }
            return out
        }
    }
}
