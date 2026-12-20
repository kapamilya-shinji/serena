/*
 * Copyright (C) 2026 Shinji Sakiyama
 * Bayanihan • Magna Carta • Kapamilya
 */

package com.kapamilya.serena.phone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * Classic telephone sounds (tools/sounds/phone_sound_synth.py makes the WAVs):
 *  - incoming ring: a desk telephone's metal bells, looped while a call rings
 *  - ringback: the tone a caller hears while the other phone rings, looped
 *  - pick-up: lifting the handset, when a call is answered
 *  - hang-up: putting the handset down, when a call ends
 *
 * The incoming ring follows the ringer switch: normal rings, vibrate only
 * vibrates, silent stays silent. Ring and ringback play on their own audio
 * streams, so TalkBack and the app's speech are never blocked.
 */
object KapamilyaHandsetSoundPlayer {

    private const val TAG = "KapamilyaHandset"
    private val main = Handler(Looper.getMainLooper())
    private var loopPlayer: MediaPlayer? = null
    private var vibrating = false

    private val ringAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val signallingAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val effectAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Starts the bell for an incoming call. Call [stopLoop] when answered or gone. */
    fun startIncomingRing(context: Context) {
        stopLoop(context)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        when (audio?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL) {
            AudioManager.RINGER_MODE_SILENT -> return
            AudioManager.RINGER_MODE_VIBRATE -> {
                startVibration(context)
                return
            }
        }
        startLoop(context, R.raw.phone_ring_bell, ringAttributes)
        startVibration(context)
    }

    /** Starts the ringback a caller hears while the other side rings. */
    fun startRingback(context: Context) {
        stopLoop(context)
        startLoop(context, R.raw.phone_ringback, signallingAttributes)
    }

    fun stopLoop(context: Context? = null) {
        try {
            loopPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "stopLoop: ${e.message}")
        }
        loopPlayer = null
        if (vibrating && context != null) {
            try {
                vibrator(context)?.cancel()
            } catch (_: Exception) {}
        }
        vibrating = false
    }

    fun playPickUp(context: Context, onDone: (() -> Unit)? = null) {
        stopLoop(context)
        playOnce(context, R.raw.phone_pickup, onDone)
    }

    fun playHangUp(context: Context, onDone: (() -> Unit)? = null) {
        stopLoop(context)
        playOnce(context, R.raw.phone_hangup, onDone)
    }

    private fun startLoop(context: Context, resId: Int, attrs: AudioAttributes) {
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(attrs)
            context.resources.openRawResourceFd(resId).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.isLooping = true
            mp.setOnPreparedListener { it.start() }
            mp.prepareAsync()
            loopPlayer = mp
        } catch (e: Exception) {
            Log.w(TAG, "startLoop: ${e.message}")
        }
    }

    private fun playOnce(context: Context, resId: Int, onDone: (() -> Unit)?) {
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(effectAttributes)
            context.resources.openRawResourceFd(resId).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener {
                it.release()
                if (onDone != null) main.post(onDone)
            }
            mp.setOnErrorListener { player, _, _ ->
                player.release()
                if (onDone != null) main.post(onDone)
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "playOnce: ${e.message}")
            if (onDone != null) main.post(onDone)
        }
    }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    private fun startVibration(context: Context) {
        try {
            val v = vibrator(context) ?: return
            if (!v.hasVibrator()) return
            // 1 s on, 2 s off, like the bell; repeats from index 0 until stopLoop().
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1000, 2000), 0))
            vibrating = true
        } catch (e: Exception) {
            Log.w(TAG, "startVibration: ${e.message}")
        }
    }
}
