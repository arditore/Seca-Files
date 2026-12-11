package com.seca.core.files.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FileTypesTest {

    @Test
    fun `extensions are lower-cased and double extensions kept whole`() {
        assertEquals("jpg", FileTypes.extensionOf("photo.JPG"))
        assertEquals("tar.gz", FileTypes.extensionOf("backup.tar.gz"))
        assertEquals("gz", FileTypes.extensionOf("log.gz"))
        assertEquals("", FileTypes.extensionOf(".nomedia"))
        assertEquals("", FileTypes.extensionOf("README"))
        assertEquals("", FileTypes.extensionOf("trailing."))
    }

    @Test
    fun `the extension decides the kind`() {
        assertEquals(FileKind.Folder, FileTypes.kindOf("photos.jpg", isDirectory = true))
        assertEquals(FileKind.Image, FileTypes.kindOf("IMG_0001.HEIC"))
        assertEquals(FileKind.Video, FileTypes.kindOf("clip.mkv"))
        assertEquals(FileKind.Audio, FileTypes.kindOf("voice.opus"))
        assertEquals(FileKind.Document, FileTypes.kindOf("facture.pdf"))
        assertEquals(FileKind.Archive, FileTypes.kindOf("backup.tar.gz"))
        assertEquals(FileKind.Apk, FileTypes.kindOf("app.apk"))
        assertEquals(FileKind.Other, FileTypes.kindOf("data.bin"))
    }

    @Test
    fun `the MIME type is only asked when the extension says nothing`() {
        assertEquals(FileKind.Image, FileTypes.kindOf("download", mime = "image/png"))
        assertEquals(FileKind.Apk, FileTypes.kindOf("download", mime = "application/vnd.android.package-archive"))
        assertEquals(FileKind.Archive, FileTypes.kindOf("download", mime = "application/zip"))
        assertEquals(FileKind.Other, FileTypes.kindOf("download", mime = "application/x-unknown"))
        // A wrong MIME type does not override a known extension.
        assertEquals(FileKind.Document, FileTypes.kindOf("notes.txt", mime = "image/png"))
    }

    @Test
    fun `a MIME type is never empty`() {
        assertEquals("application/pdf", FileTypes.mimeOf("a.pdf"))
        assertEquals("application/octet-stream", FileTypes.mimeOf("a.bin"))
        assertEquals("text/x-weird", FileTypes.mimeOf("a.bin", fallback = "text/x-weird"))
        assertEquals("application/octet-stream", FileTypes.mimeOf("a.bin", fallback = " "))
    }

    @Test
    fun `each preview goes to the viewer that can show it`() {
        assertEquals(PreviewType.Image, FileTypes.previewOf("a.webp"))
        assertEquals(PreviewType.Video, FileTypes.previewOf("a.mp4"))
        assertEquals(PreviewType.Audio, FileTypes.previewOf("a.flac"))
        assertEquals(PreviewType.Pdf, FileTypes.previewOf("a.pdf"))
        assertEquals(PreviewType.Office, FileTypes.previewOf("a.docx"))
        assertEquals(PreviewType.Office, FileTypes.previewOf("a.csv"))
        assertEquals(PreviewType.Text, FileTypes.previewOf("build.gradle.kts"))
        assertEquals(PreviewType.Archive, FileTypes.previewOf("a.tar.gz"))
        assertEquals(PreviewType.Apk, FileTypes.previewOf("a.apk"))
        assertEquals(PreviewType.None, FileTypes.previewOf("a.rar"))
        assertEquals(PreviewType.None, FileTypes.previewOf("a.pdf", isDirectory = true))
    }
}
