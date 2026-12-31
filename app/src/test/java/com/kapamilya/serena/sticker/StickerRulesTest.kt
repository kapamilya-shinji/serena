package com.kapamilya.serena.sticker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerRulesTest {
    @Test fun finds() {
        assertTrue(StickerRules.isSticker(null, "スタンプ", null, "android.widget.ImageView"))
        assertTrue(StickerRules.isSticker(null, "スタンプ、ボタン", null, "android.widget.ImageView"))
        assertTrue(StickerRules.isSticker("Sticker", null, null, "android.widget.ImageView"))
        assertTrue(StickerRules.isSticker(null, null, "jp.naver.line.android:id/sticker_image", "android.widget.ImageView"))
    }

    @Test fun leavesDescribedAndOtherThingsAlone() {
        assertFalse(StickerRules.isSticker(null, "スタンプショップ", null, "android.widget.Button"))
        assertFalse(StickerRules.isSticker("おはようのスタンプを送りました", null, null, "android.widget.TextView"))
        assertFalse(StickerRules.isSticker(null, "写真", null, "android.widget.ImageView"))
        assertFalse(StickerRules.isSticker(null, null, "id/photo", "android.widget.ImageView"))
    }

    @Test fun touchIsTheDefault() {
        assertEquals(StickerRules.Mode.TOUCH, StickerRules.modeOf(1))
        assertEquals(StickerRules.Mode.OFF, StickerRules.modeOf(0))
        assertEquals(StickerRules.Mode.ALL, StickerRules.modeOf(2))
        assertEquals(StickerRules.Mode.TOUCH, StickerRules.modeOf(7))
    }

    @Test fun theSameStickerIsKnownAgain() {
        val a = IntArray(72) { (it * 37) % 255 }
        val m = StickerRules.Memory()
        m.put(StickerRules.dHash(a), "犬が手を振っている")
        val b = a.copyOf(); b[5] = b[5] + 1 // tiny change
        assertEquals("犬が手を振っている", m.get(StickerRules.dHash(b)))
        assertNull(m.get(StickerRules.dHash(IntArray(72) { 255 - it * 3 })))
    }
}
