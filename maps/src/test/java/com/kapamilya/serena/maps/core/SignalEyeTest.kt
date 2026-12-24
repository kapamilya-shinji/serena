package com.kapamilya.serena.maps.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalEyeTest {
    private val eye = SignalEye()
    private var now = 100_000L
    private val said = ArrayList<EyeSighting>()

    /** The app's rhythm: a look every 300 ms, everything that is news is spoken. */
    private fun see(ms: Long, map: List<MappedLight> = emptyList(), vararg lights: Triple<Long, Double, Double>) {
        val end = now + ms
        while (now < end) {
            now += 300
            eye.look(now, lights.map { SeenLight(it.first, it.second, it.third, now - 50) }, map)
            eye.news(now)?.let { said.add(it); eye.said(it, now) }
        }
    }

    private val ahead = Triple(1L, 5.0, 0.8)
    private val mapAhead = listOf(MappedLight(30.0, 0.0))

    @Test fun aGlimpseIsNotSaid() {
        see(600, emptyList(), ahead)
        see(3_000)
        assertTrue(said.isEmpty())
        assertNull(eye.current)
    }

    @Test fun theSamePictureCountsOnce() {
        repeat(20) { now += 300; eye.look(now, listOf(SeenLight(1, 0.0, 0.9, 100_000)), mapAhead) }
        assertNull(eye.current)
    }

    @Test fun withoutTheMapItIsOnlyMaybe() {
        see(6_000, emptyList(), ahead)
        assertEquals(1, said.size)
        assertFalse(said[0].sure)
        assertNull("the camera cannot measure", said[0].mapDistance)
        assertEquals(listOf(RelativeDirection.FRONT), said[0].directions)
    }

    @Test fun theMapConfirmsSooner() {
        see(1_200, mapAhead, Triple(1L, 5.0, 0.5))
        assertEquals(1, said.size)
        assertTrue(said[0].sure)
        assertEquals(30.0, said[0].mapDistance!!, 0.1)
    }

    @Test fun aWeakLightWithoutTheMapIsNeverSaid() {
        see(20_000, emptyList(), Triple(1L, 5.0, 0.48))
        assertTrue(said.isEmpty())
    }

    /** A hot phone looks only every 0.7 s; it must get slower, not silent. */
    @Test fun aSlowPhoneStillSpeaks() {
        repeat(12) { now += 700; eye.look(now, listOf(SeenLight(1, 0.0, 0.8, now - 300)), emptyList()); eye.news(now)?.let { said.add(it); eye.said(it, now) } }
        assertEquals(1, said.size)
    }

    @Test fun aMapLightSomewhereElseConfirmsNothing() {
        see(6_000, listOf(MappedLight(30.0, 120.0)), ahead)
        assertFalse(said.single().sure)
        see(6_000, listOf(MappedLight(200.0, 0.0)), Triple(2L, 100.0, 0.8))
        assertFalse(said.last().sure)
    }

    @Test fun withoutACompassOnlyNearLightsConfirm() {
        assertTrue(SignalEye.agrees(MappedLight(35.0, null), 10.0))
        assertFalse(SignalEye.agrees(MappedLight(60.0, null), 10.0))
        assertTrue("next to it the direction is worthless", SignalEye.agrees(MappedLight(8.0, 170.0), 0.0))
    }

    @Test fun saidOnceThenAgainWhenTheMapConfirms() {
        see(10_000, emptyList(), ahead)
        assertEquals(1, said.size)
        see(10_000, mapAhead, ahead)
        assertEquals(listOf(false, true), said.map { it.sure })
        // The map answer can come and go with the position; that is no news.
        see(6_000, emptyList(), ahead)
        assertEquals(2, said.size)
    }

    @Test fun aNewDirectionIsNewsAndLongGoneIsForgotten() {
        see(6_000, emptyList(), ahead)
        see(6_000, emptyList(), Triple(2L, -45.0, 0.8))
        assertEquals(listOf(RelativeDirection.FRONT, RelativeDirection.FRONT_LEFT), said.map { it.directions.first() })
        see(12_000)
        see(6_000, emptyList(), Triple(3L, -45.0, 0.8))
        assertEquals(3, said.size)
    }

    @Test fun mapLightsAreTurnedToTheUser() {
        val at = LatLng(35.17, 136.88)
        val east = Geo.offset(at, 90.0, 40.0)
        val l = SignalEye.fromMap(at, 45.0, listOf(east, Geo.offset(at, 0.0, 300.0)))
        assertEquals(1, l.size)
        assertEquals(45.0, l[0].relativeDeg!!, 1.0)
        assertNotNull(SignalEye.fromMap(at, null, listOf(east)).single().distance)
        assertNull(SignalEye.fromMap(at, null, listOf(east)).single().relativeDeg)
    }
}
