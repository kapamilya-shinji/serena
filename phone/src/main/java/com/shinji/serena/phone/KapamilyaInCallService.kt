/*
 * Copyright (C) 2026 Shinji Sakiyama (shinjisakiyama@gmail.com)
 * Bayanihan • Magna Carta • Kapamilya
 * Licensed under the Apache License, Version 2.0
 */

package com.shinji.serena.phone

import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import android.util.Log
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * KapamilyaInCallService
 *
 * Android 公式標準電話アプリ（ROLE_DIALER）用 InCallService 実装。
 * - 着信・発信・通話接続・切断のリアルタイム状態管理
 * - 通話中の DTMF トーン送信（「1を押してください」等の自動音声ガイダンス完全対応）
 * - スピーカーフォン・マイクミュート・保留のワンタップ制御
 * - 通話終了時に 1秒単位の正確な通話時間（時間・分・秒）を自動音声アナウンス！
 */
class KapamilyaInCallService : InCallService(), TextToSpeech.OnInitListener {

    interface CallStateObserver {
        fun onCallStateUpdated(call: Call?, state: Int, callerDisplay: String, connectedDurationMs: Long)
        fun onCallFinishedWithExactDuration(callerDisplay: String, durationMs: Long, formattedDuration: String)
    }

    companion object {
        private const val TAG = "KapamilyaInCallSvc"

        @Volatile
        var instance: KapamilyaInCallService? = null
            private set

        @Volatile
        var activeCall: Call? = null
            private set

        @Volatile
        var callConnectedElapsedMs: Long = 0L
            private set

        private val observers = CopyOnWriteArrayList<CallStateObserver>()

        fun addObserver(observer: CallStateObserver) {
            if (!observers.contains(observer)) observers.add(observer)
        }

        fun removeObserver(observer: CallStateObserver) {
            observers.remove(observer)
        }

        fun formatExactDurationJa(durationMs: Long): String {
            val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            val parts = mutableListOf<String>()
            if (hours > 0) parts.add("${hours}時間")
            if (minutes > 0 || hours > 0) parts.add("${minutes}分")
            parts.add("${seconds}秒")
            return parts.joinToString("")
        }
    }

    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            super.onStateChanged(call, state)
            handleCallStateChange(call, state)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        try {
            tts = TextToSpeech(applicationContext, this)
        } catch (e: Exception) {
            Log.w(TAG, "TTS init error: ${e.message}")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                }
                tts?.language = Locale.JAPANESE
                isTtsReady = true
            } catch (_: Exception) {}
        }
    }

    fun speakAnnouncement(text: String) {
        if (!isTtsReady || text.isBlank()) return
        try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "kapamilya_phone_${System.currentTimeMillis()}")
        } catch (_: Exception) {}
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        activeCall = call
        call.registerCallback(callCallback)
        val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) call.details.state else @Suppress("DEPRECATION") call.state
        handleCallStateChange(call, state)

        // 着信または発信時に KapamilyaPhoneMainActivity を前面に表示
        try {
            val intent = Intent(this, KapamilyaPhoneMainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("FROM_INCALL_SERVICE", true)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch KapamilyaPhoneMainActivity: ${e.message}")
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        val caller = extractCallerDisplay(call)
        val durationMs = if (callConnectedElapsedMs > 0L) {
            (SystemClock.elapsedRealtime() - callConnectedElapsedMs).coerceAtLeast(1000L)
        } else {
            val connectTimeMillis = call.details?.connectTimeMillis ?: 0L
            if (connectTimeMillis > 0L) (System.currentTimeMillis() - connectTimeMillis).coerceAtLeast(1000L) else 0L
        }

        val formatted = formatExactDurationJa(durationMs)
        if (durationMs > 0L) {
            speakAnnouncement("${caller}との通話が終了しました。正確な通話時間は、${formatted}でした。")
        } else {
            speakAnnouncement("${caller}との通話が終了しました。")
        }

        for (obs in observers) {
            obs.onCallFinishedWithExactDuration(caller, durationMs, formatted)
        }

        if (activeCall == call) {
            activeCall = null
            callConnectedElapsedMs = 0L
        }
    }

    private fun handleCallStateChange(call: Call, state: Int) {
        val caller = extractCallerDisplay(call)
        when (state) {
            Call.STATE_RINGING -> {
                callConnectedElapsedMs = 0L
                speakAnnouncement("Kapamilya Serena Phone 着信中。相手は ${caller} です。応答ボタンまたは2本指ダブルタップで電話に出られます。")
            }
            Call.STATE_DIALING, Call.STATE_CONNECTING -> {
                callConnectedElapsedMs = 0L
                speakAnnouncement("${caller} へ発信しています...")
            }
            Call.STATE_ACTIVE -> {
                if (callConnectedElapsedMs == 0L) {
                    callConnectedElapsedMs = SystemClock.elapsedRealtime()
                    speakAnnouncement("${caller} と通話がつながりました。通話時間の計測を開始します。")
                }
            }
            Call.STATE_HOLDING -> {
                speakAnnouncement("通話を保留にしました。")
            }
        }

        val currentDur = if (callConnectedElapsedMs > 0L) SystemClock.elapsedRealtime() - callConnectedElapsedMs else 0L
        for (obs in observers) {
            obs.onCallStateUpdated(call, state, caller, currentDur)
        }
    }

    fun answerActiveRingingCall() {
        val call = activeCall ?: return
        try {
            call.answer(VideoProfile.STATE_AUDIO_ONLY)
        } catch (e: Exception) {
            Log.e(TAG, "answerActiveRingingCall error: ${e.message}")
        }
    }

    fun disconnectActiveCall() {
        val call = activeCall ?: return
        try {
            val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) call.details.state else @Suppress("DEPRECATION") call.state
            if (state == Call.STATE_RINGING) {
                call.reject(false, null)
            } else {
                call.disconnect()
            }
        } catch (e: Exception) {
            Log.e(TAG, "disconnectActiveCall error: ${e.message}")
        }
    }

    fun sendDtmfDigit(digit: Char) {
        val call = activeCall ?: return
        try {
            call.playDtmfTone(digit)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try { call.stopDtmfTone() } catch (_: Exception) {}
            }, 180L)
        } catch (e: Exception) {
            Log.w(TAG, "sendDtmfDigit error: ${e.message}")
        }
    }

    fun setSpeakerphoneEnabled(enabled: Boolean) {
        try {
            val route = if (enabled) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE
            setAudioRoute(route)
            speakAnnouncement(if (enabled) "スピーカーフォンをオンにしました" else "スピーカーフォンをオフ（受話口）にしました")
        } catch (e: Exception) {
            Log.w(TAG, "setSpeakerphoneEnabled error: ${e.message}")
        }
    }

    fun setMicMutedState(muted: Boolean) {
        try {
            setMuted(muted)
            speakAnnouncement(if (muted) "マイクをミュート（消音）にしました" else "マイクのミュートを解除しました")
        } catch (e: Exception) {
            Log.w(TAG, "setMicMutedState error: ${e.message}")
        }
    }

    private fun extractCallerDisplay(call: Call): String {
        val details = call.details ?: return "不明な相手"
        val name = details.callerDisplayName?.trim() ?: ""
        val handle = details.handle?.schemeSpecificPart?.trim() ?: ""
        return when {
            name.isNotEmpty() && handle.isNotEmpty() -> "$name ($handle)"
            name.isNotEmpty() -> name
            handle.isNotEmpty() -> handle
            else -> "非通知または不明な番号"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {}
    }
}
