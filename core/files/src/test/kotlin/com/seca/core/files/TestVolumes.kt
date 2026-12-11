package com.seca.core.files

import com.seca.core.files.fs.StorageVolumeInfo
import com.seca.core.files.fs.VolumeProvider
import java.io.File

/**
 * Temporary folders standing in for a phone's volumes.
 *
 * The roots are written with forward slashes, as Android writes every path, and paths are compared
 * the same way, so the tests read the same on a Linux build machine and on a Windows one.
 */
class TestVolumes(
    vararg roots: File,
    private val free: Long = Long.MAX_VALUE,
    removableAfterFirst: Boolean = false,
) : VolumeProvider {

    private val infos = roots.mapIndexed { index, root ->
        StorageVolumeInfo(
            id = if (index == 0) "primary" else "card$index",
            label = root.name,
            root = root.absolutePath.replace('\\', '/'),
            primary = index == 0,
            removable = removableAfterFirst && index > 0,
            totalBytes = 64L shl 30,
            freeBytes = 16L shl 30,
        )
    }

    override fun volumes(): List<StorageVolumeInfo> = infos

    override fun volumeOf(path: String): StorageVolumeInfo? = super.volumeOf(path.replace('\\', '/'))

    override fun freeBytesAt(path: String): Long = free
}

/** Writes [text] to a new file at [relative] under this folder, its parent folders made as needed. */
fun File.write(relative: String, text: String = relative): File =
    File(this, relative).also {
        it.parentFile?.mkdirs()
        it.writeText(text)
    }

/** The same file, whichever separator its path was written with. */
fun same(a: String, b: String): Boolean = File(a).absoluteFile == File(b).absoluteFile
