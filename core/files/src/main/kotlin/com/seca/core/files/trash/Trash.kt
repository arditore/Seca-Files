package com.seca.core.files.trash

import com.seca.core.files.fs.Deletion
import com.seca.core.files.fs.FileNames
import com.seca.core.files.fs.LocalFileSystem
import com.seca.core.files.fs.VolumeProvider
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileResult
import com.seca.core.files.model.FileTypes
import com.seca.core.files.model.OperationReport
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One item in the trash. */
data class TrashEntry(
    /** Stable across reads: the volume and the name the item is kept under. */
    val key: String,
    /** The name it had, which is what the owner recognises. */
    val name: String,
    /** Where it lies now, inside the trash folder. */
    val storedPath: String,
    /** Where it came from; null for an item found in the trash with no record of its origin. */
    val originalPath: String?,
    val deletedAt: Long,
    val size: Long,
    val isDirectory: Boolean,
    val volumeRoot: String,
) {
    val kind: FileKind get() = FileTypes.kindOf(name, isDirectory)
}

/** Where a restored item went, and whether a folder had to be made again for it. */
data class Restored(val path: String, val recreatedFolder: Boolean, val renamed: Boolean)

/** What to do when something already stands where an item is being restored to. */
enum class RestoreConflict {
    /** Leave everything as it is and say so: the owner is then asked. */
    Fail,

    /** Restore it beside the other one, under a numbered name. */
    KeepBoth,

    /** Put the one standing there in the trash, then restore this one in its place. */
    Replace,
}

/**
 * The trash: one folder at the root of each volume, laid out as the freedesktop.org Trash
 * specification lays it out.
 *
 * ```
 * /storage/emulated/0/.SecaTrash/
 *     .nomedia
 *     files/rapport.pdf          the item itself
 *     info/rapport.pdf.trashinfo where it came from and when
 * ```
 *
 * On the volume the item is already on, so putting it in the trash is a rename: instant for a
 * folder of ten thousand photos as for one file, and never short of space. An app-private trash
 * would have meant copying every deleted file, which is slow, needs the space twice, and fails on
 * exactly the large files people delete to make room.
 *
 * The folder is the truth. Nothing about the trash is kept anywhere else, so the list is read from
 * the disk each time and cannot disagree with it: an item removed by another app disappears from
 * the list, its record is tidied away, and an item found without a record is shown rather than
 * hidden. The trash also survives the app being reinstalled or its data cleared.
 *
 * `.nomedia` keeps galleries from showing trashed photos, which is the one thing a trash must not do.
 */
class Trash(
    private val volumes: VolumeProvider,
    private val files: LocalFileSystem,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** One change at a time: two items with the same name must not both claim the same record. */
    private val lock = Mutex()

    fun folderOn(volumeRoot: String): File = File(volumeRoot, DIR)

    /** Whether [path] is inside a trash folder, where browsing, searching and indexing do not go. */
    fun isInTrash(path: String): Boolean = path.contains("/$DIR/") || path.endsWith("/$DIR")

    /** Whether [path] can go to the trash rather than being deleted outright. */
    fun canTrash(path: String): Boolean {
        if (path.startsWith("content://") || isInTrash(path)) return false
        val volume = volumes.volumeOf(path) ?: return false
        if (path.trimEnd('/') == volume.root.trimEnd('/')) return false
        return File(volume.root).canWrite()
    }

    suspend fun moveToTrash(path: String): FileResult<TrashEntry> = withContext(Dispatchers.IO) {
        lock.withLock { moveLocked(path) }
    }

    private suspend fun moveLocked(path: String): FileResult<TrashEntry> {
        val source = File(path)
        if (!Files.exists(source.toPath(), LinkOption.NOFOLLOW_LINKS)) return FileResult.Err(FileError.NotFound(path))
        if (!canTrash(path)) return FileResult.Err(FileError.TrashUnavailable(path))
        val volume = volumes.volumeOf(path) ?: return FileResult.Err(FileError.TrashUnavailable(path))
        val (filesDir, infoDir) = try {
            ensureFolders(volume.root)
        } catch (e: Exception) {
            return FileResult.Err(FileError.TrashUnavailable(path))
        }
        val directory = source.isDirectory
        // Measured before the move, while the item is still where the owner put it.
        val size = if (directory) files.totalSize(path) else source.length()
        val deletedAt = clock()
        val info = TrashInfo(source.absolutePath, deletedAt, size)

        // The record is claimed first, with an exclusive create, so two items of the same name can
        // never end up sharing one; only then is the item moved under the name the record claimed.
        var stored = source.name
        var n = 0
        while (true) {
            // A name is free when nothing lies under it and its record could be claimed. An item
            // found without a record keeps its name: claiming a record for it would pair it with
            // somebody else's origin.
            if (!File(filesDir, stored).exists() && File(infoDir, stored + SUFFIX).createNewFile()) break
            n++
            if (n > MAX_ATTEMPTS) return FileResult.Err(FileError.Io(path, "no free name in the trash"))
            stored = FileNames.numbered(source.name, n, directory)
        }
        val record = File(infoDir, stored + SUFFIX)
        try {
            record.writeText(info.write(zone()))
        } catch (e: Exception) {
            record.delete()
            return FileResult.Err(FileError.from(e, path))
        }
        val target = File(filesDir, stored)
        return try {
            Files.move(source.toPath(), target.toPath())
            FileResult.Ok(
                TrashEntry(
                    key = keyOf(volume.root, stored),
                    name = source.name,
                    storedPath = target.absolutePath,
                    originalPath = source.absolutePath,
                    deletedAt = deletedAt,
                    size = size,
                    isDirectory = directory,
                    volumeRoot = volume.root,
                ),
            )
        } catch (e: Exception) {
            // Nothing moved, so nothing is recorded: the item is where it was.
            record.delete()
            FileResult.Err(FileError.from(e, path))
        }
    }

    /**
     * Everything in the trash on every mounted volume, newest first.
     *
     * Reading also tidies: a record whose item has gone (deleted by another app, or a move that
     * was interrupted before it happened) is removed, and an item with no record is listed with
     * its origin unknown. Either way, what is shown is what is on the disk.
     */
    suspend fun list(): List<TrashEntry> = withContext(Dispatchers.IO) {
        lock.withLock {
            volumes.volumes().flatMap { volume -> listOn(volume.root) }.sortedByDescending { it.deletedAt }
        }
    }

    private suspend fun listOn(root: String): List<TrashEntry> {
        val base = folderOn(root)
        val filesDir = File(base, FILES)
        val infoDir = File(base, INFO)
        if (!filesDir.isDirectory) return emptyList()
        val entries = mutableListOf<TrashEntry>()
        val described = mutableSetOf<String>()
        infoDir.listFiles()?.filter { it.name.endsWith(SUFFIX) }?.forEach { record ->
            val stored = record.name.removeSuffix(SUFFIX)
            val item = File(filesDir, stored)
            if (!Files.exists(item.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                record.delete()
                return@forEach
            }
            val info = runCatching { TrashInfo.parse(record.readText(), zone()) }.getOrNull()
            described += stored
            val directory = item.isDirectory
            entries += TrashEntry(
                key = keyOf(root, stored),
                name = info?.originalPath?.let { File(it).name }?.takeIf { it.isNotEmpty() } ?: stored,
                storedPath = item.absolutePath,
                originalPath = info?.originalPath,
                deletedAt = info?.deletedAt?.takeIf { it > 0 } ?: item.lastModified(),
                size = info?.size ?: if (directory) files.totalSize(item.absolutePath) else item.length(),
                isDirectory = directory,
                volumeRoot = root,
            )
        }
        filesDir.listFiles()?.filter { it.name !in described }?.forEach { item ->
            val directory = item.isDirectory
            entries += TrashEntry(
                key = keyOf(root, item.name),
                name = item.name,
                storedPath = item.absolutePath,
                originalPath = null,
                deletedAt = item.lastModified(),
                size = if (directory) files.totalSize(item.absolutePath) else item.length(),
                isDirectory = directory,
                volumeRoot = root,
            )
        }
        return entries
    }

    /**
     * Puts [entry] back where it came from.
     *
     * A folder that has since disappeared is made again, and the result says so, because the owner
     * would otherwise wonder where it came from. An item whose origin is unknown goes to the root of
     * its volume. Something already standing where it is going is handled as [onConflict] says.
     */
    suspend fun restore(entry: TrashEntry, onConflict: RestoreConflict = RestoreConflict.Fail): FileResult<Restored> =
        withContext(Dispatchers.IO) {
            lock.withLock { restoreLocked(entry, onConflict) }
        }

    private suspend fun restoreLocked(entry: TrashEntry, onConflict: RestoreConflict): FileResult<Restored> {
        val stored = File(entry.storedPath)
        if (!Files.exists(stored.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            recordOf(entry).delete()
            return FileResult.Err(FileError.NotFound(entry.storedPath))
        }
        val wanted = File(entry.originalPath ?: File(entry.volumeRoot, entry.name).absolutePath)
        val parent = wanted.parentFile ?: return FileResult.Err(FileError.Io(wanted.absolutePath, "no parent"))
        val recreated = !parent.exists()
        if (recreated && !parent.mkdirs()) return FileResult.Err(FileError.AccessDenied(parent.absolutePath))
        var target = wanted
        var renamed = false
        if (Files.exists(wanted.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            when (onConflict) {
                RestoreConflict.Fail -> return FileResult.Err(FileError.AlreadyExists(wanted.absolutePath))
                RestoreConflict.KeepBoth -> {
                    target = File(parent, FileNames.firstFree(wanted.name, entry.isDirectory) { File(parent, it).exists() })
                    renamed = true
                }
                RestoreConflict.Replace -> when (val moved = moveLocked(wanted.absolutePath)) {
                    is FileResult.Err -> return moved
                    is FileResult.Ok -> Unit
                }
            }
        }
        return try {
            Files.move(stored.toPath(), target.toPath())
            recordOf(entry).delete()
            FileResult.Ok(Restored(target.absolutePath, recreated, renamed))
        } catch (e: Exception) {
            FileResult.Err(FileError.from(e, target.absolutePath))
        }
    }

    /**
     * Removes [entry] for good.
     *
     * The record goes only once the item has: an item that could only partly be deleted stays in
     * the list, with what is left of it, rather than vanishing from the screen while still on disk.
     */
    suspend fun deleteForever(entry: TrashEntry): FileResult<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            val error = Deletion.deleteRecursively(File(entry.storedPath))
            if (error != null) return@withLock FileResult.Err(error)
            recordOf(entry).delete()
            FileResult.Ok(Unit)
        }
    }

    suspend fun empty(): OperationReport {
        var report = OperationReport()
        for (entry in list()) {
            report += when (val result = deleteForever(entry)) {
                is FileResult.Ok -> OperationReport(done = listOf(entry.storedPath))
                is FileResult.Err -> OperationReport(failures = listOf(result.error))
            }
        }
        return report
    }

    /** Deletes for good what has been in the trash longer than [maxAgeMillis]; returns how many went. */
    suspend fun purgeOlderThan(maxAgeMillis: Long): Int {
        val cutoff = clock() - maxAgeMillis
        return list().filter { it.deletedAt < cutoff }.count { deleteForever(it).isOk }
    }

    private fun recordOf(entry: TrashEntry): File =
        File(File(folderOn(entry.volumeRoot), INFO), File(entry.storedPath).name + SUFFIX)

    private fun ensureFolders(root: String): Pair<File, File> {
        val base = folderOn(root)
        val filesDir = File(base, FILES)
        val infoDir = File(base, INFO)
        if (!filesDir.isDirectory && !filesDir.mkdirs()) throw IllegalStateException("cannot create $filesDir")
        if (!infoDir.isDirectory && !infoDir.mkdirs()) throw IllegalStateException("cannot create $infoDir")
        val noMedia = File(base, ".nomedia")
        if (!noMedia.exists()) runCatching { noMedia.createNewFile() }
        return filesDir to infoDir
    }

    private fun keyOf(root: String, stored: String) = "$root|$stored"

    companion object {
        /** The trash folder's name at the root of each volume. */
        const val DIR = ".SecaTrash"
        private const val FILES = "files"
        private const val INFO = "info"
        private const val SUFFIX = ".trashinfo"
        private const val MAX_ATTEMPTS = 10_000

        /** How long an item stays in the trash when the owner lets it empty itself. */
        const val DEFAULT_RETENTION_DAYS = 30
    }
}
