package com.seca.core.files.fs

import com.seca.core.files.model.FileError
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Removing files for good, and saying so only once it is true. */
object Deletion {

    /**
     * Deletes [file] and, for a folder, everything in it, deepest first.
     *
     * Returns null only when nothing is left at [file]. A folder whose contents could only partly be
     * removed is reported with the first file that resisted, and what could be removed stays
     * removed: there is no way to put it back, and pretending the whole folder is still there would
     * be as untrue as pretending it is gone.
     *
     * Links are deleted, never followed: deleting a link to a folder must not empty the folder.
     */
    fun deleteRecursively(file: File): FileError? {
        val root = file.toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return null
        var first: FileError? = null
        try {
            Files.walkFileTree(
                root,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                        remove(path)
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(path: Path, error: IOException): FileVisitResult {
                        // An entry that cannot be read may still be removable.
                        remove(path)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                        remove(dir)
                        return FileVisitResult.CONTINUE
                    }

                    private fun remove(path: Path) {
                        try {
                            Files.deleteIfExists(path)
                        } catch (e: Exception) {
                            if (first == null) first = FileError.from(e, path.toString())
                        }
                    }
                },
            )
        } catch (e: Exception) {
            if (first == null) first = FileError.from(e, file.absolutePath)
        }
        // The disk has the last word: whatever the walk thought, this is what is there.
        return if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) first ?: FileError.Io(file.absolutePath, "still present") else null
    }
}
