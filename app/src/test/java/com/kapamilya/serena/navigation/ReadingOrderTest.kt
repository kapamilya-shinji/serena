package com.kapamilya.serena.navigation

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/** 5.15.30: the reading order never throws and is the same every time, even with hundreds of items. */
class ReadingOrderTest {
    private fun b(l: Int, t: Int, r: Int, bt: Int) = ReadingOrder.Box(l, t, r, bt)

    @Test fun ordinaryScreen() {
        // A title bar with two icons, then two list rows with a button on the right of each.
        val boxes = listOf(b(900, 40, 1000, 140), b(0, 40, 600, 140), b(0, 200, 800, 320), b(850, 220, 1000, 300),
            b(0, 340, 800, 460), b(850, 360, 1000, 440))
        assertEquals(listOf(1, 0, 2, 3, 4, 5), ReadingOrder.sort(boxes))
    }

    @Test fun manyItemsNeverThrowAndAreStable() {
        val rnd = Random(7)
        repeat(500) {
            val n = 20 + rnd.nextInt(300)
            val boxes = List(n) { val l = rnd.nextInt(1000); val t = rnd.nextInt(3000); b(l, t, l + 20 + rnd.nextInt(400), t + 10 + rnd.nextInt(200)) }
            val first = ReadingOrder.sort(boxes)
            assertEquals(n, first.toSet().size)
            assertEquals(first, ReadingOrder.sort(boxes))
        }
    }
}
