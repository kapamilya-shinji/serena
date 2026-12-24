package com.kapamilya.serena.filemanager.core

import java.io.FileOutputStream
import java.io.IOException
import java.util.Properties
import java.util.UUID

/** What to do when the target folder already holds the name. Nothing is ever silently overwritten. */
enum class Clash { KEEP_BOTH, SKIP, REPLACE }

data class Progress(
    /** Which of the chosen things is being worked on (from 0), and how many were chosen. */
    val index: Int = 0, val count: Int = 0,
    val doneFiles: Int = 0, val totalFiles: Int = 0,
    val doneBytes: Long = 0, val totalBytes: Long = 0,
    val name: String = ""
) {
    /** 0..100 over everything that was chosen. */
    val percent: Int
        get() {
            if (count <= 0) return 0
            val inner = when {
                totalBytes > 0 -> doneBytes.toDouble() / totalBytes
                totalFiles > 0 -> doneFiles.toDouble() / totalFiles
                else -> 0.0
            }.coerceIn(0.0, 1.0)
            return ((index + inner) * 100 / count).toInt().coerceIn(0, 100)
        }
}

/** Lets the screen stop the work and follow it. */
open class Control {
    @Volatile var stopRequested = false
    open fun onProgress(p: Progress) {}
    fun check() { if (stopRequested) throw Stopped() }
}

/** Remembers half-made copies, so the leftovers can be removed after the app was killed in the middle. */
interface Journal {
    fun started(temp: Entry) {}
    fun finished(temp: Entry) {}
    object None : Journal
}

class Failure(val name: String, val reason: Reason)

class WorkResult {
    /** What now exists as a result: the copies, the moved, renamed or restored items. */
    val made = ArrayList<Entry>()
    val doneNames = ArrayList<String>()
    val skipped = ArrayList<String>()
    val failures = ArrayList<Failure>()
    var stopped = false
    /** Restored under another name because the old one was taken: old name to new name. */
    val renamed = ArrayList<Pair<String, String>>()
}

class Measure(val files: Int, val folders: Int, val bytes: Long, val complete: Boolean)

/** One thing in the trash. */
class TrashItem(
    val holder: Entry, val payload: Entry, val name: String,
    val originalFolder: List<String>, val deletedAt: Long, val knowsOrigin: Boolean
)

/**
 * Copy, move, trash, restore and delete, for every kind of storage. Rules:
 * - nothing is overwritten; a clash is kept beside, skipped, or the old one goes to the trash first;
 * - the source tree is listed once before anything is written, so copying can never chase its own output;
 * - an original is removed only after its copy is complete, and only the files that were really copied.
 */
class FileWork(private val control: Control, private val journal: Journal = Journal.None) {

    private class Node(val entry: Entry, val children: List<Node>) {
        val items: Int = 1 + children.sumOf { it.items }
        val bytes: Long = maxOf(entry.size, 0) + children.sumOf { it.bytes }
    }

    private var progress = Progress()
    private fun report(p: Progress) { progress = p; control.onProgress(p) }
    private fun startCopying(tree: Node) =
        report(progress.copy(doneFiles = 0, totalFiles = tree.items, doneBytes = 0, totalBytes = tree.bytes))

    private fun scan(e: Entry, depth: Int = 0): Node {
        control.check()
        if (!e.isDirectory) return Node(e, emptyList())
        if (depth > 200) throw FileProblem(Reason.OTHER)
        return Node(e, e.backend.list(e).map { scan(it, depth + 1) })
    }

    fun measure(items: List<Entry>, deadlineMs: Long): Measure {
        val end = System.currentTimeMillis() + deadlineMs
        var files = 0; var folders = 0; var bytes = 0L; var complete = true
        val todo = ArrayDeque(items)
        while (todo.isNotEmpty()) {
            control.check()
            if (System.currentTimeMillis() > end) { complete = false; break }
            val e = todo.removeLast()
            if (e.isDirectory) {
                folders++
                try { todo.addAll(e.backend.list(e)) } catch (_: IOException) { complete = false }
            } else { files++; bytes += maxOf(e.size, 0) }
        }
        return Measure(files, folders, bytes, complete)
    }

    /** The items whose name is already taken in [dest] by something else. */
    fun clashes(items: List<Entry>, dest: Entry): List<Entry> {
        val there = dest.backend.list(dest).associateBy { it.name.lowercase() }
        return items.filter { i -> there[i.name.lowercase()]?.let { it.key != i.key } == true }
    }

    fun copy(items: List<Entry>, dest: Entry, clash: Clash) = transfer(items, dest, clash, move = false)
    fun move(items: List<Entry>, dest: Entry, clash: Clash) = transfer(items, dest, clash, move = true)

    private fun transfer(items: List<Entry>, dest: Entry, clash: Clash, move: Boolean): WorkResult {
        val result = WorkResult()
        each(items, result) { item ->
            if (dest.isInside(item)) throw FileProblem(Reason.INTO_ITSELF)
            if (move && item.parent?.key == dest.key) throw FileProblem(Reason.ALREADY_THERE)
            val old = dest.backend.find(dest, item.name)
            // Replacing makes sense only for something that was there before, is not the item itself and does
            // not contain it. In every other case both are kept.
            val canReplace = old != null && old.key != item.key && !item.isInside(old) && result.made.none { it.key == old.key }
            when {
                old == null -> place(item, dest, item.name, move)
                clash == Clash.SKIP && canReplace -> { result.skipped.add(item.name); null }
                clash == Clash.REPLACE && canReplace -> {
                    val put = putInTrash(old)
                    try { place(item, dest, item.name, move) } catch (e: IOException) {
                        if (e !is FileProblem || e.reason != Reason.NOT_REMOVED) try { takeOut(put) } catch (_: IOException) {}
                        throw e
                    }
                }
                else -> place(item, dest, freeName(dest, item), move)
            }
        }
        return result
    }

    private fun freeName(dest: Entry, item: Entry): String {
        val taken = dest.backend.list(dest).mapTo(HashSet()) { it.name.lowercase() }
        return FileNames.unique(item.name, item.isDirectory) { it.lowercase() in taken }
    }

    private fun place(item: Entry, dest: Entry, name: String, move: Boolean): Entry {
        if (move && item.backend.id == dest.backend.id) {
            item.backend.moveWithin(item, dest, name)?.let { return it }
        }
        val tree = scan(item)
        startCopying(tree)
        val free = dest.backend.freeSpace(dest)
        if (free in 0 until tree.bytes) throw FileProblem(Reason.NO_SPACE)
        val copy = copyTree(tree, dest, name, sync = move)
        if (move) remove(tree)
        return copy
    }

    private fun copyTree(tree: Node, dest: Entry, name: String, sync: Boolean): Entry {
        val b = dest.backend
        val firstName = if (b.copiesUnderTempName) FileNames.tempName() else name
        var made: Entry? = null
        try {
            val copy = copyNode(tree, dest, firstName, sync) { made = it; if (b.copiesUnderTempName) journal.started(it) }
            return if (b.copiesUnderTempName) b.rename(copy, name).also { journal.finished(copy) } else copy
        } catch (e: Exception) {
            // Remove only what this copy itself made.
            made?.let { m ->
                try { removeMade(m); journal.finished(m) } catch (_: IOException) {}
            }
            throw asProblem(e, dest)
        }
    }

    private fun copyNode(n: Node, dest: Entry, name: String, sync: Boolean, onMade: (Entry) -> Unit): Entry {
        control.check()
        val b = dest.backend
        report(progress.copy(name = n.entry.name))
        if (n.entry.isDirectory) {
            val dir = b.createDir(dest, name)
            onMade(dir)
            for (c in n.children) copyNode(c, dir, c.entry.name, sync) {}
            b.setModified(dir, n.entry.modified)
            report(progress.copy(doneFiles = progress.doneFiles + 1))
            return dir
        }
        // Open the source first: when it cannot be read, nothing is made.
        n.entry.backend.openIn(n.entry).use { input ->
            val file = b.createFile(dest, name)
            onMade(file)
            var count = 0L
            b.openOut(file).use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    control.check()
                    val r = input.read(buf)
                    if (r < 0) break
                    out.write(buf, 0, r)
                    count += r
                    report(progress.copy(doneBytes = progress.doneBytes + r))
                }
                out.flush()
                // Before an original is deleted, its copy must really be on the storage.
                if (sync && out is FileOutputStream) try { out.fd.sync() } catch (_: IOException) {}
            }
            if (count < n.entry.size) throw FileProblem(Reason.INCOMPLETE)
            b.setModified(file, n.entry.modified)
            report(progress.copy(doneFiles = progress.doneFiles + 1))
            return Entry(b, file.id, file.name, false, count, n.entry.modified, dest, file.flags)
        }
    }

    /** Deletes exactly the listed files, then the folders if they are empty by then. */
    private fun remove(n: Node) {
        n.children.forEach { remove(it) }
        try { n.entry.backend.delete(n.entry) } catch (e: Exception) { throw FileProblem(Reason.NOT_REMOVED, e) }
    }

    private fun removeMade(e: Entry) {
        if (e.isDirectory) e.backend.list(e).forEach { removeMade(it) }
        e.backend.delete(e)
    }

    // ---- Trash -------------------------------------------------------------------------------------------

    fun trash(items: List<Entry>): WorkResult {
        val result = WorkResult()
        each(items, result) { item -> putInTrash(item).payload }
        return result
    }

    private fun putInTrash(item: Entry): TrashItem {
        val b = item.backend
        val parent = item.parent ?: throw FileProblem(Reason.PROTECTED)
        if (isTrash(item)) throw FileProblem(Reason.PROTECTED)
        val bin = b.find(b.root, TRASH) ?: b.createDir(b.root, TRASH).also {
            // Keeps thrown away pictures out of the gallery.
            try { b.createFile(it, ".nomedia") } catch (_: IOException) {}
        }
        val now = System.currentTimeMillis()
        val holder = b.createDir(bin, now.toString(36) + "-" + UUID.randomUUID().toString().take(8))
        var arrived = false
        try {
            val origin = parent.pathNames()
            val info = Properties().apply {
                setProperty("name", item.name)
                setProperty("folder", origin.joinToString("/"))
                setProperty("deleted", now.toString())
            }
            b.openOut(b.createFile(holder, INFO)).use { info.store(it, null) }
            val files = b.createDir(holder, FILES)
            val payload = b.moveWithin(item, files, item.name) ?: run {
                val tree = scan(item)
                val free = b.freeSpace(files)
                if (free in 0 until tree.bytes) throw FileProblem(Reason.NO_SPACE)
                startCopying(tree)
                copyTree(tree, files, item.name, sync = true).also { arrived = true; remove(tree) }
            }
            arrived = true
            return TrashItem(holder, payload, item.name, origin, now, true)
        } catch (e: Exception) {
            // Once the copy is complete it stays, because parts of the original may be gone already.
            if (!arrived) try { removeMade(holder) } catch (_: IOException) {}
            throw asProblem(e, parent)
        }
    }

    fun trashItems(roots: List<Entry>): List<TrashItem> {
        val out = ArrayList<TrashItem>()
        for (root in roots) {
            val b = root.backend
            val holders = try { b.find(root, TRASH)?.let { b.list(it) } } catch (_: IOException) { null } ?: continue
            for (h in holders) {
                if (!h.isDirectory) continue
                try {
                    val payload = b.find(h, FILES)?.let { b.list(it) }?.firstOrNull { !FileNames.isTemp(it.name) } ?: continue
                    val p = Properties()
                    try { b.find(h, INFO)?.let { i -> b.openIn(i).use { p.load(it) } } } catch (_: Exception) {}
                    val folder = p.getProperty("folder")
                    out.add(TrashItem(h, payload, p.getProperty("name") ?: payload.name,
                        folder.orEmpty().split('/').filter { it.isNotEmpty() && it != "." && it != ".." },
                        p.getProperty("deleted")?.toLongOrNull() ?: h.modified, folder != null))
                } catch (_: IOException) {}
            }
        }
        return out.sortedByDescending { it.deletedAt }
    }

    fun restore(items: List<TrashItem>): WorkResult {
        val result = WorkResult()
        run(items.map { it.name to it }, result) { t -> takeOut(t).also { if (it.name != t.name) result.renamed.add(t.name to it.name) } }
        return result
    }

    private fun takeOut(t: TrashItem): Entry {
        val b = t.holder.backend
        var dir = b.root
        for (n in t.originalFolder) {
            val next = b.find(dir, n) ?: b.createDir(dir, n)
            // Something else has taken the folder's name in the meantime: put it in the last folder that exists.
            if (!next.isDirectory) break
            dir = next
        }
        val taken = b.list(dir).mapTo(HashSet()) { it.name.lowercase() }
        val name = FileNames.unique(t.name, t.payload.isDirectory) { it.lowercase() in taken }
        val back = place(t.payload, dir, name, move = true)
        try { removeMade(t.holder) } catch (_: IOException) {}
        return back
    }

    /** Deletes for good. */
    fun purge(items: List<TrashItem>): WorkResult {
        val result = WorkResult()
        run(items.map { it.name to it }, result) { t ->
            if (!isTrash(t.holder)) throw FileProblem(Reason.PROTECTED)
            removeMade(t.holder)
            null
        }
        return result
    }

    // ---- Small things ------------------------------------------------------------------------------------

    fun rename(item: Entry, newName: String): Entry = try {
        item.backend.rename(item, newName)
    } catch (e: Exception) { throw asProblem(e, item.parent ?: item) }

    fun newFolder(dest: Entry, name: String): Entry = try {
        dest.backend.createDir(dest, name)
    } catch (e: Exception) { throw asProblem(e, dest) }

    private fun each(items: List<Entry>, result: WorkResult, work: (Entry) -> Entry?) =
        run(items.map { it.name to it }, result, work)

    private fun <T> run(items: List<Pair<String, T>>, result: WorkResult, work: (T) -> Entry?) {
        report(Progress(0, items.size))
        items.forEachIndexed { i, (name, item) ->
            try {
                control.check()
                report(Progress(i, items.size, name = name))
                val skippedBefore = result.skipped.size
                val made = work(item)
                if (made != null) result.made.add(made)
                if (result.skipped.size == skippedBefore) result.doneNames.add(name)
            } catch (e: Stopped) {
                result.stopped = true
                return
            } catch (e: Exception) {
                result.failures.add(Failure(name, asProblem(e, null).let { (it as? FileProblem)?.reason ?: Reason.OTHER }))
            }
        }
    }

    private fun asProblem(e: Exception, dir: Entry?): IOException = when (e) {
        is FileProblem -> e
        is Stopped -> e
        is SecurityException -> FileProblem(Reason.DENIED, e)
        else -> {
            val text = generateSequence<Throwable>(e) { it.cause }.take(5).joinToString { it.message.orEmpty() }
            val free = try { dir?.backend?.freeSpace(dir) ?: -1 } catch (_: Exception) { -1 }
            FileProblem(when {
                "ENOSPC" in text || "No space left" in text || free in 0..65536 -> Reason.NO_SPACE
                "EACCES" in text || "EPERM" in text || "Permission denied" in text || "EROFS" in text -> Reason.DENIED
                e is java.io.FileNotFoundException || "ENOENT" in text -> Reason.GONE
                else -> Reason.OTHER
            }, e)
        }
    }

    companion object {
        const val TRASH = ".KapamilyaSerenaTrash"
        private const val INFO = "info.properties"
        private const val FILES = "files"

        /** The trash folder itself or anything in it. */
        fun isTrash(e: Entry): Boolean = e.pathNames().firstOrNull()?.equals(TRASH, ignoreCase = true) == true
    }
}

/** Looks for names below some folders. */
class Search(private val control: Control) {
    class Found(val items: List<Entry>, val more: Boolean, val stopped: Boolean)

    fun run(from: List<Entry>, query: String, hidden: Boolean, limit: Int, onCount: (Int) -> Unit): Found {
        val words = FileNames.words(query)
        val found = ArrayList<Entry>()
        val todo = ArrayDeque(from)
        val seen = HashSet<String>()
        while (todo.isNotEmpty()) {
            if (control.stopRequested) return Found(found, false, true)
            val dir = todo.removeFirst()
            if (!seen.add(dir.key)) continue
            val children = try { dir.backend.list(dir) } catch (_: Exception) { continue }
            for (c in children) {
                if (FileWork.isTrash(c) || FileNames.isTemp(c.name) || (!hidden && c.name.startsWith("."))) continue
                if (words.isNotEmpty() && FileNames.matches(c.name, words)) {
                    found.add(c)
                    onCount(found.size)
                    if (found.size >= limit) return Found(found, true, false)
                }
                if (c.isDirectory) todo.addLast(c)
            }
        }
        return Found(found, false, false)
    }
}
