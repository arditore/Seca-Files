package com.seca.core.files.model

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SortingTest {

    private val names = NaturalNameComparator(Locale.FRENCH)

    private fun item(name: String, dir: Boolean = false, size: Long = 0, modified: Long = 0) =
        FileItem("/s/$name", name, dir, size, modified)

    @Test
    fun `numbers compare by value`() {
        assertTrue(names.compare("photo 2.jpg", "photo 10.jpg") < 0)
        assertTrue(names.compare("IMG_9.jpg", "IMG_10.jpg") < 0)
        assertTrue(names.compare("7", "007") < 0)
        // Thirty digits overflow every number type, and must still compare.
        assertTrue(names.compare("a" + "9".repeat(30), "a1" + "0".repeat(30)) < 0)
    }

    @Test
    fun `case and accents do not scatter names`() {
        val sorted = listOf("zoo.txt", "b.txt", "Été.txt", "A.txt", "ete2.txt", "a.txt").sortedWith(names)
        assertEquals(listOf("A.txt", "a.txt", "b.txt", "ete2.txt", "Été.txt", "zoo.txt"), sorted)
    }

    @Test
    fun `folders come first unless asked otherwise`() {
        val items = listOf(item("b.txt"), item("z", dir = true), item("a.txt"))
        assertEquals(listOf("z", "a.txt", "b.txt"), items.sortedFor(SortOrder(), Locale.FRENCH).map { it.name })
        assertEquals(
            listOf("a.txt", "b.txt", "z"),
            items.sortedFor(SortOrder(foldersFirst = false), Locale.FRENCH).map { it.name },
        )
    }

    @Test
    fun `size and date sort with the name, still from A, as a tie-break`() {
        val items = listOf(item("b", size = 5), item("a", size = 5), item("c", size = 9))
        assertEquals(listOf("c", "a", "b"), items.sortedFor(SortOrder(SortKey.Size, descending = true), Locale.FRENCH).map { it.name })
        val dated = listOf(item("old", modified = 1), item("new", modified = 3))
        assertEquals(listOf("new", "old"), dated.sortedFor(SortOrder(SortKey.Modified, descending = true), Locale.FRENCH).map { it.name })
    }

    @Test
    fun `a new key starts in the order people expect`() {
        assertEquals(SortOrder(SortKey.Size, descending = true), SortOrder().withKey(SortKey.Size))
        assertEquals(SortOrder(SortKey.Modified, descending = true), SortOrder().withKey(SortKey.Modified))
        assertEquals(SortOrder(SortKey.Name, descending = true), SortOrder().withKey(SortKey.Name))
    }

    @Test
    fun `the stored order reads back, and garbage reads as the default`() {
        val order = SortOrder(SortKey.Type, descending = true, foldersFirst = false)
        assertEquals(order, SortOrder.of(order.stored()))
        assertEquals(SortOrder(), SortOrder.of(null))
        assertEquals(SortOrder(), SortOrder.of("Nonsense:up"))
    }
}
