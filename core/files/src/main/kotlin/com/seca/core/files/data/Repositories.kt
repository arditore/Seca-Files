package com.seca.core.files.data

import com.seca.core.files.db.FavoriteEntity
import com.seca.core.files.db.FavoritesDao
import com.seca.core.files.db.JournalDao
import com.seca.core.files.db.PartialFileEntity
import com.seca.core.files.db.RunningOperationEntity
import com.seca.core.files.db.SearchHistoryDao
import com.seca.core.files.db.SearchHistoryEntity
import com.seca.core.files.ops.FileChange
import com.seca.core.files.ops.InterruptedOperation
import com.seca.core.files.ops.OperationJournal
import com.seca.core.files.ops.OperationKind
import com.seca.core.files.ops.RecoveryReport
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** A favourite, and whether it is still where it was when it was starred. */
data class Favorite(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val addedAt: Long,
    /** Moved or deleted by another app since: shown as missing, never silently dropped. */
    val missing: Boolean,
)

class FavoritesRepository(private val dao: FavoritesDao, private val clock: () -> Long = System::currentTimeMillis) {

    /** The favourites, each one checked against the disk as it is read. */
    fun observe(): Flow<List<Favorite>> = dao.observe().map { rows ->
        withContext(Dispatchers.IO) {
            rows.map { Favorite(it.path, it.name, it.isDirectory, it.addedAt, missing = !File(it.path).exists()) }
        }
    }

    fun paths(): Flow<Set<String>> = dao.observe().map { rows -> rows.mapTo(HashSet()) { it.path } }

    suspend fun add(path: String, isDirectory: Boolean) =
        dao.put(FavoriteEntity(path, path.substringAfterLast('/'), isDirectory, clock()))

    suspend fun remove(path: String) = dao.remove(path)

    /** Keeps the favourites pointing at the right files as this app moves, renames and deletes them. */
    suspend fun follow(change: FileChange) {
        when (change) {
            is FileChange.Moved -> dao.move(change.from, change.to, change.to.substringAfterLast('/'))
            is FileChange.Removed -> dao.removeTree(change.path)
            is FileChange.Created -> Unit
        }
    }
}

/**
 * What was searched for, when the owner lets the app remember it.
 *
 * Off is off: with history disabled, nothing is written and what was there is erased, rather than
 * kept and merely not shown.
 */
class SearchHistoryRepository(private val dao: SearchHistoryDao, private val clock: () -> Long = System::currentTimeMillis) {

    fun observe(enabled: Flow<Boolean>): Flow<List<String>> =
        combine(enabled, dao.observe(SHOWN)) { on, rows -> if (on) rows.map { it.query } else emptyList() }

    suspend fun record(query: String) {
        val text = query.trim()
        if (text.length < 2) return
        dao.put(SearchHistoryEntity(text, clock()))
        dao.trim(KEPT)
    }

    suspend fun remove(query: String) = dao.remove(query)

    suspend fun clear() = dao.clear()

    private companion object {
        const val SHOWN = 8
        const val KEPT = 50
    }
}

/** The journal of operations under way, kept in the database so it outlives the process. */
class DatabaseJournal(private val dao: JournalDao, private val clock: () -> Long = System::currentTimeMillis) : OperationJournal {

    override suspend fun begin(kind: OperationKind, items: Int, destination: String?): Long =
        dao.begin(RunningOperationEntity(kind = kind.name, items = items, destination = destination, startedAt = clock()))

    override suspend fun end(id: Long) = dao.end(id)

    override suspend fun partialStarted(path: String) = dao.partial(PartialFileEntity(path, clock()))

    override suspend fun partialEnded(path: String) = dao.partialDone(path)

    override suspend fun recover(): RecoveryReport = withContext(Dispatchers.IO) {
        val interrupted = dao.running().map {
            InterruptedOperation(
                kind = OperationKind.entries.firstOrNull { kind -> kind.name == it.kind } ?: OperationKind.Copy,
                items = it.items,
                destination = it.destination,
                startedAt = it.startedAt,
            )
        }
        // Only a file under the temporary name is ever removed: a half-written copy, never a
        // file the owner could have meant to keep.
        val removed = dao.partials().count { row ->
            val file = File(row.path)
            file.name.endsWith(".seca-part") && file.isFile && file.delete()
        }
        dao.clearRunning()
        dao.clearPartials()
        RecoveryReport(interrupted, removed)
    }
}
