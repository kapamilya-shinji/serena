package com.kapamilya.serena.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * VOICEVOX Nemo voices (女声1〜6) through the official VOICEVOX CORE for Android.
 *
 * - Engine and runtime: VOICEVOX CORE (MIT) and VOICEVOX ONNX Runtime, built into the APK.
 * - Voice model: n0.vvm from VOICEVOX's official voicevox_vvm release, and the Open JTalk
 *   dictionary from r9y9/open_jtalk (the same files VOICEVOX's own downloader uses). Both are
 *   downloaded once, only when the user chooses the VOICEVOX mode.
 * - Terms: free for commercial and non-commercial use with the credit "VOICEVOX Nemo"; the
 *   mode's name carries that credit.
 * - Japanese only; other languages use the normal voice.
 */
object VoicevoxEngine {
    private const val TAG = "VoicevoxEngine"
    private const val VVM_URL = "https://github.com/VOICEVOX/voicevox_vvm/releases/download/0.17.1/n0.vvm"
    private const val DIC_URL = "https://github.com/r9y9/open_jtalk/releases/download/v1.11.1/open_jtalk_dic_utf_8-1.11.tar.gz"
    private const val DOWNLOAD_KEY = "voicevox:nemo"
    private const val PREFS = "serena_voicevox"
    private const val KEY_STYLE = "style_index"

    /** 女声1〜6 and their style ids in n0.vvm (from VOICEVOX's own table). */
    val FEMALE_STYLES = intArrayOf(10005, 10007, 10004, 10003, 10008, 10006)

    @Volatile private var loaded = false
    @Volatile private var failureAnnounced = false

    private fun dir(ctx: Context) = File(KapamilyaVoiceDownloader.storageContext(ctx).filesDir, "voicevox")
    private fun vvm(ctx: Context) = File(dir(ctx), "n0.vvm")
    private fun dicDir(ctx: Context) = File(dir(ctx), "open_jtalk_dic_utf_8-1.11")

    fun isBuiltIn(): Boolean = VoicevoxNative.BUILT_IN

    fun isDownloaded(ctx: Context): Boolean =
        vvm(ctx).length() > 1_000_000L && File(dicDir(ctx), "sys.dic").isFile

    fun styleIndex(ctx: Context): Int =
        com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).getInt(KEY_STYLE, 0).coerceIn(0, 5)

    fun setStyleIndex(ctx: Context, index: Int) {
        com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS).edit().putInt(KEY_STYLE, index.coerceIn(0, 5)).apply()
    }

    private fun say(ctx: Context, text: String) {
        Handler(Looper.getMainLooper()).post {
            try { SerenaScreenReaderService.instance?.speak(text, TextToSpeech.QUEUE_ADD) } catch (_: Throwable) {}
        }
    }

    /** Starts the one-time download when the mode is chosen. Says why when this build can't do VOICEVOX. */
    fun ensureReadyAsync(context: Context) {
        val ctx = context.applicationContext ?: context
        if (!isBuiltIn()) { say(ctx, ctx.getString(R.string.voicevox_not_in_build)); return }
        if (isDownloaded(ctx)) return
        KapamilyaVoiceDownloader.runOnce(ctx, DOWNLOAD_KEY, "VOICEVOX Nemo", task = {
            val d = dir(ctx).apply { mkdirs() }
            if (!File(dicDir(ctx), "sys.dic").isFile) {
                val archive = File(d, "dic.tar.gz")
                KapamilyaVoiceDownloader.downloadFile(DIC_URL, archive, minBytes = 1_000_000L)
                extractTarGz(archive, d)
                archive.delete()
            }
            if (vvm(ctx).length() <= 1_000_000L) {
                KapamilyaVoiceDownloader.downloadFile(VVM_URL, vvm(ctx), minBytes = 1_000_000L)
            }
            isDownloaded(ctx)
        })
    }

    private fun extractTarGz(archive: File, destDir: File) {
        val root = destDir.canonicalFile
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive)))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                val out = File(root, e.name).canonicalFile
                if (!out.path.startsWith(root.path + File.separator)) continue // no paths outside the folder
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { tar.copyTo(it) }
            }
        }
    }

    /**
     * Speaks [text] (Japanese) with the chosen 女声 and waits until it is played. Blocking.
     * Returns false so the caller uses another voice when VOICEVOX isn't ready or fails.
     */
    fun speakBlocking(context: Context, text: String, rate: Float): Boolean {
        val ctx = context.applicationContext ?: context
        if (!isBuiltIn() || text.isBlank()) return false
        if (!isDownloaded(ctx)) { ensureReadyAsync(ctx); return false }
        if (!loaded) {
            val err = VoicevoxNative.load(vvm(ctx).absolutePath, dicDir(ctx).absolutePath)
            if (err != null) {
                Log.w(TAG, "VOICEVOX could not be loaded: $err")
                if (!failureAnnounced) { failureAnnounced = true; say(ctx, ctx.getString(R.string.voicevox_load_failed)) }
                return false
            }
            loaded = true
        }
        val wav = try {
            VoicevoxNative.synthesizeWav(text, FEMALE_STYLES[styleIndex(ctx)], rate.toDouble())
        } catch (t: Throwable) {
            Log.w(TAG, "VOICEVOX could not speak: ${t.message}")
            null
        } ?: return false
        if (wav.size <= 44) return false
        val rateHz = (wav[24].toInt() and 0xFF) or ((wav[25].toInt() and 0xFF) shl 8) or
                ((wav[26].toInt() and 0xFF) shl 16) or ((wav[27].toInt() and 0xFF) shl 24)
        return KapamilyaPiperSynthesizer.playPcm16(wav.copyOfRange(44, wav.size), if (rateHz in 8000..96000) rateHz else 24000)
    }
}
