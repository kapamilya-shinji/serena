package com.kapamilya.serena.ai.local

import java.util.Locale
import kotlin.math.abs

/**
 * 5.15.53 (Shinji, Dec 25 14:48, "そうね": on image CAPTCHAs, Serena reads out each picture; he picks and
 * presses, never Serena). Official ways come first: Serena points to the audio challenge (reCAPTCHA) or the
 * accessibility option (hCaptcha) when it sees one. The pure parts here find the instruction and the grid.
 */
object CaptchaReader {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val w get() = right - left
        val h get() = bottom - top
    }
    data class Tile(val index: Int, val row: Int, val col: Int)

    private val INSTRUCTION = listOf(
        "select all images with", "select all squares with", "click each image containing", "please click each image",
        "click on all images", "select all images that", "画像をすべて選択", "タイルをすべて選択", "含む画像をすべて", "画像を選択してください",
        "piliin ang lahat ng larawan", "pilia ang tanang hulagway", "selecciona todas las imágenes", "selecciona todos los cuadros")
    private val AUDIO = listOf("audio challenge", "get an audio challenge", "音声による認証", "音声で認証", "音声チャレンジ", "reto de audio", "desafío de audio")
    private val HCAPTCHA = listOf("hcaptcha")

    fun isInstruction(text: String): Boolean { val t = text.lowercase(Locale.ROOT); return INSTRUCTION.any { t.contains(it) } }
    fun isAudioOption(text: String): Boolean { val t = text.lowercase(Locale.ROOT); return AUDIO.any { t.contains(it) } }
    fun isHCaptcha(text: String): Boolean { val t = text.lowercase(Locale.ROOT); return HCAPTCHA.any { t.contains(it) } }

    /**
     * The picture grid among [boxes]: the largest set of nearly equal squares-or-so (within 15 %) whose count is
     * 4, 8, 9, 12 or 16, in reading order with row and column (from 1). Empty when there's no such grid.
     */
    fun grid(boxes: List<Box>): List<Tile> {
        val ok = boxes.withIndex().filter { (_, b) -> b.w > 40 && b.h > 40 && b.w < b.h * 2 && b.h < b.w * 2 }
        var best: List<IndexedValue<Box>> = emptyList()
        for ((_, ref) in ok) {
            val same = ok.filter { (_, b) -> abs(b.w - ref.w) <= ref.w * 0.15 && abs(b.h - ref.h) <= ref.h * 0.15 }
            // drop boxes that sit inside another of the group (nested views of one tile)
            val flat = same.filter { a -> same.none { b -> b !== a && b.value.left <= a.value.left && b.value.top <= a.value.top && b.value.right >= a.value.right && b.value.bottom >= a.value.bottom && b.index < a.index } }
            if (flat.size > best.size && flat.size in setOf(4, 8, 9, 12, 16)) best = flat
        }
        if (best.isEmpty()) return emptyList()
        val rowH = best.map { it.value.h }.average()
        val rows = best.sortedBy { it.value.top }.fold(mutableListOf<MutableList<IndexedValue<Box>>>()) { acc, b ->
            val last = acc.lastOrNull()
            if (last != null && abs(last.first().value.top - b.value.top) < rowH / 2) last += b else acc += mutableListOf(b)
            acc
        }
        return rows.flatMapIndexed { r, row -> row.sortedBy { it.value.left }.mapIndexed { c, b -> Tile(b.index, r + 1, c + 1) } }
    }

    // What the user asks the assistant.
    private val ASK = listOf("画像認証", "キャプチャ認証", "captcha", "ロボットではありません", "not a robot", "i'm not a robot")
    fun asks(request: String): Boolean { val r = request.lowercase(Locale.ROOT); return ASK.any { r.contains(it) } }
}
