package com.kapamilya.serena

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.kapamilya.serena.guide.core.Collision
import com.kapamilya.serena.guide.core.Direction
import com.kapamilya.serena.guide.core.Found
import com.kapamilya.serena.guide.core.Narrator
import com.kapamilya.serena.guide.core.Nearness
import com.kapamilya.serena.guide.core.Picture
import com.kapamilya.serena.guide.core.ReadingLevel
import com.kapamilya.serena.guide.core.Sighting
import com.kapamilya.serena.guide.core.ThingDetector
import com.kapamilya.serena.guide.device.GuideModels
import com.kapamilya.serena.guide.device.GuidePhrases
import kotlin.math.tan

/**
 * 5.15.59: live commentary levels "大事なもんだけ" and "全部" (Shinji, Dec 24) also hear what the fast detector of
 * Serena Guide sees, between the slower Gemma descriptions: people, vehicles, doors, furniture..., with the side
 * and a rough distance, through the Guide's own wording and its rules on what is worth saying. Works only once
 * the Guide's data has been downloaded (in Serena Guide). Nothing leaves the phone. It never says a way is clear,
 * and never the colour of a signal (the Guide's words have neither).
 */
class LiveFastSight(private val ctx: Context) {
    private val models = GuideModels(ctx, setOf(GuideModels.Part.DETECTOR))
    private val narrator = Narrator()
    private val phrases = GuidePhrases(ctx) { SerenaScreenReaderService.distanceInFeet(ctx) }
    @Volatile private var detector: ThingDetector? = null
    @Volatile private var broken = false
    private var lastRunMs = 0L

    fun available(): Boolean = !broken && models.file(GuideModels.Part.DETECTOR).length() == GuideModels.Part.DETECTOR.bytes

    /** Whether a frame is wanted now (level 2 or 3, data ready, 0.7 s since the last). */
    fun wantsFrame(level: Int, nowMs: Long): Boolean = level >= 2 && available() && nowMs - lastRunMs >= 700

    /** One line to say about [frame] (upright), or null. Call only when the voice is free. */
    fun look(frame: Bitmap, level: Int, nowMs: Long): String? {
        lastRunMs = nowMs
        val d = detector ?: try {
            ThingDetector(models.file(GuideModels.Part.DETECTOR).path, 2).also { detector = it }
        } catch (t: Throwable) { broken = true; Log.w("LiveFastSight", "detector did not load: ${t.message}"); return null }
        return try {
            val small = if (frame.width > 640) Bitmap.createScaledBitmap(frame, 640, frame.height * 640 / frame.width, true) else frame
            val px = IntArray(small.width * small.height)
            small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
            val pic = Picture(small.width, small.height, px)
            if (small !== frame) small.recycle()
            val found = d.detect(pic)
            narrator.level = if (level >= 3) ReadingLevel.ALL else ReadingLevel.IMPORTANT
            val a = narrator.next(nowMs, found.map { sighting(it, pic.width, pic.height) }) ?: return null
            phrases.text(a)
        } catch (t: Throwable) { Log.w("LiveFastSight", "look failed: ${t.message}"); null }
    }

    fun close() { try { detector?.close() } catch (_: Throwable) {}; detector = null }

    private fun sighting(f: Found, w: Int, h: Int): Sighting {
        val rel = ((f.left + f.right) / 2f / w - 0.5f) * H_FOV
        val dir = Direction.of(rel)
        val boxH = (f.bottom - f.top) / h
        // A rough distance from the thing's usual height, only when the whole thing is in the picture.
        val whole = f.top > h * 0.02f && f.bottom < h * 0.98f
        val metres = f.thing.heightM?.takeIf { whole && boxH > 0.02f }?.let { it / (2f * tan(Math.toRadians((boxH * V_FOV / 2f).toDouble())).toFloat()) }
        return Sighting(
            id = (f.thing.ordinal * 100 + dir.ordinal).toLong(), thing = f.thing, direction = dir, relativeDeg = rel,
            halfWidthDeg = (f.right - f.left) / w * H_FOV / 2f, nearness = metres?.let { Nearness.ofMeters(it) },
            measuredMeters = null, confidence = f.confidence, collision = Collision.NONE, inView = true,
            ageMs = 0L, stepsSince = 0, text = null
        )
    }

    private companion object {
        /** A typical phone main camera in portrait. */
        const val H_FOV = 60f
        const val V_FOV = 75f
    }
}
