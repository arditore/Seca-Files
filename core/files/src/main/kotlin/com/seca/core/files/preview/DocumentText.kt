package com.seca.core.files.preview

import android.util.Xml
import com.seca.core.files.model.ContentProblem
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileResult
import com.seca.core.files.model.FileTypes
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** What a document reads as, once its formatting is set aside. */
sealed interface DocumentContent {
    /** Plain text, and whether the file went on past what was read. */
    data class Text(val text: String, val truncated: Boolean) : DocumentContent

    /** A word-processor document: its paragraphs, in order. */
    data class Paragraphs(val paragraphs: List<String>, val truncated: Boolean) : DocumentContent

    /** A presentation: the text of each slide. */
    data class Slides(val slides: List<List<String>>) : DocumentContent

    /** A spreadsheet or a CSV file: each sheet's name and rows. */
    data class Sheets(val sheets: List<Sheet>) : DocumentContent

    data class Sheet(val name: String, val rows: List<List<String>>, val truncated: Boolean)
}

/**
 * Reads documents for the preview: text files, CSV, and the Office formats (DOCX, XLSX, PPTX) and
 * their OpenDocument cousin (ODT), whose text lives in XML inside a ZIP.
 *
 * It shows what a document says, not how it looks: no fonts, no images, no layout. For that the
 * owner opens it in another app, which the preview always offers. Reading stops at a few hundred
 * thousand characters, so a log file of a gigabyte opens at once instead of filling the memory.
 */
object DocumentText {

    const val MAX_CHARS = 400_000
    private const val MAX_ROWS = 1_000
    private const val MAX_COLUMNS = 52

    suspend fun read(file: File): FileResult<DocumentContent> = withContext(Dispatchers.IO) {
        try {
            val content = when (FileTypes.extensionOf(file.name)) {
                "docx", "docm", "dotx" -> word(file)
                "odt" -> openDocument(file)
                "pptx", "pptm" -> slides(file)
                "xlsx", "xlsm" -> workbook(file)
                "csv" -> FileInputStream(file).use { DocumentContent.Sheets(listOf(csv(it, file.name, ','))) }
                "tsv" -> FileInputStream(file).use { DocumentContent.Sheets(listOf(csv(it, file.name, '\t'))) }
                else -> FileInputStream(file).use { text(it) }
            }
            FileResult.Ok(content)
        } catch (_: ZipException) {
            FileResult.Err(FileError.Unreadable(file.path, ContentProblem.Damaged))
        } catch (_: XmlPullParserException) {
            FileResult.Err(FileError.Unreadable(file.path, ContentProblem.Damaged))
        } catch (e: IOException) {
            FileResult.Err(FileError.from(e, file.path))
        } catch (_: SecurityException) {
            FileResult.Err(FileError.AccessDenied(file.path))
        }
    }

    /**
     * The start of a text file, decoded as its byte-order mark says, else as UTF-8, else as
     * Latin-1, which can decode anything and is what most old Western text files are.
     */
    fun text(input: InputStream): DocumentContent.Text {
        val bytes = input.readNBytesCompat(MAX_CHARS * 2 + 1)
        val truncated = bytes.size > MAX_CHARS * 2
        val body = if (truncated) bytes.copyOf(MAX_CHARS * 2) else bytes
        val (charset, skip) = when {
            body.startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            body.startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            body.startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> null to 0
        }
        val text = if (charset != null) {
            String(body, skip, body.size - skip, charset)
        } else {
            decodeStrict(body, Charsets.UTF_8, lenientEnd = truncated) ?: String(body, Charsets.ISO_8859_1)
        }
        return DocumentContent.Text(text.take(MAX_CHARS), truncated || text.length > MAX_CHARS)
    }

    /** Comma-separated values as RFC 4180 has them: quoted fields, doubled quotes, line breaks inside quotes. */
    fun csv(input: InputStream, name: String, separator: Char): DocumentContent.Sheet {
        val text = text(input)
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        val s = text.text
        while (i < s.length && rows.size < MAX_ROWS) {
            val c = s[i]
            when {
                quoted && c == '"' && i + 1 < s.length && s[i + 1] == '"' -> { field.append('"'); i++ }
                c == '"' && (quoted || field.isEmpty()) -> quoted = !quoted
                !quoted && c == separator -> { row += field.toString(); field.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                    row += field.toString(); field.clear()
                    rows += row.take(MAX_COLUMNS); row = ArrayList()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); rows += row.take(MAX_COLUMNS) }
        return DocumentContent.Sheet(name, rows, text.truncated || rows.size >= MAX_ROWS)
    }

    private fun word(file: File): DocumentContent = ZipFile(file).use { zip ->
        val entry = zip.getEntry("word/document.xml") ?: throw ZipException("Not a Word document")
        zip.getInputStream(entry).use { paragraphs(it, paragraph = "p", run = "t", tab = "tab", lineBreak = "br") }
    }

    private fun openDocument(file: File): DocumentContent = ZipFile(file).use { zip ->
        val entry = zip.getEntry("content.xml") ?: throw ZipException("Not an OpenDocument file")
        zip.getInputStream(entry).use { paragraphs(it, paragraph = "p", run = null, tab = "tab", lineBreak = "line-break", heading = "h") }
    }

    /**
     * Gathers the text of each paragraph element. [run] names the element that holds text in
     * formats that put it in one (`w:t` in Word); OpenDocument puts it straight in the paragraph.
     */
    private fun paragraphs(
        input: InputStream,
        paragraph: String,
        run: String?,
        tab: String,
        lineBreak: String,
        heading: String? = null,
    ): DocumentContent.Paragraphs {
        val parser = parser(input)
        val paragraphs = ArrayList<String>()
        val current = StringBuilder()
        var depth = 0
        var inRun = run == null
        // Word lists a paragraph's tab stops as `w:tab` elements too, inside its properties.
        var inProperties = 0
        var total = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    paragraph, heading -> depth++
                    run -> inRun = true
                    "pPr", "rPr" -> inProperties++
                    tab -> if (depth > 0 && inProperties == 0) current.append('\t')
                    lineBreak -> if (depth > 0 && inProperties == 0) current.append('\n')
                }
                XmlPullParser.TEXT -> if (depth > 0 && inRun && inProperties == 0) current.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "pPr", "rPr" -> inProperties--
                    run -> inRun = false
                    paragraph, heading -> {
                        depth--
                        if (depth == 0) {
                            paragraphs += current.toString()
                            total += current.length
                            current.clear()
                            if (total > MAX_CHARS) return DocumentContent.Paragraphs(paragraphs, truncated = true)
                        }
                    }
                }
            }
        }
        return DocumentContent.Paragraphs(collapseBlankRuns(paragraphs), truncated = false)
    }

    private fun slides(file: File): DocumentContent = ZipFile(file).use { zip ->
        val names = zip.entries().toList().map { it.name }
            .mapNotNull { name -> SlideName.matchEntire(name)?.let { it.groupValues[1].toInt() to name } }
            .sortedBy { it.first }
        if (names.isEmpty()) throw ZipException("Not a presentation")
        DocumentContent.Slides(
            names.map { (_, name) ->
                zip.getInputStream(zip.getEntry(name)).use { input ->
                    paragraphs(input, paragraph = "p", run = "t", tab = "tab", lineBreak = "br").paragraphs.filter { it.isNotBlank() }
                }
            },
        )
    }

    /** The sheets of a workbook, their cells as the shared strings and the stored values say. */
    private fun workbook(file: File): DocumentContent = ZipFile(file).use { zip ->
        val shared = zip.getEntry("xl/sharedStrings.xml")?.let { entry -> zip.getInputStream(entry).use(::sharedStrings) }.orEmpty()
        val names = zip.getEntry("xl/workbook.xml")?.let { entry -> zip.getInputStream(entry).use(::sheetNames) }.orEmpty()
        val sheets = zip.entries().toList().map { it.name }
            .mapNotNull { name -> SheetName.matchEntire(name)?.let { it.groupValues[1].toInt() to name } }
            .sortedBy { it.first }
        if (sheets.isEmpty()) throw ZipException("Not a workbook")
        DocumentContent.Sheets(
            sheets.map { (index, name) ->
                zip.getInputStream(zip.getEntry(name)).use { sheet(it, names.getOrNull(index - 1) ?: "Sheet $index", shared) }
            },
        )
    }

    private fun sharedStrings(input: InputStream): List<String> {
        val parser = parser(input)
        val strings = ArrayList<String>()
        val current = StringBuilder()
        var inItem = false
        var inText = false
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { inItem = true; current.clear() }
                    "t" -> inText = inItem
                }
                XmlPullParser.TEXT -> if (inText) current.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inText = false
                    "si" -> { strings += current.toString(); inItem = false }
                }
            }
        }
        return strings
    }

    private fun sheetNames(input: InputStream): List<String> {
        val parser = parser(input)
        val names = ArrayList<String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "sheet") {
                names += parser.getAttributeValue(null, "name").orEmpty()
            }
        }
        return names
    }

    private fun sheet(input: InputStream, name: String, shared: List<String>): DocumentContent.Sheet {
        val parser = parser(input)
        val rows = ArrayList<List<String>>()
        var row: MutableList<String>? = null
        var column = 0
        var type: String? = null
        var value = StringBuilder()
        var inValue = false
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> row = ArrayList()
                    "c" -> {
                        column = columnOf(parser.getAttributeValue(null, "r")) ?: (row?.size ?: 0)
                        type = parser.getAttributeValue(null, "t")
                        value = StringBuilder()
                    }
                    "v", "t" -> inValue = true
                }
                XmlPullParser.TEXT -> if (inValue) value.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v", "t" -> inValue = false
                    "c" -> row?.let { cells ->
                        if (column < MAX_COLUMNS) {
                            while (cells.size < column) cells += ""
                            val text = value.toString()
                            cells += if (type == "s") shared.getOrNull(text.toIntOrNull() ?: -1).orEmpty() else text
                        }
                    }
                    "row" -> {
                        row?.let { rows += it }
                        row = null
                        if (rows.size >= MAX_ROWS) return DocumentContent.Sheet(name, rows, truncated = true)
                    }
                }
            }
        }
        return DocumentContent.Sheet(name, rows, truncated = false)
    }

    /** `C12` is the third column. */
    private fun columnOf(reference: String?): Int? {
        if (reference.isNullOrEmpty()) return null
        var column = 0
        for (c in reference) {
            if (!c.isLetter()) break
            column = column * 26 + (c.uppercaseChar() - 'A' + 1)
        }
        return (column - 1).takeIf { it >= 0 }
    }

    private fun parser(input: InputStream): XmlPullParser = Xml.newPullParser().apply {
        // Namespaces off: elements are matched by their local name, whatever prefix a writer chose.
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(input, null)
    }.let { NamespaceStripping(it) }

    private fun collapseBlankRuns(paragraphs: List<String>): List<String> =
        paragraphs.filterIndexed { i, p -> p.isNotBlank() || (i > 0 && paragraphs[i - 1].isNotBlank()) }

    private fun decodeStrict(bytes: ByteArray, charset: Charset, lenientEnd: Boolean): String? {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        // A cut made mid-character at the end of a long file is not a sign of another encoding.
        val body = if (lenientEnd) bytes.copyOf((bytes.size - 4).coerceAtLeast(0)) else bytes
        return try {
            decoder.decode(ByteBuffer.wrap(body)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it].toByte() }

    private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(limit, 64 * 1024))
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (total < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - total))
            if (read < 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private val SlideName = Regex("ppt/slides/slide(\\d+)\\.xml")
    private val SheetName = Regex("xl/worksheets/sheet(\\d+)\\.xml")
}

/**
 * With namespaces off, the parser reports `w:t` rather than `t`; this hands the rest of the code
 * the local name, so it reads the same whichever prefix a document uses.
 */
private class NamespaceStripping(private val parser: XmlPullParser) : XmlPullParser by parser {
    override fun getName(): String? = parser.name?.substringAfter(':')
}
