package com.kapamilya.serena.guide.core

import org.junit.Assert.*
import org.junit.Test

class NarratorTest {
    private var id = 0L
    private fun s(t: Thing, rel: Float = 0f, near: Nearness? = Nearness.NEAR, c: Collision = Collision.NONE, id: Long = ++this.id, text: String? = null, half: Float = 5f) =
        Sighting(id, t, Direction.of(rel), rel, half, near, null, 0.9f, c, true, 0, 0, text)

    private fun Announcement?.things() = (this as Announcement.Things).groups.map { it.first.thing }

    @Test fun saysAThingOnce() {
        val n = Narrator(ReadingLevel.ALL); val chair = s(Thing.CHAIR)
        assertEquals(listOf(Thing.CHAIR), n.next(0, listOf(chair)).things())
        for (t in 1..60) assertNull(n.next(t * 1000L, listOf(chair)))
    }

    @Test fun saysItAgainWhenItGetsCloser() {
        val n = Narrator(ReadingLevel.ALL)
        n.next(0, listOf(s(Thing.BENCH, near = Nearness.FAR, id = 7)))
        assertNull(n.next(1_000, listOf(s(Thing.BENCH, near = Nearness.FAR, id = 7))))
        assertNotNull(n.next(4_000, listOf(s(Thing.BENCH, near = Nearness.NEAR, id = 7))))
    }

    @Test fun dangerComesFirstAndCutsIn() {
        val n = Narrator(ReadingLevel.ALL)
        val a = n.next(0, listOf(s(Thing.TREE), s(Thing.CAR, c = Collision.COMING_CLOSER)))!!
        assertTrue(a.urgent); assertEquals(listOf(Thing.CAR), a.things())
    }

    @Test fun levels() {
        val all = listOf(s(Thing.PERSON, 40f), s(Thing.CHAIR, -40f), s(Thing.CLOCK), s(Thing.CAR, 50f, Nearness.FAR), s(Thing.TEXT, text = "出口"))
        fun heard(l: ReadingLevel): Set<Thing> { val n = Narrator(l); val o = HashSet<Thing>(); for (t in 0..9) (n.next(t * 100L, all) as? Announcement.Things)?.groups?.forEach { o += it.first.thing }; return o }
        assertEquals(setOf(Thing.PERSON), heard(ReadingLevel.PEOPLE))
        assertEquals(setOf(Thing.PERSON), heard(ReadingLevel.PEOPLE_AND_BACKGROUND))
        assertEquals(setOf(Thing.PERSON, Thing.CHAIR), heard(ReadingLevel.IMPORTANT))
        assertEquals(setOf(Thing.PERSON, Thing.CHAIR, Thing.CLOCK, Thing.CAR, Thing.TEXT), heard(ReadingLevel.ALL))
    }

    @Test fun backgroundIsOneLineAndNotRepeated() {
        val n = Narrator(ReadingLevel.PEOPLE_AND_BACKGROUND); val l = listOf(s(Thing.TABLE, half = 20f), s(Thing.WALL, half = 30f))
        assertEquals(Announcement.Background(listOf(Thing.WALL, Thing.TABLE)), n.next(0, l))
        assertNull(n.next(60_000, l))
    }

    @Test fun sameThingsAreCounted() {
        val n = Narrator(ReadingLevel.ALL)
        val a = n.next(0, listOf(s(Thing.PERSON), s(Thing.PERSON, 5f), s(Thing.PERSON, -5f))) as Announcement.Things
        assertEquals(3, a.groups.single().count)
    }

    @Test fun rememberedThingsAreNotAnnouncedByThemselves() {
        val old = s(Thing.CAR).copy(inView = false)
        assertNull(Narrator(ReadingLevel.ALL).next(0, listOf(old)))
    }

    @Test fun sameWritingFromAnotherTrackIsNotRepeated() {
        val n = Narrator(ReadingLevel.ALL)
        assertNotNull(n.next(0, listOf(s(Thing.TEXT, text = "大垣駅 北口"))))
        assertNull(n.next(5_000, listOf(s(Thing.TEXT, text = "大垣駅北口"))))
    }

    @Test fun stepsAreCounted() {
        val c = StepCounter()
        // 20 s of walking at 2 steps a second, then standing.
        for (i in 0 until 1000) c.add(i * 20L, 0f, 9.81f + 3f * kotlin.math.sin(2 * Math.PI * 2.0 * i * 0.02).toFloat(), 0f)
        val walked = c.steps
        assertTrue("$walked", walked in 34..42)
        for (i in 1000 until 1500) c.add(i * 20L, 0.05f, 9.8f, 0.05f)
        assertTrue(c.steps - walked <= 1)
    }

    @Test fun hotPhoneLooksLess() {
        val cool = Pace.of(Heat.COOL, ReadingLevel.ALL); val hot = Pace.of(Heat.HOT, ReadingLevel.ALL)
        assertTrue(hot.detectorMs > cool.detectorMs); assertTrue(hot.sceneMs > 1_000_000)
        assertTrue(Pace.of(Heat.COOL, ReadingLevel.IMPORTANT).readerMs > 1_000_000)
    }
}
