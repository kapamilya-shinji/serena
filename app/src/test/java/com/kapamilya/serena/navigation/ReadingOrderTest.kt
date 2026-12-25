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

    /** A home page: 5 rows of 4 apps (the dock is left out, as on the phone). Right flicks visit every app once. */
    @Test fun homePageVisitsEveryAppOnce() {
        val grid = (0 until 5).flatMap { row -> (0 until 4).map { col -> b(40 + col * 260, 300 + row * 330, 220 + col * 260, 560 + row * 330) } }
        val seen = mutableListOf(0)
        var cur = 0
        while (true) { val n = ReadingOrder.nextByPosition(grid, cur, true); if (n < 0) break; seen += n; cur = n }
        assertEquals((0 until 20).toList(), seen)
        val back = mutableListOf(19); cur = 19
        while (true) { val n = ReadingOrder.nextByPosition(grid, cur, false); if (n < 0) break; back += n; cur = n }
        assertEquals((19 downTo 0).toList(), back)
    }

    /** Shinji's case: the 2nd page's apps after Teams (row 3, col 2) up to the last one are all reached. */
    @Test fun appsAfterTeamsAreReached() {
        val grid = (0 until 4).flatMap { row -> (0 until 5).map { col -> b(20 + col * 210, 280 + row * 300, 190 + col * 210, 520 + row * 300) } }.take(17)
        var cur = 11 // "Teams"
        val after = mutableListOf<Int>()
        while (true) { val n = ReadingOrder.nextByPosition(grid, cur, true); if (n < 0) break; after += n; cur = n }
        assertEquals((12 until 17).toList(), after)
    }

    /** A settings list and a long list: the reading order holds every row once, top to bottom. */
    @Test fun listsKeepEveryRow() {
        val rows = (0 until 60).map { i -> b(0, 200 + i * 150, 1000, 330 + i * 150) }
        val shuffled = rows.shuffled(Random(5))
        val order = ReadingOrder.sort(shuffled).map { shuffled[it].top }
        assertEquals(rows.map { it.top }, order)
    }
}
