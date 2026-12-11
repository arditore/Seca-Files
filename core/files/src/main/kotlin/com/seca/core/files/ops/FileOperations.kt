package com.seca.core.files.ops

import com.seca.core.files.fs.Deletion
import com.seca.core.files.fs.FileNames
import com.seca.core.files.fs.VolumeProvider
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileResult
import com.seca.core.files.model.OperationReport
import com.seca.core.files.trash.RestoreConflict
import com.seca.core.files.trash.Trash
import com.seca.core.files.trash.TrashEntry
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Everything that changes the disk: new folders, names, copies, moves, the trash, deletion.
 *
 * The rules every operation keeps:
 *
 * - **Nothing is reported done that is not.** Each step is checked against the disk afterwards,
 *   and a failure names the file it happened to.
 * - **A copy is never mistaken for a whole file before it is one.** It is written under a hidden
 *   temporary name, flushed to the storage, checked for size, and only then renamed into place.
 * - **A move never loses the original.** Across volumes it is a copy, flushed, checked, and only
 *   then is the original deleted. On one volume it is a rename, which is atomic.
 * - **Space is checked before the first byte**, not discovered missing at the last one.
 * - **What is replaced goes to the trash** where the trash is available, so "Replace" is
 *   undoable.
 */
class FileOperations(
    private val volumes: VolumeProvider,
    private val trash: Trash,
    private val journal: OperationJournal,
    private val scanner: MediaScanner,
) {
    private val _changes = MutableSharedFlow<FileChange>(extraBufferCapacity = 256)

    /** Every change this app made to the disk, as it happened. */
    val changes: SharedFlow<FileChange> = _changes.asSharedFlow()

    private fun changed(change: FileChange) {
        _changes.tryEmit(change)
    }

    suspend fun createFolder(parent: String, name: String): FileResult<String> = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        FileNames.problemWith(trimmed, onCard = onCard(parent))?.let {
            return@withContext FileResult.Err(FileError.InvalidName(parent, it))
        }
        val dir = File(parent)
        if (!dir.isDirectory) return@withContext FileResult.Err(FileError.NotFound(parent))
        val target = File(dir, trimmed)
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            return@withContext FileResult.Err(FileError.AlreadyExists(target.absolutePath))
        }
        try {
            Files.createDirectory(target.toPath())
        } catch (e: Exception) {
            return@withContext FileResult.Err(FileError.from(e, target.absolutePath))
        }
        changed(FileChange.Created(target.absolutePath))
        FileResult.Ok(target.absolutePath)
    }

    suspend fun rename(path: String, newName: String): FileResult<String> = withContext(Dispatchers.IO) {
        val source = File(path)
        val trimmed = newName.trim()
        if (trimmed == source.name) return@withContext FileResult.Ok(path)
        FileNames.problemWith(trimmed, onCard = onCard(path))?.let {
            return@withContext FileResult.Err(FileError.InvalidName(path, it))
        }
        if (!Files.exists(source.toPath(), LinkOption.NOFOLLOW_LINKS)) return@withContext FileResult.Err(FileError.NotFound(path))
        val parent = source.parentFile ?: return@withContext FileResult.Err(FileError.Io(path, "no parent"))
        val target = File(parent, trimmed)
        val onlyCase = trimmed.equals(source.name, ignoreCase = true)
        if (!onlyCase && Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            return@withContext FileResult.Err(FileError.AlreadyExists(target.absolutePath))
        }
        try {
            if (onlyCase) {
                // A memory card's file system ignores case, so `photo.jpg` to `Photo.jpg` would be a
                // rename onto itself, refused. Going through a third name works on every file system.
                val step = File(parent, ".${source.name}.seca-rename")
                Files.move(source.toPath(), step.toPath())
                Files.move(step.toPath(), target.toPath())
            } else {
                Files.move(source.toPath(), target.toPath())
            }
        } catch (e: Exception) {
            return@withContext FileResult.Err(FileError.from(e, path))
        }
        scanner.scan(listOf(path, target.absolutePath))
        changed(FileChange.Moved(path, target.absolutePath))
        FileResult.Ok(target.absolutePath)
    }

    /** Copies or moves [sources] into the folder [destination]. */
    fun transfer(
        move: Boolean,
        sources: List<String>,
        destination: String,
        resolver: ConflictResolver,
        cancel: CancelSignal = CancelSignal(),
    ): Flow<OperationEvent> = channelFlow {
        val kind = if (move) OperationKind.Move else OperationKind.Copy
        val run = Transfer(this, kind, move, resolver, cancel)
        val report = run.execute(sources, File(destination))
        send(OperationEvent.Finished(kind, report))
    }.flowOn(Dispatchers.IO)

    /** Puts [paths] in the trash. Anything that cannot go there is reported, not deleted. */
    fun moveToTrash(paths: List<String>, cancel: CancelSignal = CancelSignal()): Flow<OperationEvent> = channelFlow {
        var report = OperationReport()
        val id = journal.begin(OperationKind.Trash, paths.size, null)
        try {
            paths.forEachIndexed { index, path ->
                if (cancel.cancelled) {
                    report = report.copy(cancelled = true)
                    return@forEachIndexed
                }
                send(OperationEvent.Progress(OperationProgress(OperationKind.Trash, doneItems = index, totalItems = paths.size, current = path.substringAfterLast('/'))))
                report += when (val result = trash.moveToTrash(path)) {
                    is FileResult.Ok -> {
                        changed(FileChange.Removed(path))
                        OperationReport(done = listOf(result.value.storedPath))
                    }
                    is FileResult.Err -> OperationReport(failures = listOf(result.error))
                }
            }
        } finally {
            withContext(NonCancellable) { journal.end(id) }
            scanner.scan(paths)
        }
        send(OperationEvent.Finished(OperationKind.Trash, report))
    }.flowOn(Dispatchers.IO)

    /** Deletes [paths] for good. Only called after the owner has said they understand it cannot be undone. */
    fun deleteForever(paths: List<String>, cancel: CancelSignal = CancelSignal()): Flow<OperationEvent> = channelFlow {
        var report = OperationReport()
        paths.forEachIndexed { index, path ->
            if (cancel.cancelled) {
                report = report.copy(cancelled = true)
                return@forEachIndexed
            }
            send(OperationEvent.Progress(OperationProgress(OperationKind.Delete, doneItems = index, totalItems = paths.size, current = path.substringAfterLast('/'))))
            val error = Deletion.deleteRecursively(File(path))
            report += if (error == null) {
                changed(FileChange.Removed(path))
                OperationReport(done = listOf(path))
            } else {
                OperationReport(failures = listOf(error))
            }
        }
        scanner.scan(paths)
        send(OperationEvent.Finished(OperationKind.Delete, report))
    }.flowOn(Dispatchers.IO)

    /** Puts trashed items back, asking [resolver] when something already stands where one is going. */
    fun restore(entries: List<TrashEntry>, resolver: ConflictResolver): Flow<OperationEvent> = channelFlow {
        var report = OperationReport()
        var remembered: ConflictChoice? = null
        entries.forEachIndexed { index, entry ->
            send(OperationEvent.Progress(OperationProgress(OperationKind.Restore, doneItems = index, totalItems = entries.size, current = entry.name)))
            var result = trash.restore(entry, RestoreConflict.Fail)
            val clash = (result as? FileResult.Err)?.error as? FileError.AlreadyExists
            if (clash != null) {
                val choice = remembered ?: resolver.resolve(
                    Conflict(entry.storedPath, clash.path.orEmpty(), entry.isDirectory, File(clash.path.orEmpty()).isDirectory),
                ).also { if (it.forAll) remembered = it.choice }.choice
                result = when (choice) {
                    ConflictChoice.Skip -> null
                    ConflictChoice.KeepBoth, ConflictChoice.Merge -> trash.restore(entry, RestoreConflict.KeepBoth)
                    ConflictChoice.Replace -> trash.restore(entry, RestoreConflict.Replace)
                } ?: run {
                    report += OperationReport(skipped = 1)
                    return@forEachIndexed
                }
            }
            report += when (result) {
                is FileResult.Ok -> {
                    changed(FileChange.Created(result.value.path))
                    OperationReport(done = listOf(result.value.path))
                }
                is FileResult.Err -> OperationReport(failures = listOf(result.error))
            }
        }
        scanner.scan(report.done)
        send(OperationEvent.Finished(OperationKind.Restore, report))
    }.flowOn(Dispatchers.IO)

    /** Deletes trashed items for good. */
    fun deleteFromTrash(entries: List<TrashEntry>): Flow<OperationEvent> = channelFlow {
        var report = OperationReport()
        entries.forEachIndexed { index, entry ->
            send(OperationEvent.Progress(OperationProgress(OperationKind.EmptyTrash, doneItems = index, totalItems = entries.size, current = entry.name)))
            report += when (val result = trash.deleteForever(entry)) {
                is FileResult.Ok -> OperationReport(done = listOf(entry.storedPath))
                is FileResult.Err -> OperationReport(failures = listOf(result.error))
            }
        }
        send(OperationEvent.Finished(OperationKind.EmptyTrash, report))
    }.flowOn(Dispatchers.IO)

    private fun onCard(path: String): Boolean = volumes.volumeOf(path)?.removable == true

    private fun sameVolume(a: String, b: String): Boolean {
        val va = volumes.volumeOf(a)
        val vb = volumes.volumeOf(b)
        return va != null && va.root == vb?.root
    }

    /** One copy or move, with its counters and its remembered answers. */
    private inner class Transfer(
        private val out: ProducerScope<OperationEvent>,
        private val kind: OperationKind,
        private val move: Boolean,
        private val resolver: ConflictResolver,
        private val cancel: CancelSignal,
    ) {
        private var report = OperationReport()
        private var doneBytes = 0L
        private var totalBytes = 0L
        private var doneItems = 0
        private var totalItems = 0
        private var lastSent = 0L
        private val touched = mutableListOf<String>()

        /** "For all" answers, kept apart for folders and files: merging folders says nothing about replacing files. */
        private var forFolders: ConflictChoice? = null
        private var forFiles: ConflictChoice? = null

        suspend fun execute(sources: List<String>, destination: File): OperationReport {
            if (!destination.isDirectory) return OperationReport(failures = listOf(FileError.NotFound(destination.absolutePath)))
            val plan = mutableListOf<File>()
            for (path in sources) {
                val source = File(path)
                when {
                    !Files.exists(source.toPath(), LinkOption.NOFOLLOW_LINKS) -> report += OperationReport(failures = listOf(FileError.NotFound(path)))
                    isInside(destination, source) -> report += OperationReport(failures = listOf(FileError.IntoItself(path)))
                    move && source.parentFile?.absolutePath == destination.absolutePath -> report += OperationReport(done = listOf(path))
                    else -> plan += source
                }
            }
            // What has to be copied byte for byte: everything, unless it is a move on one volume,
            // which renames and needs no room at all.
            val renames = move && plan.isNotEmpty() && sameVolume(plan.first().absolutePath, destination.absolutePath)
            for (source in plan) {
                val (bytes, items) = measure(source)
                totalItems += items
                if (!renames) totalBytes += bytes
            }
            if (!renames) {
                val available = volumes.freeBytesAt(destination.absolutePath)
                if (totalBytes > available) {
                    return report + OperationReport(failures = listOf(FileError.NoSpace(destination.absolutePath, totalBytes, available)))
                }
            }
            val id = journal.begin(kind, plan.size, destination.absolutePath)
            try {
                for (source in plan) {
                    if (cancel.cancelled) break
                    one(source, destination)
                }
            } finally {
                withContext(NonCancellable) {
                    journal.end(id)
                    scanner.scan(touched)
                }
            }
            if (cancel.cancelled) report = report.copy(cancelled = true)
            return report
        }

        private suspend fun one(source: File, destDir: File) {
            out.ensureActive()
            if (cancel.cancelled) return
            var target = File(destDir, source.name)
            if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                if (target.absolutePath == source.absolutePath) {
                    // Copying a file into the folder it is in: the copy is the numbered one.
                    target = File(destDir, FileNames.firstFree(source.name, source.isDirectory) { File(destDir, it).exists() })
                } else {
                    val conflict = Conflict(source.absolutePath, target.absolutePath, source.isDirectory, target.isDirectory)
                    val choice = remembered(conflict) ?: resolver.resolve(conflict).also { remember(conflict, it) }.choice
                    when (choice) {
                        ConflictChoice.Skip -> {
                            report += OperationReport(skipped = 1)
                            doneItems += measure(source).second
                            return
                        }
                        ConflictChoice.KeepBoth -> target = File(destDir, FileNames.firstFree(source.name, source.isDirectory) { File(destDir, it).exists() })
                        ConflictChoice.Merge -> if (conflict.canMerge) {
                            merge(source, target)
                            return
                        } else {
                            target = File(destDir, FileNames.firstFree(source.name, source.isDirectory) { File(destDir, it).exists() })
                        }
                        ConflictChoice.Replace -> {
                            val cleared = clear(target)
                            if (cleared != null) {
                                report += OperationReport(failures = listOf(cleared))
                                return
                            }
                        }
                    }
                }
            }
            if (move && sameVolume(source.absolutePath, destDir.absolutePath)) {
                rename(source, target)
            } else if (source.isDirectory) {
                copyFolder(source, target)
            } else {
                copyFile(source, target)
            }
        }

        /** A move on one volume: one rename, however large the folder. */
        private suspend fun rename(source: File, target: File) {
            try {
                Files.move(source.toPath(), target.toPath())
                touched += source.absolutePath
                touched += target.absolutePath
                changed(FileChange.Moved(source.absolutePath, target.absolutePath))
                report += OperationReport(done = listOf(target.absolutePath))
            } catch (e: Exception) {
                report += OperationReport(failures = listOf(FileError.from(e, source.absolutePath)))
            }
            doneItems += 1
            progress(source.name, force = true)
        }

        private suspend fun merge(source: File, target: File) {
            val children = source.listFiles()?.sortedBy { it.name } ?: run {
                report += OperationReport(failures = listOf(FileError.AccessDenied(source.absolutePath)))
                return
            }
            for (child in children) {
                if (cancel.cancelled) return
                one(child, target)
            }
            if (move) removeIfEmpty(source)
        }

        private suspend fun copyFolder(source: File, target: File) {
            try {
                Files.createDirectories(target.toPath())
            } catch (e: Exception) {
                report += OperationReport(failures = listOf(FileError.from(e, target.absolutePath)))
                return
            }
            changed(FileChange.Created(target.absolutePath))
            val failuresBefore = report.failures.size
            val skippedBefore = report.skipped
            val children = source.listFiles()?.sortedBy { it.name }
            if (children == null) {
                report += OperationReport(failures = listOf(FileError.AccessDenied(source.absolutePath)))
                return
            }
            doneItems += 1
            for (child in children) {
                if (cancel.cancelled) return
                one(child, target)
            }
            target.setLastModified(source.lastModified())
            val clean = report.failures.size == failuresBefore && report.skipped == skippedBefore
            // The folder itself counts as done only when all of it arrived; it is listed among the
            // failures through its own children otherwise.
            if (clean) report += OperationReport(done = listOf(target.absolutePath))
            if (move && clean) removeIfEmpty(source)
        }

        private suspend fun copyFile(source: File, target: File) {
            val partial = File(target.parentFile, ".${target.name}.seca-part")
            journal.partialStarted(partial.absolutePath)
            try {
                FileInputStream(source).use { input ->
                    FileOutputStream(partial).use { output ->
                        val buffer = ByteArray(BUFFER)
                        while (true) {
                            if (cancel.cancelled) throw Interrupted()
                            out.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            doneBytes += read
                            progress(source.name)
                        }
                        // On the storage, not in a cache: a move deletes the original next, and a
                        // card pulled out a second later must still hold the copy.
                        output.fd.sync()
                    }
                }
                if (partial.length() != source.length()) {
                    throw java.io.IOException("copy of ${source.name} is ${partial.length()} bytes, expected ${source.length()}")
                }
                partial.setLastModified(source.lastModified())
                Files.move(partial.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                touched += target.absolutePath
                changed(FileChange.Created(target.absolutePath))
                if (move) {
                    if (source.delete()) {
                        touched += source.absolutePath
                        changed(FileChange.Moved(source.absolutePath, target.absolutePath))
                        report += OperationReport(done = listOf(target.absolutePath))
                    } else {
                        // The copy is whole; the original stays. Nothing is lost, and it is said.
                        report += OperationReport(failures = listOf(FileError.AccessDenied(source.absolutePath)))
                    }
                } else {
                    report += OperationReport(done = listOf(target.absolutePath))
                }
            } catch (e: Interrupted) {
                withContext(NonCancellable) { partial.delete() }
            } catch (e: Exception) {
                withContext(NonCancellable) { partial.delete() }
                if (e is kotlinx.coroutines.CancellationException) throw e
                report += OperationReport(failures = listOf(FileError.from(e, source.absolutePath)))
            } finally {
                withContext(NonCancellable) { journal.partialEnded(partial.absolutePath) }
            }
            doneItems += 1
            progress(source.name, force = true)
        }

        /** Makes room for a replacement: the old one goes to the trash where it can, and is deleted where it cannot. */
        private suspend fun clear(target: File): FileError? {
            if (trash.canTrash(target.absolutePath)) {
                return when (val result = trash.moveToTrash(target.absolutePath)) {
                    is FileResult.Ok -> {
                        changed(FileChange.Removed(target.absolutePath))
                        null
                    }
                    is FileResult.Err -> result.error
                }
            }
            val error = Deletion.deleteRecursively(target)
            if (error == null) changed(FileChange.Removed(target.absolutePath))
            return error
        }

        private fun removeIfEmpty(folder: File) {
            if (folder.list()?.isEmpty() == true && folder.delete()) {
                touched += folder.absolutePath
                changed(FileChange.Removed(folder.absolutePath))
            }
        }

        private fun remembered(conflict: Conflict): ConflictChoice? = if (conflict.canMerge) forFolders else forFiles

        private fun remember(conflict: Conflict, resolution: Resolution) {
            if (!resolution.forAll) return
            if (conflict.canMerge) forFolders = resolution.choice else forFiles = resolution.choice
        }

        private suspend fun progress(current: String, force: Boolean = false) {
            val now = System.nanoTime()
            if (!force && now - lastSent < PROGRESS_INTERVAL_NANOS) return
            lastSent = now
            out.send(OperationEvent.Progress(OperationProgress(kind, doneBytes, totalBytes, doneItems, totalItems, current)))
        }
    }

    private class Interrupted : Exception()

    private companion object {
        const val BUFFER = 512 * 1024
        const val PROGRESS_INTERVAL_NANOS = 100_000_000L

        /**
         * Whether [destination] is [source] or somewhere inside it. Compared name by name, so
         * `Photos 2` is not taken to be inside `Photos`.
         */
        fun isInside(destination: File, source: File): Boolean =
            source.isDirectory && destination.absoluteFile.toPath().normalize().startsWith(source.absoluteFile.toPath().normalize())

        /** Bytes and entries under [file], links not followed. */
        fun measure(file: File): Pair<Long, Int> {
            var bytes = 0L
            var items = 0
            val stack = ArrayDeque<File>().apply { add(file) }
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                items++
                if (current.isDirectory && !Files.isSymbolicLink(current.toPath())) {
                    current.listFiles()?.let { stack.addAll(it) }
                } else {
                    bytes += current.length()
                }
            }
            return bytes to items
        }
    }
}
