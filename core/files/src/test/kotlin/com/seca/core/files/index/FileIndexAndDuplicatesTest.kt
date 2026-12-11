package com.seca.core.files.index

import com.seca.core.files.engine.Sha256Hasher
import com.seca.core.files.engine.toHex
import com.seca.core.files.model.FileKind
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileIndexAndDuplicatesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun bytes(size: Int, seed: Int) = Random(seed).nextBytes(size)

    private fun put(relative: String, content: ByteArray): File =
        File(temp.root, relative).also {
            it.parentFile?.mkdirs()
            it.writeBytes(content)
        }

    private suspend fun index(excluded: (String) -> Boolean = { false }): IndexSnapshot {
        val index = FileIndex(roots = { listOf(temp.root.path) }, excluded = excluded, clock = { 42L })
        index.refresh()
        return index.snapshot!!
    }

    @Test
    fun `the walk finds every file, marks what is hidden and skips what it is told to`() = runTest {
        put("DCIM/a.jpg", bytes(10, 1))
        put(".hidden/inside.txt", bytes(5, 2))
        put("Android/data/private.bin", bytes(5, 3))
        val snapshot = index(excluded = { it.replace('\\', '/').endsWith("/Android/data") })

        val byName = snapshot.files.associateBy { it.name }
        assertEquals(FileKind.Image, byName.getValue("a.jpg").kind)
        assertEquals(10L, byName.getValue("a.jpg").size)
        assertTrue("under a dot folder is hidden too", byName.getValue("inside.txt").hidden)
        assertFalse(byName.getValue("a.jpg").hidden)
        assertFalse("never walked into", "private.bin" in byName)
        assertEquals(42L, snapshot.builtAt)
        assertEquals(2, snapshot.totalFiles)
    }

    @Test
    fun `what the app removed leaves the index at once`() = runTest {
        val gone = put("a.txt", bytes(3, 1))
        put("b.txt", bytes(3, 2))
        val index = FileIndex(roots = { listOf(temp.root.path) }, excluded = { false })
        index.refresh()
        index.forget(index.snapshot!!.files.single { it.name == "a.txt" }.path)
        assertEquals(listOf("b.txt"), index.snapshot!!.files.map { it.name })
        assertTrue(gone.exists())
    }

    @Test
    fun `only files with the same content are duplicates`() = runTest {
        val big = bytes(200_000, 7)
        put("one/video.mp4", big)
        put("two/video copy.mp4", big)
        // Same size, same head and tail, different middle: the sample agrees, the full hash does not.
        put("three/almost.mp4", big.copyOf().also { it[100_000] = (it[100_000] + 1).toByte() })
        // Same size, different end: set apart by the sample alone.
        put("four/other.mp4", big.copyOf().also { it[199_999] = (it[199_999] + 1).toByte() })
        val small = bytes(4_000, 9)
        put("a/small.txt", small)
        put("b/small.txt", small)
        // Too small to be worth a line on the screen.
        put("c/tiny.txt", bytes(10, 1))
        put("d/tiny.txt", bytes(10, 1))

        val snapshot = index()
        var last: DuplicateProgress? = null
        val groups = DuplicateFinder(Sha256Hasher).find(snapshot.files) { last = it }

        assertEquals(2, groups.size)
        val videos = groups.first()
        assertEquals(setOf("video.mp4", "video copy.mp4"), videos.files.map { it.name }.toSet())
        assertEquals(200_000L, videos.wastedBytes)
        assertEquals(setOf("small.txt"), groups[1].files.map { it.name }.toSet())
        assertEquals(1f, last!!.fraction)
    }

    @Test
    fun `a file that changed since the walk is left out, not guessed at`() = runTest {
        val content = bytes(5_000, 3)
        put("x.bin", content)
        val changed = put("y.bin", content)
        val snapshot = index()
        changed.appendBytes(byteArrayOf(1))
        assertTrue(DuplicateFinder(Sha256Hasher).find(snapshot.files).isEmpty())
    }

    @Test
    fun `SHA-256 gives the published value`() {
        val file = put("abc.txt", "abc".toByteArray())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256Hasher.full(file).toHex())
    }

    @Test
    fun `the sample covers the size, the head and the tail`() {
        val content = bytes(300_000, 5)
        val a = put("a", content)
        val tail = put("b", content.copyOf().also { it[299_999] = (it[299_999] + 1).toByte() })
        val middle = put("c", content.copyOf().also { it[150_000] = (it[150_000] + 1).toByte() })
        val sample = 64L * 1024
        val reference = Sha256Hasher.sample(a, 300_000, sample).toHex()
        assertNotEquals(reference, Sha256Hasher.sample(tail, 300_000, sample).toHex())
        assertEquals(reference, Sha256Hasher.sample(middle, 300_000, sample).toHex())
        assertNotEquals(Sha256Hasher.full(a).toHex(), Sha256Hasher.full(middle).toHex())
    }
}
