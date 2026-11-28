package com.kapamilya.serena.speech

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.io.File

/**
 * KapamilyaKokoroModelManager
 *
 * On-demand model store for the Kokoro-82M engine used by
 * [KapamilyaKokoroSynthesizer].
 *
 * Design rules (mirrors [KapamilyaMmsModelManager]):
 * - The Kokoro weights are no longer bundled into the APK. The model
 *   package (kokoro-int8-multi-lang-v1_0 — the multi-lang int8 build,
 *   the one that still carries the Japanese voices; the v1_1 package
 *   dropped Japanese) is downloaded once from the Serena menu, in the
 *   background via WorkManager ([KapamilyaKokoroDownloadWorker]), and
 *   extracted into the app-private files directory.
 * - Integrity is pinned, not trust-on-first-use: the archive's exact
 *   size and SHA-256 are constants below and are verified after every
 *   download, before anything is extracted.
 * - A completion marker is written only after the whole package has
 *   been extracted and its key files checked, so a partial download or
 *   a half-extracted tree is always treated as "not downloaded" and
 *   the speech routes degrade exactly as they do on a build without
 *   the model.
 *
 * Kokoro-82M is Apache-2.0, so redistributing the weights as a download
 * is permitted.
 *
 * Author: Shinji Sakiyama <shinjisakiyama@gmail.com>
 * Three Core Pillars: Bayanihan • Magna Carta • Kapamilya
 */
object KapamilyaKokoroModelManager {

    private const val TAG = "KapamilyaKokoroModels"

    /**
     * Download source for the Kokoro model package (ZIP of the
     * kokoro-int8-multi-lang-v1_0 contents, files at the archive root).
     * Placeholder host: the Serena test-builds repository, the same
     * place test APKs are published. The ZIP itself is produced from
     * the upstream sherpa-onnx kokoro-int8-v1_0.tar.bz2 release; the
     * size and digest constants below describe that exact ZIP.
     */
    const val DOWNLOAD_URL =
        "https://gitlab.com/kapamilya/serena-test-builds/-/raw/main/kokoro-int8-multi-lang-v1_0.zip"

    /** Exact byte size of the package at [DOWNLOAD_URL]. */
    const val EXPECTED_SIZE_BYTES = 157_944_873L

    /** SHA-256 of the package at [DOWNLOAD_URL]. */
    const val EXPECTED_SHA256 =
        "2cb4883a26bcb9bcb94d57ca0d559bf7939b091ac1649257ca86549b0e84e26c"

    /** Unique-work name for the background download. */
    const val UNIQUE_WORK_NAME = "kapamilya_kokoro_model_download"

    private const val PREFS_NAME = "kapamilya_kokoro_download"
    private const val KEY_STATE = "state"
    private const val KEY_PROGRESS = "progress"
    private const val STATE_DOWNLOADING = "downloading"
    private const val STATE_FAILED = "failed"

    /** File written inside [modelDir] only after a fully verified install. */
    private const val MARKER_FILE = ".kokoro_complete"

    enum class State { NOT_DOWNLOADED, DOWNLOADING, DOWNLOADED, FAILED }

    /** Directory the extracted model lives in: `filesDir/kokoro/`. */
    fun modelDir(context: Context): File = File(context.filesDir, "kokoro")

    fun modelFile(context: Context): File = File(modelDir(context), "model.int8.onnx")
    fun voicesFile(context: Context): File = File(modelDir(context), "voices.bin")
    fun tokensFile(context: Context): File = File(modelDir(context), "tokens.txt")
    fun dataDir(context: Context): File = File(modelDir(context), "espeak-ng-data")

    private fun markerFile(context: Context): File = File(modelDir(context), MARKER_FILE)

    /** Staging area used by the download worker; never read by the engine. */
    fun stagingDir(context: Context): File = File(context.filesDir, "kokoro_staging")

    /**
     * True only when a download completed end to end: the marker exists
     * and the key model files are present with plausible sizes. Anything
     * partial is treated as absent.
     */
    fun isInstalled(context: Context): Boolean {
        val model = modelFile(context)
        val voices = voicesFile(context)
        val tokens = tokensFile(context)
        return markerFile(context).isFile &&
            model.isFile && model.length() > 100_000_000L &&
            voices.isFile && voices.length() > 1_000_000L &&
            tokens.isFile && tokens.length() > 0L &&
            dataDir(context).isDirectory
    }

    /** Current user-facing download state. Cheap; safe on the main thread. */
    fun state(context: Context): State {
        if (isInstalled(context)) return State.DOWNLOADED
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return when (prefs.getString(KEY_STATE, null)) {
            STATE_DOWNLOADING -> State.DOWNLOADING
            STATE_FAILED -> State.FAILED
            else -> State.NOT_DOWNLOADED
        }
    }

    /** Last reported download progress (0–100); meaningful while DOWNLOADING. */
    fun progressPercent(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_PROGRESS, 0).coerceIn(0, 100)

    /**
     * Enqueue the background download (WorkManager, unique work — a
     * second call while one is running is a no-op). Progress and the
     * terminal state are mirrored into preferences by the worker so the
     * Serena menu can present them synchronously.
     */
    fun startDownload(context: Context) {
        val appCtx = context.applicationContext
        setMirror(appCtx, STATE_DOWNLOADING, 0)
        try {
            val request = OneTimeWorkRequestBuilder<KapamilyaKokoroDownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(appCtx)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
            Log.i(TAG, "Kokoro model download enqueued")
        } catch (e: Throwable) {
            // Throwable: WorkManager initialisation problems surface as
            // Errors on some devices; degrade to FAILED, never crash.
            Log.w(TAG, "Could not enqueue Kokoro download: ${e.message}")
            setMirror(appCtx, STATE_FAILED, 0)
        }
    }

    /** Delete the downloaded model and forget the download state. */
    fun deleteModel(context: Context) {
        val appCtx = context.applicationContext
        try {
            WorkManager.getInstance(appCtx).cancelUniqueWork(UNIQUE_WORK_NAME)
        } catch (e: Throwable) {
            Log.w(TAG, "Could not cancel Kokoro download work: ${e.message}")
        }
        try {
            modelDir(appCtx).deleteRecursively()
            stagingDir(appCtx).deleteRecursively()
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete Kokoro model files: ${e.message}")
        }
        clearMirror(appCtx)
        KapamilyaKokoroSynthesizer.onModelDataChanged()
    }

    /** Worker hook: a verified install is in place. */
    internal fun onDownloadSucceeded(context: Context) {
        clearMirror(context.applicationContext)
        KapamilyaKokoroSynthesizer.onModelDataChanged()
    }

    /** Worker hook: mirror progress for the menu (throttled by the caller). */
    internal fun mirrorProgress(context: Context, percent: Int) {
        setMirror(context.applicationContext, STATE_DOWNLOADING, percent)
    }

    /** Worker hook: mirror a terminal failure for the menu. */
    internal fun mirrorFailed(context: Context) {
        setMirror(context.applicationContext, STATE_FAILED, 0)
    }

    /** Write the completion marker; called by the worker after verification. */
    internal fun writeMarker(context: Context) {
        markerFile(context).writeText("sha256=$EXPECTED_SHA256\nsize=$EXPECTED_SIZE_BYTES\n")
    }

    private fun setMirror(context: Context, state: String, progress: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STATE, state)
            .putInt(KEY_PROGRESS, progress)
            .apply()
    }

    private fun clearMirror(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_STATE)
            .remove(KEY_PROGRESS)
            .apply()
    }
}
