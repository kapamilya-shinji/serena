package com.kapamilya.serena.filemanager.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

/** Why something could not be done. The screen turns each one into a plain sentence. */
enum class Reason { DENIED, GONE, EXISTS, NO_SPACE, INTO_ITSELF, ALREADY_THERE, NOT_REMOVED, INCOMPLETE, PROTECTED, OTHER }

class FileProblem(val reason: Reason, cause: Throwable? = null) : IOException(if (cause == null) reason.name else "$reason: $cause", cause)

/** The person pressed "stop". */
class Stopped : IOException("stopped")

/** One file or folder. [parent] is null only for the top of a storage. */
class Entry(
    val backend: Backend,
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
    val parent: Entry?,
    /** Provider flags of a document (only used for folders picked in the system picker). */
    val flags: Int = 0
) {
    val key: String get() = backend.id + "|" + id
    val isRoot: Boolean get() = parent == null

    /** Names from the top of the storage down to this entry (the top itself is not included). */
    fun pathNames(): List<String> {
        val out = ArrayDeque<String>()
        var e: Entry? = this
        while (e != null && e.parent != null) { out.addFirst(e.name); e = e.parent }
        return out.toList()
    }

    fun isInside(folder: Entry): Boolean {
        var e: Entry? = this
        while (e != null) { if (e.key == folder.key) return true; e = e.parent }
        return false
    }

    override fun equals(other: Any?) = other is Entry && other.key == key
    override fun hashCode() = key.hashCode()
}

/**
 * A place files live in: phone storage or an SD card (plain files), or one folder that the person picked
 * in the system picker. Every call may throw [FileProblem]; none of them ever overwrites something.
 */
interface Backend {
    val id: String
    val root: Entry
    fun list(dir: Entry): List<Entry>
    fun find(dir: Entry, name: String): Entry?
    fun createDir(dir: Entry, name: String): Entry
    /** Makes a new empty file. Fails when the name is taken. */
    fun createFile(dir: Entry, name: String): Entry
    fun openIn(e: Entry): InputStream
    fun openOut(e: Entry): OutputStream
    fun rename(e: Entry, newName: String): Entry
    /** Moves without copying. Null when this place cannot do that, so the caller copies instead. */
    fun moveWithin(e: Entry, dest: Entry, newName: String): Entry?
    /** Deletes one file or one empty folder. */
    fun delete(e: Entry)
    fun setModified(e: Entry, time: Long)
    /** Free bytes, or -1 when unknown. */
    fun freeSpace(dir: Entry): Long
    /** Whether a copy is made under a temporary name first and renamed when complete. */
    val copiesUnderTempName: Boolean
}

/** Phone storage and SD cards, through ordinary files. */
class FileBackend(private val top: File, label: String) : Backend {
    override val id = "file:" + top.path
    override val root = Entry(this, top.path, label, true, 0, 0, null)
    override val copiesUnderTempName = true

    fun file(e: Entry) = File(e.id)

    private fun entry(f: File, parent: Entry): Entry {
        val dir = f.isDirectory && !Files.isSymbolicLink(f.toPath())
        return Entry(this, f.path, f.name, dir, if (dir) 0 else f.length(), f.lastModified(), parent)
    }

    /** The entry for a file below the top of this storage, or null when it is not there. */
    fun entryFor(f: File): Entry? {
        val rel = f.path.removePrefix(top.path)
        if (rel == f.path) return null
        var e = root
        for (n in rel.split('/').filter { it.isNotEmpty() }) e = find(e, n) ?: return null
        return e
    }

    override fun list(dir: Entry): List<Entry> {
        val f = file(dir)
        val children = f.listFiles() ?: throw FileProblem(if (f.exists()) Reason.DENIED else Reason.GONE)
        return children.map { entry(it, dir) }
    }

    override fun find(dir: Entry, name: String): Entry? =
        File(file(dir), name).takeIf { it.exists() }?.let { entry(it, dir) }

    override fun createDir(dir: Entry, name: String): Entry {
        val f = File(file(dir), name)
        if (f.exists()) throw FileProblem(Reason.EXISTS)
        if (!f.mkdir()) throw FileProblem(failure(dir))
        return entry(f, dir)
    }

    override fun createFile(dir: Entry, name: String): Entry {
        val f = File(file(dir), name)
        val made = try { f.createNewFile() } catch (e: IOException) { throw FileProblem(failure(dir), e) }
        if (!made) throw FileProblem(Reason.EXISTS)
        return entry(f, dir)
    }

    override fun openIn(e: Entry): InputStream = file(e).inputStream()
    override fun openOut(e: Entry): OutputStream = FileOutputStream(file(e))

    override fun rename(e: Entry, newName: String): Entry {
        val parent = e.parent ?: throw FileProblem(Reason.PROTECTED)
        return relocate(e, parent, newName) ?: throw FileProblem(Reason.DENIED)
    }

    override fun moveWithin(e: Entry, dest: Entry, newName: String): Entry? = relocate(e, dest, newName)

    private fun relocate(e: Entry, dest: Entry, newName: String): Entry? {
        val from = file(e)
        val to = File(file(dest), newName)
        if (!from.exists()) throw FileProblem(Reason.GONE)
        if (from == to) return e
        if (to.exists()) {
            // Phone storage does not tell "a.txt" from "A.txt", so changing only the case looks like a
            // clash with itself. Go through a third name then.
            val sameFile = from.parentFile == to.parentFile && from.name.equals(to.name, ignoreCase = true) &&
                try { Files.isSameFile(from.toPath(), to.toPath()) } catch (_: IOException) { false }
            if (!sameFile) throw FileProblem(Reason.EXISTS)
            val between = File(from.parentFile, FileNames.tempName())
            if (!from.renameTo(between)) return null
            if (!between.renameTo(to)) { between.renameTo(from); return null }
            return entry(to, dest)
        }
        return if (from.renameTo(to)) entry(to, dest) else null
    }

    override fun delete(e: Entry) {
        val f = file(e)
        if (!f.delete() && (f.exists() || Files.isSymbolicLink(f.toPath()))) throw FileProblem(Reason.NOT_REMOVED)
    }

    override fun setModified(e: Entry, time: Long) { if (time > 0) file(e).setLastModified(time) }
    override fun freeSpace(dir: Entry): Long = file(dir).usableSpace.let { if (it <= 0) -1 else it }

    private fun failure(dir: Entry) = if (!file(dir).exists()) Reason.GONE else if (file(dir).usableSpace in 1..65536) Reason.NO_SPACE else Reason.DENIED
}
