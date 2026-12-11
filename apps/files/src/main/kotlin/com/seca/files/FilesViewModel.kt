package com.seca.files

import android.app.Application
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.mutableStateListOf
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.seca.core.design.SecaPaletteSpec
import com.seca.core.design.secaPaletteOf
import com.seca.core.design.stored
import com.seca.core.files.archive.Archives
import com.seca.core.files.data.Favorite
import com.seca.core.files.fs.Deletion
import com.seca.core.files.fs.Listing
import com.seca.core.files.fs.StorageVolumeInfo
import com.seca.core.files.index.Categories
import com.seca.core.files.index.Category
import com.seca.core.files.index.CategorySummary
import com.seca.core.files.index.DuplicateFinder
import com.seca.core.files.index.DuplicateGroup
import com.seca.core.files.index.DuplicateProgress
import com.seca.core.files.index.FileSearch
import com.seca.core.files.index.IndexState
import com.seca.core.files.index.SearchQuery
import com.seca.core.files.index.StorageAnalysis
import com.seca.core.files.index.StorageBreakdown
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileResult
import com.seca.core.files.model.OperationReport
import com.seca.core.files.model.SortOrder
import com.seca.core.files.model.sortedFor
import com.seca.core.files.ops.CancelSignal
import com.seca.core.files.ops.Conflict
import com.seca.core.files.ops.ConflictChoice
import com.seca.core.files.ops.ConflictResolver
import com.seca.core.files.ops.OperationEvent
import com.seca.core.files.ops.OperationKind
import com.seca.core.files.ops.OperationProgress
import com.seca.core.files.ops.Resolution
import com.seca.core.files.saf.DocumentRoot
import com.seca.core.files.trash.TrashEntry
import com.seca.files.data.Colours
import com.seca.files.data.FilesSettings
import com.seca.files.data.Layout
import com.seca.files.data.ThemeMode
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A folder's entries as they were last read, or why they could not be. */
data class FolderState(val items: List<FileItem> = emptyList(), val loading: Boolean = true, val error: FileError? = null)

/** What the owner copied or cut, waiting to be pasted. */
data class Clipboard(val items: List<FileItem>, val move: Boolean)

/** The operation under way, at most one at a time, so two copies never fight over the same files. */
data class RunningOperation(val kind: OperationKind, val progress: OperationProgress?, val cancel: CancelSignal)

/** A clash the running operation is waiting for the owner to settle. */
class PendingConflict(val conflict: Conflict, val answer: CompletableDeferred<Resolution>)

data class TrashSummary(val count: Int = 0, val bytes: Long = 0)

sealed interface DuplicatesState {
    data object Idle : DuplicatesState
    data class Scanning(val progress: DuplicateProgress?) : DuplicatesState
    data class Done(val groups: List<DuplicateGroup>) : DuplicatesState
}

/** Which kind of delete a confirmation is for. */
enum class DeleteMode { Trash, Forever }

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class FilesViewModel(application: Application) : AndroidViewModel(application) {

    private val c = application.container

    // --- Navigation ------------------------------------------------------------------------------

    /** The screens, the last one showing. Never empty: Home is always at the bottom. */
    val backStack = mutableStateListOf<Screen>(Screen.Home)

    fun open(screen: Screen) {
        if (backStack.lastOrNull() != screen) backStack += screen
    }

    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    /** Goes to [path] from a breadcrumb: back to it if it is behind, in place of this folder otherwise. */
    fun jumpTo(path: String) {
        val behind = backStack.indexOfLast { it is Screen.Folder && it.path == path }
        if (behind >= 0) {
            while (backStack.size > behind + 1) backStack.removeAt(backStack.lastIndex)
        } else {
            backStack[backStack.lastIndex] = Screen.Folder(path)
        }
    }

    // --- Settings and look -----------------------------------------------------------------------

    val settings: StateFlow<FilesSettings> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, FilesSettings())

    private val _colours = MutableStateFlow(c.colours.remembered())
    val colours: StateFlow<Colours> = _colours.asStateFlow()

    val palette: SecaPaletteSpec? get() = secaPaletteOf(_colours.value.palette)

    fun setPalette(palette: SecaPaletteSpec?) = viewModelScope.launch {
        c.colours.setPalette(palette?.stored())
        _colours.value = c.colours.load()
    }

    fun setBlack(black: Boolean) = viewModelScope.launch {
        c.colours.setBlack(black)
        _colours.value = c.colours.load()
    }

    fun setTheme(mode: ThemeMode) = viewModelScope.launch { c.settings.setTheme(mode) }
    fun setLayout(layout: Layout) = viewModelScope.launch { c.settings.setLayout(layout) }
    fun setShowHidden(show: Boolean) = viewModelScope.launch { c.settings.setShowHidden(show) }
    fun setSort(sort: SortOrder) = viewModelScope.launch { c.settings.setSort(sort) }
    fun setConfirmTrash(on: Boolean) = viewModelScope.launch { c.settings.setConfirmTrash(on) }
    fun setTrashDays(days: Int) = viewModelScope.launch {
        c.settings.setTrashDays(days)
        purgeTrash(days)
    }

    fun setSearchHistory(on: Boolean) = viewModelScope.launch {
        c.settings.setSearchHistory(on)
        if (!on) c.searchHistory.clear()
    }

    fun clearSearchHistory() = viewModelScope.launch { c.searchHistory.clear() }

    // --- Access and storage ----------------------------------------------------------------------

    private val _hasAccess = MutableStateFlow(Environment.isExternalStorageManager())

    /** "All files access", which the owner grants in the phone's settings and may take back any time. */
    val hasAccess: StateFlow<Boolean> = _hasAccess.asStateFlow()

    private val _volumes = MutableStateFlow<List<StorageVolumeInfo>>(emptyList())
    val volumes: StateFlow<List<StorageVolumeInfo>> = _volumes.asStateFlow()

    val index: StateFlow<IndexState> = c.index.state

    private val _documentRoots = MutableStateFlow<List<DocumentRoot>>(emptyList())
    val documentRoots: StateFlow<List<DocumentRoot>> = _documentRoots.asStateFlow()

    /** Bumped after every change and every return to the app, so open folders read the disk again. */
    private val changes = MutableStateFlow(0)

    private var indexing: Job? = null

    /** Everything the phone may have changed while the app was away. */
    fun onResume() {
        val access = Environment.isExternalStorageManager()
        _hasAccess.value = access
        changes.update { it + 1 }
        viewModelScope.launch(Dispatchers.IO) {
            _volumes.value = c.volumes.volumes()
            _documentRoots.value = c.documents.roots()
        }
        if (access) {
            refreshTrash()
            refreshIndex(maxAgeMillis = INDEX_MAX_AGE)
        }
    }

    fun refreshIndex(maxAgeMillis: Long = 0) {
        if (indexing?.isActive == true || !_hasAccess.value) return
        indexing = c.scope.launch { c.index.refresh(maxAgeMillis) }
    }

    // --- Folders ---------------------------------------------------------------------------------

    fun folder(path: String): Flow<FolderState> =
        combine(settings, changes) { s, _ -> s }
            .mapLatest { s ->
                when (val listing = c.fileSystem.list(path, s.showHidden)) {
                    is Listing.Entries -> FolderState(listing.items.sortedFor(s.sort, Locale.getDefault()), loading = false)
                    is Listing.Failed -> FolderState(loading = false, error = listing.error)
                }
            }
            .flowOn(Dispatchers.Default)

    fun documentFolder(uri: String): Flow<FolderState> =
        combine(settings, changes) { s, _ -> s }
            .mapLatest { s ->
                when (val result = c.documents.list(uri.toUri(), s.showHidden)) {
                    is FileResult.Ok -> FolderState(result.value.sortedFor(s.sort, Locale.getDefault()), loading = false)
                    is FileResult.Err -> FolderState(loading = false, error = result.error)
                }
            }
            .flowOn(Dispatchers.Default)

    fun addDocumentRoot(tree: Uri) = viewModelScope.launch(Dispatchers.IO) {
        c.documents.keep(tree)
        _documentRoots.value = c.documents.roots()
        val root = _documentRoots.value.firstOrNull { it.treeUri == tree } ?: return@launch
        withContext(Dispatchers.Main) { open(Screen.DocumentFolder(c.documents.rootDocument(tree).toString(), root.name)) }
    }

    fun forgetDocumentRoot(root: DocumentRoot) = viewModelScope.launch(Dispatchers.IO) {
        c.documents.forget(root.treeUri)
        _documentRoots.value = c.documents.roots()
    }

    fun openDocumentRoot(root: DocumentRoot) = open(Screen.DocumentFolder(c.documents.rootDocument(root.treeUri).toString(), root.name))

    // --- Index views: categories, favourites, storage ---------------------------------------------

    val categories: StateFlow<List<CategorySummary>?> = combine(index, settings) { state, s ->
        (state as? IndexState.Ready)?.snapshot?.let { Categories.summaries(it, s.showHidden) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun categoryFiles(category: Category): Flow<List<FileItem>?> = combine(index, settings) { state, s ->
        val snapshot = when (state) {
            is IndexState.Ready -> state.snapshot
            is IndexState.Building -> state.previous
            IndexState.Empty -> null
        } ?: return@combine null
        Categories.files(snapshot, category, s.showHidden).map { it.toItem() }
    }.flowOn(Dispatchers.Default)

    val favorites: StateFlow<List<Favorite>> = c.favorites.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favoritePaths: StateFlow<Set<String>> = c.favorites.paths()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun toggleFavorite(item: FileItem) = viewModelScope.launch {
        if (item.path in favoritePaths.value) {
            c.favorites.remove(item.path)
            notify(Notice(UiText.Res(R.string.favorite_removed, listOf(item.name))))
        } else {
            c.favorites.add(item.path, item.isDirectory)
            notify(Notice(UiText.Res(R.string.favorite_added, listOf(item.name))))
        }
    }

    fun removeFavorite(path: String) = viewModelScope.launch { c.favorites.remove(path) }

    // --- Search ----------------------------------------------------------------------------------

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _kinds = MutableStateFlow<Set<FileKind>>(emptySet())
    val kinds: StateFlow<Set<FileKind>> = _kinds.asStateFlow()

    private val searchUnder = MutableStateFlow<String?>(null)

    fun startSearch(under: String?) {
        searchUnder.value = under
        _query.value = ""
        _kinds.value = emptySet()
        open(Screen.Search(under))
    }

    fun setQuery(text: String) {
        _query.value = text
    }

    fun toggleKind(kind: FileKind) = _kinds.update { if (kind in it) it - kind else it + kind }

    fun clearKinds() {
        _kinds.value = emptySet()
    }

    /** Null while there is nothing to search for; the matches, best first, otherwise. */
    val results: StateFlow<List<FileItem>?> = combine(
        _query.debounce(SEARCH_DEBOUNCE).distinctUntilChanged(),
        _kinds,
        searchUnder,
        index,
        settings,
    ) { text, kinds, under, state, s ->
        val snapshot = when (state) {
            is IndexState.Ready -> state.snapshot
            is IndexState.Building -> state.previous
            IndexState.Empty -> null
        }
        if (snapshot == null || (text.isBlank() && kinds.isEmpty())) {
            null
        } else {
            FileSearch.run(snapshot.files, SearchQuery(text, kinds, under, s.showHidden)).map { it.toItem() }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val history: StateFlow<List<String>> = c.searchHistory.observe(settings.map { it.searchHistory })
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Kept only when the owner turned the history on: [SearchHistoryRepository] writes nothing otherwise. */
    fun rememberQuery() {
        val text = _query.value
        if (settings.value.searchHistory) viewModelScope.launch { c.searchHistory.record(text) }
    }

    fun forgetQuery(text: String) = viewModelScope.launch { c.searchHistory.remove(text) }

    // --- Trash -----------------------------------------------------------------------------------

    private val _trash = MutableStateFlow<List<TrashEntry>?>(null)
    val trash: StateFlow<List<TrashEntry>?> = _trash.asStateFlow()

    // Declared after the trash it reads: a property is initialised in the order it is written.
    val storage: StateFlow<List<StorageBreakdown>?> = combine(index, volumes, _trash) { state, volumes, trash ->
        val snapshot = (state as? IndexState.Ready)?.snapshot ?: return@combine null
        volumes.map { volume ->
            val trashBytes = trash.orEmpty().filter { it.volumeRoot == volume.root }.sumOf { it.size }
            StorageAnalysis.breakdown(snapshot, volume, trashBytes)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val trashSummary: StateFlow<TrashSummary> = _trash.map { entries ->
        TrashSummary(entries?.size ?: 0, entries?.sumOf { it.size } ?: 0)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, TrashSummary())

    fun refreshTrash() = viewModelScope.launch(Dispatchers.IO) {
        if (Environment.isExternalStorageManager()) _trash.value = c.trash.list()
    }

    private suspend fun purgeTrash(days: Int) {
        if (days <= 0 || !Environment.isExternalStorageManager()) return
        c.trash.purgeOlderThan(days * DAY_MILLIS)
        _trash.value = c.trash.list()
    }

    /** Whether every one of [paths] can go to the trash; if not, deleting them means deleting for good. */
    fun canTrash(paths: List<String>): Boolean = paths.isNotEmpty() && paths.all(c.trash::canTrash)

    // --- Clipboard and operations ----------------------------------------------------------------

    private val _clipboard = MutableStateFlow<Clipboard?>(null)
    val clipboard: StateFlow<Clipboard?> = _clipboard.asStateFlow()

    fun copy(items: List<FileItem>) {
        _clipboard.value = Clipboard(items, move = false)
        notify(Notice(UiText.Plural(R.plurals.ready_to_paste_copy, items.size)))
    }

    fun cut(items: List<FileItem>) {
        _clipboard.value = Clipboard(items, move = true)
        notify(Notice(UiText.Plural(R.plurals.ready_to_paste_move, items.size)))
    }

    fun clearClipboard() {
        _clipboard.value = null
    }

    private val _operation = MutableStateFlow<RunningOperation?>(null)
    val operation: StateFlow<RunningOperation?> = _operation.asStateFlow()

    private val _conflict = MutableStateFlow<PendingConflict?>(null)
    val conflict: StateFlow<PendingConflict?> = _conflict.asStateFlow()

    private val resolver = ConflictResolver { conflict ->
        val answer = CompletableDeferred<Resolution>()
        _conflict.value = PendingConflict(conflict, answer)
        try {
            answer.await()
        } finally {
            _conflict.value = null
        }
    }

    fun answerConflict(resolution: Resolution) {
        _conflict.value?.answer?.complete(resolution)
    }

    /** Stops the operation under way after the file it is on; what is done stays done. */
    fun cancelOperation() {
        _operation.value?.cancel?.cancel()
        _conflict.value?.answer?.complete(Resolution(ConflictChoice.Skip, forAll = true))
    }

    private val _notices = Channel<Notice>(Channel.BUFFERED)
    val notices: Flow<Notice> = _notices.receiveAsFlow()

    private fun notify(notice: Notice) {
        _notices.trySend(notice)
    }

    /** Pastes the clipboard into [destination]: a folder on the phone, or a document folder. */
    fun paste(destination: String) {
        val clip = _clipboard.value ?: return
        val local = clip.items.filterNot { it.isDocument }
        val documents = clip.items.filter { it.isDocument }
        if (destination.startsWith("content://")) {
            // Into another app's folder: copied there, and the original removed after only when it was a cut.
            launchOperation(OperationKind.Copy) { cancel ->
                var report = OperationReport()
                for (item in local) {
                    if (cancel.cancelled) return@launchOperation report.copy(cancelled = true)
                    report += when (val r = c.documents.copyFromLocal(File(item.path), destination.toUri())) {
                        is FileResult.Ok -> {
                            if (clip.move) Deletion.deleteRecursively(File(item.path))
                            OperationReport(done = listOf(r.value.toString()))
                        }
                        is FileResult.Err -> OperationReport(failures = listOf(r.error))
                    }
                }
                if (documents.isNotEmpty()) report += OperationReport(failures = listOf(FileError.Io(destination, "document to document")))
                report
            }
            if (clip.move) _clipboard.value = null
            return
        }
        if (documents.isNotEmpty()) {
            launchOperation(OperationKind.Copy) { cancel ->
                var report = OperationReport()
                for (item in documents) {
                    if (cancel.cancelled) return@launchOperation report.copy(cancelled = true)
                    report += when (val r = c.documents.copyToLocal(item, File(destination))) {
                        is FileResult.Ok -> {
                            if (clip.move) c.documents.delete(item.path.toUri())
                            OperationReport(done = listOf(r.value.path))
                        }
                        is FileResult.Err -> OperationReport(failures = listOf(r.error))
                    }
                }
                report
            }
        }
        if (local.isNotEmpty()) {
            val cancel = CancelSignal()
            runOperation(
                kind = if (clip.move) OperationKind.Move else OperationKind.Copy,
                cancel = cancel,
                events = c.operations.transfer(clip.move, local.map { it.path }, destination, resolver, cancel),
            )
        }
        // A cut is pasted once; a copy can be pasted again elsewhere.
        if (clip.move) _clipboard.value = null
    }

    fun createFolder(parent: String, name: String, then: (String) -> Unit = {}) = viewModelScope.launch {
        if (parent.startsWith("content://")) {
            when (val r = c.documents.createFolder(parent.toUri(), name)) {
                is FileResult.Ok -> changes.update { it + 1 }
                is FileResult.Err -> notify(Notice(UiText.Failure(r.error)))
            }
            return@launch
        }
        when (val r = c.operations.createFolder(parent, name)) {
            is FileResult.Ok -> then(r.value)
            is FileResult.Err -> notify(Notice(UiText.Failure(r.error)))
        }
    }

    fun rename(item: FileItem, name: String) = viewModelScope.launch {
        val result = if (item.isDocument) {
            c.documents.rename(item.path.toUri(), name).let { r ->
                if (r is FileResult.Ok) changes.update { it + 1 }
                r
            }
        } else {
            c.operations.rename(item.path, name)
        }
        if (result is FileResult.Err) notify(Notice(UiText.Failure(result.error)))
    }

    /** Puts [items] in the trash, with a way to take them back out at once. */
    fun moveToTrash(items: List<FileItem>) {
        val cancel = CancelSignal()
        runOperation(OperationKind.Trash, cancel, c.operations.moveToTrash(items.map { it.path }, cancel)) { report ->
            refreshTrash()
            if (report.done.isEmpty()) return@runOperation null
            NoticeAction(R.string.undo) { undoTrash(report.done) }
        }
    }

    private fun undoTrash(storedPaths: List<String>) = viewModelScope.launch(Dispatchers.IO) {
        val entries = c.trash.list().filter { it.storedPath in storedPaths }
        withContext(Dispatchers.Main) { restore(entries) }
    }

    /** Deletes for good, after the owner has confirmed that it cannot be undone. */
    fun deleteForever(items: List<FileItem>) {
        val documents = items.filter { it.isDocument }
        if (documents.isNotEmpty()) {
            launchOperation(OperationKind.Delete) { cancel ->
                var report = OperationReport()
                for (item in documents) {
                    if (cancel.cancelled) return@launchOperation report.copy(cancelled = true)
                    report += when (val r = c.documents.delete(item.path.toUri())) {
                        is FileResult.Ok -> OperationReport(done = listOf(item.path))
                        is FileResult.Err -> OperationReport(failures = listOf(r.error))
                    }
                }
                report
            }
        }
        val local = items.filterNot { it.isDocument }
        if (local.isNotEmpty()) {
            val cancel = CancelSignal()
            runOperation(OperationKind.Delete, cancel, c.operations.deleteForever(local.map { it.path }, cancel))
        }
    }

    fun restore(entries: List<TrashEntry>) {
        if (entries.isEmpty()) return
        runOperation(OperationKind.Restore, CancelSignal(), c.operations.restore(entries, resolver)) {
            refreshTrash()
            null
        }
    }

    fun deleteFromTrash(entries: List<TrashEntry>) {
        if (entries.isEmpty()) return
        runOperation(OperationKind.EmptyTrash, CancelSignal(), c.operations.deleteFromTrash(entries)) {
            refreshTrash()
            null
        }
    }

    fun emptyTrash() = deleteFromTrash(_trash.value.orEmpty())

    /** Unpacks an archive next to itself, into a folder of its own, then opens that folder. */
    fun extract(item: FileItem) {
        launchOperation(OperationKind.Extract) { cancel ->
            val result = Archives.extract(File(item.path)) { p ->
                _operation.update {
                    it?.copy(progress = OperationProgress(OperationKind.Extract, p.doneBytes, p.totalBytes.coerceAtLeast(0), current = p.current))
                }
                if (cancel.cancelled) throw kotlinx.coroutines.CancellationException()
            }
            when (result) {
                is FileResult.Ok -> {
                    withContext(Dispatchers.Main) { open(Screen.Folder(result.value.path)) }
                    OperationReport(done = listOf(result.value.path))
                }
                is FileResult.Err -> OperationReport(failures = listOf(result.error))
            }
        }
    }

    /** Runs one of the engine's operations, showing its progress and, at the end, what became of it. */
    private fun runOperation(
        kind: OperationKind,
        cancel: CancelSignal,
        events: Flow<OperationEvent>,
        after: (OperationReport) -> NoticeAction? = { null },
    ) = launchOperation(kind, cancel, after) {
        var report = OperationReport()
        events.collect { event ->
            when (event) {
                is OperationEvent.Progress -> _operation.update { it?.copy(progress = event.progress) }
                is OperationEvent.Finished -> report = event.report
            }
        }
        report
    }

    private fun launchOperation(
        kind: OperationKind,
        cancel: CancelSignal = CancelSignal(),
        after: (OperationReport) -> NoticeAction? = { null },
        work: suspend (CancelSignal) -> OperationReport,
    ) {
        if (_operation.value != null) {
            notify(Notice(UiText.Res(R.string.busy)))
            return
        }
        _operation.value = RunningOperation(kind, null, cancel)
        c.scope.launch {
            val report = try {
                work(cancel)
            } catch (_: kotlinx.coroutines.CancellationException) {
                OperationReport(cancelled = true)
            } catch (e: Exception) {
                OperationReport(failures = listOf(FileError.from(e)))
            } finally {
                _operation.value = null
            }
            changes.update { it + 1 }
            val action = withContext(Dispatchers.Main) { after(report) }
            notify(Notice(describe(kind, report), action))
            if (report.done.isNotEmpty()) refreshIndex()
        }
    }

    // --- Duplicates ------------------------------------------------------------------------------

    private val _duplicates = MutableStateFlow<DuplicatesState>(DuplicatesState.Idle)
    val duplicates: StateFlow<DuplicatesState> = _duplicates.asStateFlow()
    private var scanning: Job? = null

    fun findDuplicates() {
        if (scanning?.isActive == true) return
        scanning = c.scope.launch {
            _duplicates.value = DuplicatesState.Scanning(null)
            c.index.refresh(maxAgeMillis = INDEX_MAX_AGE)
            val snapshot = c.index.snapshot ?: run {
                _duplicates.value = DuplicatesState.Idle
                return@launch
            }
            val groups = DuplicateFinder().find(snapshot.files, settings.value.showHidden) { progress ->
                _duplicates.value = DuplicatesState.Scanning(progress)
            }
            _duplicates.value = DuplicatesState.Done(groups)
        }
    }

    fun stopDuplicates() {
        scanning?.cancel()
        _duplicates.value = DuplicatesState.Idle
    }

    /** Takes files the owner just removed out of the groups, and groups left with one file with them. */
    fun forgetDuplicates(paths: Set<String>) = _duplicates.update { state ->
        if (state !is DuplicatesState.Done) return@update state
        DuplicatesState.Done(
            state.groups.map { g -> g.copy(files = g.files.filterNot { it.path in paths }) }.filter { it.files.size > 1 },
        )
    }

    // Last of the class on purpose: the work started here runs on other threads at once, and every
    // property it touches (the notices, the trash) has to have been initialised before it does.
    init {
        viewModelScope.launch {
            _colours.value = c.colours.load()
            c.colours.changes().conflate().collect { _colours.value = c.colours.load() }
        }
        viewModelScope.launch {
            c.operations.changes.collect { changes.update { it + 1 } }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // A copy cut short by the app being closed is finished off here: its half-written
            // file is removed, and the owner is told what did not complete.
            val recovery = c.journal.recover()
            recovery.interrupted.firstOrNull()?.let { op ->
                notify(Notice(UiText.Plural(R.plurals.interrupted_operation, op.items, listOf(op.items))))
            }
            // Read from the store itself: at this point the state above may still hold the
            // default of 30 days, and someone who chose to keep the trash until they empty it
            // would lose what is older than that.
            purgeTrash(c.settings.settings.first().trashDays)
        }
    }

    // --- Words for what happened ------------------------------------------------------------------

    private fun describe(kind: OperationKind, report: OperationReport): UiText {
        val failure = report.failures.firstOrNull()
        val done = report.done.size
        return when {
            failure != null && done == 0 -> UiText.Failure(failure, report.failures.size - 1)
            failure != null -> UiText.Plural(R.plurals.partly_done, report.failures.size, listOf(done, report.failures.size))
            report.cancelled -> UiText.Plural(R.plurals.stopped_after, done)
            else -> when (kind) {
                OperationKind.Copy -> UiText.Plural(R.plurals.copied, done)
                OperationKind.Move -> UiText.Plural(R.plurals.moved, done)
                OperationKind.Trash -> UiText.Plural(R.plurals.trashed, done)
                OperationKind.Delete -> UiText.Plural(R.plurals.deleted_forever, done)
                OperationKind.Restore -> UiText.Plural(R.plurals.restored, done)
                OperationKind.EmptyTrash -> UiText.Plural(R.plurals.deleted_forever, done)
                OperationKind.Extract -> UiText.Res(R.string.extracted)
            }.takeIf { done > 0 || report.skipped == 0 } ?: UiText.Plural(R.plurals.skipped, report.skipped)
        }
    }

    private companion object {
        /** An index younger than this is not walked again on return to the app. */
        const val INDEX_MAX_AGE = 60_000L
        const val SEARCH_DEBOUNCE = 120L
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
