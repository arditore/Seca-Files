package com.seca.core.files.fs

import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileTypes
import java.io.File
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What reading a folder gave: its entries, or the reason there are none to show. */
sealed interface Listing {
    data class Entries(val items: List<FileItem>) : Listing
    data class Failed(val error: FileError) : Listing
}

/**
 * Reads the phone's storage through the file system, as "All files access" allows.
 *
 * One directory stream and one `stat` per entry, through `java.nio`: `File.listFiles()` followed by
 * `isDirectory()`, `length()` and `lastModified()` costs three system calls per entry, which on a
 * folder of five thousand photos is the difference between a list that appears and one that is
 * waited for. Symbolic links are described, never followed, so a link cannot lead a walk in a loop.
 */
class LocalFileSystem {

    suspend fun list(dir: String, showHidden: Boolean): Listing = withContext(Dispatchers.IO) {
        val folder = File(dir)
        if (!folder.exists()) return@withContext Listing.Failed(FileError.NotFound(dir))
        if (!folder.isDirectory) return@withContext Listing.Failed(FileError.Io(dir, "not a folder"))
        if (!folder.canRead()) return@withContext Listing.Failed(FileError.AccessDenied(dir))
        try {
            val items = ArrayList<FileItem>()
            Files.newDirectoryStream(folder.toPath()).use { stream: DirectoryStream<Path> ->
                for (child in stream) {
                    ensureActive()
                    val name = child.fileName?.toString() ?: continue
                    if (!showHidden && name.startsWith(".")) continue
                    describe(child, name)?.let(items::add)
                }
            }
            Listing.Entries(items)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Listing.Failed(FileError.from(e, dir))
        }
    }

    /** The entry at [path] as it is now, or null when there is none. */
    fun stat(path: String): FileItem? {
        val p = runCatching { Paths.get(path) }.getOrNull() ?: return null
        return describe(p, p.fileName?.toString() ?: path)
    }

    /** How many entries a folder holds, hidden ones left out unless asked for; null when it cannot be read. */
    fun childCount(path: String, showHidden: Boolean): Int? = runCatching {
        Files.newDirectoryStream(Paths.get(path)).use { stream ->
            stream.count { showHidden || it.fileName?.toString()?.startsWith(".") != true }
        }
    }.getOrNull()

    /**
     * The size of everything under [path], for a folder's details and the trash.
     *
     * Walked rather than asked of anything: no file system on Android keeps a folder's total.
     */
    suspend fun totalSize(path: String): Long = withContext(Dispatchers.IO) {
        var total = 0L
        val stack = ArrayDeque<File>().apply { add(File(path)) }
        while (stack.isNotEmpty()) {
            ensureActive()
            val current = stack.removeLast()
            val attrs = runCatching {
                Files.readAttributes(current.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            }.getOrNull() ?: continue
            if (attrs.isDirectory) current.listFiles()?.let { stack.addAll(it) } else total += attrs.size()
        }
        total
    }

    private fun describe(path: Path, name: String): FileItem? {
        val attrs = runCatching {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull() ?: return null
        val file = path.toFile()
        // A link is shown as what it points to when that can be read, and as a plain entry otherwise.
        val directory = attrs.isDirectory || (attrs.isSymbolicLink && file.isDirectory)
        return FileItem(
            path = file.absolutePath,
            name = name,
            isDirectory = directory,
            size = if (directory) 0L else attrs.size(),
            modified = attrs.lastModifiedTime().toMillis(),
            kind = if (directory) FileKind.Folder else FileTypes.kindOf(name),
            mimeType = if (directory) FileItem.DIRECTORY_MIME else FileTypes.mimeOf(name),
            hidden = name.startsWith("."),
            writable = file.canWrite(),
        )
    }
}
