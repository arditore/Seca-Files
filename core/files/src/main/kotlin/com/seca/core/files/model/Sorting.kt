package com.seca.core.files.model

import java.text.Collator
import java.util.Locale

enum class SortKey { Name, Modified, Size, Type }

/**
 * How a folder is ordered. Folders come first unless the owner says otherwise, as in every file
 * manager people already know: a folder is somewhere to go, a file is something to open, and
 * mixing them makes both harder to find.
 */
data class SortOrder(
    val key: SortKey = SortKey.Name,
    val descending: Boolean = false,
    val foldersFirst: Boolean = true,
) {
    /** The order a newly chosen key starts in: newest and largest first, names from A. */
    fun withKey(newKey: SortKey): SortOrder =
        if (newKey == key) copy(descending = !descending) else copy(key = newKey, descending = newKey == SortKey.Modified || newKey == SortKey.Size)

    fun stored(): String = "${key.name}:${if (descending) "desc" else "asc"}:${if (foldersFirst) "folders" else "mixed"}"

    companion object {
        /** Reads [stored] back; anything unreadable is the default order rather than an error. */
        fun of(stored: String?): SortOrder {
            val parts = stored?.split(":") ?: return SortOrder()
            val key = SortKey.entries.firstOrNull { it.name == parts.getOrNull(0) } ?: return SortOrder()
            return SortOrder(key, parts.getOrNull(1) == "desc", parts.getOrNull(2) != "mixed")
        }
    }
}

/**
 * Compares names as a person reads them: `photo 2` before `photo 10`, `Été` next to `ete`, and
 * capitals no different from small letters.
 *
 * A plain string comparison puts `IMG_10.jpg` before `IMG_9.jpg` and every capitalised name before
 * every lower-case one, which is the order nobody has ever meant. Runs of digits compare by value;
 * everything else goes through the phone's own collation, so `Ä` sorts where a German reader expects
 * it and `é` where a French one does.
 */
class NaturalNameComparator(locale: Locale = Locale.getDefault()) : Comparator<String> {

    private val collator: Collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val endA = digitsEnd(a, i)
                val endB = digitsEnd(b, j)
                val byValue = compareDigits(a.substring(i, endA), b.substring(j, endB))
                if (byValue != 0) return byValue
                i = endA
                j = endB
            } else {
                val endA = textEnd(a, i)
                val endB = textEnd(b, j)
                val byText = collator.compare(a.substring(i, endA), b.substring(j, endB))
                if (byText != 0) return byText
                i = endA
                j = endB
            }
        }
        val byLength = (a.length - i).compareTo(b.length - j)
        if (byLength != 0) return byLength
        // Equal to a reader, but not the same name: a stable order between `a.txt` and `A.txt`.
        return a.compareTo(b)
    }

    private fun digitsEnd(s: String, from: Int): Int {
        var k = from
        while (k < s.length && s[k].isDigit()) k++
        return k
    }

    private fun textEnd(s: String, from: Int): Int {
        var k = from
        while (k < s.length && !s[k].isDigit()) k++
        return k
    }

    /** By value without parsing, so a run of thirty digits does not overflow anything. */
    private fun compareDigits(a: String, b: String): Int {
        val ta = a.trimStart('0')
        val tb = b.trimStart('0')
        if (ta.length != tb.length) return ta.length.compareTo(tb.length)
        val byDigits = ta.compareTo(tb)
        // `007` after `7`: the same number, the longer spelling second.
        return if (byDigits != 0) byDigits else a.length.compareTo(b.length)
    }
}

/** Orders entries for display. Pure, so the tests can hold it to what the owner sees. */
fun List<FileItem>.sortedFor(order: SortOrder, locale: Locale = Locale.getDefault()): List<FileItem> {
    val names = NaturalNameComparator(locale)
    val byName = Comparator<FileItem> { x, y -> names.compare(x.name, y.name) }
    val byKey: Comparator<FileItem>? = when (order.key) {
        SortKey.Name -> null
        SortKey.Modified -> compareBy { it.modified }
        SortKey.Size -> compareBy { it.size }
        SortKey.Type -> compareBy { it.extension }
    }
    // Only the key is reversed: two files of the same size still read from A to Z.
    val directed = when {
        byKey == null -> if (order.descending) byName.reversed() else byName
        order.descending -> byKey.reversed().then(byName)
        else -> byKey.then(byName)
    }
    val full = if (order.foldersFirst) compareBy<FileItem> { !it.isDirectory }.then(directed) else directed
    return sortedWith(full)
}
