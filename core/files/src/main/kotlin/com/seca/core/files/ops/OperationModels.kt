package com.seca.core.files.ops

import com.seca.core.files.model.OperationReport

enum class OperationKind { Copy, Move, Trash, Delete, Restore, EmptyTrash, Extract }

/** How far an operation has come. Bytes are what is being copied; a rename moves none. */
data class OperationProgress(
    val kind: OperationKind,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    val doneItems: Int = 0,
    val totalItems: Int = 0,
    /** The name being worked on now. */
    val current: String? = null,
) {
    /** From 0 to 1; by bytes where there are any, by items otherwise. */
    val fraction: Float
        get() = when {
            totalBytes > 0 -> (doneBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
            totalItems > 0 -> (doneItems.toFloat() / totalItems).coerceIn(0f, 1f)
            else -> 0f
        }
}

sealed interface OperationEvent {
    data class Progress(val progress: OperationProgress) : OperationEvent
    data class Finished(val kind: OperationKind, val report: OperationReport) : OperationEvent
}

/** Something already stands where an item is going. */
data class Conflict(
    val sourcePath: String,
    val targetPath: String,
    val sourceIsDirectory: Boolean,
    val targetIsDirectory: Boolean,
) {
    val name: String get() = targetPath.substringAfterLast('/')

    /** Two folders can be merged; anything else is replaced, kept beside, or skipped. */
    val canMerge: Boolean get() = sourceIsDirectory && targetIsDirectory
}

enum class ConflictChoice {
    /** The one standing there goes to the trash, where the trash is available, and this one takes its place. */
    Replace,

    /** Both stay: this one under a numbered name. */
    KeepBoth,

    /** This one is left out. */
    Skip,

    /** Two folders: what is inside this one goes into that one, item by item. */
    Merge,
}

data class Resolution(val choice: ConflictChoice, val forAll: Boolean = false)

/** Asks the owner what to do, and waits for the answer. */
fun interface ConflictResolver {
    suspend fun resolve(conflict: Conflict): Resolution
}

/** The owner's "stop": checked between files and between chunks of a file. */
class CancelSignal {
    @Volatile
    var cancelled: Boolean = false
        private set

    fun cancel() {
        cancelled = true
    }
}

/** What changed on disk, so the lists, the index and the favourites can follow. */
sealed interface FileChange {
    data class Created(val path: String) : FileChange
    data class Removed(val path: String) : FileChange
    data class Moved(val from: String, val to: String) : FileChange
}
