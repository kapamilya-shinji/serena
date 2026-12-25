package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptchaReaderTest {
    private fun b(l: Int, t: Int, s: Int = 200) = CaptchaReader.Box(l, t, l + s, t + s)

    @Test fun threeByThreeInReadingOrder() {
        val boxes = mutableListOf(CaptchaReader.Box(0, 0, 1080, 300)) // instruction banner
        for (r in 0 until 3) for (c in 2 downTo 0) boxes += b(100 + c * 210, 400 + r * 210)
        boxes += CaptchaReader.Box(100, 1100, 400, 1200) // verify button
        val g = CaptchaReader.grid(boxes)
        assertEquals(9, g.size)
        assertEquals(Triple(1, 1, 1), Triple(g[0].row, g[0].col, 1))
        assertEquals(boxes[3], boxes[g[0].index]) // top-left first
        assertEquals(3, g.last().row); assertEquals(3, g.last().col)
    }

    @Test fun fourByFour() {
        val boxes = (0 until 16).map { b(50 + (it % 4) * 160, 300 + (it / 4) * 160, 150) }
        assertEquals(16, CaptchaReader.grid(boxes).size)
    }

    @Test fun noGrid() {
        assertEquals(0, CaptchaReader.grid(listOf(b(0, 0), b(300, 0), CaptchaReader.Box(0, 400, 900, 500))).size)
    }

    @Test fun words() {
        assertEquals(true, CaptchaReader.isInstruction("Select all images with traffic lights"))
        assertEquals(true, CaptchaReader.isInstruction("信号機の画像をすべて選択してください"))
        assertEquals(true, CaptchaReader.isAudioOption("Get an audio challenge"))
        assertEquals(true, CaptchaReader.asks("この画像認証を読んで"))
        assertEquals(false, CaptchaReader.asks("今日のニュース"))
        assertEquals(false, CaptchaReader.asks("スクリーンキャプチャを撮って"))
    }
}
