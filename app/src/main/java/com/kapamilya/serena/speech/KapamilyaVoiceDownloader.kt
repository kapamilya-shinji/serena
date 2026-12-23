package com.kapamilya.serena.speech

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * KapamilyaVoiceDownloader
 *
 * Shared download helper for the on-device voices (Kokoro, Piper, Meta MMS).
 *
 * - Everything runs on one background thread, one download at a time.
 * - HTTPS only. Redirects are followed by hand, up to 5 hops, also across
 *   hosts (github.com -> release-assets.githubusercontent.com,
 *   huggingface.co -> its CDN).
 * - A file is written to `<name>.part` and renamed only when it arrived
 *   whole (non-empty, and as long as the server said it would be).
 * - `.tar.bz2` archives are unpacked into a staging folder first, then
 *   moved into place, so a half-unpacked voice is never loaded.
 * - The user hears when a download starts, finishes or fails (through the
 *   screen reader), instead of the voice silently not appearing. After a
 *   failure the same voice is not tried again for 10 minutes, so a phone
 *   without internet does not announce the failure on every utterance.
 * - Files live in device-protected storage, the same place every reader
 *   looks, whichever Context the caller passes.
 */
object KapamilyaVoiceDownloader {

    private const val TAG = "KapamilyaVoiceDL"
    private const val MAX_REDIRECTS = 5
    private const val RETRY_BACKOFF_MS = 10 * 60 * 1000L

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "KapamilyaVoiceDownloader").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val lastFailure = ConcurrentHashMap<String, Long>()

    /**
     * The device-protected storage context for this app. Note that
     * `applicationContext` of a device-protected context is the normal
     * (credential-protected) one, so it must not be used for voice paths.
     */
    fun storageContext(context: Context): Context {
        val app = context.applicationContext ?: context
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (app.isDeviceProtectedStorage) app else app.createDeviceProtectedStorageContext()
        } else {
            app
        }
    }

    fun isDownloading(key: String): Boolean = key in inFlight

    /**
     * Run [task] on the download thread unless the same [key] is already
     * running or failed less than 10 minutes ago. [label] is the voice name
     * spoken to the user. Returns true when the task was scheduled.
     */
    fun runOnce(
        context: Context,
        key: String,
        label: String,
        task: () -> Boolean,
        onDone: ((Boolean) -> Unit)? = null
    ): Boolean {
        val failedAt = lastFailure[key]
        if (failedAt != null && System.currentTimeMillis() - failedAt < RETRY_BACKOFF_MS) return false
        if (!inFlight.add(key)) return false
        val appCtx = context.applicationContext ?: context
        announce(appCtx, R.string.voice_download_started, label)
        executor.execute {
            var ok = false
            var noSpace = false
            try {
                ok = task()
            } catch (t: Throwable) {
                Log.w(TAG, "Voice download failed for $key: ${t.message}", t)
                noSpace = t.message?.contains("Not enough free space") == true
            } finally {
                inFlight.remove(key)
            }
            if (ok) {
                lastFailure.remove(key)
                Log.i(TAG, "Voice ready: $key")
                announce(appCtx, R.string.voice_download_done, label)
            } else {
                lastFailure[key] = System.currentTimeMillis()
                // 5.14.2: say why, when we know: no room on the phone is not an internet problem.
                announce(appCtx, if (noSpace) R.string.voice_download_failed_space else R.string.voice_download_failed, label)
            }
            try {
                onDone?.invoke(ok)
            } catch (t: Throwable) {
                Log.w(TAG, "onDone callback failed for $key: ${t.message}")
            }
        }
        return true
    }

    /** Throw when [dir]'s file system has less than [bytes] free. */
    fun requireFreeSpace(dir: File, bytes: Long) {
        dir.mkdirs()
        val free = dir.usableSpace
        if (free in 1 until bytes) {
            throw IOException("Not enough free space: ${free / 1_000_000} MB free, ${bytes / 1_000_000} MB needed")
        }
    }

    /**
     * Download [url] to [dest] over HTTPS. Blocking: call only from the
     * download thread. Throws IOException on any failure; [dest] is then
     * left untouched.
     */
    @Throws(IOException::class)
    fun downloadFile(url: String, dest: File, minBytes: Long = 1L) {
        val parent = dest.absoluteFile.parentFile ?: throw IOException("No folder for ${dest.path}")
        parent.mkdirs()
        val part = File(parent, dest.name + ".part")
        part.delete()
        var conn: HttpURLConnection? = null
        try {
            var current = URL(url)
            var hops = 0
            while (true) {
                if (current.protocol != "https") throw IOException("Refusing non-HTTPS address: $current")
                val c = (current.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 60_000
                    // Same-protocol redirects are followed by the platform;
                    // anything it hands back is followed by the loop below.
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "KapamilyaSerena-VoiceDownloader")
                    setRequestProperty("Accept-Encoding", "identity")
                }
                conn = c
                val code = c.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val location = c.getHeaderField("Location")
                        ?: throw IOException("HTTP $code without Location from $current")
                    c.disconnect()
                    conn = null
                    hops++
                    if (hops > MAX_REDIRECTS) throw IOException("Too many redirects for $url")
                    current = URL(current, location)
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IOException("HTTP $code from ${current.host}${current.path}")
                }
                break
            }
            val c = conn ?: throw IOException("No connection for $url")
            val expected = c.contentLengthLong
            c.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    // 5.14.2: copy in chunks so the progress sound can follow the download.
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (expected > 0L) {
                            com.kapamilya.serena.progress.ProgressSounds.onProgress(
                                "voice:" + dest.name, dest.nameWithoutExtension, ((done * 100) / expected).toInt()
                            )
                        }
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            val got = part.length()
            if (got <= 0L || got < minBytes) throw IOException("Download too small ($got bytes): $url")
            if (expected > 0L && got != expected) {
                throw IOException("Incomplete download ($got of $expected bytes): $url")
            }
            if (dest.exists() && !dest.delete()) throw IOException("Could not replace ${dest.path}")
            if (!part.renameTo(dest)) throw IOException("Could not rename ${part.path}")
        } catch (t: Throwable) {
            part.delete()
            throw t
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Unpack a `.tar.bz2` [archive] into [destDir], replacing what was
     * there. With [stripTopLevel] the archive's single top folder (for
     * example `vits-piper-en_US-amy-medium/`) is dropped. Blocking.
     */
    @Throws(IOException::class)
    fun extractTarBz2(archive: File, destDir: File, stripTopLevel: Boolean = true) {
        val parent = destDir.absoluteFile.parentFile ?: throw IOException("No folder for ${destDir.path}")
        val staging = File(parent, destDir.name + ".extracting")
        staging.deleteRecursively()
        if (!staging.mkdirs()) throw IOException("Could not create ${staging.path}")
        val stagingRoot = staging.canonicalPath + File.separator
        try {
            TarArchiveInputStream(
                BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive), 1 shl 16))
            ).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    var name = entry.name.replace('\\', '/').trimStart('/')
                    if (stripTopLevel) {
                        val slash = name.indexOf('/')
                        name = if (slash >= 0) name.substring(slash + 1) else ""
                    }
                    if (name.isEmpty()) continue
                    val out = File(staging, name)
                    if (!out.canonicalPath.startsWith(stagingRoot)) {
                        throw IOException("Unsafe path in archive: ${entry.name}")
                    }
                    when {
                        entry.isDirectory -> out.mkdirs()
                        entry.isSymbolicLink || entry.isLink -> Log.w(TAG, "Skipping link in archive: ${entry.name}")
                        else -> {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { tar.copyTo(it, 1 shl 16) }
                        }
                    }
                }
            }
            destDir.deleteRecursively()
            if (!staging.renameTo(destDir)) throw IOException("Could not move unpacked files to ${destDir.path}")
        } catch (t: Throwable) {
            staging.deleteRecursively()
            throw t
        }
    }

    /** Download a `.tar.bz2` and unpack it into [destDir]; the archive is deleted afterwards. */
    @Throws(IOException::class)
    fun downloadAndExtractTarBz2(url: String, destDir: File, freeBytesNeeded: Long) {
        val parent = destDir.absoluteFile.parentFile ?: throw IOException("No folder for ${destDir.path}")
        requireFreeSpace(parent, freeBytesNeeded)
        val archive = File(parent, destDir.name + ".tar.bz2")
        try {
            downloadFile(url, archive, minBytes = 1_000_000L)
            extractTarBz2(archive, destDir, stripTopLevel = true)
        } finally {
            archive.delete()
        }
    }

    private fun announce(context: Context, resId: Int, label: String) {
        val message = try {
            context.getString(resId, label)
        } catch (t: Throwable) {
            return
        }
        Log.i(TAG, message)
        Handler(Looper.getMainLooper()).post {
            try {
                SerenaScreenReaderService.instance?.speak(message, TextToSpeech.QUEUE_ADD)
            } catch (t: Throwable) {
                Log.w(TAG, "Could not announce voice download state: ${t.message}")
            }
        }
    }
}
