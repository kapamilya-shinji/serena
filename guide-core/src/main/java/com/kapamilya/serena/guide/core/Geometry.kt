package com.kapamilya.serena.guide.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.tan

/** Where something is, seen from the way the user is facing. Never clock positions (project policy). */
enum class Direction { FRONT, FRONT_RIGHT, RIGHT, BEHIND_RIGHT, BEHIND, BEHIND_LEFT, LEFT, FRONT_LEFT;

    companion object {
        /** @param relativeDeg 0 = straight ahead, positive = to the right, any range. */
        fun of(relativeDeg: Float): Direction {
            val a = Angles.wrap(relativeDeg)
            val m = abs(a)
            return when {
                m <= 20f -> FRONT
                m <= 60f -> if (a > 0) FRONT_RIGHT else FRONT_LEFT
                m <= 120f -> if (a > 0) RIGHT else LEFT
                m <= 155f -> if (a > 0) BEHIND_RIGHT else BEHIND_LEFT
                else -> BEHIND
            }
        }
    }
}

/** The four sides the user can ask about. */
enum class Side(val centerDeg: Float) { FRONT(0f), RIGHT(90f), BEHIND(180f), LEFT(-90f);
    fun contains(relativeDeg: Float): Boolean = abs(Angles.wrap(relativeDeg - centerDeg)) <= 45f
}

object Angles {
    /** Brings an angle into -180..180. */
    fun wrap(deg: Float): Float {
        var a = deg % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }
    fun deg(rad: Double): Float = (rad * 180.0 / PI).toFloat()
    fun rad(deg: Float): Double = deg * PI / 180.0
}

enum class Facing { BACK, FRONT }

/**
 * How the phone is held: the 3x3 matrix from Android's rotation vector sensor (device axes to a level world,
 * z up). Only relative turning is used, so the compass is not needed.
 */
class Attitude(private val m: FloatArray) {
    init { require(m.size >= 9) }

    fun toWorld(x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        m[0] * x + m[1] * y + m[2] * z,
        m[3] * x + m[4] * y + m[5] * z,
        m[6] * x + m[7] * y + m[8] * z
    )

    /** The world's "up", in device axes. */
    val upX: Float get() = m[6]
    val upY: Float get() = m[7]

    /** Clockwise from the world's y axis, in degrees. */
    fun azimuth(x: Float, y: Float, z: Float): Float {
        val w = toWorld(x, y, z)
        return Angles.deg(atan2(w[0].toDouble(), w[1].toDouble()))
    }

    fun elevation(x: Float, y: Float, z: Float): Float {
        val w = toWorld(x, y, z)
        val n = sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2])
        return Angles.deg(asin((w[2] / n).coerceIn(-1f, 1f).toDouble()))
    }

    /** How far up or down the back camera looks, degrees. */
    val backCameraTilt: Float get() = elevation(0f, 0f, -1f)

    /**
     * The way the user is taken to be facing: where the back camera points. With the phone nearly flat the
     * camera points at the floor or the ceiling, so the top edge of the phone is used instead.
     */
    val heading: Float
        get() = if (abs(backCameraTilt) < 65f) azimuth(0f, 0f, -1f) else azimuth(0f, 1f, 0f)

    companion object {
        /** Phone upright, back camera facing [headingDeg], tilted up by [tiltDeg]. For tests and as a fallback. */
        fun upright(headingDeg: Float = 0f, tiltDeg: Float = 0f): Attitude {
            val h = Angles.rad(headingDeg); val t = Angles.rad(tiltDeg)
            val sh = kotlin.math.sin(h).toFloat(); val ch = kotlin.math.cos(h).toFloat()
            val st = kotlin.math.sin(t).toFloat(); val ct = kotlin.math.cos(t).toFloat()
            // Columns: world directions of device x (right), y (up) and z (towards the user).
            val fwd = floatArrayOf(sh * ct, ch * ct, st)
            val right = floatArrayOf(ch, -sh, 0f)
            val up = floatArrayOf(-sh * st, -ch * st, ct)
            return Attitude(floatArrayOf(
                right[0], up[0], -fwd[0],
                right[1], up[1], -fwd[1],
                right[2], up[2], -fwd[2]
            ))
        }
    }
}

/** The quarter turn that makes a picture upright, chosen from gravity, so the phone can be held any way round. */
enum class Turn(val clockwise: Int) { NONE(0), CW90(90), HALF(180), CW270(270);

    companion object {
        /** @param current keeps the last choice until the phone is clearly turned, to avoid flipping back and forth. */
        fun from(att: Attitude, facing: Facing, current: Turn = NONE): Turn {
            val right = if (facing == Facing.BACK) att.upX else -att.upX
            val up = att.upY
            if (abs(right) < 0.35f && abs(up) < 0.35f) return current
            val best = if (abs(up) >= abs(right)) (if (up >= 0) NONE else HALF) else (if (right > 0) CW270 else CW90)
            if (best == current) return best
            return if (abs(abs(up) - abs(right)) > 0.2f) best else current
        }
    }
}

/**
 * A camera picture after it was turned upright by [turn] from the phone's natural position.
 * @param focalPx focal length in pixels of this picture.
 */
class CameraView(val width: Int, val height: Int, val focalPx: Float, val facing: Facing, val turn: Turn = Turn.NONE) {

    /** Direction of the pixel in device axes. */
    fun ray(x: Float, y: Float): FloatArray {
        val r = (x - width / 2f) / focalPx
        val u = -(y - height / 2f) / focalPx
        // Undo the quarter turn: back to "right" and "up" of the natural picture.
        val nr: Float; val nu: Float
        when (turn) {
            Turn.NONE -> { nr = r; nu = u }
            Turn.CW90 -> { nr = -u; nu = r }
            Turn.HALF -> { nr = -r; nu = -u }
            Turn.CW270 -> { nr = u; nu = -r }
        }
        return if (facing == Facing.BACK) floatArrayOf(nr, nu, -1f) else floatArrayOf(-nr, nu, 1f)
    }

    fun azimuth(att: Attitude, x: Float, y: Float): Float { val v = ray(x, y); return att.azimuth(v[0], v[1], v[2]) }
    fun elevation(att: Attitude, x: Float, y: Float): Float { val v = ray(x, y); return att.elevation(v[0], v[1], v[2]) }

    val horizontalFovDeg: Float get() = 2f * Angles.deg(kotlin.math.atan(width / 2.0 / focalPx))
}

/** Rough closeness in words. Not a measurement: the words are deliberately coarse. */
enum class Nearness { AT_HAND, NEAR, SOME_WAY, FAR;
    companion object {
        fun ofMeters(m: Float): Nearness = when {
            m < 1.5f -> AT_HAND
            m < 4f -> NEAR
            m < 9f -> SOME_WAY
            else -> FAR
        }
    }
}

object RoughDistance {
    /** Height of a phone held in front of the chest; only used for the rough words. */
    const val HOLD_HEIGHT_M = 1.25f
    private const val CUT = 0.012f

    /**
     * A rough guess in metres from where the thing meets the floor and from its usual size, or null when there
     * is nothing to go by. When the two disagree the nearer one is taken. Never spoken as a number.
     */
    fun estimate(
        thing: Thing, view: CameraView, att: Attitude,
        left: Float, top: Float, right: Float, bottom: Float
    ): Float? {
        val cx = (left + right) / 2f
        val eTop = view.elevation(att, cx, top)
        val eBottom = view.elevation(att, cx, bottom)
        var best: Float? = null
        if (thing.onGround && eBottom < -4f) {
            best = (HOLD_HEIGHT_M / tan(Angles.rad(-eBottom.coerceIn(-89f, -4f)))).toFloat()
        }
        val h = thing.heightM
        val seen = eTop - eBottom
        val topCut = top <= view.height * CUT
        val bottomCut = bottom >= view.height * (1 - CUT)
        if (h != null && seen > 0.5f && !(topCut && bottomCut && best != null)) {
            val bySize = (h / (2.0 * tan(Angles.rad(seen / 2f)))).toFloat()
            best = if (best == null) bySize else minOf(best, bySize)
        }
        return best
    }
}
