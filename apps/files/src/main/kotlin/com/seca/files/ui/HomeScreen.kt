package com.seca.files.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaAppIdentity
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.IconBadge
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.component.SecaSearchField
import com.seca.core.design.component.SecaSectionLabel
import com.seca.core.design.component.SecaSettingRow
import com.seca.core.design.component.SecaSuiteBar
import com.seca.core.files.fs.StorageVolumeInfo
import com.seca.core.files.index.Category
import com.seca.core.files.index.CategorySummary
import com.seca.core.files.index.IndexState
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileTypes
import com.seca.files.FilesViewModel
import com.seca.files.R
import com.seca.files.Screen
import com.seca.files.openSibling
import com.seca.files.requestAllFilesAccess
import java.io.File

@Composable
fun HomeScreen(vm: FilesViewModel, snackbar: SnackbarHostState, onOpenItem: (FileItem, List<FileItem>) -> Unit) {
    val context = LocalContext.current
    val query by vm.query.collectAsState()
    val kinds by vm.kinds.collectAsState()
    val searching = query.isNotBlank() || kinds.isNotEmpty()
    val results by vm.results.collectAsState()
    var chosen by rememberChosen()
    val chosenItems = if (searching) results.orEmpty().filter { it.path in chosen } else emptyList()
    BackHandler(enabled = chosenItems.isNotEmpty()) { chosen = emptySet() }
    // Back empties the search before it leaves the app, as in Seca Phone.
    BackHandler(enabled = chosenItems.isEmpty() && searching) {
        vm.setQuery("")
        vm.clearKinds()
    }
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
                    placeholder = stringResource(R.string.search_files),
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    IconButton(onClick = { vm.open(Screen.Settings) }) {
                        Icon(SecaIcons.Settings, contentDescription = stringResource(R.string.settings))
                    }
                }
                // Filters for a search under way; before one, the categories below do this job.
                AnimatedVisibility(visible = searching) {
                    KindFilters(kinds, vm::toggleKind, Modifier.padding(top = 8.dp))
                }
            }
        },
        bottomBar = {
            Column {
                OperationHost(vm)
                SecaSuiteBar(current = SecaAppIdentity.Files, onSelect = { openSibling(context, it) })
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (searching) {
                SearchResults(vm, chosen, { chosen = it }, onOpenItem)
            } else {
                Dashboard(vm)
            }
        }
    }
}

@Composable
private fun Dashboard(vm: FilesViewModel) {
    val context = LocalContext.current
    val access by vm.hasAccess.collectAsState()
    val volumes by vm.volumes.collectAsState()
    val categories by vm.categories.collectAsState()
    val index by vm.index.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val trash by vm.trashSummary.collectAsState()
    val roots by vm.documentRoots.collectAsState()
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.addDocumentRoot(uri)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (!access) {
            item(key = "access") { AccessCard(onAllow = { requestAllFilesAccess(context) }, onPickFolder = { pickFolder.launch(null) }) }
        } else {
            item(key = "storage-label") { SecaSectionLabel(stringResource(R.string.storage)) }
            itemsIndexed(volumes, key = { _, v -> "volume-" + v.id }) { i, volume ->
                VolumeRow(volume, i, volumes.size) { vm.open(Screen.Folder(volume.root)) }
            }
            item(key = "categories-label") { SecaSectionLabel(stringResource(R.string.categories)) }
            item(key = "categories") {
                CategoryGrid(categories, building = index !is IndexState.Ready) { vm.open(Screen.Files(it)) }
            }
            if (favorites.isNotEmpty()) {
                item(key = "favorites-label") { SecaSectionLabel(stringResource(R.string.favorites)) }
                val shown = favorites.take(FAVORITES_ON_HOME)
                itemsIndexed(shown, key = { _, f -> "fav-" + f.path }) { i, favorite ->
                    val count = shown.size + if (favorites.size > shown.size) 1 else 0
                    SecaGroupItem(
                        index = i,
                        count = count,
                        onClick = {
                            if (favorite.missing) {
                                vm.removeFavorite(favorite.path)
                            } else if (favorite.isDirectory) {
                                vm.open(Screen.Folder(favorite.path))
                            } else {
                                vm.open(Screen.Folder(File(favorite.path).parent ?: favorite.path))
                            }
                        },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
                            KindBadge(if (favorite.isDirectory) FileKind.Folder else FileTypes.kindOf(favorite.name))
                            Column(
                                Modifier
                                    .weight(1f)
                                    .padding(start = 16.dp),
                            ) {
                                Text(favorite.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Text(
                                    text = if (favorite.missing) stringResource(R.string.favorite_missing) else placeName(File(favorite.path).parent.orEmpty()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (favorite.missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.StartEllipsis,
                                )
                            }
                        }
                    }
                }
                if (favorites.size > shown.size) {
                    item(key = "favorites-all") {
                        SecaGroupItem(index = shown.size, count = shown.size + 1, onClick = { vm.open(Screen.Favorites) }) {
                            SecaSettingRow(icon = SecaIcons.Star, title = stringResource(R.string.all_favorites), subtitle = favorites.size.toString())
                        }
                    }
                }
            }
            item(key = "tools-label") { SecaSectionLabel(stringResource(R.string.tools)) }
            item(key = "trash") {
                SecaGroupItem(index = 0, count = 3, onClick = { vm.open(Screen.Trash) }) {
                    SecaSettingRow(
                        icon = SecaIcons.Delete,
                        title = stringResource(R.string.trash),
                        subtitle = if (trash.count == 0) {
                            stringResource(R.string.trash_empty_short)
                        } else {
                            pluralStringResource(R.plurals.items_size, trash.count, trash.count, size(trash.bytes))
                        },
                    )
                }
            }
            item(key = "storage-analysis") {
                SecaGroupItem(index = 1, count = 3, onClick = { vm.open(Screen.Storage) }) {
                    SecaSettingRow(icon = FilesIcons.Chart, title = stringResource(R.string.storage_analysis), subtitle = stringResource(R.string.storage_analysis_hint))
                }
            }
            item(key = "duplicates") {
                SecaGroupItem(index = 2, count = 3, onClick = { vm.open(Screen.Duplicates) }) {
                    SecaSettingRow(icon = FilesIcons.Duplicates, title = stringResource(R.string.duplicates), subtitle = stringResource(R.string.duplicates_hint))
                }
            }
        }
        item(key = "places-label") { SecaSectionLabel(stringResource(R.string.other_places)) }
        itemsIndexed(roots, key = { _, r -> "root-" + r.treeUri }) { i, root ->
            SecaGroupItem(
                index = i,
                count = roots.size + 1,
                onClick = { vm.openDocumentRoot(root) },
                onLongClick = { vm.forgetDocumentRoot(root) },
                onLongClickLabel = stringResource(R.string.forget_place),
            ) {
                SecaSettingRow(icon = FilesIcons.Folder, title = root.name, subtitle = stringResource(R.string.place_from_app))
            }
        }
        item(key = "add-place") {
            SecaGroupItem(index = roots.size, count = roots.size + 1, onClick = { pickFolder.launch(null) }) {
                SecaSettingRow(icon = SecaIcons.Add, title = stringResource(R.string.add_place), subtitle = stringResource(R.string.add_place_hint))
            }
        }
        if (index is IndexState.Building && access) {
            item(key = "indexing") {
                Text(
                    text = (index as IndexState.Building).found.let { pluralStringResource(R.plurals.indexing, it, it) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp),
                )
            }
        }
    }
}

private const val FAVORITES_ON_HOME = 5

@Composable
private fun AccessCard(onAllow: () -> Unit, onPickFolder: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(24.dp),
    ) {
        KindBadge(FileKind.Folder, size = 72.dp)
        Text(
            text = stringResource(R.string.access_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 20.dp),
        )
        Text(
            text = stringResource(R.string.access_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Button(onClick = onAllow, modifier = Modifier.padding(top = 20.dp)) { Text(stringResource(R.string.allow_access)) }
        TextButton(onClick = onPickFolder) { Text(stringResource(R.string.open_one_folder)) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VolumeRow(volume: StorageVolumeInfo, index: Int, count: Int, onClick: () -> Unit) {
    SecaGroupItem(index = index, count = count, onClick = onClick) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    when {
                        volume.primary -> FilesIcons.Phone
                        volume.label.contains("USB", ignoreCase = true) -> FilesIcons.Usb
                        else -> FilesIcons.SdCard
                    },
                )
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = 16.dp),
                ) {
                    Text(
                        text = volumeName(volume),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.used_of, size(volume.usedBytes), size(volume.totalBytes)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.free_space, size(volume.freeBytes)),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            val used = if (volume.totalBytes > 0) volume.usedBytes.toFloat() / volume.totalBytes else 0f
            LinearWavyProgressIndicator(
                progress = { used },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp)
                    .height(10.dp),
            )
        }
    }
}

/** The categories as tiles, three to a row, each in its kind's shape and tone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryGrid(summaries: List<CategorySummary>?, building: Boolean, onOpen: (Category) -> Unit) {
    FlowRow(
        maxItemsInEachRow = 3,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Category.entries.forEach { category ->
            val summary = summaries?.firstOrNull { it.category == category }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(onClick = { onOpen(category) })
                    .padding(vertical = 16.dp, horizontal = 8.dp),
            ) {
                CategoryBadge(category)
                Text(
                    text = categoryName(category),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Text(
                    text = when {
                        summary != null && summary.count > 0 -> size(summary.bytes)
                        summary != null -> stringResource(R.string.category_nothing)
                        building -> "…"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * A category's badge: its kind's, or for the three that are not a kind (downloads, large, recent)
 * a neutral one, so that a colour on this screen always means a kind of file.
 */
@Composable
fun CategoryBadge(category: Category, size: Dp = 48.dp) {
    val kind = category.kind
    if (kind != null) {
        KindBadge(kind, size = size)
        return
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size / 3))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Icon(
            imageVector = when (category) {
                Category.Downloads -> SecaIcons.Download
                Category.Large -> FilesIcons.Big
                else -> FilesIcons.Recent
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}
