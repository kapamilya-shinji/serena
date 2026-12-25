package com.kapamilya.serena.ai

/**
 * 5.15.46 (Shinji, Dec 24: try MediaPipe Face Landmarker for quick facial movements, switchable off).
 * Turns the face's movement scores (MediaPipe blendshapes, 0 to 1) into short phrases. Pure, for tests.
 */
object FaceMovements {
    enum class Move { EYES_CLOSED, WINK_LEFT, WINK_RIGHT, EYES_WIDE, BROWS_UP, BROWS_DOWN, MOUTH_OPEN, SMILE, FROWN, PUCKER, CHEEKS_PUFFED, TONGUE_OUT }

    /** At most three movements, the clearest first; nothing when the face is at rest. */
    fun read(s: Map<String, Float>): List<Move> {
        fun v(k: String) = s[k] ?: 0f
        val found = mutableListOf<Pair<Move, Float>>()
        val blinkL = v("eyeBlinkLeft"); val blinkR = v("eyeBlinkRight")
        when {
            blinkL > 0.6f && blinkR > 0.6f -> found += Move.EYES_CLOSED to minOf(blinkL, blinkR)
            blinkL > 0.6f && blinkR < 0.3f -> found += Move.WINK_LEFT to blinkL
            blinkR > 0.6f && blinkL < 0.3f -> found += Move.WINK_RIGHT to blinkR
            minOf(v("eyeWideLeft"), v("eyeWideRight")) > 0.5f -> found += Move.EYES_WIDE to minOf(v("eyeWideLeft"), v("eyeWideRight"))
        }
        if (v("browInnerUp") > 0.55f) found += Move.BROWS_UP to v("browInnerUp")
        else if (minOf(v("browDownLeft"), v("browDownRight")) > 0.5f) found += Move.BROWS_DOWN to minOf(v("browDownLeft"), v("browDownRight"))
        if (v("tongueOut") > 0.4f) found += Move.TONGUE_OUT to v("tongueOut")
        else if (v("jawOpen") > 0.5f) found += Move.MOUTH_OPEN to v("jawOpen")
        val smile = (v("mouthSmileLeft") + v("mouthSmileRight")) / 2
        val frown = (v("mouthFrownLeft") + v("mouthFrownRight")) / 2
        when {
            smile > 0.5f -> found += Move.SMILE to smile
            frown > 0.4f -> found += Move.FROWN to frown
            v("mouthPucker") > 0.6f -> found += Move.PUCKER to v("mouthPucker")
        }
        if (v("cheekPuff") > 0.5f) found += Move.CHEEKS_PUFFED to v("cheekPuff")
        return found.sortedByDescending { it.second }.take(3).map { it.first }
    }
}
