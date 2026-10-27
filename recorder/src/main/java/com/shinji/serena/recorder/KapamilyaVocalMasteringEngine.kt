package com.shinji.serena.recorder

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Kapamilya Serena Recorder — On-Device Acappella Vocal Mastering & Noise/Click Removal Engine
 * Performs:
 * 1. Screen-reader announcement & start/stop button tap auto-trimming
 * 2. 80Hz High-Pass Butterworth rumble filter
 * 3. Transient keyboard-click / finger-tap suppressor & spectral noise gate
 * 4. Optional subtle acoustic hall reverb & soft-knee vocal warmth compressor
 * 5. Streaming store compliant True-Peak Normalization (-1.0 dBFS / ~0.891 linear peak)
 */
object KapamilyaVocalMasteringEngine {

    data class MasteringResult(
        val samples: FloatArray,
        val originalDurationSec: Double,
        val masteredDurationSec: Double,
        val trimmedLeadingSec: Double,
        val trimmedTrailingSec: Double
    )

    fun masterVocalTake(
        rawSamples: FloatArray,
        sampleRate: Int = 48000,
        trimStartEnd: Boolean = true,
        removeClicksAndNoise: Boolean = true,
        applyHallReverb: Boolean = false
    ): MasteringResult {
        if (rawSamples.isEmpty()) {
            return MasteringResult(rawSamples, 0.0, 0.0, 0.0, 0.0)
        }
        val origSec = rawSamples.size.toDouble() / sampleRate.toDouble()

        // Step 1: Trim leading & trailing screen-reader announcements / button tap sounds
        var startIdx = 0
        var endIdx = rawSamples.size
        if (trimStartEnd && origSec > 6.0) {
            val winSize = sampleRate // 1.0 sec window
            val numWins = rawSamples.size / winSize
            val rmsList = DoubleArray(numWins)
            for (w in 0 until numWins) {
                var sumSq = 0.0
                val base = w * winSize
                for (i in 0 until winSize) {
                    val v = rawSamples[base + i].toDouble()
                    sumSq += v * v
                }
                rmsList[w] = sqrt(sumSq / winSize)
            }
            val sortedRms = rmsList.sortedArray()
            val noiseFloor = sortedRms[(numWins * 0.15).toInt().coerceIn(0, numWins - 1)]
            val threshold = max(noiseFloor * 2.6, 0.0035)

            // Skip initial 2 seconds (button tap / TTS prompt) and final 2 seconds (stop button tap)
            var firstActiveWin = 2
            while (firstActiveWin < numWins - 2 && rmsList[firstActiveWin] < threshold) {
                firstActiveWin++
            }
            var lastActiveWin = numWins - 3
            while (lastActiveWin > firstActiveWin && rmsList[lastActiveWin] < threshold) {
                lastActiveWin--
            }
            if (firstActiveWin < lastActiveWin) {
                startIdx = max((firstActiveWin * winSize) - (sampleRate / 2), sampleRate)
                endIdx = min(((lastActiveWin + 1) * winSize) + (sampleRate * 3 / 4), rawSamples.size - sampleRate)
            }
        }

        val trimmedLeadSec = startIdx.toDouble() / sampleRate.toDouble()
        val trimmedTrailSec = (rawSamples.size - endIdx).toDouble() / sampleRate.toDouble()
        var working = rawSamples.copyOfRange(startIdx.coerceIn(0, rawSamples.size), endIdx.coerceIn(startIdx, rawSamples.size))

        // Step 2: 80 Hz 2nd-Order Butterworth High-Pass Filter (Forward-Backward Zero-Phase)
        working = applyHighPass80Hz(working, sampleRate)

        // Step 3: Transient Keyboard-Click Suppressor & Soft Spectral Noise Gate
        if (removeClicksAndNoise) {
            working = suppressKeyboardClicksAndRoomNoise(working, sampleRate)
        }

        // Step 4: Soft-Knee Vocal Compressor (balances quiet breaths and powerful chorus peaks)
        working = applyVocalCompressor(working, sampleRate)

        // Step 5: Optional Subtle Studio Hall Reverb
        if (applyHallReverb) {
            working = applySubtleStudioReverb(working, sampleRate)
        }

        // Step 6: Gentle Fade-In (0.25s) & Fade-Out (0.45s) + -1.0 dBFS Normalization (0.891f)
        val fadeInSamples = min((sampleRate * 0.25).toInt(), working.size / 4)
        val fadeOutSamples = min((sampleRate * 0.45).toInt(), working.size / 4)
        for (i in 0 until fadeInSamples) {
            working[i] *= (i.toFloat() / fadeInSamples.toFloat())
        }
        for (i in 0 until fadeOutSamples) {
            val idx = working.size - 1 - i
            working[idx] *= (i.toFloat() / fadeOutSamples.toFloat())
        }

        var maxPeak = 0f
        for (v in working) {
            val a = abs(v)
            if (a > maxPeak) maxPeak = a
        }
        if (maxPeak > 1e-5f) {
            val targetPeak = 0.88f // ~ -1.1 dBFS streaming store safe ceiling
            val gain = targetPeak / maxPeak
            for (i in working.indices) {
                working[i] = (working[i] * gain).coerceIn(-0.98f, 0.98f)
            }
        }

        val masteredSec = working.size.toDouble() / sampleRate.toDouble()
        return MasteringResult(
            samples = working,
            originalDurationSec = origSec,
            masteredDurationSec = masteredSec,
            trimmedLeadingSec = trimmedLeadSec,
            trimmedTrailingSec = trimmedTrailSec
        )
    }

    private fun applyHighPass80Hz(input: FloatArray, sampleRate: Int): FloatArray {
        val fc = 80.0
        val w0 = 2.0 * PI * fc / sampleRate.toDouble()
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / sqrt(2.0)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 + cosW0) / 2.0) / a0
        val b1 = (-(1.0 + cosW0)) / a0
        val b2 = ((1.0 + cosW0) / 2.0) / a0
        val a1 = (-2.0 * cosW0) / a0
        val a2 = (1.0 - alpha) / a0

        val pass1 = biquadFilter(input, b0, b1, b2, a1, a2)
        pass1.reverse()
        val pass2 = biquadFilter(pass1, b0, b1, b2, a1, a2)
        pass2.reverse()
        return pass2
    }

    private fun biquadFilter(input: FloatArray, b0: Double, b1: Double, b2: Double, a1: Double, a2: Double): FloatArray {
        val out = FloatArray(input.size)
        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0
        for (i in input.indices) {
            val x0 = input[i].toDouble()
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            out[i] = y0.toFloat()
            x2 = x1
            x1 = x0
            y2 = y1
            y1 = y0
        }
        return out
    }

    /**
     * Suppresses sharp broadband percussive clicks (<18ms keyboard taps / mic bumps)
     * using short-term vs medium-term envelope ratio + zero-crossing density,
     * and applies a smooth downward expander for stationary room noise.
     */
    private fun suppressKeyboardClicksAndRoomNoise(input: FloatArray, sampleRate: Int): FloatArray {
        val out = input.copyOf()
        val frameLen = (sampleRate * 0.010).toInt() // 10ms frame
        val numFrames = out.size / frameLen
        if (numFrames < 10) return out

        val frameRms = FloatArray(numFrames)
        val frameZcr = FloatArray(numFrames)
        for (f in 0 until numFrames) {
            val base = f * frameLen
            var sumSq = 0f
            var zc = 0
            for (i in 0 until frameLen) {
                val s = out[base + i]
                sumSq += s * s
                if (i > 0 && ((s >= 0f && out[base + i - 1] < 0f) || (s < 0f && out[base + i - 1] >= 0f))) {
                    zc++
                }
            }
            frameRms[f] = sqrt(sumSq / frameLen)
            frameZcr[f] = zc.toFloat() / frameLen.toFloat()
        }

        val sortedRms = frameRms.sortedArray()
        val noiseFloor = sortedRms[(numFrames * 0.15).toInt().coerceIn(0, numFrames - 1)]
        val gateThreshold = max(noiseFloor * 1.8f, 0.002f)

        val frameGain = FloatArray(numFrames) { 1.0f }
        for (f in 2 until numFrames - 2) {
            val curr = frameRms[f]
            // Neighbor median RMS (sustained vocal envelope over 50ms)
            val neighbors = floatArrayOf(frameRms[f - 2], frameRms[f - 1], frameRms[f + 1], frameRms[f + 2]).sortedArray()
            val sustainedEnv = (neighbors[1] + neighbors[2]) * 0.5f

            // 1. Percussive keyboard click detection: isolated 10-20ms burst >> surrounding sustained vocal
            if (curr > sustainedEnv * 2.8f && frameZcr[f] > 0.12f) {
                frameGain[f] = (sustainedEnv / (curr + 1e-6f)).coerceIn(0.08f, 1.0f)
            } else if (curr < gateThreshold) {
                // 2. Smooth downward noise gate for room/fan hiss between vocal phrases
                val ratio = (curr / (gateThreshold + 1e-6f)).coerceIn(0f, 1f)
                frameGain[f] = ratio * ratio * 0.7f + 0.05f
            }
        }

        // Smooth frame gains across sample boundaries
        for (f in 0 until numFrames) {
            val g0 = if (f == 0) frameGain[0] else frameGain[f - 1]
            val g1 = frameGain[f]
            val base = f * frameLen
            for (i in 0 until frameLen) {
                val alpha = i.toFloat() / frameLen.toFloat()
                out[base + i] *= (g0 * (1f - alpha) + g1 * alpha)
            }
        }
        return out
    }

    private fun applyVocalCompressor(input: FloatArray, sampleRate: Int): FloatArray {
        val out = FloatArray(input.size)
        var env = 0f
        val attackCoeff = kotlin.math.exp(-1.0 / (sampleRate * 0.008)).toFloat()
        val releaseCoeff = kotlin.math.exp(-1.0 / (sampleRate * 0.120)).toFloat()
        val threshold = 0.22f
        val ratio = 2.5f

        for (i in input.indices) {
            val x = input[i]
            val absX = abs(x)
            env = if (absX > env) {
                attackCoeff * env + (1f - attackCoeff) * absX
            } else {
                releaseCoeff * env + (1f - releaseCoeff) * absX
            }
            var gain = 1.0f
            if (env > threshold) {
                val compressedEnv = threshold + (env - threshold) / ratio
                gain = compressedEnv / (env + 1e-6f)
            }
            // Subtle warm saturation
            out[i] = tanh((x * gain * 1.25f).toDouble()).toFloat()
        }
        return out
    }

    private fun applySubtleStudioReverb(input: FloatArray, sampleRate: Int): FloatArray {
        val out = input.copyOf()
        val delaysMs = intArrayOf(29, 37, 43, 53)
        val decays = floatArrayOf(0.18f, 0.14f, 0.11f, 0.08f)
        for (d in delaysMs.indices) {
            val delaySamples = (sampleRate * delaysMs[d]) / 1000
            val decay = decays[d]
            val comb = FloatArray(input.size)
            for (i in input.indices) {
                val delayed = if (i >= delaySamples) comb[i - delaySamples] else 0f
                comb[i] = input[i] + delayed * 0.45f
                out[i] += delayed * decay
            }
        }
        return out
    }
}
