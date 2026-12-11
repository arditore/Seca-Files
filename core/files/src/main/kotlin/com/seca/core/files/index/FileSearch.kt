package com.seca.core.files.index

import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileTypes

/** What the owner asked for. */
data class SearchQuery(
    val text: String,
    /** Only these kinds; empty means every kind. */
    val kinds: Set<FileKind> = emptySet(),
    /** Only under this folder. */
    val under: String? = null,
    val includeHidden: Boolean = false,
)

/**
 * Search over the index, on the phone. No name ever leaves it.
 *
 * Every word typed has to appear in the name, in any order, with case and accents ignored:
 * `facture 2024` finds `Facture_EDF_2024.pdf`, and `ete` finds `Été à Nice.jpg`. A word written
 * as an extension (`.pdf`, or `ext:pdf`) filters by extension instead of matching the name, and
 * `type:image` by kind, so the filters can be typed as well as tapped.
 *
 * Results come best first: the exact name, then names that start with the query, then names in
 * which a word starts with it, then the rest; within each, the most recently changed first.
 */
object FileSearch {

    fun run(files: List<IndexedFile>, query: SearchQuery, limit: Int = 500): List<IndexedFile> {
        val parsed = parse(query.text)
        val kinds = query.kinds + parsed.kinds
        if (parsed.words.isEmpty() && parsed.extensions.isEmpty() && kinds.isEmpty()) return emptyList()
        val under = query.under?.trimEnd('/')?.plus("/")
        val phrase = parsed.words.joinToString(" ")
        val scored = ArrayList<Pair<IndexedFile, Int>>()
        for (file in files) {
            if (!query.includeHidden && file.hidden) continue
            if (under != null && !file.path.startsWith(under)) continue
            if (kinds.isNotEmpty() && file.kind !in kinds) continue
            if (parsed.extensions.isNotEmpty() && FileTypes.extensionOf(file.name) !in parsed.extensions) continue
            if (parsed.words.any { it !in file.key }) continue
            scored += file to rank(file.key, phrase, parsed.words)
        }
        return scored
            .sortedWith(compareBy<Pair<IndexedFile, Int>> { it.second }.thenByDescending { it.first.modified })
            .take(limit)
            .map { it.first }
    }

    private fun rank(key: String, phrase: String, words: List<String>): Int {
        if (words.isEmpty()) return 3
        val stem = key.substringBeforeLast('.')
        return when {
            key == phrase || stem == phrase -> 0
            key.startsWith(phrase) -> 1
            words.all { word -> WordStart.findAll(key).any { key.startsWith(word, it.range.first) } } -> 2
            else -> 3
        }
    }

    internal class Parsed(val words: List<String>, val extensions: Set<String>, val kinds: Set<FileKind>)

    internal fun parse(text: String): Parsed {
        val words = mutableListOf<String>()
        val extensions = mutableSetOf<String>()
        val kinds = mutableSetOf<FileKind>()
        for (raw in text.trim().split(Whitespace)) {
            if (raw.isEmpty()) continue
            val token = searchKey(raw)
            when {
                token.startsWith("ext:") && token.length > 4 -> extensions += token.removePrefix("ext:").trimStart('.')
                token.startsWith("type:") -> kindNamed(token.removePrefix("type:"))?.let(kinds::add)
                token.startsWith(".") && token.length > 1 && token.drop(1).all { it.isLetterOrDigit() } -> extensions += token.drop(1)
                else -> words += token
            }
        }
        return Parsed(words, extensions, kinds)
    }

    private fun kindNamed(name: String): FileKind? = when (name) {
        "image", "images", "photo", "photos" -> FileKind.Image
        "video", "videos" -> FileKind.Video
        "audio", "music", "song" -> FileKind.Audio
        "doc", "docs", "document", "documents" -> FileKind.Document
        "archive", "archives", "zip" -> FileKind.Archive
        "apk", "app", "apps" -> FileKind.Apk
        "folder", "folders", "dir" -> FileKind.Folder
        else -> null
    }

    private val Whitespace = Regex("\\s+")

    /** Where a word starts inside a file name: the beginning, or after a space or a separator. */
    private val WordStart = Regex("(?:^|(?<=[\\s_\\-.()\\[\\]]))\\S")
}
