package com.kapamilya.serena.guide.core

import org.junit.Assert.*
import org.junit.Test

class SurroundingsTest {
    private fun obs(t: Thing, az: Float, conf: Float = 0.9f, m: Float? = 3f, h: Float = 10f, half: Float = 4f, text: String? = null) =
        Observation(t, az, half, h, conf, m, null, text)
    private fun look(ms: Long, heading: Float, vararg o: Observation, steps: Int = 0, eye: Eye = Eye.DETECTOR) =
        Look(eye, Facing.BACK, ms, steps, listOf(SeenArc(heading, 30f)), o.toList())

    @Test fun remembersBehindAfterTurningRound() {
        val s = Surroundings()
        s.add(look(0, 0f, obs(Thing.CHAIR, 5f)))
        val now = s.list(500, 0f, 0).single()
        assertEquals(Direction.FRONT, now.direction); assertTrue(now.inView)
        val later = s.list(5_000, 180f, 0).single()
        assertEquals(Direction.BEHIND, later.direction)
        assertFalse(later.inView); assertEquals(5_000, later.ageMs)
        assertEquals(Collision.NONE, later.collision)
        assertEquals(SideView.SEEN_BEFORE, s.view(Side.BEHIND, 5_000, 180f, 0))
    }

    @Test fun unseenSidesAreUnseen() {
        val s = Surroundings()
        assertEquals(SideView.NOT_SEEN, s.view(Side.FRONT, 0, 0f, 0))
        s.add(look(0, 0f))
        assertEquals(SideView.SEEN_NOW, s.view(Side.FRONT, 100, 0f, 0))
        assertEquals(SideView.NOT_SEEN, s.view(Side.RIGHT, 100, 0f, 0))
        assertEquals(SideView.NOT_SEEN, s.view(Side.BEHIND, 100, 0f, 0))
    }

    @Test fun forgetsWithTimeAndSteps() {
        val s = Surroundings()
        s.add(look(0, 0f, obs(Thing.CHAIR, 0f), obs(Thing.PERSON, 10f)))
        assertEquals(1, s.list(8_000, 90f, 0).size) // people do not stay where they were
        assertEquals(0, s.list(8_000, 90f, 12).size) // after walking on, the direction would be wrong
        s.add(look(10_000, 0f, obs(Thing.CHAIR, 0f), steps = 12))
        assertEquals(0, s.list(75_000, 90f, 12).size)
        assertEquals(SideView.NOT_SEEN, s.view(Side.LEFT, 75_000, 90f, 12))
    }

    @Test fun oneUnsureFrameIsNotReported() {
        val s = Surroundings()
        s.add(look(0, 0f, obs(Thing.DOOR, 0f, conf = 0.5f)))
        assertTrue(s.list(10, 0f, 0).isEmpty())
        s.add(look(200, 0f, obs(Thing.DOOR, 1f, conf = 0.5f)))
        s.add(look(400, 0f, obs(Thing.DOOR, 0f, conf = 0.5f)))
        assertEquals(1, s.list(410, 0f, 0).size)
    }

    @Test fun goneWhenLookedAtAndNotThere() {
        val s = Surroundings()
        s.add(look(0, 0f, obs(Thing.CHAIR, 0f)))
        for (i in 1..5) s.add(look(i * 200L, 0f))
        assertTrue(s.list(1_100, 0f, 0).isEmpty())
    }

    @Test fun keepsOneTrackWhileThePhoneTurns() {
        val s = Surroundings(); val ids = HashSet<Long>()
        for (i in 0..10) { s.add(look(i * 200L, i * 5f, obs(Thing.BENCH, 20f))); ids += s.list(i * 200L, i * 5f, 0).map { it.id } }
        assertEquals(1, ids.size)
        assertTrue(s.list(2_000, 50f, 0).single().relativeDeg < -25f)
    }

    @Test fun noticesSomethingComingCloser() {
        // From 12 m at 4 m/s: picture size grows like 1/distance.
        val grow = (0..7).map { i -> (i * 200L) to 90f / (12f - 4f * i * 0.2f) }
        val tau = Surroundings.secondsToReach(grow)!!
        assertTrue("$tau", tau in 1.2f..3f)
        assertNull(Surroundings.secondsToReach((0..7).map { it * 200L to 10f + (it % 2) * 0.8f }))
        assertNull("going away", Surroundings.secondsToReach(grow.map { it.first to 100f / it.second }))
        val s = Surroundings()
        grow.forEach { (t, h) -> s.add(look(t, 0f, obs(Thing.CAR, 3f, m = 9f, h = h))) }
        assertEquals(Collision.COMING_CLOSER, s.list(1_400, 0f, 0).single().collision)
    }

    @Test fun inTheWayOnlyWhenAheadAndClose() {
        fun c(az: Float, m: Float?, t: Thing = Thing.CHAIR): Collision {
            val s = Surroundings(); s.add(look(0, 0f, obs(t, az, m = m))); return s.list(10, 0f, 0).single().collision
        }
        assertEquals(Collision.IN_THE_WAY, c(0f, 1.5f))
        assertEquals(Collision.NONE, c(0f, 6f))
        assertEquals(Collision.NONE, c(28f, 2.4f))
        assertEquals("unknown distance is not turned into a warning", Collision.NONE, c(0f, null))
        assertEquals(Collision.NONE, c(0f, 1f, Thing.TEXT))
    }

    @Test fun sameWritingIsRecognisedAgain() {
        assertTrue(Surroundings.similar("大垣駅 北口", "大垣駅北ロ"))
        assertFalse(Surroundings.similar("北口", "南口"))
        assertFalse(Surroundings.similar("営業中", "準備中"))
    }

    @Test fun userInTheSelfiePictureIsLeftOut() {
        val me = Found(Thing.PERSON, 0.9f, 100f, 80f, 380f, 640f)
        val other = Found(Thing.PERSON, 0.8f, 400f, 200f, 460f, 420f)
        val (rest, open) = Lookout.withoutUser(listOf(me, other), 480, 640)
        assertEquals(listOf(other), rest)
        assertEquals(listOf(0f to 100f, 380f to 480f), open)
        // Only the user in view: nothing behind counts as seen.
        assertTrue(Lookout.withoutUser(listOf(Found(Thing.PERSON, 0.9f, 10f, 0f, 470f, 640f)), 480, 640).second.isEmpty())
    }
}
