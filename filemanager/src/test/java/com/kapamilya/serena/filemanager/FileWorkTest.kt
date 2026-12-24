package com.kapamilya.serena.filemanager

import com.kapamilya.serena.filemanager.core.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.util.Locale

class FileWorkTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var top: File
    private lateinit var b: FileBackend
    private lateinit var work: FileWork
    private lateinit var control: Control

    @Before fun setUp() {
        top = tmp.newFolder("phone")
        b = FileBackend(top, "Phone")
        control = Control()
        work = FileWork(control)
    }

    private fun write(path: String, text: String = path): File =
        File(top, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun e(path: String): Entry = b.entryFor(File(top, path))!!
    private fun dir(path: String): Entry { File(top, path).mkdirs(); return e(path) }
    private fun read(path: String) = File(top, path).readText()
    private fun has(path: String) = File(top, path).exists()
    /** Everything outside the trash, to see that nothing is left over. */
    private fun tree(root: File = top) = root.walkTopDown().filter { it.isFile && FileWork.TRASH !in it.path }.map { it.relativeTo(root).path }.toSortedSet().toList()

    @Test fun copiesAFolderAndKeepsTheOriginal() {
        write("a/x.txt"); write("a/deep/y.txt"); File(top, "a/x.txt").setLastModified(1_000_000_000_000)
        val r = work.copy(listOf(e("a")), dir("b"), Clash.KEEP_BOTH)
        assertEquals(emptyList<Failure>(), r.failures)
        assertEquals(listOf("a/deep/y.txt", "a/x.txt", "b/a/deep/y.txt", "b/a/x.txt"), tree())
        assertEquals("a/deep/y.txt", read("b/a/deep/y.txt"))
        assertEquals(1_000_000_000_000, File(top, "b/a/x.txt").lastModified())
        assertEquals("a", r.made.single().name)
    }

    @Test fun neverOverwritesSilently() {
        write("a/x.txt", "new"); write("b/x.txt", "old")
        work.copy(listOf(e("a/x.txt")), e("b"), Clash.KEEP_BOTH)
        assertEquals("old", read("b/x.txt")); assertEquals("new", read("b/x (1).txt"))
        val r = work.copy(listOf(e("a/x.txt")), e("b"), Clash.SKIP)
        assertEquals(listOf("x.txt"), r.skipped); assertEquals(0, r.doneNames.size)
        assertEquals("old", read("b/x.txt"))
    }

    @Test fun replacedFileCanBeRestored() {
        write("a/x.txt", "new"); write("b/x.txt", "old")
        val r = work.move(listOf(e("a/x.txt")), e("b"), Clash.REPLACE)
        assertEquals(0, r.failures.size)
        assertEquals("new", read("b/x.txt")); assertFalse(has("a/x.txt"))
        val t = work.trashItems(listOf(b.root)).single()
        val back = work.restore(listOf(t))
        assertEquals("x.txt" to "x (1).txt", back.renamed.single())
        assertEquals("old", read("b/x (1).txt"))
    }

    @Test fun replacingAFolderThatHoldsTheItemKeepsBoth() {
        write("A/B/A/inner.txt")
        val r = work.move(listOf(e("A/B/A")), b.root, Clash.REPLACE)
        assertEquals(0, r.failures.size)
        assertEquals(listOf("A (1)/inner.txt"), tree())
        assertTrue(has("A/B"))
    }

    @Test fun copyInTheSameFolderMakesASecondOneEvenWhenReplacing() {
        write("a/x.txt", "one")
        work.copy(listOf(e("a/x.txt")), e("a"), Clash.REPLACE)
        assertEquals(listOf("a/x (1).txt", "a/x.txt"), tree())
        assertEquals(0, work.trashItems(listOf(b.root)).size)
    }

    @Test fun twoChosenItemsWithTheSameNameBothArrive() {
        write("a/x.txt", "1"); write("b/x.txt", "2")
        for (c in Clash.values()) {
            val d = dir("to-$c")
            val r = work.copy(listOf(e("a/x.txt"), e("b/x.txt")), d, c)
            assertEquals(2, r.made.size)
            assertEquals("1", read("to-$c/x.txt")); assertEquals("2", read("to-$c/x (1).txt"))
        }
        assertEquals(0, work.trashItems(listOf(b.root)).size)
    }

    @Test fun refusesToPutAFolderIntoItself() {
        write("a/x.txt"); dir("a/b/c")
        for (r in listOf(work.copy(listOf(e("a")), e("a/b/c"), Clash.KEEP_BOTH), work.move(listOf(e("a")), e("a"), Clash.KEEP_BOTH)))
            assertEquals(Reason.INTO_ITSELF, r.failures.single().reason)
        assertEquals(listOf("a/x.txt"), tree())
    }

    @Test fun moveToTheSameFolderSaysSo() {
        write("a/x.txt")
        assertEquals(Reason.ALREADY_THERE, work.move(listOf(e("a/x.txt")), e("a"), Clash.KEEP_BOTH).failures.single().reason)
    }

    @Test fun moveBetweenStorages() {
        write("a/x.txt"); write("a/d/y.txt")
        val card = tmp.newFolder("card"); val c = FileBackend(card, "Card")
        val r = work.move(listOf(e("a")), c.root, Clash.KEEP_BOTH)
        assertEquals(0, r.failures.size)
        assertEquals(listOf("a/d/y.txt", "a/x.txt"), tree(card)); assertEquals(emptyList<String>(), tree()); assertFalse(has("a"))
    }

    @Test fun trashAndRestore() {
        write("pics/cat.jpg", "cat"); write("pics/more/dog.jpg", "dog")
        val r = work.trash(listOf(e("pics/cat.jpg"), e("pics/more")))
        assertEquals(0, r.failures.size); assertEquals(emptyList<String>(), tree())
        assertTrue(has("${FileWork.TRASH}/.nomedia"))
        val items = work.trashItems(listOf(b.root))
        assertEquals(setOf("cat.jpg", "more"), items.map { it.name }.toSet())
        assertEquals(listOf("pics"), items.first().originalFolder)
        File(top, "pics").deleteRecursively()
        work.restore(items)
        assertEquals("cat", read("pics/cat.jpg")); assertEquals("dog", read("pics/more/dog.jpg"))
        assertEquals(0, work.trashItems(listOf(b.root)).size)
        assertEquals(listOf(".nomedia"), File(top, FileWork.TRASH).list()!!.toList())
    }

    @Test fun trashItemsWithAwkwardNames() {
        for (n in listOf("info.properties", "files", "日本語 = 名前: 1.txt".replace(":", ""), "50% #!.txt")) write("d/$n", n)
        work.trash(b.list(e("d")))
        val items = work.trashItems(listOf(b.root))
        assertEquals(4, items.size); assertTrue(items.all { it.knowsOrigin })
        assertEquals(0, work.restore(items).failures.size)
        assertEquals(4, File(top, "d").list()!!.size)
    }

    @Test fun trashWithoutItsNoteStillComesBack() {
        write("d/x.txt"); work.trash(listOf(e("d/x.txt")))
        File(top, FileWork.TRASH).walkTopDown().first { it.name == "info.properties" }.delete()
        val t = work.trashItems(listOf(b.root)).single()
        assertFalse(t.knowsOrigin); work.restore(listOf(t)); assertTrue(has("x.txt"))
    }

    @Test fun aNoteCannotPointOutsideTheStorage() {
        write("d/x.txt"); work.trash(listOf(e("d/x.txt")))
        File(top, FileWork.TRASH).walkTopDown().first { it.name == "info.properties" }.writeText("name=x.txt\nfolder=../../etc\ndeleted=5\n")
        work.restore(work.trashItems(listOf(b.root)))
        assertTrue(has("etc/x.txt"))
    }

    @Test fun purgeRemovesOnlyThatItem() {
        write("a.txt"); write("b.txt"); work.trash(listOf(e("a.txt"), e("b.txt")))
        val items = work.trashItems(listOf(b.root))
        work.purge(items.filter { it.name == "a.txt" })
        assertEquals(listOf("b.txt"), work.trashItems(listOf(b.root)).map { it.name })
    }

    @Test fun theTrashCannotBeThrownAway() {
        write("a.txt"); work.trash(listOf(e("a.txt")))
        assertEquals(Reason.PROTECTED, work.trash(listOf(e(FileWork.TRASH))).failures.single().reason)
        assertEquals(Reason.PROTECTED, work.trash(listOf(b.root)).failures.single().reason)
    }

    @Test fun stoppingLeavesNoHalfCopyAndTheOriginal() {
        write("a/1.txt"); File(top, "a/2.bin").writeBytes(ByteArray(3_000_000)); write("a/3.txt")
        val card = tmp.newFolder("card"); val c = FileBackend(card, "Card")
        val stopper = object : Control() { override fun onProgress(p: Progress) { if (p.doneBytes > 1_000_000) stopRequested = true } }
        val started = ArrayList<String>(); val finished = ArrayList<String>()
        val journal = object : Journal {
            override fun started(temp: Entry) { started.add(temp.id) }
            override fun finished(temp: Entry) { finished.add(temp.id) }
        }
        val r = FileWork(stopper, journal).move(listOf(e("a")), c.root, Clash.KEEP_BOTH)
        assertTrue(r.stopped); assertEquals(0, r.doneNames.size)
        assertEquals(0, card.list()!!.size); assertEquals(3, File(top, "a").list()!!.size)
        assertEquals(1, started.size); assertEquals(started, finished)
    }

    @Test fun aBrokenReadLeavesNothingBehindAndTheOriginalStays() {
        write("a/ok.txt"); write("a/bad.txt")
        val broken = object : Backend by b {
            override fun openIn(e: Entry): InputStream = if (e.name == "bad.txt") throw java.io.IOException("EIO") else b.openIn(e)
        }
        fun wrap(x: Entry, parent: Entry?): Entry = Entry(broken, x.id, x.name, x.isDirectory, x.size, x.modified, parent)
        val listing = object : Backend by broken { override fun list(dir: Entry) = b.list(dir).map { Entry(this, it.id, it.name, it.isDirectory, it.size, it.modified, dir) } }
        val a = Entry(listing, e("a").id, "a", true, 0, 0, wrap(b.root, null))
        val card = tmp.newFolder("card"); val c = FileBackend(card, "Card")
        val r = work.move(listOf(a), c.root, Clash.KEEP_BOTH)
        assertEquals(1, r.failures.size); assertEquals(0, card.list()!!.size); assertEquals(2, File(top, "a").list()!!.size)
    }

    @Test fun renaming() {
        write("a/x.txt"); write("a/y.txt")
        assertEquals("z.txt", work.rename(e("a/x.txt"), "z.txt").name)
        try { work.rename(e("a/z.txt"), "y.txt"); fail() } catch (p: FileProblem) { assertEquals(Reason.EXISTS, p.reason) }
        assertEquals("a/y.txt", read("a/y.txt"))
        work.rename(e("a/y.txt"), "Y.txt"); assertTrue(has("a/Y.txt"))
        try { work.newFolder(b.root, "a"); fail() } catch (p: FileProblem) { assertEquals(Reason.EXISTS, p.reason) }
    }

    @Test fun linksAreNotFollowedWhenDeleting() {
        write("keep/x.txt"); dir("d")
        java.nio.file.Files.createSymbolicLink(File(top, "d/link").toPath(), File(top, "keep").toPath())
        work.trash(listOf(e("d"))); work.purge(work.trashItems(listOf(b.root)))
        assertTrue(has("keep/x.txt")); assertFalse(has("d"))
    }

    @Test fun progressRunsFromZeroToTheEnd() {
        repeat(4) { write("a/$it.bin", "x".repeat(600_000)) }
        val seen = ArrayList<Int>()
        val c = object : Control() { override fun onProgress(p: Progress) { seen.add(p.percent) } }
        FileWork(c).copy(b.list(e("a")), dir("b"), Clash.KEEP_BOTH)
        assertEquals(seen.sorted(), seen); assertEquals(0, seen.first()); assertEquals(100, seen.last())
    }

    @Test fun nameRules() {
        assertEquals(FileNames.Bad.EMPTY, FileNames.check("  ").bad)
        assertEquals(FileNames.Bad.DOTS, FileNames.check("..").bad)
        assertEquals('/', FileNames.check("a/b").character)
        assertEquals(FileNames.Bad.TOO_LONG, FileNames.check("あ".repeat(86)).bad)
        assertNull(FileNames.check("あ".repeat(85)).bad)
        assertEquals("", FileNames.extension(".nomedia")); assertEquals("gz", FileNames.extension("a.tar.GZ"))
        val long = "あ".repeat(83) + ".jpg"
        val u = FileNames.unique(long, false) { it == long }
        assertTrue(u.endsWith(" (1).jpg") && u.toByteArray().size <= 255)
        assertEquals("a.b (1)", FileNames.unique("a.b", true) { it == "a.b" })
        assertEquals("a (1).b", FileNames.unique("a.b", false) { it == "a.b" })
    }

    @Test fun orderAndSearchNames() {
        val o = FileNames.nameOrder(Locale.JAPAN)
        assertEquals(listOf("1.jpg", "2.jpg", "10.jpg", "a1", "a2", "a10", "B"), listOf("10.jpg", "B", "a10", "2.jpg", "a2", "1.jpg", "a1").sortedWith(o))
        assertTrue(FileNames.matches("カラオケ録音.wav", FileNames.words("からおけ")))
        assertTrue(FileNames.matches("ＡＢＣ 会議メモ.txt", FileNames.words("abc めも")))
        assertTrue(FileNames.matches("ガイド.pdf", FileNames.words("がいど")))
        assertFalse(FileNames.matches("abc.txt", FileNames.words("abd")))
        assertEquals(FileNames.Initial(FileNames.Group.LETTER, "か"), FileNames.initial("ガイド"))
        assertEquals(FileNames.Initial(FileNames.Group.LETTER, "E"), FileNames.initial("école"))
        assertEquals(FileNames.Group.KANJI, FileNames.initial("東京").group)
        assertEquals(FileNames.Group.DIGIT, FileNames.initial("2026").group)
    }

    @Test fun searching() {
        write("a/Song.mp3"); write("a/b/song2.mp3"); write("c/.hidden/song3.mp3"); write("song4.mp3")
        work.trash(listOf(e("song4.mp3")))
        val found = Search(control).run(listOf(b.root), "song", hidden = false, limit = 100) {}
        assertEquals(listOf("Song.mp3", "song2.mp3"), found.items.map { it.name })
        assertEquals(listOf("a", "b", "song2.mp3"), found.items[1].pathNames())
        assertEquals(3, Search(control).run(listOf(b.root), "song", true, 100) {}.items.size)
        assertTrue(Search(control).run(listOf(b.root), "song", true, 2) {}.more)
    }

    @Test fun measuring() {
        write("a/1", "12345"); write("a/b/2", "123")
        val m = work.measure(listOf(e("a")), 5000)
        assertEquals(2, m.files); assertEquals(2, m.folders); assertEquals(8L, m.bytes); assertTrue(m.complete)
    }
}
