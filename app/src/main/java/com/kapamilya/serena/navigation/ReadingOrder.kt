package com.kapamilya.serena.navigation

/**
 * 5.15.30: reading order (top to bottom, then left to right within a row) that never contradicts itself, so the
 * same screen always gives the same order. Pure, for tests. Returns the indexes of [boxes] in reading order.
 */
object ReadingOrder {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val height get() = bottom - top
    }

    private fun sameRow(a: Box, b: Box): Boolean {
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return overlap > minOf(a.height, b.height) * 0.4f || kotlin.math.abs(a.top - b.top) < 30
    }

    fun sort(boxes: List<Box>): List<Int> {
        val byTop = boxes.indices.sortedWith(compareBy<Int>({ boxes[it].top }, { boxes[it].left }, { boxes[it].bottom }, { it }))
        val out = ArrayList<Int>(boxes.size)
        var row = ArrayList<Int>()
        for (i in byTop) {
            if (row.isEmpty() || sameRow(boxes[row[0]], boxes[i])) row.add(i)
            else { out.addAll(row.sortedWith(compareBy<Int>({ boxes[it].left }, { boxes[it].top }, { it }))); row = arrayListOf(i) }
        }
        out.addAll(row.sortedWith(compareBy<Int>({ boxes[it].left }, { boxes[it].top }, { it })))
        return out
    }

    /**
     * 5.15.39: the box that comes right after (or before) [cur] by position among [boxes]: further right in the same
     * row, else the first of the next row (backwards the mirror). -1 when [cur] is the last (first). Pure, for tests.
     */
    fun nextByPosition(boxes: List<Box>, cur: Int, forward: Boolean): Int {
        val c = boxes[cur]
        val cy = (c.top + c.bottom) / 2; val cx = (c.left + c.right) / 2
        val half = maxOf((c.bottom - c.top) / 2, 10)
        var best = -1; var bestKey = Pair(0, 0)
        for (i in boxes.indices) {
            if (i == cur) continue
            val b = boxes[i]
            val y = (b.top + b.bottom) / 2; val x = (b.left + b.right) / 2
            val sameRow = kotlin.math.abs(y - cy) < half
            val ok = if (forward) (sameRow && x > cx) || y >= cy + half else (sameRow && x < cx) || y <= cy - half
            if (!ok) continue
            val key = Pair(if (sameRow) 0 else (y - cy) * (if (forward) 1 else -1), (x - cx) * (if (forward) 1 else -1))
            if (best == -1 || key.first < bestKey.first || (key.first == bestKey.first && key.second < bestKey.second)) { best = i; bestKey = key }
        }
        return best
    }
}
