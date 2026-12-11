package com.seca.core.files.index

import com.seca.core.files.fs.StorageVolumeInfo
import com.seca.core.files.model.FileKind

/** One slice of a volume. */
data class StorageSlice(val kind: FileKind, val bytes: Long, val count: Int)

/** A folder and everything under it. */
data class FolderSize(val path: String, val name: String, val bytes: Long, val files: Int)

/** What a volume holds, as far as this app can see. */
data class StorageBreakdown(
    val volume: StorageVolumeInfo,
    /** By kind, largest first; only kinds that are there. */
    val slices: List<StorageSlice>,
    /**
     * What is used but not visible to any app: the system, installed apps and their private data,
     * other users. Shown as one slice, honestly named, rather than spread across the others.
     */
    val unseenBytes: Long,
    val largestFolders: List<FolderSize>,
    val largestFiles: List<IndexedFile>,
    /** What the trash on this volume holds: visible to this app, but not among the files indexed. */
    val trashBytes: Long = 0,
) {
    val seenBytes: Long get() = slices.sumOf { it.bytes }
}

object StorageAnalysis {

    fun breakdown(
        snapshot: IndexSnapshot,
        volume: StorageVolumeInfo,
        trashBytes: Long = 0,
        folders: Int = 8,
        files: Int = 5,
    ): StorageBreakdown {
        val onVolume = snapshot.files.filter { it.root == volume.root }
        val slices = onVolume.asSequence()
            .filter { !it.isDirectory }
            .groupBy { it.kind }
            .map { (kind, list) -> StorageSlice(kind, list.sumOf { it.size }, list.size) }
            .filter { it.bytes > 0 }
            .sortedByDescending { it.bytes }
        val seen = slices.sumOf { it.bytes }
        return StorageBreakdown(
            volume = volume,
            slices = slices,
            unseenBytes = (volume.usedBytes - seen - trashBytes).coerceAtLeast(0),
            largestFolders = largestFolders(onVolume, volume.root, folders),
            largestFiles = onVolume.filter { !it.isDirectory }.sortedByDescending { it.size }.take(files),
            trashBytes = trashBytes,
        )
    }

    /**
     * The folders that take the most room, each counted with everything inside it.
     *
     * The folders at the top of the volume, which is where the owner can act — `DCIM`, `Download`,
     * `Movies` — and, for a top folder that is mostly one subfolder, that subfolder instead, so
     * "Android 40 GB" becomes the `WhatsApp` inside it that actually holds the 40 GB.
     */
    fun largestFolders(files: List<IndexedFile>, root: String, count: Int): List<FolderSize> {
        val prefix = root.trimEnd('/') + "/"
        val sizes = HashMap<String, LongArray>()
        for (file in files) {
            if (file.isDirectory || !file.path.startsWith(prefix)) continue
            val relative = file.path.substring(prefix.length)
            val parts = relative.split('/')
            if (parts.size < 2) continue
            for (depth in 1..minOf(2, parts.size - 1)) {
                val key = prefix + parts.take(depth).joinToString("/")
                val entry = sizes.getOrPut(key) { LongArray(2) }
                entry[0] += file.size
                entry[1] += 1
            }
        }
        val top = sizes.filterKeys { it.removePrefix(prefix).count { c -> c == '/' } == 0 }
        val chosen = top.map { (path, total) ->
            // The child that holds almost all of its parent stands in for it.
            val dominant = sizes.filterKeys { it.startsWith("$path/") && it.removePrefix("$path/").none { c -> c == '/' } }
                .maxByOrNull { it.value[0] }
                ?.takeIf { it.value[0] >= total[0] * DOMINANT_SHARE }
            val (p, t) = dominant?.toPair() ?: (path to total)
            FolderSize(p, p.substringAfterLast('/'), t[0], t[1].toInt())
        }
        return chosen.filter { it.bytes > 0 }.sortedByDescending { it.bytes }.take(count)
    }

    private const val DOMINANT_SHARE = 0.9
}
