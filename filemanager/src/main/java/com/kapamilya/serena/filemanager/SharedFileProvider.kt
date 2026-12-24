package com.kapamilya.serena.filemanager

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.FileBackend
import com.kapamilya.serena.filemanager.core.FileNames
import com.kapamilya.serena.filemanager.core.FileWork
import java.io.File
import java.io.FileNotFoundException

/**
 * Hands a single file to the app that opens or receives it. Not exported: another app can only read an
 * address that this app granted to it, one file at a time, and only for reading.
 */
class SharedFileProvider : ContentProvider() {

    private fun file(uri: Uri): File {
        val c = context ?: throw FileNotFoundException()
        val f = File(uri.path ?: throw FileNotFoundException()).canonicalFile
        val allowed = Places.storages(c).any { s ->
            val top = File(s.root.id).canonicalPath
            f.path.startsWith("$top/") && !f.path.startsWith("$top/${FileWork.TRASH}")
        }
        if (!allowed || !f.isFile) throw FileNotFoundException()
        return f
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
        val f = file(uri)
        val columns = (projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
            .filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray(), 1).apply {
            addRow(columns.map<String, Any> { if (it == OpenableColumns.SIZE) f.length() else f.name })
        }
    }

    override fun getType(uri: Uri): String = typeOf(uri.lastPathSegment.orEmpty())
    override fun onCreate() = true
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        fun typeOf(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(FileNames.extension(name)) ?: "application/octet-stream"

        fun uriOf(c: Context, e: Entry): Uri = when (val b = e.backend) {
            is SafBackend -> b.uri(e)
            else -> Uri.Builder().scheme("content").authority("${c.packageName}.shared").path((b as FileBackend).file(e).path).build()
        }
    }
}
