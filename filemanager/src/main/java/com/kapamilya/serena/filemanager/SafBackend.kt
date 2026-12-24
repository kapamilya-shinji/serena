package com.kapamilya.serena.filemanager

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import com.kapamilya.serena.filemanager.core.Backend
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.FileNames
import com.kapamilya.serena.filemanager.core.FileProblem
import com.kapamilya.serena.filemanager.core.Reason
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/**
 * One folder that the person picked in Android's own folder picker (Storage Access Framework).
 * This works without the all-files permission, and also reaches USB drives.
 */
class SafBackend(private val resolver: ContentResolver, val tree: Uri, label: String) : Backend {
    override val id = "saf:$tree"
    override val root = Entry(this, DocumentsContract.getTreeDocumentId(tree), label, true, 0, 0, null)

    // Providers decide the final name and cannot always rename, so a copy gets its real name at once.
    override val copiesUnderTempName = false

    fun uri(e: Entry): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, e.id)

    private inline fun <T> guarded(work: () -> T): T = try {
        work()
    } catch (e: SecurityException) { throw FileProblem(Reason.DENIED, e)
    } catch (e: FileNotFoundException) { throw FileProblem(Reason.GONE, e)
    } catch (e: IllegalArgumentException) { throw FileProblem(Reason.GONE, e)
    } catch (e: IllegalStateException) { throw FileProblem(Reason.OTHER, e)
    } catch (e: UnsupportedOperationException) { throw FileProblem(Reason.DENIED, e) }

    private fun read(c: Cursor, parent: Entry?): Entry {
        val dir = c.getString(2) == Document.MIME_TYPE_DIR
        return Entry(this, c.getString(0), c.getString(1) ?: c.getString(0), dir,
            if (dir) 0 else if (c.isNull(3)) -1 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4), parent, c.getInt(5))
    }

    private fun query(uri: Uri, parent: Entry?): List<Entry> = guarded {
        val cursor = resolver.query(uri, COLUMNS, null as Bundle?, null) ?: throw FileProblem(Reason.GONE)
        cursor.use { c -> ArrayList<Entry>(c.count).apply { while (c.moveToNext()) add(read(c, parent)) } }
    }

    override fun list(dir: Entry): List<Entry> =
        query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir.id), dir)

    override fun find(dir: Entry, name: String): Entry? {
        val all = list(dir)
        return all.firstOrNull { it.name == name } ?: all.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    private fun create(dir: Entry, name: String, mime: String): Entry {
        // Some providers answer a clash by quietly choosing another name; ask first.
        if (find(dir, name) != null) throw FileProblem(Reason.EXISTS)
        return guarded {
            val made = DocumentsContract.createDocument(resolver, uri(dir), mime, name) ?: throw FileProblem(Reason.DENIED)
            query(made, dir).firstOrNull() ?: throw FileProblem(Reason.GONE)
        }
    }

    override fun createDir(dir: Entry, name: String) = create(dir, name, Document.MIME_TYPE_DIR)

    // The type must fit the extension, or the provider adds another extension to the name.
    override fun createFile(dir: Entry, name: String) = create(dir, name,
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(FileNames.extension(name)) ?: "application/octet-stream")

    override fun openIn(e: Entry): InputStream =
        guarded { resolver.openInputStream(uri(e)) ?: throw FileProblem(Reason.GONE) }

    override fun openOut(e: Entry): OutputStream =
        guarded { resolver.openOutputStream(uri(e), "w") ?: throw FileProblem(Reason.DENIED) }

    override fun rename(e: Entry, newName: String): Entry {
        val parent = e.parent ?: throw FileProblem(Reason.PROTECTED)
        if (e.flags and Document.FLAG_SUPPORTS_RENAME == 0) throw FileProblem(Reason.DENIED)
        if (find(parent, newName)?.let { it.id != e.id } == true) throw FileProblem(Reason.EXISTS)
        return guarded {
            val now = DocumentsContract.renameDocument(resolver, uri(e), newName) ?: uri(e)
            query(now, parent).firstOrNull() ?: throw FileProblem(Reason.GONE)
        }
    }

    override fun moveWithin(e: Entry, dest: Entry, newName: String): Entry? {
        val from = e.parent ?: return null
        if (e.flags and Document.FLAG_SUPPORTS_MOVE == 0 || newName != e.name) return null
        if (find(dest, newName) != null) throw FileProblem(Reason.EXISTS)
        return guarded {
            val now = DocumentsContract.moveDocument(resolver, uri(e), uri(from), uri(dest)) ?: return null
            query(now, dest).firstOrNull() ?: throw FileProblem(Reason.GONE)
        }
    }

    override fun delete(e: Entry) {
        // A provider deletes a folder with everything in it. Never let it take something that was not listed.
        if (e.isDirectory && list(e).isNotEmpty()) throw FileProblem(Reason.NOT_REMOVED)
        val done = guarded { DocumentsContract.deleteDocument(resolver, uri(e)) }
        if (!done) throw FileProblem(Reason.NOT_REMOVED)
    }

    override fun setModified(e: Entry, time: Long) {}
    override fun freeSpace(dir: Entry): Long = -1

    private companion object {
        val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)
    }
}
