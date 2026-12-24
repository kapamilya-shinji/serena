package com.kapamilya.serena.guide.device

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The recognition models. They are not inside the app: the host tells the user the size, asks, and then calls
 * [download] (off the main thread). Nothing is ever uploaded.
 *
 * @param parts what this host needs. [DETECTOR_ONLY] is enough for a [GuideEngine] with `detectorOnly = true`.
 */
class GuideModels(context: Context, private val parts: Set<Part> = Part.values().toSet()) {
    enum class Part(val file: String, val bytes: Long, val sha256: String) {
        DETECTOR("guide-detector.onnx", ModelFiles.DETECTOR_BYTES, ModelFiles.DETECTOR_SHA),
        SCENE("guide-scene.onnx", ModelFiles.SCENE_BYTES, ModelFiles.SCENE_SHA),
        TEXT_FIND("guide-text-find.onnx", ModelFiles.TEXT_FIND_BYTES, ModelFiles.TEXT_FIND_SHA),
        TEXT_READ("guide-text-read.onnx", ModelFiles.TEXT_READ_BYTES, ModelFiles.TEXT_READ_SHA),
        LETTERS("guide-letters.csv", ModelFiles.LETTERS_BYTES, ModelFiles.LETTERS_SHA),
        PALM("guide-palm.onnx", ModelFiles.PALM_BYTES, ModelFiles.PALM_SHA),
        HAND("guide-hand.onnx", ModelFiles.HAND_BYTES, ModelFiles.HAND_SHA)
    }

    private val app = context.applicationContext
    private val dir: File by lazy { File(app.noBackupFilesDir, "serena-guide").apply { mkdirs() } }

    @Volatile var cancelled = false

    /** The name carries the checksum, so files of an older version are never taken for the new ones. */
    fun file(p: Part): File = File(dir, p.sha256.take(8) + "-" + p.file)

    fun ready(): Boolean = try { parts.all { file(it).length() == it.bytes } } catch (_: Exception) { false }

    /** What is still to be fetched, in bytes. Say this to the user before downloading. */
    fun missingBytes(): Long = parts.filter { file(it).length() != it.bytes }.sumOf { it.bytes }

    /** True on mobile data and other metered connections (and when it cannot be told): ask first. */
    fun metered(): Boolean = try {
        (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
    } catch (_: Exception) { true }

    /**
     * Blocking. @param onProgress 0..100.
     * @throws IOException with a plain reason when it failed; what was finished stays.
     */
    @Throws(IOException::class)
    fun download(onProgress: (Int) -> Unit) {
        cancelled = false
        val current = Part.values().map { file(it).name }.toSet()
        dir.listFiles()?.forEach { if (it.name !in current) it.delete() }
        val todo = parts.filter { file(it).length() != it.bytes }
        val total = todo.sumOf { it.bytes }.coerceAtLeast(1)
        if (dir.usableSpace < total + 30_000_000L) throw NoSpace(total)
        var done = 0L; var shown = -1
        for (p in todo) {
            val tmp = File(dir, p.file + ".part")
            var error: IOException? = null
            for (attempt in 1..3) {
                try {
                    fetch(p, tmp) { n ->
                        val pct = ((done + n) * 100 / total).toInt()
                        if (pct != shown) { shown = pct; onProgress(pct) }
                    }
                    error = null; break
                } catch (e: IOException) {
                    if (cancelled) { tmp.delete(); throw e }
                    error = e
                    try { Thread.sleep(1_500L * attempt) } catch (_: InterruptedException) { throw e }
                }
            }
            if (error != null) { tmp.delete(); throw error }
            if (!tmp.renameTo(file(p))) throw IOException("rename failed")
            done += p.bytes
        }
        onProgress(100)
    }

    fun delete() { try { dir.listFiles()?.forEach { it.delete() } } catch (_: Exception) {} }

    private fun fetch(p: Part, to: File, progress: (Long) -> Unit) {
        val c = URL(ModelFiles.BASE + p.file).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val md = MessageDigest.getInstance("SHA-256")
            var n = 0L
            c.inputStream.use { i -> to.outputStream().use { o ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    if (cancelled) throw IOException("cancelled")
                    val k = i.read(buf); if (k < 0) break
                    o.write(buf, 0, k); md.update(buf, 0, k); n += k; progress(n)
                }
            } }
            val sum = md.digest().joinToString("") { "%02x".format(it) }
            if (n != p.bytes || sum != p.sha256) throw IOException("checksum")
        } finally { c.disconnect() }
    }

    class NoSpace(val needed: Long) : IOException("no space")

    companion object { val DETECTOR_ONLY: Set<Part> = setOf(Part.DETECTOR) }
}
