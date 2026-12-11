package com.seca.core.files.fs

import com.seca.core.files.model.FileTypes
import com.seca.core.files.model.NameProblem

/** The rules a file name has to follow, and the names given to a second copy. */
object FileNames {

    private const val MAX_BYTES = 255
    private val CardForbidden = setOf('\\', ':', '*', '?', '"', '<', '>', '|')

    /**
     * Why [name] cannot be used, or null when it can.
     *
     * [onCard] is for a memory card or a USB stick, whose FAT or exFAT file system refuses more
     * characters than the phone's own storage does. Refused here rather than left to the kernel,
     * whose answer is a bare "invalid argument" that says nothing about which character it was.
     */
    fun problemWith(name: String, onCard: Boolean = false): NameProblem? = when {
        name.isBlank() -> NameProblem.Empty
        name == "." || name == ".." -> NameProblem.Reserved
        name.any { it == '/' || it == '\u0000' } -> NameProblem.ForbiddenCharacter
        onCard && (name.any { it in CardForbidden || it.code < 0x20 } || name.endsWith(".") || name.endsWith(" ")) ->
            NameProblem.ForbiddenOnCard
        name.toByteArray(Charsets.UTF_8).size > MAX_BYTES -> NameProblem.TooLong
        else -> null
    }

    /**
     * The name a second copy takes: `report.pdf` becomes `report (1).pdf`, then `report (2).pdf`.
     *
     * The number goes before the extension so the copy still opens with the same app, and before
     * the whole of a double extension, so `backup.tar.gz` becomes `backup (1).tar.gz` rather than
     * `backup.tar (1).gz`. A name that already ends in a number in brackets counts on from it rather
     * than growing a second pair.
     */
    fun numbered(name: String, n: Int, isDirectory: Boolean = false): String {
        val ext = if (isDirectory) "" else FileTypes.extensionOf(name)
        val stem = if (ext.isEmpty()) name else name.dropLast(ext.length + 1)
        val base = Numbered.matchEntire(stem)?.groupValues?.get(1) ?: stem
        return if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext"
    }

    /** The first numbered name for which [taken] says no. */
    inline fun firstFree(name: String, isDirectory: Boolean, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        var n = 1
        while (true) {
            val candidate = numbered(name, n, isDirectory)
            if (!taken(candidate)) return candidate
            n++
        }
    }

    private val Numbered = Regex("""(.*) \((\d+)\)""")
}
