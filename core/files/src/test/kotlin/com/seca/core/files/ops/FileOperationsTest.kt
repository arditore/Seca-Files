package com.seca.core.files.ops

import com.seca.core.files.TestVolumes
import com.seca.core.files.fs.LocalFileSystem
import com.seca.core.files.model.FileError
import com.seca.core.files.model.NameProblem
import com.seca.core.files.model.OperationReport
import com.seca.core.files.same
import com.seca.core.files.trash.Trash
import com.seca.core.files.write
import java.io.File
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileOperationsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val volume by lazy { temp.newFolder("emulated") }
    private val card by lazy { temp.newFolder("card") }
    private val journal = MemoryJournal()

    private fun operations(free: Long = Long.MAX_VALUE): Pair<FileOperations, Trash> {
        val volumes = TestVolumes(volume, card, free = free, removableAfterFirst = true)
        val trash = Trash(volumes, LocalFileSystem())
        return FileOperations(volumes, trash, journal, MediaScanner { }) to trash
    }

    private fun answer(choice: ConflictChoice, forAll: Boolean = false) = ConflictResolver { Resolution(choice, forAll) }

    private val ask = ConflictResolver { error("nothing should be asked") }

    private suspend fun FileOperations.copy(sources: List<File>, into: File, resolver: ConflictResolver = ask): OperationReport =
        report(transfer(false, sources.map { it.path }, into.path, resolver))

    private suspend fun FileOperations.move(sources: List<File>, into: File, resolver: ConflictResolver = ask): OperationReport =
        report(transfer(true, sources.map { it.path }, into.path, resolver))

    private suspend fun report(events: kotlinx.coroutines.flow.Flow<OperationEvent>): OperationReport =
        events.toList().filterIsInstance<OperationEvent.Finished>().single().report

    /** Every file under [dir], by its path from there, with what it holds. */
    private fun contents(dir: File): Map<String, String> =
        dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }

    @Test
    fun `a new folder is made, and a bad name is refused before the disk is asked`() = runTest {
        val (ops, _) = operations()
        val made = ops.createFolder(volume.path, "  Projets  ")
        assertTrue(File(volume, "Projets").isDirectory)
        assertTrue(same(File(volume, "Projets").path, made.valueOrNull()!!))

        val again = ops.createFolder(volume.path, "Projets")
        assertTrue(again.errorOrNull() is FileError.AlreadyExists)

        val bad = ops.createFolder(volume.path, "a/b")
        assertEquals(NameProblem.ForbiddenCharacter, (bad.errorOrNull() as FileError.InvalidName).reason)
    }

    @Test
    fun `a memory card refuses the characters its file system cannot hold`() = runTest {
        val (ops, _) = operations()
        val onCard = ops.createFolder(card.path, "what?")
        assertEquals(NameProblem.ForbiddenOnCard, (onCard.errorOrNull() as FileError.InvalidName).reason)
    }

    @Test
    fun `renaming, including a change of case only`() = runTest {
        val (ops, _) = operations()
        val file = volume.write("photo.jpg")
        val renamed = ops.rename(file.path, "Photo.jpg")
        assertTrue(renamed.isOk)
        assertEquals(listOf("Photo.jpg"), volume.list()!!.toList())

        volume.write("other.jpg")
        val clash = ops.rename(File(volume, "Photo.jpg").path, "other.jpg")
        assertTrue(clash.errorOrNull() is FileError.AlreadyExists)
    }

    @Test
    fun `a folder is copied whole, with nothing half-written left behind`() = runTest {
        val (ops, _) = operations()
        volume.write("Photos/a.jpg", "a")
        volume.write("Photos/sub/b.jpg", "bb")
        val into = File(volume, "Backup").apply { mkdirs() }

        val report = ops.copy(listOf(File(volume, "Photos")), into)
        assertTrue(report.succeeded)
        assertEquals(mapOf("a.jpg" to "a", "sub/b.jpg" to "bb"), contents(File(into, "Photos")))
        assertTrue("the original stays", File(volume, "Photos/a.jpg").exists())
        assertTrue(into.walkTopDown().none { it.name.endsWith(".seca-part") })
        assertTrue("the journal is closed", journal.running.isEmpty() && journal.partials.isEmpty())
    }

    @Test
    fun `copying a file into its own folder makes a numbered copy`() = runTest {
        val (ops, _) = operations()
        val file = volume.write("report.pdf", "x")
        assertTrue(ops.copy(listOf(file), volume).succeeded)
        assertEquals("x", File(volume, "report (1).pdf").readText())
    }

    @Test
    fun `a move on one volume is a rename, across volumes a copy then a delete`() = runTest {
        val (ops, _) = operations()
        val folder = File(volume, "Music").apply { mkdirs() }
        volume.write("song.mp3", "la")
        assertTrue(ops.move(listOf(File(volume, "song.mp3")), folder).succeeded)
        assertEquals("la", File(folder, "song.mp3").readText())
        assertFalse(File(volume, "song.mp3").exists())

        assertTrue(ops.move(listOf(folder), card).succeeded)
        assertEquals("la", File(card, "Music/song.mp3").readText())
        assertFalse(folder.exists())
    }

    @Test
    fun `a folder cannot go into itself`() = runTest {
        val (ops, _) = operations()
        val folder = File(volume, "Photos").apply { mkdirs() }
        val inside = File(folder, "2026").apply { mkdirs() }
        val sibling = File(volume, "Photos 2").apply { mkdirs() }

        val report = ops.copy(listOf(folder), inside)
        assertTrue(report.failures.single() is FileError.IntoItself)
        assertTrue("a name that merely starts the same is not inside", ops.copy(listOf(folder), sibling).succeeded)
    }

    @Test
    fun `space is checked before the first byte`() = runTest {
        val (ops, _) = operations(free = 3)
        val file = volume.write("big.bin", "0123456789")
        val report = ops.copy(listOf(file), card)
        val error = report.failures.single() as FileError.NoSpace
        assertEquals(10L, error.needed)
        assertFalse(File(card, "big.bin").exists())
    }

    @Test
    fun `conflicts are answered by skipping, keeping both, replacing into the trash or merging`() = runTest {
        val (ops, trash) = operations()
        val into = File(volume, "Into").apply { mkdirs() }
        into.write("a.txt", "theirs")
        val mine = volume.write("from/a.txt", "mine")

        val skipped = ops.copy(listOf(mine), into, answer(ConflictChoice.Skip))
        assertEquals(1, skipped.skipped)
        assertEquals("theirs", File(into, "a.txt").readText())

        ops.copy(listOf(mine), into, answer(ConflictChoice.KeepBoth))
        assertEquals("mine", File(into, "a (1).txt").readText())

        ops.copy(listOf(mine), into, answer(ConflictChoice.Replace))
        assertEquals("mine", File(into, "a.txt").readText())
        assertEquals("what was replaced can be had back", "theirs", File(trash.list().single().storedPath).readText())

        into.write("Shared/old.txt", "old")
        volume.write("from/Shared/new.txt", "new")
        ops.copy(listOf(File(volume, "from/Shared")), into, answer(ConflictChoice.Merge))
        assertEquals(mapOf("old.txt" to "old", "new.txt" to "new"), contents(File(into, "Shared")))
    }

    @Test
    fun `an answer for all is not asked again`() = runTest {
        val (ops, _) = operations()
        val into = File(volume, "Into").apply { mkdirs() }
        into.write("a", "1")
        into.write("b", "2")
        var asked = 0
        val once = ConflictResolver {
            asked++
            Resolution(ConflictChoice.Skip, forAll = true)
        }
        val report = ops.copy(listOf(volume.write("x/a", "n"), volume.write("x/b", "n")), into, once)
        assertEquals(1, asked)
        assertEquals(2, report.skipped)
    }

    @Test
    fun `trashing and deleting say what happened to each item`() = runTest {
        val (ops, trash) = operations()
        val kept = volume.write("keep.txt")
        val trashed = report(ops.moveToTrash(listOf(kept.path, File(volume, "missing").path)))
        assertEquals(1, trashed.done.size)
        assertTrue(trashed.failures.single() is FileError.NotFound)
        assertEquals(1, trash.list().size)

        val gone = volume.write("folder/inside.txt").parentFile!!
        assertTrue(report(ops.deleteForever(listOf(gone.path))).succeeded)
        assertFalse(gone.exists())
    }

    @Test
    fun `restoring through the operations asks when something is in the way`() = runTest {
        val (ops, trash) = operations()
        val file = volume.write("a.txt", "old")
        trash.moveToTrash(file.path)
        volume.write("a.txt", "new")

        val report = report(ops.restore(trash.list(), answer(ConflictChoice.KeepBoth)))
        assertTrue(report.succeeded)
        assertEquals("old", File(volume, "a (1).txt").readText())
        assertTrue(trash.list().isEmpty())
    }

    @Test
    fun `progress counts toward one`() {
        assertEquals(0.5f, OperationProgress(OperationKind.Copy, doneBytes = 5, totalBytes = 10).fraction)
        assertEquals(0.25f, OperationProgress(OperationKind.Trash, doneItems = 1, totalItems = 4).fraction)
        assertEquals(0f, OperationProgress(OperationKind.Delete).fraction)
        assertEquals(1f, OperationProgress(OperationKind.Copy, doneBytes = 12, totalBytes = 10).fraction)
    }

    @Test
    fun `an interrupted copy is tidied up next time`() = runTest {
        val partial = volume.write(".a.jpg.seca-part", "half")
        journal.partialStarted(partial.path)
        journal.begin(OperationKind.Copy, 3, card.path)
        val recovered = journal.recover()
        assertEquals(1, recovered.removedPartials)
        assertEquals(OperationKind.Copy, recovered.interrupted.single().kind)
        assertFalse(partial.exists())
        assertTrue(journal.recover().isEmpty)
    }
}
