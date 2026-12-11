package com.seca.core.files.index

import com.seca.core.files.model.FileKind

/** The shortcuts on the home screen, each a view of the index. */
enum class Category {
    Images,
    Videos,
    Audio,
    Documents,
    Archives,
    Apks,
    Downloads,
    Large,
    Recent,
    ;

    /** The kind of file it gathers, for the categories that are one. */
    val kind: FileKind?
        get() = when (this) {
            Images -> FileKind.Image
            Videos -> FileKind.Video
            Audio -> FileKind.Audio
            Documents -> FileKind.Document
            Archives -> FileKind.Archive
            Apks -> FileKind.Apk
            Downloads, Large, Recent -> null
        }
}

/** A category's files and their total, for its tile and its screen. */
data class CategorySummary(val category: Category, val count: Int, val bytes: Long)

object Categories {

    /** A file this large is "large": a film, a disk image, a backup — the things worth looking at to free space. */
    const val LARGE_BYTES = 100L * 1024 * 1024

    /** How far back "recent" reaches. */
    const val RECENT_MILLIS = 30L * 24 * 60 * 60 * 1000

    private const val RECENT_LIMIT = 500

    /**
     * The files of [category], ordered as the category is read: the largest first for large files,
     * the newest first for everything else.
     */
    fun files(snapshot: IndexSnapshot, category: Category, includeHidden: Boolean, now: Long = System.currentTimeMillis()): List<IndexedFile> {
        val visible = snapshot.files.asSequence().filter { !it.isDirectory && (includeHidden || !it.hidden) }
        return when (category) {
            Category.Large -> visible.filter { it.size >= LARGE_BYTES }.sortedByDescending { it.size }.toList()
            Category.Recent -> visible.filter { now - it.modified in 0..RECENT_MILLIS }
                .sortedByDescending { it.modified }.take(RECENT_LIMIT).toList()
            Category.Downloads -> visible.filter { isDownload(it) }.sortedByDescending { it.modified }.toList()
            else -> visible.filter { it.kind == category.kind }.sortedByDescending { it.modified }.toList()
        }
    }

    fun summaries(snapshot: IndexSnapshot, includeHidden: Boolean, now: Long = System.currentTimeMillis()): List<CategorySummary> =
        Category.entries.map { category ->
            val files = files(snapshot, category, includeHidden, now)
            CategorySummary(category, files.size, files.sumOf { it.size })
        }

    /** In the Download folder of a volume, where browsers and messaging apps put what they fetch. */
    private fun isDownload(file: IndexedFile): Boolean {
        val relative = file.path.removePrefix(file.root).trimStart('/')
        return relative.startsWith("Download/") || relative.startsWith("Downloads/")
    }
}
