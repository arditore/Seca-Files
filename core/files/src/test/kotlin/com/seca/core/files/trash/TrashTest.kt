package com.seca.core.files.trash

import com.seca.core.files.TestVolumes
import com.seca.core.files.fs.LocalFileSystem
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileResult
import com.seca.core.files.same
import com.seca.core.files.write
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TrashTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var volume: File
    private lateinit var trash: Trash
    private var now = 1_000_000_000_000L

    @Before
    fun setUp() {
        volume = temp.newFolder("emulated")
        trash = Trash(TestVolumes(volume), LocalFileSystem(), clock = { now })
    }

    private fun <T> FileResult<T>.ok(): T = (this as FileResult.Ok).value

    private val trashDir get() = File(volume, Trash.DIR)

    @Test
    fun `an item goes into the trash folder of its own volume, with its record`() = runTest {
        val file = volume.write("Download/facture.pdf", "pdf")
        val entry = trash.moveToTrash(file.path).ok()

        assertFalse(file.exists())
        assertTrue(File(trashDir, "files/facture.pdf").isFile)
        assertTrue(File(trashDir, "info/facture.pdf.trashinfo").isFile)
        assertTrue("galleries must not show trashed photos", File(trashDir, ".nomedia").exists())
        assertEquals("facture.pdf", entry.name)
        assertEquals(3L, entry.size)
        assertTrue(same(file.path, entry.originalPath!!))
    }

    @Test
    fun `the list reads the disk, newest first, with the names people gave`() = runTest {
        trash.moveToTrash(volume.write("a/notes.txt").path)
        now += 1000
        trash.moveToTrash(volume.write("b/notes.txt").path)

        val list = trash.list()
        assertEquals(2, list.size)
        assertEquals(listOf("notes.txt", "notes.txt"), list.map { it.name })
        assertTrue("the newest first", list[0].deletedAt > list[1].deletedAt)
        // Two items of one name never share a record.
        assertEquals(setOf("notes.txt", "notes (1).txt"), list.map { File(it.storedPath).name }.toSet())
        assertTrue(same(File(volume, "b/notes.txt").path, list[0].originalPath!!))
    }

    @Test
    fun `a folder goes in one move, and is measured whole`() = runTest {
        volume.write("Photos/a.jpg", "12345")
        volume.write("Photos/sub/b.jpg", "678")
        val entry = trash.moveToTrash(File(volume, "Photos").path).ok()
        assertTrue(entry.isDirectory)
        assertEquals(8L, entry.size)
        assertTrue(File(entry.storedPath, "sub/b.jpg").isFile)
    }

    @Test
    fun `restoring puts it back where it was`() = runTest {
        val file = volume.write("Documents/cv.odt")
        val entry = trash.moveToTrash(file.path).ok()
        val restored = trash.restore(entry).ok()

        assertTrue(file.isFile)
        assertFalse(restored.recreatedFolder)
        assertFalse(restored.renamed)
        assertTrue(trash.list().isEmpty())
        assertFalse(File(trashDir, "info/cv.odt.trashinfo").exists())
    }

    @Test
    fun `a folder that has gone is made again, and the result says so`() = runTest {
        val file = volume.write("Old/inside/keep.txt")
        val entry = trash.moveToTrash(file.path).ok()
        File(volume, "Old").deleteRecursively()

        val restored = trash.restore(entry).ok()
        assertTrue(restored.recreatedFolder)
        assertTrue(file.isFile)
    }

    @Test
    fun `something standing in the way is never overwritten without being asked`() = runTest {
        val file = volume.write("a.txt", "old")
        val entry = trash.moveToTrash(file.path).ok()
        volume.write("a.txt", "new")

        val refused = trash.restore(entry, RestoreConflict.Fail)
        assertTrue((refused as FileResult.Err).error is FileError.AlreadyExists)
        assertEquals("new", file.readText())
        assertEquals(1, trash.list().size)

        val kept = trash.restore(entry, RestoreConflict.KeepBoth).ok()
        assertTrue(kept.renamed)
        assertEquals("old", File(kept.path).readText())
        assertEquals("new", file.readText())
    }

    @Test
    fun `replacing on restore puts the other one in the trash, not nowhere`() = runTest {
        val file = volume.write("a.txt", "old")
        val entry = trash.moveToTrash(file.path).ok()
        volume.write("a.txt", "new")

        trash.restore(entry, RestoreConflict.Replace).ok()
        assertEquals("old", file.readText())
        val left = trash.list().single()
        assertEquals("new", File(left.storedPath).readText())
    }

    @Test
    fun `deleting for good removes the item and its record`() = runTest {
        val entry = trash.moveToTrash(volume.write("x.bin").path).ok()
        assertTrue(trash.deleteForever(entry).isOk)
        assertFalse(File(entry.storedPath).exists())
        assertTrue(trash.list().isEmpty())
        assertEquals(0, File(trashDir, "info").list()!!.size)
    }

    @Test
    fun `a record whose item has gone is tidied away, an item without one is still shown`() = runTest {
        val entry = trash.moveToTrash(volume.write("gone.txt").path).ok()
        File(entry.storedPath).delete()
        File(trashDir, "files/stray.txt").writeText("found")

        val list = trash.list()
        val stray = list.single()
        assertEquals("stray.txt", stray.name)
        assertNull(stray.originalPath)
        assertFalse(File(trashDir, "info/gone.txt.trashinfo").exists())

        // With no origin known, it comes back at the top of its volume.
        val restored = trash.restore(stray).ok()
        assertTrue(same(File(volume, "stray.txt").path, restored.path))
    }

    @Test
    fun `old items are purged, recent ones stay`() = runTest {
        trash.moveToTrash(volume.write("old.txt").path)
        now += 40L * 24 * 60 * 60 * 1000
        trash.moveToTrash(volume.write("recent.txt").path)

        assertEquals(1, trash.purgeOlderThan(30L * 24 * 60 * 60 * 1000))
        assertEquals(listOf("recent.txt"), trash.list().map { it.name })
    }

    @Test
    fun `emptying reports what it removed`() = runTest {
        trash.moveToTrash(volume.write("a").path)
        trash.moveToTrash(volume.write("b").path)
        val report = trash.empty()
        assertTrue(report.succeeded)
        assertEquals(2, report.done.size)
        assertTrue(trash.list().isEmpty())
    }

    @Test
    fun `some things cannot go to the trash`() = runTest {
        val root = TestVolumes(volume).volumes().single().root
        assertFalse("the volume itself", trash.canTrash(root))
        assertFalse("a document from another app", trash.canTrash("content://com.example/document/1"))
        assertFalse("what is already in the trash", trash.canTrash("$root/${Trash.DIR}/files/a"))
        assertFalse("a path on no volume", trash.canTrash(temp.root.parentFile!!.path + "/elsewhere.txt"))
        assertTrue(trash.canTrash("$root/Download/a.pdf"))

        val missing = trash.moveToTrash("$root/missing.txt")
        assertTrue((missing as FileResult.Err).error is FileError.NotFound)
    }
}
