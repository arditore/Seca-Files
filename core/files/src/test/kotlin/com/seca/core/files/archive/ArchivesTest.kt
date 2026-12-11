package com.seca.core.files.archive

import com.seca.core.files.model.ContentProblem
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchivesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun zip(name: String, vararg entries: Pair<String, String?>): File {
        val file = File(temp.root, name)
        ZipOutputStream(file.outputStream()).use { out ->
            for ((path, text) in entries) {
                out.putNextEntry(ZipEntry(path))
                if (text != null) out.write(text.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    private fun contents(dir: File): Map<String, String> =
        dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }

    @Test
    fun `formats are known by their extension`() {
        assertEquals(ArchiveFormat.Zip, Archives.formatOf("photos.ZIP"))
        assertEquals(ArchiveFormat.Zip, Archives.formatOf("book.epub"))
        assertEquals(ArchiveFormat.Tar, Archives.formatOf("a.tar"))
        assertEquals(ArchiveFormat.TarGzip, Archives.formatOf("a.tar.gz"))
        assertEquals(ArchiveFormat.TarGzip, Archives.formatOf("a.tgz"))
        assertEquals(ArchiveFormat.Gzip, Archives.formatOf("log.gz"))
        assertNull(Archives.formatOf("a.rar"))
        assertNull(Archives.formatOf("a.7z"))
    }

    @Test
    fun `no entry name leads outside the destination`() {
        val root = temp.newFolder("out")
        assertNull(Archives.safeChild(root, "../evil.txt"))
        assertNull(Archives.safeChild(root, "a/../../evil.txt"))
        assertNull(Archives.safeChild(root, "a/../b.txt"))
        assertNull(Archives.safeChild(root, "..\\evil.txt"))
        assertNull(Archives.safeChild(root, "C:/Windows/evil.txt"))
        assertNull(Archives.safeChild(root, "a\u0000b"))
        assertNull(Archives.safeChild(root, "./"))
        assertEquals(File(root, "etc/passwd").canonicalFile, Archives.safeChild(root, "/etc/passwd")!!.canonicalFile)
        assertEquals(File(root, "a/b.txt").canonicalFile, Archives.safeChild(root, "./a//b.txt")!!.canonicalFile)
    }

    @Test
    fun `a zip is listed and extracted into a new folder beside it`() = runTest {
        val file = zip("photos.zip", "a.txt" to "A", "sub/" to null, "sub/b.txt" to "BB")
        val listed = (Archives.list(file) as FileResult.Ok).value
        assertEquals(listOf("a.txt", "sub/", "sub/b.txt"), listed.map { it.path })
        assertEquals("b.txt", listed[2].name)

        val target = (Archives.extract(file) as FileResult.Ok).value
        assertEquals("photos", target.name)
        assertEquals(mapOf("a.txt" to "A", "sub/b.txt" to "BB"), contents(target))
        assertTrue(target.walkTopDown().none { it.name.endsWith(".seca-part") })

        // A second extraction never merges into the first.
        val second = (Archives.extract(file) as FileResult.Ok).value
        assertEquals("photos (1)", second.name)
    }

    @Test
    fun `a hostile zip writes nothing outside its folder`() = runTest {
        val file = zip("hostile.zip", "../evil.txt" to "x", "ok.txt" to "fine")
        val target = (Archives.extract(file) as FileResult.Ok).value
        assertFalse(File(temp.root, "evil.txt").exists())
        assertFalse(File(temp.root.parentFile, "evil.txt").exists())
        assertEquals(mapOf("ok.txt" to "fine"), contents(target))
    }

    @Test
    fun `a damaged archive is said to be damaged, and leaves nothing behind`() = runTest {
        val file = File(temp.root, "broken.zip").apply { writeText("this is not a zip") }
        val listed = Archives.list(file)
        assertTrue((listed as FileResult.Err).error is FileError.Unreadable)
        val extracted = Archives.extract(file)
        assertTrue(extracted is FileResult.Err)
        assertFalse(File(temp.root, "broken").exists())

        val rar = File(temp.root, "a.rar").apply { writeText("Rar!") }
        assertEquals(ContentProblem.Unsupported, ((Archives.extract(rar) as FileResult.Err).error as FileError.Unreadable).problem)
    }

    @Test
    fun `a tarball is read entry by entry, long names and pax names included`() = runTest {
        val long = "deep/" + "very-long-folder-name/".repeat(6) + "file.txt"
        val tar = Tar()
            .dir("docs/")
            .file("docs/readme.md", "hello")
            .longName(long, "long")
            .pax("pax/é.txt", "accented")
            .link("docs/link")
            .file("../escape.txt", "no")
        val file = File(temp.root, "bundle.tar").apply { writeBytes(tar.bytes()) }

        val listed = (Archives.list(file) as FileResult.Ok).value
        assertEquals(listOf("docs/", "docs/readme.md", long, "pax/é.txt", "../escape.txt"), listed.map { it.path })
        assertEquals(5L, listed[1].size)

        val target = (Archives.extract(file) as FileResult.Ok).value
        assertEquals(
            mapOf("docs/readme.md" to "hello", long to "long", "pax/é.txt" to "accented"),
            contents(target),
        )
        assertFalse("links are never created", File(target, "docs/link").exists())
        assertFalse(File(temp.root, "escape.txt").exists())
        assertEquals(1_700_000_000_000L, File(target, "docs/readme.md").lastModified())
    }

    @Test
    fun `a gzipped tarball and a lone gzip`() = runTest {
        val tgz = File(temp.root, "b.tar.gz")
        GZIPOutputStream(tgz.outputStream()).use { it.write(Tar().file("x.txt", "x").bytes()) }
        val target = (Archives.extract(tgz) as FileResult.Ok).value
        assertEquals("b", target.name)
        assertEquals(mapOf("x.txt" to "x"), contents(target))

        val gz = File(temp.root, "notes.txt.gz")
        GZIPOutputStream(gz.outputStream()).use { it.write("plain".toByteArray()) }
        val single = (Archives.extract(gz) as FileResult.Ok).value
        assertEquals("notes.txt", single.name)
        assertEquals("plain", single.readText())
    }

    @Test
    fun `a tar header with a wrong checksum is damage, not a file`() {
        val bytes = Tar().file("a.txt", "a").bytes()
        bytes[0] = 'b'.code.toByte()
        val error = runCatching { TarReader(ByteArrayInputStream(bytes)).next() }.exceptionOrNull()
        assertEquals(ContentProblem.Damaged, (error as ArchiveException).problem)
    }

    /** Writes a tarball the way GNU tar does, so the reader is held to what it will meet. */
    private class Tar {
        private val out = ByteArrayOutputStream()

        fun file(name: String, text: String): Tar = entry(name, text.toByteArray(), '0')

        fun dir(name: String): Tar = entry(name, ByteArray(0), '5')

        fun link(name: String): Tar = entry(name, ByteArray(0), '2')

        fun longName(name: String, text: String): Tar {
            entry("././@LongLink", name.toByteArray() + 0.toByte(), 'L')
            return entry(name.take(99), text.toByteArray(), '0')
        }

        fun pax(path: String, text: String): Tar {
            entry("PaxHeaders/x", record("path", path), 'x')
            return entry("x", text.toByteArray(), '0')
        }

        fun bytes(): ByteArray {
            out.write(ByteArray(1024))
            return out.toByteArray()
        }

        private fun entry(name: String, data: ByteArray, type: Char): Tar {
            out.write(header(name, data.size.toLong(), type))
            out.write(data)
            out.write(ByteArray((512 - data.size % 512) % 512))
            return this
        }

        /** "<length> key=value\n", where the length counts its own digits. */
        private fun record(key: String, value: String): ByteArray {
            val body = " $key=$value\n".toByteArray()
            var length = body.size + 1
            while (length.toString().length + body.size != length) length++
            return length.toString().toByteArray() + body
        }

        private fun header(name: String, size: Long, type: Char): ByteArray {
            val block = ByteArray(512)
            fun put(offset: Int, text: String) {
                val bytes = text.toByteArray()
                System.arraycopy(bytes, 0, block, offset, bytes.size)
            }
            put(0, name)
            put(100, "0000644")
            put(108, "0000000")
            put(116, "0000000")
            put(124, size.toString(8).padStart(11, '0'))
            put(136, 1_700_000_000L.toString(8).padStart(11, '0'))
            block[156] = type.code.toByte()
            put(257, "ustar")
            put(263, "00")
            for (i in 148 until 156) block[i] = ' '.code.toByte()
            val sum = block.sumOf { it.toLong() and 0xff }
            put(148, sum.toString(8).padStart(6, '0') + "\u0000 ")
            return block
        }
    }
}
