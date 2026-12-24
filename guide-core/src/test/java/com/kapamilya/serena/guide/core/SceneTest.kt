package com.kapamilya.serena.guide.core

import java.nio.FloatBuffer
import org.junit.Assert.*
import org.junit.Test

class SceneTest {
    private val classes = 134
    private fun kind(t: Thing) = Thing.SCENE.indexOf(t)

    /** Each entry: kind, score, columns covered. The rest of the score goes to "nothing here". */
    private fun read(vararg q: Triple<Thing, Float, IntRange>): List<Found> {
        val p = FloatArray(q.size * classes); val m = FloatArray(q.size * 400) { -5f }
        q.forEachIndexed { i, (t, s, cols) ->
            p[i * classes + kind(t)] = s; p[i * classes + classes - 1] = 1f - s
            for (y in 0 until 20) for (x in cols) m[i * 400 + y * 20 + x] = 5f
        }
        return SceneReader.regions(FloatBuffer.wrap(p), q.size, classes, FloatBuffer.wrap(m), 20, 20, 20, 20, 200f, 200f)
    }

    @Test fun stairsAreNamedEvenWhenDoubtful() {
        val f = read(Triple(Thing.STAIRS, 0.15f, 2..9)).single()
        assertEquals(Thing.STAIRS, f.thing)
        assertEquals(0.15f, f.confidence, 0.001f) // stays low, so the words say "looks like"
        assertEquals(20f, f.left, 0.1f); assertEquals(100f, f.right, 0.1f)
    }

    @Test fun veryDoubtfulStairsAreNot() = assertTrue(read(Triple(Thing.STAIRS, 0.05f, 2..9)).isEmpty())

    @Test fun otherThingsStillNeedToBeSure() = assertTrue(read(Triple(Thing.TREE, 0.3f, 2..9)).isEmpty())

    @Test fun sureStairsAreNotNamedTwice() {
        val l = read(Triple(Thing.STAIRS, 0.9f, 2..9), Triple(Thing.STAIRS, 0.2f, 3..9))
        assertEquals(1, l.size); assertEquals(0.9f, l[0].confidence, 0.001f)
    }
}
