package com.seca.core.files.index

import com.seca.core.files.engine.ContentHasher
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Files with the same content. */
data class DuplicateGroup(val size: Long, val hash: String, val files: List<IndexedFile>) {
    /** What deleting all copies but one would free. */
    val wastedBytes: Long get() = size * (files.size - 1)
}

data class DuplicateProgress(val doneBytes: Long, val totalBytes: Long, val doneFiles: Int, val totalFiles: Int) {
    val fraction: Float get() = if (totalBytes <= 0) 0f else (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

/**
 * Finds files with identical content, without reading more than it has to.
 *
 * Three sieves, each cheaper than the next is expensive: files are first grouped by size, which
 * costs nothing as the index knows it; files that share a size are then compared on a fingerprint
 * of their size, head and tail; only files that still agree are read in full. On a phone that
 * holds a few hundred gigabytes, the last sieve usually reads a few hundred megabytes.
 *
 * Two names for the same file on disk (a hard link) are not duplicates, since deleting one frees
 * nothing, and are left out when the file system says which they are.
 */
class DuplicateFinder(private val hasher: ContentHasher = ContentHasher.Default) {

    suspend fun find(
        files: List<IndexedFile>,
        includeHidden: Boolean = false,
        minSize: Long = MIN_SIZE,
        progress: (DuplicateProgress) -> Unit = {},
    ): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val bySize = files.asSequence()
            .filter { !it.isDirectory && it.size >= minSize && (includeHidden || !it.hidden) }
            .groupBy { it.size }
            .filterValues { it.size > 1 }
            .mapValues { (_, same) -> withoutHardLinks(same) }
            .filterValues { it.size > 1 }

        val totalFiles = bySize.values.sumOf { it.size }
        val totalBytes = bySize.values.sumOf { group -> group.sumOf { readCost(it.size) } }
        var doneBytes = 0L
        var doneFiles = 0
        val report = { progress(DuplicateProgress(doneBytes, totalBytes, doneFiles, totalFiles)) }
        report()

        val groups = ArrayList<DuplicateGroup>()
        for ((size, sameSize) in bySize) {
            // Small files are read whole at once: their sample would be the whole file anyway.
            val candidates = if (size <= SAMPLE * 2) {
                listOf(sameSize)
            } else {
                sameSize.groupBy { file ->
                    ensureActive()
                    val key = fingerprint(file) { hasher.sample(it, size, SAMPLE) }
                    doneBytes += SAMPLE * 2
                    report()
                    key
                }.filterKeys { it != null }.values.filter { it.size > 1 }
            }
            // The files the second sieve set apart are done: they will not be read in full.
            val setApart = sameSize.size - candidates.sumOf { it.size }
            doneBytes += setApart * size
            doneFiles += setApart
            for (candidate in candidates) {
                val byContent = candidate.groupBy { file ->
                    ensureActive()
                    val key = fingerprint(file) { hasher.full(it) }
                    doneBytes += size
                    doneFiles += 1
                    report()
                    key
                }
                for ((hash, same) in byContent) {
                    if (hash != null && same.size > 1) groups += DuplicateGroup(size, hash, same.sortedBy { it.path })
                }
            }
        }
        doneBytes = totalBytes
        doneFiles = totalFiles
        report()
        groups.sortedByDescending { it.wastedBytes }
    }

    /**
     * The hash of [file] as it is now, or null when it is gone or changed size since the index saw
     * it: a file that no longer matches the index is left out, not guessed at.
     */
    private inline fun fingerprint(file: IndexedFile, hash: (File) -> ByteArray): String? {
        val disk = File(file.path)
        if (!disk.isFile || disk.length() != file.size) return null
        return try {
            hash(disk).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun withoutHardLinks(files: List<IndexedFile>): List<IndexedFile> {
        val seen = HashSet<Any>()
        return files.filter { file ->
            val inode = runCatching {
                Files.getAttribute(Paths.get(file.path), "unix:ino", LinkOption.NOFOLLOW_LINKS)
            }.getOrNull()
            inode == null || seen.add(inode)
        }
    }

    private fun readCost(size: Long): Long = if (size <= SAMPLE * 2) size else SAMPLE * 2 + size

    companion object {
        /** Below this, duplicates free too little to be worth a line on the screen. */
        const val MIN_SIZE = 1024L

        /** How much of each end the second sieve reads. */
        const val SAMPLE = 64L * 1024
    }
}
