package com.seca.core.files.model

import java.util.Locale

/**
 * What a file is, as far as the owner is concerned: the categories on the home screen, the
 * colour and icon of a row, the slice of the storage chart.
 *
 * Decided by the extension first and the MIME type second. The extension is what the owner sees
 * and what every other app on the phone goes by; a MIME type is only as good as whoever wrote it,
 * and on Android a file in shared storage usually has none until MediaStore guesses one — from
 * the extension.
 */
enum class FileKind {
    Folder,
    Image,
    Video,
    Audio,
    Document,
    Archive,
    Apk,
    Other,
}

/** How a file can be shown inside the app, without handing it to another one. */
enum class PreviewType {
    Image,
    Video,
    Audio,
    Pdf,
    Text,

    /** An Office or OpenDocument file, or a table in CSV: shown as its text, its slides or its cells. */
    Office,
    Archive,
    Apk,

    /** Nothing built in: details, and "open with". */
    None,
}

/** The tables everything about a file's type is read from. One place, so two screens cannot disagree. */
object FileTypes {

    private val Images = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp", "dng", "svg", "ico")
    private val Videos = setOf("mp4", "mkv", "mov", "webm", "3gp", "m4v", "avi", "ts", "wmv")
    private val Audios = setOf("mp3", "wav", "flac", "aac", "ogg", "oga", "opus", "m4a", "amr", "mid", "midi", "wma")
    private val Documents = setOf(
        "pdf", "txt", "md", "csv", "tsv", "rtf", "log", "json", "xml", "html", "htm",
        "doc", "docx", "odt", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "epub",
        "vcf", "ics", "kt", "java", "py", "js", "c", "h", "cpp", "rs", "sh", "yml", "yaml", "toml", "ini", "srt",
    )
    private val Archives = setOf("zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "zst", "tar.gz", "tar.bz2", "tar.xz")
    private val Apks = setOf("apk", "apks", "xapk", "apkm")

    /** Plain text the built-in viewer reads as it is. */
    private val Texts = setOf(
        "txt", "md", "csv", "tsv", "log", "json", "xml", "html", "htm", "vcf", "ics", "srt",
        "kt", "kts", "java", "py", "js", "c", "h", "cpp", "rs", "sh", "yml", "yaml", "toml", "ini", "gradle", "properties", "conf",
    )

    /** Images Android can decode on every version this app runs on; HEIC and AVIF are checked at run time. */
    private val Decodable = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")

    private val Mimes = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
        "gif" to "image/gif", "heic" to "image/heic", "heif" to "image/heif", "avif" to "image/avif",
        "bmp" to "image/bmp", "svg" to "image/svg+xml", "dng" to "image/x-adobe-dng", "ico" to "image/x-icon",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "mov" to "video/quicktime",
        "webm" to "video/webm", "3gp" to "video/3gpp", "avi" to "video/x-msvideo", "ts" to "video/mp2t", "wmv" to "video/x-ms-wmv",
        "mp3" to "audio/mpeg", "wav" to "audio/wav", "flac" to "audio/flac", "aac" to "audio/aac",
        "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/opus", "m4a" to "audio/mp4", "amr" to "audio/amr",
        "mid" to "audio/midi", "midi" to "audio/midi", "wma" to "audio/x-ms-wma",
        "pdf" to "application/pdf", "txt" to "text/plain", "md" to "text/markdown", "csv" to "text/csv",
        "tsv" to "text/tab-separated-values", "rtf" to "application/rtf", "log" to "text/plain",
        "json" to "application/json", "xml" to "text/xml", "html" to "text/html", "htm" to "text/html",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "odt" to "application/vnd.oasis.opendocument.text",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "epub" to "application/epub+zip", "vcf" to "text/x-vcard", "ics" to "text/calendar", "srt" to "application/x-subrip",
        "zip" to "application/zip", "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
        "tar.gz" to "application/gzip", "bz2" to "application/x-bzip2", "xz" to "application/x-xz",
        "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar", "zst" to "application/zstd",
        "apk" to "application/vnd.android.package-archive",
    )

    /**
     * The extension as the type tables know it, lower-cased: `photo.JPG` is `jpg`, and the double
     * extensions archives use are kept whole, because `backup.tar.gz` is a tarball and not merely
     * something compressed. A name that starts with its only dot (`.nomedia`) has no extension.
     */
    fun extensionOf(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        for (double in DoubleExtensions) if (lower.endsWith(".$double") && lower.length > double.length + 1) return double
        val dot = lower.lastIndexOf('.')
        return if (dot <= 0 || dot == lower.length - 1) "" else lower.substring(dot + 1)
    }

    fun kindOf(name: String, isDirectory: Boolean = false, mime: String? = null): FileKind {
        if (isDirectory) return FileKind.Folder
        val ext = extensionOf(name)
        when (ext) {
            in Images -> return FileKind.Image
            in Videos -> return FileKind.Video
            in Audios -> return FileKind.Audio
            in Apks -> return FileKind.Apk
            in Archives -> return FileKind.Archive
            in Documents -> return FileKind.Document
        }
        val type = mime?.lowercase(Locale.ROOT) ?: return FileKind.Other
        return when {
            type.startsWith("image/") -> FileKind.Image
            type.startsWith("video/") -> FileKind.Video
            type.startsWith("audio/") -> FileKind.Audio
            type.startsWith("text/") || type == "application/pdf" -> FileKind.Document
            type == "application/vnd.android.package-archive" -> FileKind.Apk
            type in ArchiveMimes -> FileKind.Archive
            else -> FileKind.Other
        }
    }

    /** The MIME type to hand another app, never empty: a share with no type is refused by most of them. */
    fun mimeOf(name: String, fallback: String? = null): String =
        Mimes[extensionOf(name)] ?: fallback?.takeIf { it.isNotBlank() } ?: "application/octet-stream"

    fun previewOf(name: String, isDirectory: Boolean = false): PreviewType {
        if (isDirectory) return PreviewType.None
        val ext = extensionOf(name)
        return when {
            ext in Decodable -> PreviewType.Image
            ext in setOf("mp4", "m4v", "mkv", "mov", "webm", "3gp") -> PreviewType.Video
            ext in setOf("mp3", "wav", "flac", "aac", "ogg", "oga", "opus", "m4a", "amr", "mid", "midi") -> PreviewType.Audio
            ext == "pdf" -> PreviewType.Pdf
            ext in OfficeReadable -> PreviewType.Office
            ext in Texts -> PreviewType.Text
            ext in setOf("zip", "tar", "gz", "tgz", "tar.gz", "epub", "jar") -> PreviewType.Archive
            ext == "apk" -> PreviewType.Apk
            else -> PreviewType.None
        }
    }

    /** What [com.seca.core.files.preview.DocumentText] can read beyond plain text. */
    private val OfficeReadable = setOf("docx", "docm", "dotx", "odt", "pptx", "pptm", "xlsx", "xlsm", "csv", "tsv")

    private val DoubleExtensions = listOf("tar.gz", "tar.bz2", "tar.xz")
    private val ArchiveMimes = setOf(
        "application/zip", "application/x-tar", "application/gzip", "application/x-gzip",
        "application/x-bzip2", "application/x-xz", "application/x-7z-compressed", "application/vnd.rar",
        "application/x-rar-compressed", "application/zstd",
    )
}
