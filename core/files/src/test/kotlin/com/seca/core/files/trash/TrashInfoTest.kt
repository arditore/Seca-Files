package com.seca.core.files.trash

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrashInfoTest {

    private val paris = ZoneId.of("Europe/Paris")

    @Test
    fun `a record reads back as it was written`() {
        val info = TrashInfo("/storage/emulated/0/Download/résumé final.pdf", 1_797_061_267_000, 48_213)
        assertEquals(info, TrashInfo.parse(info.write(paris), paris))
    }

    @Test
    fun `the record is written as the freedesktop specification writes it`() {
        val text = TrashInfo("/storage/emulated/0/a b.txt", 1_797_061_267_000, null).write(paris)
        val lines = text.lines()
        assertEquals("[Trash Info]", lines[0])
        assertEquals("Path=/storage/emulated/0/a%20b.txt", lines[1])
        assertTrue(lines[2].matches(Regex("DeletionDate=\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}")))
        assertEquals("X-Seca-DeletedAt=1797061267000", lines[3])
        assertTrue("no size line when the size is unknown", text.lines().none { it.startsWith("X-Seca-Size") })
    }

    @Test
    fun `a record written by a desktop is read from its local date`() {
        val text = "[Trash Info]\r\nPath=/home/me/notes.txt\r\nDeletionDate=2026-12-11T09:41:07\r\n"
        val info = TrashInfo.parse(text, paris)!!
        assertEquals("/home/me/notes.txt", info.originalPath)
        assertEquals(LocalDateTime.parse("2026-12-11T09:41:07").atZone(paris).toInstant().toEpochMilli(), info.deletedAt)
        assertNull(info.size)
    }

    @Test
    fun `anything else is not a record`() {
        assertNull(TrashInfo.parse("Path=/a", paris))
        assertNull(TrashInfo.parse("[Trash Info]\nDeletionDate=2026-12-11T09:41:07", paris))
        assertNull(TrashInfo.parse("[Trash Info]\nPath=", paris))
    }

    @Test
    fun `paths are percent-encoded byte by byte and decoded back`() {
        assertEquals("/a/%C3%A9t%C3%A9%20%28copie%29", TrashInfo.encodePath("/a/été (copie)"))
        assertEquals("/a/été (copie)", TrashInfo.decodePath("/a/%C3%A9t%C3%A9%20%28copie%29"))
    }

    @Test
    fun `a malformed escape is kept as written`() {
        assertEquals("/a/100%zz", TrashInfo.decodePath("/a/100%zz"))
        assertEquals("/a/50%", TrashInfo.decodePath("/a/50%"))
    }
}
