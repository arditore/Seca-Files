package com.seca.core.files.index

import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileTypes
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One file or folder as the index saw it. */
class IndexedFile(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
    val kind: FileKind,
    /** A dot file, or anywhere under a dot folder. */
    val hidden: Boolean,
    /** Which volume root it was found under. */
    val root: String,
) {
    /** The name as search compares it: lower case, accents taken off, so `ete` finds `Été`. */
    val key: String = searchKey(name)

    val parent: String get() = path.substringBeforeLast('/')

    fun toItem(): FileItem = FileItem(path, name, isDirectory, size, modified, kind, hidden = hidden)
}

/** Every file the index found, at one moment. */
class IndexSnapshot(val files: List<IndexedFile>, val builtAt: Long, val roots: List<String>) {
    val totalFiles: Int get() = files.count { !it.isDirectory }

    companion object {
        val Empty = IndexSnapshot(emptyList(), 0L, emptyList())
    }
}

sealed interface IndexState {
    data object Empty : IndexState
    data class Building(val found: Int, val previous: IndexSnapshot?) : IndexState
    data class Ready(val snapshot: IndexSnapshot) : IndexState
}

/**
 * A list of every file on the phone's storage, kept in memory, from which search, the categories,
 * the storage chart and the duplicate finder all read.
 *
 * Built by walking the volumes, in the background, on this phone and nowhere else. One walk feeds
 * every one of those screens; each asking the disk on its own would mean four walks.
 *
 * The walk skips what no app may read since Android 11 (`Android/data`, `Android/obb`), the trash,
 * and links, which it describes but never follows, so it cannot run in a circle.
 *
 * An index is a picture of a moment, so it is refreshed whenever the app comes back to the front
 * and after every change the app makes, and anything taken from it is checked against the disk
 * before it is acted on.
 */
class FileIndex(
    private val roots: () -> List<String>,
    private val excluded: (String) -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<IndexState>(IndexState.Empty)
    val state: StateFlow<IndexState> = _state.asStateFlow()

    private val building = Mutex()

    /** The last complete picture, or null before the first walk has finished. */
    val snapshot: IndexSnapshot?
        get() = when (val s = _state.value) {
            is IndexState.Ready -> s.snapshot
            is IndexState.Building -> s.previous
            IndexState.Empty -> null
        }

    /**
     * Walks the volumes again, unless a walk finished less than [maxAgeMillis] ago.
     *
     * A second call while a walk is running waits for that walk rather than starting another.
     */
    suspend fun refresh(maxAgeMillis: Long = 0) = withContext(Dispatchers.IO) {
        building.withLock {
            val current = snapshot
            if (current != null && clock() - current.builtAt < maxAgeMillis) return@withLock
            val found = ArrayList<IndexedFile>(current?.files?.size ?: 4096)
            val roots = roots()
            var reported = 0
            for (root in roots) {
                val start = runCatching { Paths.get(root) }.getOrNull() ?: continue
                val stack = ArrayDeque<Pair<Path, Boolean>>().apply { add(start to false) }
                while (stack.isNotEmpty()) {
                    ensureActive()
                    val (dir, hiddenDir) = stack.removeLast()
                    val stream = runCatching { Files.newDirectoryStream(dir) }.getOrNull() ?: continue
                    stream.use {
                        for (child in it) {
                            val path = child.toString()
                            if (excluded(path)) continue
                            val name = child.fileName?.toString() ?: continue
                            val attrs = runCatching {
                                Files.readAttributes(child, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                            }.getOrNull() ?: continue
                            if (attrs.isSymbolicLink) continue
                            val hidden = hiddenDir || name.startsWith(".")
                            val directory = attrs.isDirectory
                            found += IndexedFile(
                                path = path,
                                name = name,
                                isDirectory = directory,
                                size = if (directory) 0L else attrs.size(),
                                modified = attrs.lastModifiedTime().toMillis(),
                                kind = if (directory) FileKind.Folder else FileTypes.kindOf(name),
                                hidden = hidden,
                                root = root,
                            )
                            if (directory) stack.add(child to hidden)
                        }
                    }
                    if (found.size - reported >= REPORT_EVERY) {
                        reported = found.size
                        _state.value = IndexState.Building(found.size, current)
                    }
                }
            }
            _state.value = IndexState.Ready(IndexSnapshot(found, clock(), roots))
        }
    }

    /**
     * Takes out what this app just removed, without waiting for the next walk, so a deleted photo
     * does not linger in a category for the seconds a walk takes.
     */
    fun forget(path: String) {
        _state.update { state ->
            if (state !is IndexState.Ready) return@update state
            val prefix = path.trimEnd('/') + "/"
            IndexState.Ready(
                IndexSnapshot(
                    state.snapshot.files.filterNot { it.path == path || it.path.startsWith(prefix) },
                    state.snapshot.builtAt,
                    state.snapshot.roots,
                ),
            )
        }
    }

    private companion object {
        const val REPORT_EVERY = 2000
    }
}

/** Lower case, decomposed, combining marks dropped: the form names and queries are compared in. */
fun searchKey(text: String): String {
    val lower = text.lowercase(Locale.ROOT)
    if (lower.all { it.code < 0x80 }) return lower
    val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
    return buildString(decomposed.length) {
        for (c in decomposed) if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) append(c)
    }
}
