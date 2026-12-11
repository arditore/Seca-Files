package com.seca.core.files.archive

import com.seca.core.files.fs.FileNames
import com.seca.core.files.model.ContentProblem
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileResult
import com.seca.core.files.model.FileTypes
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One entry of an archive, as its table of contents describes it. */
data class ArchiveEntry(
    /** The path inside the archive, with `/` between folders and no leading slash. */
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/')
}

enum class ArchiveFormat { Zip, Tar, TarGzip, Gzip }

class ArchiveException(val problem: ContentProblem, cause: Throwable? = null) : IOException(problem.name, cause)

data class ExtractProgress(val doneBytes: Long, val totalBytes: Long, val current: String)

/**
 * Reads ZIP, TAR, and gzip, with nothing but the platform's own decoders.
 *
 * Extraction treats every archive as possibly hostile, because some are: no entry is written
 * outside the destination however its name is spelled (`../../`, an absolute path), links and
 * device entries are skipped rather than created, and every file is written under a temporary
 * name and renamed once complete, so an interrupted extraction never leaves a half-file that looks
 * whole.
 */
object Archives {

    fun formatOf(name: String): ArchiveFormat? = when (FileTypes.extensionOf(name)) {
        "zip", "jar", "apk", "apks", "xapk", "epub", "cbz" -> ArchiveFormat.Zip
        "tar" -> ArchiveFormat.Tar
        "tar.gz", "tgz" -> ArchiveFormat.TarGzip
        "gz" -> ArchiveFormat.Gzip
        else -> null
    }

    fun canOpen(name: String): Boolean = formatOf(name) != null

    /** The table of contents, folders included, in the archive's own order. */
    suspend fun list(file: File): FileResult<List<ArchiveEntry>> = withContext(Dispatchers.IO) {
        try {
            when (formatOf(file.name)) {
                ArchiveFormat.Zip -> FileResult.Ok(openZip(file).use { zip -> zip.entries().toList().map { it.toEntry() } })
                ArchiveFormat.Tar -> FileResult.Ok(tarEntries(BufferedInputStream(FileInputStream(file))))
                ArchiveFormat.TarGzip -> FileResult.Ok(tarEntries(GZIPInputStream(BufferedInputStream(FileInputStream(file)))))
                ArchiveFormat.Gzip -> FileResult.Ok(listOf(ArchiveEntry(gzipInnerName(file.name), false, -1, file.lastModified())))
                null -> throw ArchiveException(ContentProblem.Unsupported)
            }
        } catch (e: ArchiveException) {
            FileResult.Err(FileError.Unreadable(file.path, e.problem))
        } catch (e: ZipException) {
            FileResult.Err(FileError.Unreadable(file.path, problemOf(e)))
        } catch (e: IOException) {
            FileResult.Err(FileError.from(e, file.path))
        }
    }

    /**
     * Extracts [file] into a new folder named after it, next to it: `photos.zip` becomes
     * `photos/`, or `photos (1)/` when that name is taken. Nothing is ever merged into a folder
     * that already exists.
     *
     * Returns the folder created. On failure or cancellation the folder is removed again, so a
     * failed extraction leaves nothing behind.
     */
    suspend fun extract(
        file: File,
        into: File = file.parentFile ?: throw IOException("No parent"),
        progress: (ExtractProgress) -> Unit = {},
    ): FileResult<File> = withContext(Dispatchers.IO) {
        val format = formatOf(file.name) ?: return@withContext FileResult.Err(FileError.Unreadable(file.path, ContentProblem.Unsupported))
        val base = when (format) {
            ArchiveFormat.Gzip -> gzipInnerName(file.name)
            else -> file.name.removeSuffix("." + FileTypes.extensionOf(file.name)).ifEmpty { file.name }
        }
        val target = if (format == ArchiveFormat.Gzip) {
            File(into, FileNames.firstFree(base, isDirectory = false) { File(into, it).exists() })
        } else {
            File(into, FileNames.firstFree(base, isDirectory = true) { File(into, it).exists() })
        }
        try {
            when (format) {
                ArchiveFormat.Zip -> extractZip(file, target, progress)
                ArchiveFormat.Tar -> extractTar(BufferedInputStream(FileInputStream(file)), file.length(), target, progress)
                ArchiveFormat.TarGzip -> extractTar(
                    GZIPInputStream(BufferedInputStream(FileInputStream(file))),
                    -1,
                    target,
                    progress,
                )
                ArchiveFormat.Gzip -> GZIPInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                    writeAtomically(input, target, file.lastModified()) { done ->
                        progress(ExtractProgress(done, -1, target.name))
                    }
                }
            }
            FileResult.Ok(target)
        } catch (e: Throwable) {
            target.deleteRecursively()
            when (e) {
                is kotlinx.coroutines.CancellationException -> throw e
                is ArchiveException -> FileResult.Err(FileError.Unreadable(file.path, e.problem))
                is ZipException -> FileResult.Err(FileError.Unreadable(file.path, problemOf(e)))
                is IOException -> FileResult.Err(FileError.from(e, target.path))
                is SecurityException -> FileResult.Err(FileError.AccessDenied(target.path))
                else -> throw e
            }
        }
    }

    /**
     * Opens a ZIP, reading its names as UTF-8 and, for the archives made by old Windows tools
     * that wrote them in the DOS code page, as CP437, so `Résumé.pdf` is not shown as `R?sum?.pdf`.
     */
    private fun openZip(file: File): ZipFile {
        val utf8 = ZipFile(file, Charsets.UTF_8)
        return try {
            utf8.entries().toList()
            utf8
        } catch (_: IllegalArgumentException) {
            utf8.close()
            ZipFile(file, runCatching { Charset.forName("IBM437") }.getOrDefault(Charsets.ISO_8859_1))
        }
    }

    private fun java.util.zip.ZipEntry.toEntry() = ArchiveEntry(
        path = name.trimStart('/'),
        isDirectory = isDirectory,
        size = size,
        modified = time,
    )

    private suspend fun CoroutineScope.extractZip(file: File, target: File, progress: (ExtractProgress) -> Unit) {
        openZip(file).use { zip ->
            val entries = zip.entries().toList()
            val total = entries.sumOf { it.size.coerceAtLeast(0) }
            var done = 0L
            target.mkdirs() || throw IOException("Could not create ${target.path}")
            for (entry in entries) {
                ensureActive()
                val out = safeChild(target, entry.name) ?: continue
                if (entry.isDirectory) {
                    out.mkdirs()
                    continue
                }
                out.parentFile?.mkdirs()
                val start = done
                zip.getInputStream(entry).use { input ->
                    writeAtomically(input, out, entry.time) { written ->
                        done = start + written
                        progress(ExtractProgress(done, total, entry.name))
                    }
                }
            }
        }
    }

    private suspend fun CoroutineScope.extractTar(
        stream: InputStream,
        total: Long,
        target: File,
        progress: (ExtractProgress) -> Unit,
    ) {
        stream.use { input ->
            target.mkdirs() || throw IOException("Could not create ${target.path}")
            val tar = TarReader(input)
            var done = 0L
            while (true) {
                ensureActive()
                val header = tar.next() ?: break
                val out = safeChild(target, header.path)
                when {
                    out == null || header.type == TarReader.Type.Other -> tar.skip(header)
                    header.type == TarReader.Type.Directory -> out.mkdirs()
                    else -> {
                        out.parentFile?.mkdirs()
                        val start = done
                        writeAtomically(tar.content(header), out, header.modified) { written ->
                            done = start + written
                            progress(ExtractProgress(done, total, header.path))
                        }
                    }
                }
            }
        }
    }

    private fun tarEntries(stream: InputStream): List<ArchiveEntry> = stream.use { input ->
        val tar = TarReader(input)
        val entries = ArrayList<ArchiveEntry>()
        while (true) {
            val header = tar.next() ?: break
            if (header.type != TarReader.Type.Other) {
                entries += ArchiveEntry(header.path.trimStart('/'), header.type == TarReader.Type.Directory, header.size, header.modified)
            }
            tar.skip(header)
        }
        entries
    }

    /**
     * Where an entry named [name] goes under [root], or null when it would land outside it.
     *
     * The name is taken apart and put back together, dropping `.` and refusing `..`, absolute
     * paths, and drive letters: the "zip slip" that lets an archive overwrite a file of its
     * choosing elsewhere on the phone.
     */
    internal fun safeChild(root: File, name: String): File? {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." || it.contains(':') || it.contains('\u0000') }) return null
        val child = File(root, parts.joinToString("/"))
        val rootPath = root.canonicalPath + File.separator
        return child.takeIf { it.canonicalPath.startsWith(rootPath) }
    }

    private inline fun writeAtomically(input: InputStream, out: File, modified: Long, onProgress: (Long) -> Unit) {
        val partial = File(out.parentFile, ".${out.name}.seca-part")
        var written = 0L
        try {
            FileOutputStream(partial).use { output ->
                val buffer = ByteArray(256 * 1024)
                var lastReport = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    written += read
                    if (written - lastReport >= 1 shl 20) {
                        lastReport = written
                        onProgress(written)
                    }
                }
                output.fd.sync()
            }
            if (modified > 0) partial.setLastModified(modified)
            if (!partial.renameTo(out)) throw IOException("Could not name ${out.path}")
            onProgress(written)
        } finally {
            if (partial.exists()) partial.delete()
        }
    }

    private fun gzipInnerName(name: String): String =
        name.removeSuffix(".gz").removeSuffix(".GZ").ifEmpty { "$name.out" }

    // Android refuses an encrypted entry with "Invalid General Purpose Bit Flag", the JVM with a
    // message that names the encryption.
    private fun problemOf(e: ZipException): ContentProblem {
        val message = e.message.orEmpty()
        return if (message.contains("encrypt", ignoreCase = true) || message.contains("Bit Flag")) {
            ContentProblem.Encrypted
        } else {
            ContentProblem.Damaged
        }
    }
}
