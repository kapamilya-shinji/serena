package com.kapamilya.serena.filemanager

import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import com.kapamilya.serena.filemanager.core.Clash
import com.kapamilya.serena.filemanager.core.Control
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.FileBackend
import com.kapamilya.serena.filemanager.core.FileProblem
import com.kapamilya.serena.filemanager.core.FileWork
import com.kapamilya.serena.filemanager.core.Reason
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException

/** Behaves like Android's own provider for phone storage: renames on a clash, deletes folders with their content. */
class FakeDocuments : DocumentsProvider() {
    companion object { lateinit var top: File; var canMove = true }
    private fun file(id: String) = if (id == "top") top else File(top, id.removePrefix("top/"))
    private fun id(f: File) = if (f == top) "top" else "top/" + f.relativeTo(top).path
    private val all = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)
    private fun MatrixCursor.put(f: File) {
        if (!f.exists()) throw FileNotFoundException()
        val flags = Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or (if (canMove) Document.FLAG_SUPPORTS_MOVE else 0)
        newRow().add(Document.COLUMN_DOCUMENT_ID, id(f)).add(Document.COLUMN_DISPLAY_NAME, f.name)
            .add(Document.COLUMN_MIME_TYPE, if (f.isDirectory) Document.MIME_TYPE_DIR else "text/plain")
            .add(Document.COLUMN_SIZE, f.length()).add(Document.COLUMN_LAST_MODIFIED, f.lastModified()).add(Document.COLUMN_FLAGS, flags)
    }
    private fun free(dir: File, name: String): File { var f = File(dir, name); var n = 1; while (f.exists()) f = File(dir, "$name (${n++})"); return f }
    override fun onCreate() = true
    override fun queryRoots(p: Array<out String>?): Cursor = MatrixCursor(arrayOf())
    override fun queryDocument(d: String, p: Array<out String>?): Cursor = MatrixCursor(p ?: all).apply { put(file(d)) }
    override fun queryChildDocuments(d: String, p: Array<out String>?, order: String?): Cursor =
        MatrixCursor(p ?: all).apply { (file(d).listFiles() ?: throw FileNotFoundException()).forEach { put(it) } }
    override fun isChildDocument(parent: String, d: String) = d == parent || d.startsWith("$parent/")
    override fun openDocument(d: String, mode: String, s: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(d), ParcelFileDescriptor.parseMode(mode))
    override fun createDocument(parent: String, mime: String, name: String): String {
        val f = free(file(parent), name)
        if (mime == Document.MIME_TYPE_DIR) f.mkdir() else f.createNewFile()
        return id(f)
    }
    override fun deleteDocument(d: String) { file(d).deleteRecursively() }
    override fun renameDocument(d: String, name: String): String { val f = free(file(d).parentFile!!, name); file(d).renameTo(f); return id(f) }
    override fun moveDocument(d: String, from: String, to: String): String {
        val f = File(file(to), file(d).name)
        check(!f.exists()); file(d).renameTo(f); return id(f)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja")
class PickedFolderTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var top: File
    private lateinit var s: SafBackend
    private val work = FileWork(Control())
    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        top = tmp.newFolder("usb"); FakeDocuments.top = top; FakeDocuments.canMove = true
        // Stands in for "the person picked this folder", which only the system can grant.
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.MANAGE_DOCUMENTS)
        Robolectric.buildContentProvider(FakeDocuments::class.java).create(ProviderInfo().apply {
            authority = "test.docs"; exported = true; grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS; writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        })
        s = SafBackend(app.contentResolver, DocumentsContract.buildTreeDocumentUri("test.docs", "top"), "USB")
        for (p in listOf("a/x.txt", "a/deep/y.txt", "b/x.txt")) File(top, p).apply { parentFile!!.mkdirs(); writeText(p) }
    }
    private fun e(path: String): Entry { var x = s.root; for (n in path.split('/')) x = s.find(x, n)!!; return x }
    private fun files(root: File = top) = root.walkTopDown().filter { it.isFile && FileWork.TRASH !in it.path }.map { it.relativeTo(root).path }.toSortedSet().toList()

    @Test fun listing() {
        assertEquals(listOf("a", "b"), s.list(s.root).map { it.name }.sorted())
        assertEquals(listOf("a", "deep", "y.txt"), e("a/deep/y.txt").pathNames())
        assertEquals("a/x.txt", s.openIn(e("a/x.txt")).use { it.reader().readText() })
    }

    @Test fun copyKeepsBoth() {
        val r = work.copy(listOf(e("a/x.txt"), e("a/deep")), e("b"), Clash.KEEP_BOTH)
        assertEquals(r.failures.map { it.reason }.toString(), 0, r.failures.size)
        assertEquals(listOf("a/deep/y.txt", "a/x.txt", "b/deep/y.txt", "b/x (1).txt", "b/x.txt"), files())
        assertEquals("b/x.txt", File(top, "b/x.txt").readText()); assertEquals("a/x.txt", File(top, "b/x (1).txt").readText())
    }

    @Test fun trashRestoreAndPurgeWithAndWithoutMoving() {
        for (move in listOf(true, false)) {
            FakeDocuments.canMove = move
            assertEquals(0, work.trash(listOf(e("a"))).failures.size)
            assertEquals(listOf("b/x.txt"), files())
            val t = work.trashItems(listOf(s.root)).single()
            assertEquals("a", t.name); assertTrue(t.knowsOrigin)
            val r = work.restore(listOf(t)); assertEquals(r.failures.map { it.reason }.toString(), 0, r.failures.size)
            assertEquals(listOf("a/deep/y.txt", "a/x.txt", "b/x.txt"), files())
            assertEquals(0, work.trashItems(listOf(s.root)).size)
        }
        work.trash(listOf(e("a/x.txt"))); assertEquals(0, work.purge(work.trashItems(listOf(s.root))).failures.size)
        assertEquals(listOf(".nomedia"), File(top, FileWork.TRASH).list()!!.toList())
    }

    @Test fun moveToThePhoneAndBack() {
        val phone = tmp.newFolder("phone"); val p = FileBackend(phone, "Phone")
        assertEquals(0, work.move(listOf(e("a")), p.root, Clash.KEEP_BOTH).failures.size)
        assertEquals(listOf("a/deep/y.txt", "a/x.txt"), files(phone)); assertEquals(listOf("b/x.txt"), files())
        val r = work.move(listOf(p.entryFor(File(phone, "a/x.txt"))!!), e("b"), Clash.REPLACE)
        assertEquals(0, r.failures.size)
        assertEquals("a/x.txt", File(top, "b/x.txt").readText())
        assertEquals("b/x.txt", File(top, FileWork.TRASH).walkTopDown().first { it.name == "x.txt" }.readText())
    }

    @Test fun renamingNeverTakesAnotherName() {
        assertEquals("z.txt", work.rename(e("a/x.txt"), "z.txt").name)
        try { work.rename(e("a/z.txt"), "deep"); fail() } catch (p: FileProblem) { assertEquals(Reason.EXISTS, p.reason) }
        try { work.newFolder(s.root, "a"); fail() } catch (p: FileProblem) { assertEquals(Reason.EXISTS, p.reason) }
        assertEquals("会議", work.newFolder(s.root, "会議").name)
    }

    @Test fun aFolderThatIsNotEmptyIsNotDeleted() {
        try { s.delete(e("a")); fail() } catch (p: FileProblem) { assertEquals(Reason.NOT_REMOVED, p.reason) }
        assertEquals(3, files().size)
    }

    @Test fun aPlaceThatIsGoneSaysSo() {
        val gone = e("a"); File(top, "a").deleteRecursively()
        try { s.list(gone); fail() } catch (_: FileProblem) {}
    }
}
