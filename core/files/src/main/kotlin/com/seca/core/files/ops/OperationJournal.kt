package com.seca.core.files.ops

/**
 * The record of operations under way, kept so that one interrupted by the system, a crash or a
 * restart is noticed and tidied up the next time the app opens.
 *
 * Two things are recorded. The operation itself, so the owner can be told that copying 30 photos
 * to the card stopped part of the way. And every half-written file, so it can be removed: a copy is
 * written under a hidden temporary name and only takes its real name once complete, which means an
 * interrupted copy never leaves a truncated file looking like a whole one — but it does leave the
 * temporary file, and this is how it is found again.
 */
interface OperationJournal {
    suspend fun begin(kind: OperationKind, items: Int, destination: String?): Long
    suspend fun end(id: Long)
    suspend fun partialStarted(path: String)
    suspend fun partialEnded(path: String)

    /** Removes the leftovers of interrupted operations and says what they were. */
    suspend fun recover(): RecoveryReport
}

/** What an interrupted operation left behind, and what was done about it. */
data class RecoveryReport(
    val interrupted: List<InterruptedOperation> = emptyList(),
    /** Half-written copies removed. */
    val removedPartials: Int = 0,
) {
    val isEmpty: Boolean get() = interrupted.isEmpty() && removedPartials == 0
}

data class InterruptedOperation(val kind: OperationKind, val items: Int, val destination: String?, val startedAt: Long)

/** For tests, and for anything that runs without a database. */
class MemoryJournal : OperationJournal {
    private var next = 0L
    val running = mutableMapOf<Long, InterruptedOperation>()
    val partials = mutableSetOf<String>()

    override suspend fun begin(kind: OperationKind, items: Int, destination: String?): Long {
        val id = ++next
        running[id] = InterruptedOperation(kind, items, destination, System.currentTimeMillis())
        return id
    }

    override suspend fun end(id: Long) {
        running.remove(id)
    }

    override suspend fun partialStarted(path: String) {
        partials += path
    }

    override suspend fun partialEnded(path: String) {
        partials -= path
    }

    override suspend fun recover(): RecoveryReport {
        val removed = partials.count { java.io.File(it).delete() }
        val report = RecoveryReport(running.values.toList(), removed)
        running.clear()
        partials.clear()
        return report
    }
}
