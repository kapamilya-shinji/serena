package com.kapamilya.serena.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class FaceMovementsTest {
    @Test fun restingFaceSaysNothing() = assertEquals(emptyList<FaceMovements.Move>(), FaceMovements.read(mapOf("jawOpen" to 0.1f, "mouthSmileLeft" to 0.2f)))
    @Test fun smileAndOpenMouth() {
        val m = FaceMovements.read(mapOf("mouthSmileLeft" to 0.8f, "mouthSmileRight" to 0.7f, "jawOpen" to 0.6f))
        assertEquals(listOf(FaceMovements.Move.SMILE, FaceMovements.Move.MOUTH_OPEN), m)
    }
    @Test fun winkIsOneEye() {
        assertEquals(listOf(FaceMovements.Move.WINK_LEFT), FaceMovements.read(mapOf("eyeBlinkLeft" to 0.9f, "eyeBlinkRight" to 0.1f)))
        assertEquals(listOf(FaceMovements.Move.EYES_CLOSED), FaceMovements.read(mapOf("eyeBlinkLeft" to 0.9f, "eyeBlinkRight" to 0.8f)))
    }
    @Test fun atMostThree() {
        val all = mapOf("eyeBlinkLeft" to 0.9f, "eyeBlinkRight" to 0.9f, "browInnerUp" to 0.9f, "jawOpen" to 0.9f, "mouthSmileLeft" to 0.9f, "mouthSmileRight" to 0.9f, "cheekPuff" to 0.9f)
        assertEquals(3, FaceMovements.read(all).size)
    }
}
