package com.seca.core.files.fs

import com.seca.core.files.model.NameProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileNamesTest {

    @Test
    fun `ordinary names are accepted`() {
        assertNull(FileNames.problemWith("rapport.pdf"))
        assertNull(FileNames.problemWith("Été à Nice.jpg"))
        assertNull(FileNames.problemWith(".nomedia"))
    }

    @Test
    fun `empty, reserved and path-like names are refused`() {
        assertEquals(NameProblem.Empty, FileNames.problemWith(""))
        assertEquals(NameProblem.Empty, FileNames.problemWith("   "))
        assertEquals(NameProblem.Reserved, FileNames.problemWith("."))
        assertEquals(NameProblem.Reserved, FileNames.problemWith(".."))
        assertEquals(NameProblem.ForbiddenCharacter, FileNames.problemWith("a/b"))
        assertEquals(NameProblem.ForbiddenCharacter, FileNames.problemWith("a\u0000b"))
    }

    @Test
    fun `a memory card refuses more than the phone's own storage`() {
        assertNull(FileNames.problemWith("what?.txt"))
        assertEquals(NameProblem.ForbiddenOnCard, FileNames.problemWith("what?.txt", onCard = true))
        assertEquals(NameProblem.ForbiddenOnCard, FileNames.problemWith("a:b", onCard = true))
        assertEquals(NameProblem.ForbiddenOnCard, FileNames.problemWith("ends with a dot.", onCard = true))
        assertEquals(NameProblem.ForbiddenOnCard, FileNames.problemWith("ends with a space ", onCard = true))
    }

    @Test
    fun `the limit is 255 bytes, not 255 letters`() {
        assertNull(FileNames.problemWith("a".repeat(255)))
        assertEquals(NameProblem.TooLong, FileNames.problemWith("a".repeat(256)))
        // Three bytes each in UTF-8: 86 of them are 258 bytes.
        assertNull(FileNames.problemWith("文".repeat(85)))
        assertEquals(NameProblem.TooLong, FileNames.problemWith("文".repeat(86)))
    }

    @Test
    fun `a second copy is numbered before the extension`() {
        assertEquals("report (1).pdf", FileNames.numbered("report.pdf", 1))
        assertEquals("report (2).pdf", FileNames.numbered("report.pdf", 2))
        assertEquals("README (1)", FileNames.numbered("README", 1))
    }

    @Test
    fun `a double extension stays whole`() {
        assertEquals("backup (1).tar.gz", FileNames.numbered("backup.tar.gz", 1))
    }

    @Test
    fun `a name already numbered counts on instead of growing a second pair`() {
        assertEquals("report (4).pdf", FileNames.numbered("report (3).pdf", 4))
    }

    @Test
    fun `a folder with a dot in its name has no extension`() {
        assertEquals("v1.2 (1)", FileNames.numbered("v1.2", 1, isDirectory = true))
    }

    @Test
    fun `the first free name skips the ones taken`() {
        val taken = setOf("a.txt", "a (1).txt", "a (2).txt")
        assertEquals("a (3).txt", FileNames.firstFree("a.txt", isDirectory = false) { it in taken })
        assertEquals("b.txt", FileNames.firstFree("b.txt", isDirectory = false) { it in taken })
    }
}
