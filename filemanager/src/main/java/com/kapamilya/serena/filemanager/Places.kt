package com.kapamilya.serena.filemanager

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.FileBackend
import java.io.File

/** Where files can be, and what the app is allowed to see. */
object Places {

    /** Android 11 and later: "all files access". Before that: the ordinary storage permission. */
    fun hasAccess(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The settings screens that hold the all-files switch, the direct one first. */
    fun accessSettings(c: Context): List<Intent> {
        val own = Uri.parse("package:${c.packageName}")
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, own),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), details
        ) else listOf(details)
    }

    private var known: Map<String, FileBackend> = emptyMap()

    /** Phone storage first, then SD cards. The same storage keeps the same object. */
    @Synchronized fun storages(c: Context): List<FileBackend> {
        val found = LinkedHashMap<String, String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for (v in c.getSystemService(StorageManager::class.java).storageVolumes) {
                if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
                val dir = v.directory ?: continue
                found[dir.path] = if (v.isPrimary) c.getString(R.string.phone_storage) else v.getDescription(c)
            }
        } else {
            @Suppress("DEPRECATION")
            found[Environment.getExternalStorageDirectory().path] = c.getString(R.string.phone_storage)
            for (d in c.getExternalFilesDirs(null).orEmpty()) {
                val top = d?.path?.substringBefore("/Android/data", "") ?: continue
                if (top.isNotEmpty() && top !in found) found[top] = c.getString(R.string.sd_card)
            }
        }
        known = found.entries.associate { (path, label) ->
            path to (known[path]?.takeIf { it.root.name == label } ?: FileBackend(File(path), label))
        }
        return known.values.toList()
    }

    /** Well-known folders of the phone storage that exist, with a name people know. */
    fun shortcuts(c: Context, phone: FileBackend): List<Pair<String, Entry>> = listOf(
        Environment.DIRECTORY_DOWNLOADS to R.string.place_downloads,
        Environment.DIRECTORY_DCIM to R.string.place_camera,
        Environment.DIRECTORY_PICTURES to R.string.place_pictures,
        Environment.DIRECTORY_MOVIES to R.string.place_movies,
        Environment.DIRECTORY_MUSIC to R.string.place_music,
        "Recordings" to R.string.place_recordings,
        Environment.DIRECTORY_DOCUMENTS to R.string.place_documents
    ).mapNotNull { (name, label) ->
        phone.find(phone.root, name)?.takeIf { it.isDirectory }?.let { c.getString(label) to it }
    }

    /** Folders picked in Android's folder picker. */
    fun picked(c: Context): List<SafBackend> = c.contentResolver.persistedUriPermissions
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        .sortedBy { it.persistedTime }
        .map { SafBackend(c.contentResolver, it.uri, pickedName(c, it.uri)) }

    private fun pickedName(c: Context, tree: Uri): String {
        val doc = DocumentsContract.getTreeDocumentId(tree)
        val name = try {
            c.contentResolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, doc),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null as Bundle?, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) { null }
        return name?.takeIf { it.isNotBlank() } ?: doc.substringAfterLast('/').substringAfterLast(':').ifEmpty { doc }
    }

    fun forget(c: Context, picked: SafBackend) = try {
        c.contentResolver.releasePersistableUriPermission(picked.tree,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    } catch (_: SecurityException) {}

    private val standard = setOf("Alarms", "Audiobooks", "DCIM", "Documents", "Download", "Movies", "Music",
        "Notifications", "Pictures", "Podcasts", "Recordings", "Ringtones")

    /** Android keeps the apps' own data here; moving or deleting it breaks apps. */
    fun isAndroidFolder(e: Entry) = e.backend is FileBackend && e.isDirectory && e.parent?.isRoot == true && e.name == "Android"

    /** Folders that the phone and its apps expect to find. */
    fun isStandardFolder(e: Entry) = e.backend is FileBackend && e.isDirectory && e.parent?.isRoot == true && e.name in standard
}
