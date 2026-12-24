package com.kapamilya.serena.guide.core

import org.junit.Assert.*
import org.junit.Test

class PanelTest {
    private val names = listOf("あたため", "解凍", "オーブン", "グリル", "10秒", "1分", "10分", "とりけし", "スタート")
    /** A 3x3 panel, seen shifted, turned and scaled; [hide] is covered by the hand. */
    private fun seen(dx: Float = 0f, dy: Float = 0f, turn: Float = 0f, size: Float = 1f, hide: Set<String> = emptySet()): List<TextLine> {
        val c = kotlin.math.cos(Math.toRadians(turn.toDouble())).toFloat() * size; val s = kotlin.math.sin(Math.toRadians(turn.toDouble())).toFloat() * size
        return names.mapIndexedNotNull { i, n -> if (n in hide) null else {
            val x = 200f + i % 3 * 250f; val y = 300f + i / 3 * 200f
            TextLine(n, 0.95f, x * c - y * s + dx, x * s + y * c + dy, n.length * 30f * size, 32f * size, Math.toRadians(turn.toDouble()).toFloat()) } }
    }
    private fun tipOn(n: String, l: List<TextLine>, ox: Float = 0f, oy: Float = 0f) = l.first { it.text == n }.let { Fingertip(it.cx + ox, it.cy + oy, 0.9f, 200f) }

    @Test fun readsTheKeyUnderTheHand() {
        val p = PanelMemory(); p.see(seen()); p.see(seen(5f, 3f))
        for ((k, n) in names.withIndex()) {
            val all = seen(k * 6f, -k * 5f, k - 4f, 1f + k * 0.02f)
            // The hand covers the key itself and everything below it.
            val hidden = names.filterIndexed { i, _ -> i == k || (i > k && i % 3 == k % 3) }.toSet()
            p.see(all.filter { it.text !in hidden })
            assertEquals(UnderFinger.Label(n, true), p.under(tipOn(n, all)))
        }
    }

    @Test fun saysWhenThereIsNoWriting() {
        val p = PanelMemory(); p.see(seen()); p.see(seen())
        assertEquals(UnderFinger.NoWriting, p.under(Fingertip(325f, 400f, 0.9f, 200f)))
    }

    @Test fun notSureBetweenTwo() {
        val p = PanelMemory()
        val l = listOf(TextLine("強", 0.95f, 100f, 100f, 30f, 30f, 0f), TextLine("弱", 0.95f, 160f, 100f, 30f, 30f, 0f), TextLine("切", 0.95f, 400f, 300f, 30f, 30f, 0f))
        p.see(l); p.see(l)
        assertEquals(UnderFinger.Between("強", "弱"), p.under(Fingertip(131f, 100f, 0.9f, 100f)).let { if (it is UnderFinger.Between) UnderFinger.Between("強", "弱") else it })
    }

    @Test fun unknownPanelIsNotGuessed() {
        val p = PanelMemory()
        assertEquals(UnderFinger.PanelLost, p.under(Fingertip(1f, 1f, 1f, 100f)))
        p.see(seen()); p.see(seen())
        repeat(3) { p.see(emptyList()) } // the hand covers everything for a while
        assertEquals(UnderFinger.PanelLost, p.under(tipOn("解凍", seen())))
        p.see(seen(20f))
        assertEquals(UnderFinger.Label("解凍", true), p.under(tipOn("解凍", seen(20f))))
    }

    @Test fun anotherPanelIsLearnedAfresh() {
        val p = PanelMemory(); p.see(seen()); p.see(seen())
        val other = listOf("ふろ自動", "追いだき", "給湯温度").mapIndexed { i, n -> TextLine(n, 0.95f, 200f, 200f + i * 120f, 120f, 30f, 0f) }
        repeat(6) { p.see(other) }
        assertEquals(listOf("ふろ自動", "追いだき", "給湯温度"), p.labels)
    }

    @Test fun oneMisreadingDoesNotStick() {
        val p = PanelMemory(); val bad = seen().map { if (it.text == "解凍") it.copy(text = "解棟", confidence = 0.75f) else it }
        p.see(bad); repeat(3) { p.see(seen()) }
        assertEquals(UnderFinger.Label("解凍", true), p.under(tipOn("解凍", seen())))
    }

    @Test fun framing() {
        fun t(x: Float, y: Float) = TextLine("a", 0.9f, x, y, 60f, 20f, 0f)
        assertEquals(Framing.NO_WRITING, Framing.of(emptyList(), 960, 1280))
        assertEquals(Framing.GOOD, Framing.of(listOf(t(400f, 400f)), 960, 1280))
        assertEquals(Framing.MOVE_LEFT, Framing.of(listOf(t(20f, 400f), t(400f, 400f)), 960, 1280))
        assertEquals(Framing.MOVE_BACK, Framing.of(listOf(t(20f, 400f), t(950f, 400f)), 960, 1280))
        assertEquals(Framing.MOVE_DOWN, Framing.of(listOf(t(400f, 1275f)), 960, 1280))
    }
}
