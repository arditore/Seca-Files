package com.seca.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.SecaEmptyState
import com.seca.core.design.component.SecaTopBar
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileItem
import com.seca.files.FilesViewModel
import com.seca.files.FolderState
import com.seca.files.R
import com.seca.files.Screen
import com.seca.files.data.Layout
import com.seca.files.requestAllFilesAccess
import java.io.File

/**
 * One folder: on the phone's storage when [documentTitle] is null, lent by another app otherwise.
 */
@Composable
fun FolderScreen(
    vm: FilesViewModel,
    path: String,
    documentTitle: String?,
    onOpenItem: (FileItem, List<FileItem>) -> Unit,
) {
    val context = LocalContext.current
    val dialogs = LocalDialogs.current
    val isDocument = documentTitle != null
    val state by remember(path) { if (isDocument) vm.documentFolder(path) else vm.folder(path) }.collectAsState(FolderState())
    val settings by vm.settings.collectAsState()
    val favorites by vm.favoritePaths.collectAsState()
    val clipboard by vm.clipboard.collectAsState()
    val volumes by vm.volumes.collectAsState()
    val operation by vm.operation.collectAsState()
    var chosen by rememberChosen()
    val chosenItems = state.items.filter { it.path in chosen }
    // Files chosen in a folder that changed since are let go rather than acted on blind.
    LaunchedEffect(state.items) { chosen = chosen.intersect(state.items.mapTo(HashSet()) { it.path }) }
    BackHandler(enabled = chosenItems.isNotEmpty()) { chosen = emptySet() }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val fabExpanded by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemIndex == 0 }
    }
    val title = documentTitle ?: volumes.firstOrNull { it.root.trimEnd('/') == path.trimEnd('/') }?.let { volumeName(it) } ?: File(path).name

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            if (chosenItems.isNotEmpty()) {
                FileChoiceBar(
                    vm = vm,
                    chosen = chosenItems,
                    all = state.items,
                    onClear = { chosen = emptySet() },
                    onChooseAll = { chosen = state.items.map { it.path }.toSet() },
                )
                return@Scaffold
            }
            Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                SecaTopBar(title = title, onBack = vm::back) {
                    if (!isDocument) {
                        IconButton(onClick = { vm.startSearch(path) }) {
                            Icon(SecaIcons.Search, contentDescription = stringResource(R.string.search_here))
                        }
                    }
                    IconButton(onClick = { dialogs.request = DialogRequest.Sort }) {
                        Icon(FilesIcons.Sort, contentDescription = stringResource(R.string.sort_by))
                    }
                    IconButton(onClick = { vm.setLayout(if (settings.layout == Layout.List) Layout.Grid else Layout.List) }) {
                        Icon(
                            if (settings.layout == Layout.List) FilesIcons.Grid else FilesIcons.List,
                            contentDescription = stringResource(if (settings.layout == Layout.List) R.string.show_grid else R.string.show_list),
                        )
                    }
                    FolderMenu(vm, path, isDocument, showHidden = settings.showHidden, starred = path in favorites)
                }
                if (!isDocument) Breadcrumbs(vm, path)
            }
        },
        floatingActionButton = {
            if (chosenItems.isEmpty() && state.error == null) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.new_folder)) },
                    icon = { Icon(FilesIcons.NewFolder, contentDescription = if (fabExpanded) null else stringResource(R.string.new_folder)) },
                    onClick = { dialogs.request = DialogRequest.NewFolder(path) },
                    expanded = fabExpanded,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        },
        bottomBar = {
            BottomBars {
                clipboard?.let { clip ->
                    // A folder cannot be pasted into itself or below itself, and nothing is pasted
                    // while another copy runs; the button says so by being off.
                    val intoItself = clip.items.any { it.isDirectory && (path == it.path || path.startsWith(it.path + "/")) }
                    PasteBar(
                        count = clip.items.size,
                        move = clip.move,
                        canPaste = !intoItself && operation == null,
                        onPaste = { vm.paste(path) },
                        onCancel = vm::clearClipboard,
                    )
                }
                OperationHost(vm)
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val error = state.error
            when {
                error != null -> FolderError(error) { if (error is FileError.AccessDenied) requestAllFilesAccess(context) else vm.onResume() }
                state.loading -> Unit
                state.items.isEmpty() -> SecaEmptyState(
                    title = stringResource(R.string.empty_folder),
                    description = stringResource(if (settings.showHidden) R.string.empty_folder_hint else R.string.empty_folder_hidden_hint),
                    icon = FilesIcons.Folder,
                )
                else -> FileCollection(
                    items = state.items,
                    layout = settings.layout,
                    listState = listState,
                    gridState = gridState,
                    actions = FileActions(
                        chosen = chosen,
                        favorites = favorites,
                        onOpen = { item ->
                            when {
                                item.isDirectory && item.isDocument -> vm.open(Screen.DocumentFolder(item.path, item.name))
                                item.isDirectory -> vm.open(Screen.Folder(item.path))
                                else -> onOpenItem(item, state.items)
                            }
                        },
                        onToggle = { item -> chosen = if (item.path in chosen) chosen - item.path else chosen + item.path },
                    ),
                )
            }
        }
    }
}

@Composable
private fun FolderError(error: FileError, onRetry: () -> Unit) {
    val context = LocalContext.current
    SecaEmptyState(
        title = stringResource(R.string.cannot_open_folder),
        description = context.failure(error),
        icon = FilesIcons.Warning,
        action = {
            Button(onClick = onRetry) {
                Text(stringResource(if (error is FileError.AccessDenied) R.string.allow_access else R.string.try_again))
            }
        },
    )
}

@Composable
private fun FolderMenu(vm: FilesViewModel, path: String, isDocument: Boolean, showHidden: Boolean, starred: Boolean) {
    var open by remember { mutableStateOf(false) }
    val dialogs = LocalDialogs.current
    Box {
        IconButton(onClick = { open = true }) {
            Icon(SecaIcons.MoreVert, contentDescription = stringResource(R.string.more_options))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.show_hidden)) },
                leadingIcon = { Icon(FilesIcons.Visible, contentDescription = null) },
                trailingIcon = { Switch(checked = showHidden, onCheckedChange = null) },
                onClick = { vm.setShowHidden(!showHidden) },
            )
            if (!isDocument) {
                val folder = remember(path) { FileItem(path, File(path).name, isDirectory = true, size = 0, modified = File(path).lastModified()) }
                DropdownMenuItem(
                    text = { Text(stringResource(if (starred) R.string.unfavorite else R.string.add_favorite)) },
                    leadingIcon = { Icon(if (starred) SecaIcons.StarOutline else SecaIcons.Star, contentDescription = null) },
                    onClick = {
                        open = false
                        vm.toggleFavorite(folder)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.details)) },
                    leadingIcon = { Icon(FilesIcons.Info, contentDescription = null) },
                    onClick = {
                        open = false
                        dialogs.request = DialogRequest.Details(folder)
                    },
                )
            }
        }
    }
}

/** Where this folder is, each step a way back to it. */
@Composable
private fun Breadcrumbs(vm: FilesViewModel, path: String) {
    val volumes by vm.volumes.collectAsState()
    val volume = volumes.filter { path == it.root || path.startsWith(it.root.trimEnd('/') + "/") }.maxByOrNull { it.root.length }
    val crumbs = remember(path, volume) {
        val root = volume?.root?.trimEnd('/') ?: "/"
        val parts = path.removePrefix(root).trim('/').split('/').filter { it.isNotEmpty() }
        listOf(root to null) + parts.mapIndexed { i, name -> (root + "/" + parts.take(i + 1).joinToString("/")) to name }
    }
    val rootName = if (volume == null) "/" else volumeName(volume)
    val state = rememberLazyListState()
    LaunchedEffect(crumbs.size) { state.scrollToItem((crumbs.size - 1).coerceAtLeast(0)) }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    ) {
        itemsIndexed(crumbs, key = { _, c -> c.first }) { i, (crumbPath, name) ->
            val last = i == crumbs.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i > 0) {
                    Icon(
                        FilesIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = name ?: rootName,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (last) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                        .clickable(enabled = !last) { vm.jumpTo(crumbPath) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}
