package com.seca.core.files.model

/**
 * One entry of a folder, as it was on disk when it was read.
 *
 * [path] is an absolute path for anything on the phone's own storage, and a `content://` URI for
 * a place reached through the Storage Access Framework. Everything else is read once, in the same
 * call, so a row never mixes what a file was with what it has since become.
 */
data class FileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    /** Bytes for a file; zero for a folder, whose size is the sum of what is in it and costs a walk. */
    val size: Long,
    /** Milliseconds since the epoch. */
    val modified: Long,
    val kind: FileKind = FileTypes.kindOf(name, isDirectory),
    val mimeType: String = if (isDirectory) DIRECTORY_MIME else FileTypes.mimeOf(name),
    /** A dot file, or inside one: shown only when the owner asks for hidden files. */
    val hidden: Boolean = name.startsWith("."),
    /** Whether this app may change it. A read-only card or a provider that refuses writes says no. */
    val writable: Boolean = true,
) {
    /** Reached through the Storage Access Framework rather than the file system. */
    val isDocument: Boolean get() = path.startsWith("content://")

    val extension: String get() = FileTypes.extensionOf(name)

    companion object {
        /** What Android's document providers call a folder. */
        const val DIRECTORY_MIME = "vnd.android.document/directory"
    }
}
