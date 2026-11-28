package com.kapamilya.serena.speech

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.kapamilya.serena.R
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * KapamilyaKokoroDownloadWorker
 *
 * Background half of the Kokoro on-demand download (see
 * [KapamilyaKokoroModelManager]). Runs under WorkManager so the
 * download survives the menu closing and the app process being
 * recycled:
 *
 * 1. Download the model package — two ZIPs, split under GitLab's
 *    100 MiB blob cap — into a staging directory, reporting progress
 *    weighted by bytes across both parts (WorkManager progress + a
 *    preferences mirror the Serena menu reads).
 * 2. Verify each part byte-for-byte: exact size, then SHA-256,
 *    against the pinned constants in [KapamilyaKokoroModelManager].
 * 3. Extract both parts into the same staging tree, check the key
 *    files, then publish the tree
 *    as `filesDir/kokoro/` and write the completion marker last — the
 *    engine only ever treats a marker-stamped, complete tree as
 *    installed, so an interrupted run can never leave a half-model
 *    behind.
 * 4. Announce the outcome with a notification, which the screen
 *    reader speaks like any other notification.
 *
 * Author: Shinji Sakiyama <shinjisakiyama@gmail.com>
 * Three Core Pillars: Bayanihan • Magna Carta • Kapamilya
 */
class KapamilyaKokoroDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "KapamilyaKokoroDL"
        private const val CHANNEL_ID = "kapamilya_downloads"
        private const val NOTIFICATION_ID = 0x4B4F // "KO"
        const val KEY_PROGRESS = "progress"
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        val staging = KapamilyaKokoroModelManager.stagingDir(context)
        val part1File = File(staging, "kokoro-part1.zip.part")
        val part2File = File(staging, "kokoro-part2.zip.part")
        val extractDir = File(staging, "extracted")
        return try {
            staging.deleteRecursively()
            staging.mkdirs()

            // The package ships as two ZIPs (GitLab's 100 MiB blob cap
            // is smaller than the whole package). Each part is
            // verified byte-for-byte — exact size, then SHA-256 —
            // before anything is extracted; any mismatch fails the
            // whole run and leaves nothing behind.
            val totalBytes = KapamilyaKokoroModelManager.TOTAL_SIZE_BYTES

            downloadBlocking(
                KapamilyaKokoroModelManager.PART1_URL, part1File, completedBefore = 0L, totalBytes
            )
            verifyPart(
                part1File,
                KapamilyaKokoroModelManager.PART1_SIZE_BYTES,
                KapamilyaKokoroModelManager.PART1_SHA256,
                "part 1"
            )

            downloadBlocking(
                KapamilyaKokoroModelManager.PART2_URL,
                part2File,
                completedBefore = KapamilyaKokoroModelManager.PART1_SIZE_BYTES,
                totalBytes
            )
            verifyPart(
                part2File,
                KapamilyaKokoroModelManager.PART2_SIZE_BYTES,
                KapamilyaKokoroModelManager.PART2_SHA256,
                "part 2"
            )
            Log.i(TAG, "Kokoro package verified ($totalBytes bytes in two parts)")

            extractZip(part1File, extractDir)
            extractZip(part2File, extractDir)
            check(File(extractDir, "model.int8.onnx").isFile) { "model.int8.onnx missing" }
            check(File(extractDir, "voices.bin").isFile) { "voices.bin missing" }
            check(File(extractDir, "tokens.txt").isFile) { "tokens.txt missing" }
            check(File(extractDir, "espeak-ng-data").isDirectory) { "espeak-ng-data missing" }

            // Publish: swap the staged tree into place, marker last.
            val target = KapamilyaKokoroModelManager.modelDir(context)
            target.deleteRecursively()
            if (!extractDir.renameTo(target)) {
                extractDir.copyRecursively(target, overwrite = true)
                extractDir.deleteRecursively()
            }
            KapamilyaKokoroModelManager.writeMarker(context)
            check(KapamilyaKokoroModelManager.isInstalled(context)) {
                "Installed Kokoro tree failed its own completeness check"
            }

            KapamilyaKokoroModelManager.onDownloadSucceeded(context)
            notifyOutcome(context, success = true)
            Log.i(TAG, "Kokoro model installed")
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Kokoro download failed: ${e.message}")
            KapamilyaKokoroModelManager.mirrorFailed(context)
            notifyOutcome(context, success = false)
            Result.failure()
        } finally {
            try {
                staging.deleteRecursively()
            } catch (_: Exception) {
            }
        }
    }

    /** Verify one downloaded part: exact size first, then SHA-256. */
    private fun verifyPart(file: File, expectedSize: Long, expectedSha256: String, label: String) {
        check(file.length() == expectedSize) {
            "Size mismatch for Kokoro $label: got ${file.length()}, expected $expectedSize"
        }
        check(sha256Hex(file) == expectedSha256) {
            "SHA-256 mismatch for downloaded Kokoro $label"
        }
    }

    /**
     * Download [url] to [dest], reporting progress weighted by bytes
     * across the whole two-part package: [completedBefore] is the byte
     * count of the parts already downloaded and [totalBytes] the
     * combined pinned size of both parts.
     */
    private suspend fun downloadBlocking(
        url: String,
        dest: File,
        completedBefore: Long,
        totalBytes: Long
    ) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "KapamilyaSerena/Kokoro")
        }
        conn.inputStream.use { input ->
            FileOutputStream(dest).use { output ->
                val buf = ByteArray(64 * 1024)
                var copied = 0L
                var lastPercent = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    copied += n
                    if (totalBytes > 0) {
                        val percent =
                            (((completedBefore + copied) * 100) / totalBytes).toInt()
                                .coerceIn(0, 100)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            setProgress(workDataOf(KEY_PROGRESS to percent))
                            KapamilyaKokoroModelManager.mirrorProgress(applicationContext, percent)
                        }
                    }
                }
                output.flush()
            }
        }
        if (dest.length() == 0L) throw IllegalStateException("Empty download: $url")
    }

    private fun extractZip(zipFile: File, destDir: File) {
        destDir.mkdirs()
        val destCanonical = destDir.canonicalPath
        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                val outFile = File(destDir, entry.name)
                // Zip-slip guard: entries must stay inside the target tree.
                if (!outFile.canonicalPath.startsWith(destCanonical + File.separator) &&
                    outFile.canonicalPath != destCanonical
                ) {
                    throw IllegalStateException("Unsafe zip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { output ->
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun notifyOutcome(context: Context, success: Boolean) {
        try {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.kokoro_download_channel_name),
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(
                    if (success) android.R.drawable.stat_sys_download_done
                    else android.R.drawable.stat_notify_error
                )
                .setContentTitle(
                    context.getString(
                        if (success) R.string.kokoro_download_complete_title
                        else R.string.kokoro_download_failed_title
                    )
                )
                .setContentText(
                    context.getString(
                        if (success) R.string.kokoro_download_complete_text
                        else R.string.kokoro_download_failed_text
                    )
                )
                .setAutoCancel(true)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.w(TAG, "Could not post Kokoro download notification: ${e.message}")
        }
    }
}
