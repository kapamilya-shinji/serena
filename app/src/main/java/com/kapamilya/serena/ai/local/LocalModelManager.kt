package com.kapamilya.serena.ai.local

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.util.Log

/**
 * Downloads, checks and deletes the on-device model files.
 * A download only ever starts from the settings screen, after the user has been told the size.
 * Android's DownloadManager does the transfer, so it keeps going in the background, survives
 * network drops and shows its own notification.
 */
object LocalModelManager {
    private const val TAG = "LocalModelManager"
    private const val KEY_DL_ID = "download_id_"
    private const val KEY_INSTALLED = "installed_"

    enum class State { NOT_DOWNLOADED, DOWNLOADING, PAUSED_OR_WAITING, INSTALLED, FAILED }

    data class Status(val state: State, val downloadedBytes: Long = 0L, val totalBytes: Long = 0L) {
        val percent: Int get() = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
    }

    fun isInstalled(ctx: Context, model: LocalAiModel): Boolean {
        refresh(ctx, model)
        val prefs = LocalAiSettings.prefs(ctx)
        val f = LocalAiSettings.modelFile(ctx, model)
        return prefs.getBoolean(KEY_INSTALLED + model.id, false) && f.exists() && f.length() > model.approxBytes * 8 / 10
    }

    /** Free bytes where the models are stored. */
    fun freeBytes(ctx: Context): Long = try {
        StatFs(LocalAiSettings.modelDir(ctx).path).availableBytes
    } catch (_: Exception) { -1L }

    fun hasRoomFor(ctx: Context, model: LocalAiModel): Boolean {
        val free = freeBytes(ctx)
        return free < 0 || free > model.approxBytes + 300_000_000L
    }

    /** Starts a download that the user asked for in the settings screen. */
    fun startDownload(ctx: Context, model: LocalAiModel, allowMobileData: Boolean): Boolean {
        return try {
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            cancelDownload(ctx, model)
            val target = LocalAiSettings.modelFile(ctx, model)
            if (target.exists()) target.delete()
            val req = DownloadManager.Request(Uri.parse(model.downloadUrl))
                .setTitle("Kapamilya Serena: ${model.displayName}")
                .setDescription(model.sizeLabel())
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(ctx, "models", model.fileName)
                .setAllowedOverMetered(allowMobileData)
                .setAllowedOverRoaming(false)
            val id = dm.enqueue(req)
            LocalAiSettings.prefs(ctx).edit()
                .putLong(KEY_DL_ID + model.id, id)
                .putBoolean(KEY_INSTALLED + model.id, false)
                .apply()
            true
        } catch (e: Exception) {
            Log.e(TAG, "startDownload failed: ${e.message}", e)
            false
        }
    }

    fun cancelDownload(ctx: Context, model: LocalAiModel) {
        val prefs = LocalAiSettings.prefs(ctx)
        val id = prefs.getLong(KEY_DL_ID + model.id, -1L)
        if (id >= 0) {
            try {
                (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id)
            } catch (_: Exception) {}
            prefs.edit().remove(KEY_DL_ID + model.id).apply()
        }
    }

    fun delete(ctx: Context, model: LocalAiModel) {
        cancelDownload(ctx, model)
        if (model.isChatModel) GemmaOnDevice.releaseEngine() else EmbeddingGemmaOnDevice.release()
        try { LocalAiSettings.modelFile(ctx, model).delete() } catch (_: Exception) {}
        LocalAiSettings.prefs(ctx).edit().putBoolean(KEY_INSTALLED + model.id, false).apply()
    }

    /** Reads the DownloadManager state and marks the model installed once the file is complete. */
    fun refresh(ctx: Context, model: LocalAiModel): Status {
        val prefs = LocalAiSettings.prefs(ctx)
        val f = LocalAiSettings.modelFile(ctx, model)
        val id = prefs.getLong(KEY_DL_ID + model.id, -1L)
        if (id < 0) {
            val installed = prefs.getBoolean(KEY_INSTALLED + model.id, false) && f.exists()
            return Status(if (installed) State.INSTALLED else State.NOT_DOWNLOADED, f.length(), f.length())
        }
        return try {
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                if (c == null || !c.moveToFirst()) {
                    prefs.edit().remove(KEY_DL_ID + model.id).apply()
                    return Status(State.NOT_DOWNLOADED)
                }
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)).let { if (it > 0) it else model.approxBytes }
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        val ok = f.exists() && f.length() > model.approxBytes * 8 / 10
                        prefs.edit().remove(KEY_DL_ID + model.id).putBoolean(KEY_INSTALLED + model.id, ok).apply()
                        Status(if (ok) State.INSTALLED else State.FAILED, f.length(), f.length())
                    }
                    DownloadManager.STATUS_FAILED -> {
                        prefs.edit().remove(KEY_DL_ID + model.id).apply()
                        Status(State.FAILED, done, total)
                    }
                    DownloadManager.STATUS_PAUSED, DownloadManager.STATUS_PENDING -> Status(State.PAUSED_OR_WAITING, done, total)
                    else -> Status(State.DOWNLOADING, done, total)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "refresh failed: ${e.message}")
            Status(State.NOT_DOWNLOADED)
        }
    }
}
