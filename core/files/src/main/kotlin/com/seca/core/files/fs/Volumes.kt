package com.seca.core.files.fs

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

/** One place files are kept: the phone's own storage, a memory card, a USB stick. */
data class StorageVolumeInfo(
    /** Stable for as long as the volume exists: "primary", or the card's file-system UUID. */
    val id: String,
    /** What the phone calls it, in the phone's language: "Internal shared storage", "SanDisk SD card". */
    val label: String,
    /** Where it is mounted, e.g. `/storage/emulated/0` or `/storage/1A2B-3C4D`. */
    val root: String,
    val primary: Boolean,
    val removable: Boolean,
    val totalBytes: Long,
    val freeBytes: Long,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
}

/** Where the volumes are. An interface so tests can stand a temporary folder in for a phone's storage. */
interface VolumeProvider {
    /** The volumes mounted right now. A card that is being checked or has been taken out is not one. */
    fun volumes(): List<StorageVolumeInfo>

    /** The volume [path] is on: the one whose root is the longest prefix of it. */
    fun volumeOf(path: String): StorageVolumeInfo? =
        volumes().filter { path == it.root || path.startsWith(it.root.trimEnd('/') + "/") }.maxByOrNull { it.root.length }

    /** Bytes that can still be written where [path] is. */
    fun freeBytesAt(path: String): Long = runCatching {
        var dir: File? = File(path)
        while (dir != null && !dir.exists()) dir = dir.parentFile
        StatFs((dir ?: File(path)).absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)
}

/** The phone's own volumes, from Android's storage manager. */
class AndroidVolumes(context: Context) : VolumeProvider {

    private val context = context.applicationContext
    private val storage = context.getSystemService(StorageManager::class.java)
    private val stats = context.getSystemService(StorageStatsManager::class.java)

    override fun volumes(): List<StorageVolumeInfo> = storage.storageVolumes.mapNotNull { volume ->
        if (volume.state != Environment.MEDIA_MOUNTED && volume.state != Environment.MEDIA_MOUNTED_READ_ONLY) return@mapNotNull null
        val dir = volume.directory ?: return@mapNotNull null
        val (total, free) = if (volume.isPrimary) primarySpace(dir) else statSpace(dir)
        StorageVolumeInfo(
            id = if (volume.isPrimary) PRIMARY else volume.uuid ?: dir.name,
            label = volume.getDescription(context),
            root = dir.absolutePath,
            primary = volume.isPrimary,
            removable = volume.isRemovable,
            totalBytes = total,
            freeBytes = free,
        )
    }

    /**
     * The phone's own storage, as the system's settings count it.
     *
     * `StatFs` on `/storage/emulated/0` answers for the data partition only, which leaves out the
     * system image: a 128 GB phone would be shown as a 110 GB one, and the owner would rightly ask
     * where the rest went. The storage statistics service gives the size printed on the box.
     */
    private fun primarySpace(dir: File): Pair<Long, Long> = runCatching {
        stats.getTotalBytes(StorageManager.UUID_DEFAULT) to stats.getFreeBytes(StorageManager.UUID_DEFAULT)
    }.getOrElse { statSpace(dir) }

    private fun statSpace(dir: File): Pair<Long, Long> = runCatching {
        val stat = StatFs(dir.absolutePath)
        stat.totalBytes to stat.availableBytes
    }.getOrDefault(0L to 0L)

    companion object {
        const val PRIMARY = "primary"
    }
}
