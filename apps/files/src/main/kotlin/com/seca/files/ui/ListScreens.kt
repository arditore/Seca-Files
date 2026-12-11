package com.seca.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.SecaEmptyState
import com.seca.core.design.component.SecaSearchField
import com.seca.core.design.component.SecaTopBar
import com.seca.core.files.index.Category
import com.seca.core.files.model.FileItem
import com.seca.files.FilesViewModel
import com.seca.files.R
import com.seca.files.Screen
import com.seca.files.container
import com.seca.files.data.Layout
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The files of one category, gathered from every folder by the index. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CategoryScreen(vm: FilesViewModel, category: Category, snackbar: SnackbarHostState, onOpenItem: (FileItem, List<FileItem>) -> Unit) {
    val files by remember(category) { vm.categoryFiles(category) }.collectAsState(null)
    LaunchedEffect(Unit) { vm.refreshIndex(maxAgeMillis = 60_000) }
    FileListScreen(
        vm = vm,
        title = categoryName(category),
        items = files,
        snackbar = snackbar,
        onOpenItem = onOpenItem,
        empty = {
            SecaEmptyState(
                title = stringResource(R.string.category_empty, categoryName(category)),
                description = stringResource(if (category == Category.Large) R.string.category_large_empty else R.string.category_empty_hint),
                icon = category.kind?.icon() ?: FilesIcons.File,
            )
        },
        subtitle = files?.let { list -> pluralStringResource(R.plurals.items_size, list.size, list.size, size(list.sumOf { it.size })) },
    )
}

/** Every favourite still on the storage; the home screen says which ones have gone missing. */
@Composable
fun FavoritesScreen(vm: FilesViewModel, snackbar: SnackbarHostState, onOpenItem: (FileItem, List<FileItem>) -> Unit) {
    val favorites by vm.favorites.collectAsState()
    val context = LocalContext.current
    // One stat per favourite: off the main thread, so a folder on a slow card cannot stall a frame.
    val items by produceState<List<FileItem>?>(null, favorites) {
        value = withContext(Dispatchers.IO) {
            favorites.filterNot { it.missing }.mapNotNull { context.container.fileSystem.stat(it.path) }
        }
    }
    FileListScreen(
        vm = vm,
        title = stringResource(R.string.favorites),
        items = items,
        snackbar = snackbar,
        onOpenItem = { item, all -> if (item.isDirectory) vm.open(Screen.Folder(item.path)) else onOpenItem(item, all) },
        empty = {
            SecaEmptyState(
                title = stringResource(R.string.no_favorites),
                description = stringResource(R.string.no_favorites_hint),
                icon = SecaIcons.Star,
            )
        },
    )
}

/** A search limited to one folder and what is under it. */
@Composable
fun FolderSearchScreen(vm: FilesViewModel, under: String?, snackbar: SnackbarHostState, onOpenItem: (FileItem, List<FileItem>) -> Unit) {
    val query by vm.query.collectAsState()
    val kinds by vm.kinds.collectAsState()
    val results by vm.results.collectAsState()
    var chosen by rememberChosen()
    val chosenItems = results.orEmpty().filter { it.path in chosen }
    BackHandler(enabled = chosenItems.isNotEmpty()) { chosen = emptySet() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { FilesSnackbarHost(snackbar) },
        topBar = {
            if (chosenItems.isNotEmpty()) {
                FileChoiceBar(
                    vm = vm,
                    chosen = chosenItems,
                    all = results.orEmpty(),
                    onClear = { chosen = emptySet() },
                    onChooseAll = { chosen = results.orEmpty().map { it.path }.toSet() },
                )
                return@Scaffold
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding()
                    .padding(vertical = 8.dp),
            ) {
                SecaSearchField(
                    query = query,
                    onQueryChange = vm::setQuery,
                    placeholder = if (under != null) stringResource(R.string.search_in, File(under).name) else stringResource(R.string.search_files),
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    IconButton(onClick = vm::back) { Icon(SecaIcons.Close, contentDescription = stringResource(R.string.close)) }
                }
                KindFilters(kinds, vm::toggleKind, Modifier.padding(top = 8.dp))
            }
        },
        bottomBar = { OperationHost(vm) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            SearchResults(vm, chosen, { chosen = it }, onOpenItem)
        }
    }
}

/** A titled list of files from anywhere, with the same choosing and the same actions as a folder. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FileListScreen(
    vm: FilesViewModel,
    title: String,
    items: List<FileItem>?,
    snackbar: SnackbarHostState,
    onOpenItem: (FileItem, List<FileItem>) -> Unit,
    empty: @Composable () -> Unit,
    subtitle: String? = null,
) {
    val settings by vm.settings.collectAsState()
    val favorites by vm.favoritePaths.collectAsState()
    var chosen by rememberChosen()
    val list = items.orEmpty()
    val chosenItems = list.filter { it.path in chosen }
    BackHandler(enabled = chosenItems.isNotEmpty()) { chosen = emptySet() }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { FilesSnackbarHost(snackbar) },
        topBar = {
            if (chosenItems.isNotEmpty()) {
                FileChoiceBar(
                    vm = vm,
                    chosen = chosenItems,
                    all = list,
                    onClear = { chosen = emptySet() },
                    onChooseAll = { chosen = list.map { it.path }.toSet() },
                )
                return@Scaffold
            }
            SecaTopBar(title = title, onBack = vm::back) {
                IconButton(onClick = { vm.setLayout(if (settings.layout == Layout.List) Layout.Grid else Layout.List) }) {
                    Icon(
                        if (settings.layout == Layout.List) FilesIcons.Grid else FilesIcons.List,
                        contentDescription = stringResource(if (settings.layout == Layout.List) R.string.show_grid else R.string.show_list),
                    )
                }
            }
        },
        bottomBar = { OperationHost(vm) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                items == null -> LoadingIndicator(Modifier.align(Alignment.Center))
                items.isEmpty() -> empty()
                else -> FileCollection(
                    items = items,
                    layout = settings.layout,
                    actions = FileActions(
                        chosen = chosen,
                        favorites = favorites,
                        onOpen = { item -> onOpenItem(item, items) },
                        onToggle = { item -> chosen = if (item.path in chosen) chosen - item.path else chosen + item.path },
                    ),
                    header = subtitle?.let { text ->
                        {
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 12.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}
