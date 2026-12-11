package com.seca.core.files.preview

import com.seca.core.files.model.ContentProblem
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileResult
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Office files are read with Android's own XML parser, hence Robolectric. */
@RunWith(RobolectricTestRunner::class)
class DocumentTextTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun office(name: String, vararg parts: Pair<String, String>): File {
        val file = File(temp.root, name)
        ZipOutputStream(file.outputStream()).use { out ->
            for ((path, xml) in parts) {
                out.putNextEntry(ZipEntry(path))
                out.write(xml.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    private fun text(bytes: ByteArray) = DocumentText.text(ByteArrayInputStream(bytes)).text

    @Test
    fun `text is decoded as its byte-order mark says, else UTF-8, else Latin-1`() {
        assertEquals("été", text("été".toByteArray(Charsets.UTF_8)))
        assertEquals("été", text(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "été".toByteArray()))
        assertEquals("été", text(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "été".toByteArray(Charsets.UTF_16LE)))
        assertEquals("été", text("été".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun `a long text is cut and says so`() {
        val content = DocumentText.text(ByteArrayInputStream(ByteArray(DocumentText.MAX_CHARS * 2 + 10) { 'a'.code.toByte() }))
        assertTrue(content.truncated)
        assertEquals(DocumentText.MAX_CHARS, content.text.length)
        assertFalse(DocumentText.text(ByteArrayInputStream("short".toByteArray())).truncated)
    }

    @Test
    fun `CSV fields keep their quotes, commas and line breaks`() {
        val csv = "name,note\r\n\"Dupont, Jean\",\"said \"\"hi\"\"\"\nx,\"two\nlines\"\n"
        val sheet = DocumentText.csv(ByteArrayInputStream(csv.toByteArray()), "people.csv", ',')
        assertEquals(
            listOf(listOf("name", "note"), listOf("Dupont, Jean", "said \"hi\""), listOf("x", "two\nlines")),
            sheet.rows,
        )
    }

    @Test
    fun `a Word document reads as its paragraphs`() = runTest {
        val file = office(
            "letter.docx",
            "word/document.xml" to """<?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
                <w:p><w:pPr><w:tabs><w:tab w:val="left" w:pos="720"/></w:tabs></w:pPr><w:r><w:t>Hello</w:t></w:r><w:r><w:t xml:space="preserve"> world</w:t></w:r></w:p>
                <w:p><w:r><w:t>A</w:t><w:tab/><w:t>B</w:t></w:r></w:p>
                </w:body></w:document>""",
        )
        val content = (DocumentText.read(file) as FileResult.Ok).value as DocumentContent.Paragraphs
        assertEquals(listOf("Hello world", "A\tB"), content.paragraphs)
    }

    @Test
    fun `a workbook reads as its sheets, shared strings resolved`() = runTest {
        val file = office(
            "budget.xlsx",
            "xl/workbook.xml" to """<workbook><sheets><sheet name="Janvier" sheetId="1"/></sheets></workbook>""",
            "xl/sharedStrings.xml" to """<sst><si><t>Loyer</t></si><si><t>Total</t></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<worksheet><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1"><v>800</v></c></row>
                <row r="2"><c r="A2" t="s"><v>1</v></c><c r="B2" t="inlineStr"><is><t>soit</t></is></c></row>
                </sheetData></worksheet>""",
        )
        val sheet = ((DocumentText.read(file) as FileResult.Ok).value as DocumentContent.Sheets).sheets.single()
        assertEquals("Janvier", sheet.name)
        assertEquals(listOf(listOf("Loyer", "", "800"), listOf("Total", "soit")), sheet.rows)
    }

    @Test
    fun `a presentation reads slide by slide, in order`() = runTest {
        fun slide(text: String) = """<p:sld xmlns:p="p" xmlns:a="a"><p:txBody><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:txBody></p:sld>"""
        val file = office("talk.pptx", "ppt/slides/slide10.xml" to slide("Ten"), "ppt/slides/slide2.xml" to slide("Two"))
        val slides = ((DocumentText.read(file) as FileResult.Ok).value as DocumentContent.Slides).slides
        assertEquals(listOf(listOf("Two"), listOf("Ten")), slides)
    }

    @Test
    fun `a file that is not what its name says is damaged`() = runTest {
        val file = File(temp.root, "fake.docx").apply { writeText("not a zip") }
        val error = (DocumentText.read(file) as FileResult.Err).error
        assertEquals(ContentProblem.Damaged, (error as FileError.Unreadable).problem)
    }
}
