package com.kapamilya.serena.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * 5.15.22 (Shinji: the key-lock sounds and the keyboard sounds didn't play, with the phone on silent and
 * a call going): Serena's own sounds that he does hear (the focus sounds) play through a SoundPool with the
 * accessibility usage. The sounds made in code now go the same way: each is written once as a small WAV
 * file in the cache and loaded into one SoundPool. Until it has loaded, an AudioTrack with the same
 * accessibility usage plays it. Every failure is written to the bug report, never swallowed.
 */
object SynthSoundPool {
    private const val TAG = "Sound"
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    @Volatile private var pool: SoundPool? = null
    private val ids = ConcurrentHashMap<String, Int>()
    private val ready = ConcurrentHashMap.newKeySet<Int>()
    private val failed = ConcurrentHashMap<String, Long>()
    @Volatile private var tracksPlaying = 0
    @Volatile private var appCtx: Context? = null
    @Volatile private var reported = 0

    private fun pool(ctx: Context): SoundPool? {
        pool?.let { return it }
        synchronized(this) {
            pool?.let { return it }
            appCtx = ctx.applicationContext ?: ctx
            return try {
                SoundPool.Builder().setMaxStreams(6).setAudioAttributes(attrs).build().also { p ->
                    p.setOnLoadCompleteListener { _, id, status -> if (status == 0) ready.add(id) else report("load failed ($status)", null) }
                    pool = p
                }
            } catch (t: Throwable) { report("SoundPool could not start", t); null }
        }
    }

    /** Writes [data] as a WAV file once and loads it. Cheap to call again. */
    fun prepare(ctx: Context, name: String, data: ShortArray, rate: Int) {
        if (ids.containsKey(name)) return
        val p = pool(ctx) ?: return
        try {
            // 5.15.30 (Shinji's report: "synth_key4.wav ENOENT", the cache folder was missing): make the folder,
            // write to a temporary name and rename, so the pool never reads a half-written or vanished file.
            // A key that failed once is not tried again on every keystroke; the AudioTrack plays it meanwhile.
            if (failed[name]?.let { System.currentTimeMillis() - it < 60_000L } == true) return
            // 5.15.38 (Shinji's report: after a restart no key or lock sound played; "cache ... ENOENT"): before the
            // first unlock the normal cache folder can't be used, so the device-protected one is used, which works
            // from start-up. A failure is tried again after a minute (for example once the phone is unlocked).
            val dir = (if (android.os.Build.VERSION.SDK_INT >= 24) ctx.createDeviceProtectedStorageContext().cacheDir else ctx.cacheDir).also { it.mkdirs() }
            val f = File(dir, "synth_$name.wav")
            if (!f.isFile || f.length() != 44L + data.size * 2) {
                val tmp = File(dir, "synth_$name.tmp")
                writeWav(tmp, data, rate)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }
            ids[name] = p.load(f.absolutePath, 1)
        } catch (t: Throwable) { failed[name] = System.currentTimeMillis(); report("could not prepare $name", t) }
    }

    /** 5.15.36: loads a recorded sound from res/raw under [name]. Cheap to call again. */
    fun prepareRaw(ctx: Context, name: String, resId: Int) {
        if (ids.containsKey(name)) return
        val p = pool(ctx) ?: return
        try { ids[name] = p.load(ctx.applicationContext ?: ctx, resId, 1) } catch (t: Throwable) { report("could not load $name", t) }
    }

    /** Plays a recorded sound at [rate] (0.5 to 2); false when it isn't loaded yet. */
    fun playRaw(name: String, rate: Float = 1f, volume: Float = 1f): Boolean {
        val id = ids[name] ?: return false
        val p = pool ?: return false
        if (id !in ready) return false
        return p.play(id, volume, volume, 1, 0, rate.coerceIn(0.5f, 2f)) != 0
    }

    /** Plays [name]; falls back to an AudioTrack with [data] while the pool is not ready. */
    fun play(ctx: Context?, name: String, data: ShortArray, rate: Int, volume: Float = 1f) {
        val id = ids[name]
        val p = pool
        if (id != null && p != null && id in ready) {
            if (p.play(id, volume, volume, 1, 0, 1f) != 0) return
            report("SoundPool did not play $name", null)
        }
        if (ctx != null) prepare(ctx, name, data, rate)
        playTrack(name, data, rate)
    }

    private fun playTrack(name: String, data: ShortArray, rate: Int) {
        // 5.15.30: never more than 3 fallback players at once, so fast typing can't use up the phone's players.
        if (tracksPlaying >= 3) return
        tracksPlaying++
        Thread {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(maxOf(data.size * 2, 4096))
                    .build()
                try {
                    // 5.15.38: a static AudioTrack is "no static data" until it is written to, so the old check
                    // before writing always failed and the fallback never played. Check after writing.
                    if (track.state == AudioTrack.STATE_UNINITIALIZED) { report("AudioTrack not ready for $name", null); return@Thread }
                    track.write(data, 0, data.size)
                    if (track.state != AudioTrack.STATE_INITIALIZED) { report("AudioTrack not ready for $name", null); return@Thread }
                    track.play()
                    Thread.sleep(data.size * 1000L / rate + 200)
                } finally { try { track.release() } catch (_: Throwable) {} }
            } catch (t: Throwable) { report("AudioTrack failed for $name", t) } finally { tracksPlaying-- }
        }.start()
    }

    private fun writeWav(f: File, data: ShortArray, rate: Int) {
        val bytes = data.size * 2
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(bytes)
        data.forEach { b.putShort(it) }
        FileOutputStream(f).use { it.write(b.array()) }
    }

    private fun report(what: String, t: Throwable?) {
        android.util.Log.w(TAG, "$what: ${t?.message ?: ""}")
        val c = appCtx ?: return
        if (reported++ > 20) return
        try { com.kapamilya.serena.speech.SerenaDiagnostics.record(c, TAG, t, what) } catch (_: Throwable) {}
    }
}
