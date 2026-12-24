package com.kapamilya.serena.filemanager

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import com.kapamilya.serena.filemanager.core.Entry
import com.kapamilya.serena.filemanager.core.FileNames
import com.kapamilya.serena.filemanager.core.FileProblem
import com.kapamilya.serena.filemanager.core.Kind
import com.kapamilya.serena.filemanager.core.Measure
import com.kapamilya.serena.filemanager.core.Reason

/** Turns what happened into sentences. Everything here is both shown and spoken. */
class Texts(private val c: Context) {

    fun join(parts: List<String>): String = parts.filter { it.isNotEmpty() }.joinToString(c.getString(R.string.separator))

    fun size(bytes: Long): String = if (bytes < 0) "" else Formatter.formatShortFileSize(c, bytes)
    fun date(time: Long): String = if (time <= 0) "" else
        DateUtils.formatDateTime(c, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

    fun kind(e: Entry): String = c.getString(when (Kind.of(e.name, e.isDirectory)) {
        Kind.FOLDER -> R.string.kind_folder
        Kind.IMAGE -> R.string.kind_image
        Kind.VIDEO -> R.string.kind_video
        Kind.AUDIO -> R.string.kind_audio
        Kind.PDF -> R.string.kind_pdf
        Kind.TEXT -> R.string.kind_text
        Kind.DOCUMENT -> R.string.kind_document
        Kind.SHEET -> R.string.kind_sheet
        Kind.SLIDES -> R.string.kind_slides
        Kind.ARCHIVE -> R.string.kind_archive
        Kind.APP -> R.string.kind_app
        Kind.OTHER -> R.string.kind_file
    })

    fun detail(e: Entry): String =
        if (e.isDirectory) kind(e) else join(listOf(kind(e), size(e.size), date(e.modified)))

    fun items(n: Int) = c.resources.getQuantityString(R.plurals.items, n, n)
    fun folders(n: Int) = c.resources.getQuantityString(R.plurals.folders, n, n)
    fun files(n: Int) = c.resources.getQuantityString(R.plurals.files, n, n)

    /** "photo.jpg" in quotes for one thing, "3 items" for several. */
    fun what(names: List<String>): String = if (names.size == 1) c.getString(R.string.quoted, names[0]) else items(names.size)

    fun counts(entries: List<Entry>): String {
        val dirs = entries.count { it.isDirectory }
        val files = entries.size - dirs
        return if (entries.isEmpty()) c.getString(R.string.folder_empty)
        else join(listOf(if (dirs > 0) folders(dirs) else "", if (files > 0) files(files) else ""))
    }

    fun measured(m: Measure, itself: Int): String {
        val text = join(listOf(folders(m.folders - itself), files(m.files), size(m.bytes)))
        return if (m.complete) text else c.getString(R.string.at_least, text)
    }

    /** Where something is, for example "Phone storage, Download, Trip". */
    fun path(e: Entry): String = join(listOf(e.backend.root.name) + e.pathNames())

    fun reason(r: Reason): String = c.getString(when (r) {
        Reason.DENIED -> R.string.why_denied
        Reason.GONE -> R.string.why_gone
        Reason.EXISTS -> R.string.why_exists
        Reason.NO_SPACE -> R.string.why_no_space
        Reason.INTO_ITSELF -> R.string.why_into_itself
        Reason.ALREADY_THERE -> R.string.why_already_there
        Reason.NOT_REMOVED -> R.string.why_not_removed
        Reason.INCOMPLETE -> R.string.why_incomplete
        Reason.PROTECTED -> R.string.why_protected
        Reason.OTHER -> R.string.why_other
    })

    fun reason(t: Throwable): String = reason((t as? FileProblem)?.reason ?: Reason.OTHER)

    fun badName(check: FileNames.Check): String? = when (check.bad) {
        null -> null
        FileNames.Bad.EMPTY -> c.getString(R.string.name_empty)
        FileNames.Bad.DOTS -> c.getString(R.string.name_dots)
        FileNames.Bad.TOO_LONG -> c.getString(R.string.name_too_long)
        FileNames.Bad.CHARACTER -> c.getString(R.string.name_bad_character, characterName(check.character ?: ' '))
    }

    /** Speech often skips punctuation, so the forbidden characters are named in words. */
    private fun characterName(ch: Char): String = c.getString(when (ch) {
        '/' -> R.string.char_slash
        '\\' -> R.string.char_backslash
        ':' -> R.string.char_colon
        '*' -> R.string.char_asterisk
        '?' -> R.string.char_question
        '"' -> R.string.char_quote
        '<' -> R.string.char_less
        '>' -> R.string.char_greater
        '|' -> R.string.char_bar
        else -> R.string.char_control
    })

    fun working(job: Job): String = c.getString(when (job.kind) {
        WorkKind.COPY -> R.string.working_copy
        WorkKind.MOVE -> R.string.working_move
        WorkKind.TRASH -> R.string.working_trash
        WorkKind.RESTORE -> R.string.working_restore
        WorkKind.PURGE -> R.string.working_purge
    }, what(job.names))

    /** One sentence for the result, and the list of what went wrong (empty when all is well). */
    fun result(job: Job): Pair<String, List<String>> {
        val r = job.result ?: return "" to emptyList()
        val out = ArrayList<String>()
        if (r.doneNames.isNotEmpty()) {
            val what = what(r.doneNames)
            out.add(when (job.kind) {
                WorkKind.COPY -> c.getString(R.string.done_copy, what, job.dest?.name.orEmpty())
                WorkKind.MOVE -> c.getString(R.string.done_move, what, job.dest?.name.orEmpty())
                WorkKind.TRASH -> c.getString(R.string.done_trash, what)
                WorkKind.PURGE -> c.getString(R.string.done_purge, what)
                WorkKind.RESTORE -> r.made.singleOrNull()?.parent?.let { c.getString(R.string.done_restore_to, what, it.name) }
                    ?: c.getString(R.string.done_restore, what)
            })
            if (job.kind == WorkKind.COPY || job.kind == WorkKind.MOVE) {
                val single = r.made.singleOrNull()
                if (single != null && r.doneNames.size == 1 && single.name != r.doneNames[0]) out.add(c.getString(R.string.new_name_is, single.name))
            }
            if (r.renamed.size == 1) out.add(c.getString(R.string.new_name_is, r.renamed[0].second))
            else if (r.renamed.size > 1) out.add(c.getString(R.string.some_renamed, items(r.renamed.size)))
        }
        if (r.skipped.isNotEmpty()) out.add(c.getString(R.string.done_skipped, what(r.skipped)))
        if (r.stopped) out.add(c.getString(R.string.done_stopped))
        if (r.failures.isNotEmpty()) out.add(c.getString(R.string.done_failed, what(r.failures.map { it.name })))
        return out.joinToString(" ") to r.failures.map { c.getString(R.string.failure_line, it.name, reason(it.reason)) }
    }
}
