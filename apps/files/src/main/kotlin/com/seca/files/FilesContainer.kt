package com.seca.files

import android.app.Application
import android.content.Context
import com.seca.core.files.data.DatabaseJournal
import com.seca.core.files.data.FavoritesRepository
import com.seca.core.files.data.SearchHistoryRepository
import com.seca.core.files.db.FilesDatabase
import com.seca.core.files.fs.AndroidVolumes
import com.seca.core.files.fs.LocalFileSystem
import com.seca.core.files.index.FileIndex
import com.seca.core.files.ops.AndroidMediaScanner
import com.seca.core.files.ops.FileChange
import com.seca.core.files.ops.FileOperations
import com.seca.core.files.saf.Documents
import com.seca.core.files.trash.Trash
import com.seca.files.data.SettingsStore
import com.seca.files.data.SharedColours
import com.seca.files.ui.Thumbnails
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Everything the app is made of, built once and handed to whoever needs it.
 *
 * By hand rather than with a dependency-injection library: a dozen objects wired in one place
 * read more plainly than the annotations that would generate the same lines.
 */
class FilesContainer(context: Context) {

    private val app = context.applicationContext

    /**
     * Where long work runs: a copy goes on when the screen that started it is closed, because the
     * owner asked for a copy, not for a screen.
     */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: FilesDatabase by lazy { FilesDatabase.open(app) }
    val volumes = AndroidVolumes(app)
    val fileSystem = LocalFileSystem()
    val trash = Trash(volumes, fileSystem)
    val journal by lazy { DatabaseJournal(database.journal()) }
    val operations by lazy { FileOperations(volumes, trash, journal, AndroidMediaScanner(app)) }
    val favorites by lazy { FavoritesRepository(database.favorites()) }
    val searchHistory by lazy { SearchHistoryRepository(database.searchHistory()) }
    val settings = SettingsStore(app)
    val colours = SharedColours(app)
    val documents = Documents(app)
    val thumbnails = Thumbnails(app)

    val index = FileIndex(
        roots = { volumes.volumes().map { it.root } },
        excluded = ::excludedFromIndex,
    )

    init {
        // The favourites and the index follow every change this app makes, as it makes it.
        scope.launch {
            operations.changes.collect { change ->
                favorites.follow(change)
                when (change) {
                    is FileChange.Removed -> index.forget(change.path)
                    is FileChange.Moved -> index.forget(change.from)
                    is FileChange.Created -> Unit
                }
                thumbnails.forget(
                    when (change) {
                        is FileChange.Removed -> change.path
                        is FileChange.Moved -> change.from
                        is FileChange.Created -> change.path
                    },
                )
            }
        }
    }

    /**
     * What the index leaves alone: the trash, and `Android/data` and `Android/obb`, which belong
     * to other apps and which Android has kept even "all files" access out of since Android 11.
     */
    private fun excludedFromIndex(path: String): Boolean =
        trash.isInTrash(path) || path.endsWith("/Android/data") || path.endsWith("/Android/obb")
}

class FilesApplication : Application() {
    val container: FilesContainer by lazy { FilesContainer(this) }
}

val Context.container: FilesContainer get() = (applicationContext as FilesApplication).container
