package com.kapamilya.serena.guide.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class DirectionsTest {
    // A portrait picture from the wide lens: about 62 degrees across.
    private val back = CameraView(960, 1280, 800f, Facing.BACK)
    private val front = CameraView(480, 640, 480f, Facing.FRONT)

    private fun near(want: Float, got: Float, tol: Float = 1f) = assertTrue("want $want got $got", abs(Angles.wrap(want - got)) <= tol)

    @Test fun headingFollowsThePhone() {
        for (h in listOf(0f, 45f, 90f, 179f, -120f)) for (t in listOf(-40f, 0f, 30f)) {
            val a = Attitude.upright(h, t)
            near(h, a.heading); near(t, a.backCameraTilt)
        }
    }

    @Test fun phoneFlatOnTheHandUsesItsTopEdge() = near(30f, Attitude.upright(30f, -85f).heading, 2f)

    @Test fun rightInThePictureIsRightOfTheUser() {
        val a = Attitude.upright(100f)
        near(100f, back.azimuth(a, 480f, 640f))
        assertTrue(Angles.wrap(back.azimuth(a, 900f, 640f) - 100f) in 20f..35f)
        assertTrue(Angles.wrap(back.azimuth(a, 60f, 640f) - 100f) in -35f..-20f)
        assertTrue(back.elevation(a, 480f, 1200f) < -20f)
    }

    @Test fun selfieCameraLooksBehindAndIsMirroredRight() {
        val a = Attitude.upright(0f)
        near(180f, front.azimuth(a, 240f, 320f))
        // Facing backwards, the right half of its picture is on the user's left behind.
        assertEquals(Direction.BEHIND_LEFT, Direction.of(front.azimuth(a, 470f, 320f)))
        assertEquals(Direction.BEHIND_RIGHT, Direction.of(front.azimuth(a, 10f, 320f)))
    }

    /** Whatever way round the phone is held, a point in the upright picture must land in the same world direction. */
    @Test fun directionsSurviveTurningThePhone() {
        // Phone turned so that its right edge is up, back camera still level towards 0 degrees.
        // Device x = world up, device y = world left, device z = world back.
        val rightEdgeUp = Attitude(floatArrayOf(0f, -1f, 0f, 0f, 0f, -1f, 1f, 0f, 0f))
        assertEquals(Turn.CW270, Turn.from(rightEdgeUp, Facing.BACK))
        val v = CameraView(1280, 960, 800f, Facing.BACK, Turn.CW270)
        near(0f, v.azimuth(rightEdgeUp, 640f, 480f))
        assertTrue("right stays right", v.azimuth(rightEdgeUp, 1200f, 480f) > 20f)
        assertTrue("down stays down", v.elevation(rightEdgeUp, 640f, 900f) < -20f)
        assertEquals(Turn.CW90, Turn.from(rightEdgeUp, Facing.FRONT))
        val f = CameraView(640, 480, 480f, Facing.FRONT, Turn.CW90)
        near(180f, f.azimuth(rightEdgeUp, 320f, 240f))
        assertTrue("selfie: right half is the user's left", Direction.of(f.azimuth(rightEdgeUp, 630f, 240f)) == Direction.BEHIND_LEFT)
        assertTrue(f.elevation(rightEdgeUp, 320f, 470f) < -15f)
        assertEquals(Turn.NONE, Turn.from(Attitude.upright(), Facing.BACK))
    }

    @Test fun turningAPictureMovesItsPixelsRight() {
        val p = Picture(3, 2, intArrayOf(1, 2, 3, 4, 5, 6))
        assertArrayEquals(intArrayOf(4, 1, 5, 2, 6, 3), p.rotated(Turn.CW90).argb)
        assertArrayEquals(intArrayOf(3, 6, 2, 5, 1, 4), p.rotated(Turn.CW270).argb)
        assertArrayEquals(intArrayOf(6, 5, 4, 3, 2, 1), p.rotated(Turn.HALF).argb)
        assertEquals(2, p.rotated(Turn.CW90).width)
    }

    @Test fun cameraPictureColoursAndTurns() {
        // 4x2: left half red, right half blue; rows padded to 6, chroma interleaved (step 2) like most phones.
        val y = java.nio.ByteBuffer.wrap(byteArrayOf(76, 76, 29, 29, 0, 0, 76, 76, 29, 29, 0, 0))
        val uv = byteArrayOf(85, -1, -1, 107)
        val u = java.nio.ByteBuffer.wrap(uv); val v = (java.nio.ByteBuffer.wrap(uv).position(1) as java.nio.ByteBuffer).slice()
        val p = Picture.fromYuv(y, 6, u, v, 4, 2, 4, 2, Turn.NONE)
        fun near(c: Int, r: Int, g: Int, b: Int) = abs((c shr 16 and 255) - r) < 6 && abs((c shr 8 and 255) - g) < 6 && abs((c and 255) - b) < 6
        assertTrue(near(p.argb[0], 255, 0, 0) && near(p.argb[1], 255, 0, 0) && near(p.argb[7], 0, 0, 255))
        for (t in Turn.values()) assertArrayEquals(p.rotated(t).argb, Picture.fromYuv(y, 6, u, v, 4, 2, 4, 2, t).argb)
    }

    @Test fun directionWords() {
        assertEquals(Direction.FRONT, Direction.of(10f)); assertEquals(Direction.FRONT_LEFT, Direction.of(-30f))
        assertEquals(Direction.RIGHT, Direction.of(90f)); assertEquals(Direction.BEHIND, Direction.of(-179f))
        assertEquals(Direction.BEHIND, Direction.of(541f)); assertEquals(Direction.LEFT, Direction.of(-100f))
        for (d in -180..180) assertTrue("every direction has a side", Side.values().any { it.contains(d.toFloat()) })
    }

    @Test fun roughDistanceFromTheFloorAndFromSize() {
        val a = Attitude.upright()
        // Feet 14 degrees below the horizon seen from 1.25 m: about 5 m away.
        val y = 640f + 800f * kotlin.math.tan(Math.toRadians(14.0)).toFloat()
        val d = RoughDistance.estimate(Thing.CHAIR, back, a, 400f, y - 145f, 500f, y)!!
        assertTrue("$d", d in 4f..6f)
        assertEquals(Nearness.SOME_WAY, Nearness.ofMeters(d + 1))
        // A person who fills the picture is at hand even though their feet are out of view.
        val p = RoughDistance.estimate(Thing.PERSON, back, a, 100f, 100f, 800f, 1280f)!!
        assertEquals(Nearness.AT_HAND, Nearness.ofMeters(p))
        // Nothing to go by: no guess.
        assertNull(RoughDistance.estimate(Thing.WINDOW, back, a, 100f, 100f, 300f, 300f))
    }
}
