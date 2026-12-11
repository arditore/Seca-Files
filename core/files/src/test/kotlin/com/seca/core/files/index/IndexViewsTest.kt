package com.seca.core.files.index

import com.seca.core.files.fs.StorageVolumeInfo
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Categories, search and the storage chart: three views of one index, held to what the owner sees. */
class IndexViewsTest {

    private val root = "/storage/emulated/0"
    private val now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    /** Hidden as the index marks it: a dot file, or anything under a dot folder. */
    private fun file(relative: String, size: Long = 10, age: Long = 100 * day): IndexedFile {
        val name = relative.substringAfterLast('/')
        val hidden = relative.split('/').any { it.startsWith(".") }
        return IndexedFile("$root/$relative", name, false, size, now - age, FileTypes.kindOf(name), hidden, root)
    }

    private fun folder(relative: String) =
        IndexedFile("$root/$relative", relative.substringAfterLast('/'), true, 0, now, FileKind.Folder, false, root)

    private val files = listOf(
        folder("DCIM"),
        file("DCIM/Camera/IMG_1.jpg", size = 3_000_000, age = 2 * day),
        file("DCIM/Camera/IMG_2.jpg", size = 2_000_000, age = 50 * day),
        file("Movies/film.mkv", size = 2_000_000_000, age = 400 * day),
        file("Download/Facture_EDF_2024.pdf", size = 80_000, age = 5 * day),
        file("Download/app-release.apk", size = 30_000_000, age = 1 * day),
        file("Documents/Été à Nice.jpg", size = 1_000, age = 10 * day),
        file("Documents/notes facture.txt", size = 500),
        file("Music/song.mp3", size = 4_000_000),
        file(".thumbnails/t.jpg", size = 1_000, age = 1 * day),
        file("Backups/data.zip", size = 200_000_000),
    )

    private val snapshot = IndexSnapshot(files, now, listOf(root))

    private fun names(list: List<IndexedFile>) = list.map { it.name }

    @Test
    fun `each category gathers its own, hidden files left out`() {
        assertEquals(listOf("IMG_1.jpg", "Été à Nice.jpg", "IMG_2.jpg"), names(Categories.files(snapshot, Category.Images, false, now)))
        assertEquals(4, Categories.files(snapshot, Category.Images, true, now).size)
        assertEquals(listOf("app-release.apk"), names(Categories.files(snapshot, Category.Apks, false, now)))
        assertEquals(listOf("app-release.apk", "Facture_EDF_2024.pdf"), names(Categories.files(snapshot, Category.Downloads, false, now)))
        assertEquals(listOf("film.mkv", "data.zip"), names(Categories.files(snapshot, Category.Large, false, now)))
        assertTrue(Categories.files(snapshot, Category.Recent, false, now).none { it.name == "film.mkv" })
    }

    @Test
    fun `a summary counts and adds up its category`() {
        val images = Categories.summaries(snapshot, false, now).single { it.category == Category.Images }
        assertEquals(3, images.count)
        assertEquals(5_001_000L, images.bytes)
        assertEquals(Category.entries.size, Categories.summaries(snapshot, false, now).size)
    }

    @Test
    fun `every word must appear, in any order, accents and case aside`() {
        assertEquals(listOf("Facture_EDF_2024.pdf"), names(FileSearch.run(files, SearchQuery("2024 facture"))))
        assertEquals(listOf("Été à Nice.jpg"), names(FileSearch.run(files, SearchQuery("ete nice"))))
        assertTrue(FileSearch.run(files, SearchQuery("   ")).isEmpty())
    }

    @Test
    fun `the best match comes first`() {
        // "notes facture.txt" has a word starting with it; the EDF bill starts with it.
        assertEquals(listOf("Facture_EDF_2024.pdf", "notes facture.txt"), names(FileSearch.run(files, SearchQuery("facture"))))
    }

    @Test
    fun `filters can be typed as well as tapped`() {
        assertEquals(listOf("Facture_EDF_2024.pdf"), names(FileSearch.run(files, SearchQuery("facture .pdf"))))
        assertEquals(listOf("notes facture.txt"), names(FileSearch.run(files, SearchQuery("facture ext:txt"))))
        assertEquals(listOf("song.mp3"), names(FileSearch.run(files, SearchQuery("type:music"))))
        assertEquals(listOf("app-release.apk"), names(FileSearch.run(files, SearchQuery("", kinds = setOf(FileKind.Apk)))))
        assertEquals(
            listOf("IMG_1.jpg", "IMG_2.jpg"),
            names(FileSearch.run(files, SearchQuery("img", under = "$root/DCIM/"))),
        )
        assertEquals(listOf("t.jpg"), names(FileSearch.run(files, SearchQuery("t.jpg", includeHidden = true))))
        assertTrue(FileSearch.run(files, SearchQuery("t.jpg")).isEmpty())
    }

    @Test
    fun `the storage chart names what it cannot see instead of hiding it`() {
        val volume = StorageVolumeInfo("primary", "Internal", root, true, false, totalBytes = 10_000_000_000, freeBytes = 4_000_000_000)
        val breakdown = StorageAnalysis.breakdown(snapshot, volume, trashBytes = 500_000_000)
        assertEquals(FileKind.Video, breakdown.slices.first().kind)
        val seen = files.filter { !it.isDirectory }.sumOf { it.size }
        assertEquals(seen, breakdown.seenBytes)
        assertEquals(6_000_000_000 - seen - 500_000_000, breakdown.unseenBytes)
        assertEquals("film.mkv", breakdown.largestFiles.first().name)
        assertEquals(5, breakdown.largestFiles.size)
    }

    @Test
    fun `a top folder that is mostly one subfolder is shown as that subfolder`() {
        val folders = StorageAnalysis.largestFolders(files, root, 4)
        assertEquals(listOf("Movies", "Backups", "Download", "Camera"), folders.map { it.name })
        assertEquals("$root/DCIM/Camera", folders[3].path)
        assertEquals(2, folders[3].files)
    }

    @Test
    fun `search keys drop accents and case`() {
        assertEquals("ete a nice.jpg", searchKey("Été à Nice.JPG"))
        assertEquals("plain", searchKey("PLAIN"))
    }
}
