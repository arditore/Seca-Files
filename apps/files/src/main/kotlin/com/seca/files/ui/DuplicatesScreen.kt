package com.seca.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.SecaChoiceAction
import com.seca.core.design.component.SecaChoiceBar
import com.seca.core.design.component.SecaEmptyState
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.component.SecaSectionLabel
import com.seca.core.design.component.SecaTopBar
import com.seca.core.files.engine.ContentHasher
import com.seca.core.files.model.FileItem
import com.seca.files.DuplicatesState
import com.seca.files.FilesViewModel
import com.seca.files.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Files with the same content in more than one place. Found by reading them on the phone; what
 * to keep is always the owner's choice, and what goes, goes to the trash.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DuplicatesScreen(vm: FilesViewModel, snackbar: SnackbarHostState, onOpenItem: (FileItem, List<FileItem>) -> Unit) {
    val state by vm.duplicates.collectAsState()
    val operation by vm.operation.collectAsState()
    val dialogs = LocalDialogs.current
    var chosen by rememberChosen()
    val groups = (state as? DuplicatesState.Done)?.groups.orEmpty()
    val allFiles = groups.flatMap { it.files }
    val chosenItems = allFiles.filter { it.path in chosen }.map { it.toItem() }
    BackHandler(enabled = chosen.isNotEmpty()) { chosen = emptySet() }
    // What was deleted leaves the groups once the delete is over.
    LaunchedEffect(operation == null) {
        if (operation == null) {
            val gone = withContext(Dispatchers.IO) { allFiles.filterNot { File(it.path).exists() }.map { it.path }.toSet() }
            if (gone.isNotEmpty()) {
                vm.forgetDuplicates(gone)
                chosen = chosen - gone
            }
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { FilesSnackbarHost(snackbar) },
        topBar = {
            if (chosenItems.isNotEmpty()) {
                SecaChoiceBar(
                    count = chosenItems.size,
                    onClear = { chosen = emptySet() },
                    actions = listOf(
                        SecaChoiceAction(SecaIcons.Delete, stringResource(R.string.delete)) {
                            requestDelete(vm, dialogs, chosenItems)
                            chosen = emptySet()
                        },
                    ),
                )
                return@Scaffold
            }
            SecaTopBar(title = stringResource(R.string.duplicates), onBack = vm::back) {
                if (state is DuplicatesState.Done) TextButton(onClick = vm::findDuplicates) { Text(stringResource(R.string.search_again)) }
            }
        },
        bottomBar = { OperationHost(vm) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val s = state) {
                DuplicatesState.Idle -> SecaEmptyState(
                    title = stringResource(R.string.duplicates_title),
                    description = stringResource(R.string.duplicates_description, ContentHasher.Default.algorithm),
                    icon = FilesIcons.Duplicates,
                    action = { Button(onClick = vm::findDuplicates) { Text(stringResource(R.string.find_duplicates)) } },
                )
                is DuplicatesState.Scanning -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(32.dp),
                ) {
                    val progress = s.progress
                    Text(stringResource(R.string.duplicates_reading), style = MaterialTheme.typography.titleLarge)
                    if (progress != null && progress.totalBytes > 0) {
                        LinearWavyProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
                        Text(
                            stringResource(R.string.progress_of, size(progress.doneBytes), size(progress.totalBytes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 16.dp))
                    }
                    TextButton(onClick = vm::stopDuplicates, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.stop)) }
                }
                is DuplicatesState.Done -> if (s.groups.isEmpty()) {
                    SecaEmptyState(
                        title = stringResource(R.string.no_duplicates),
                        description = stringResource(R.string.no_duplicates_hint),
                        icon = SecaIcons.Check,
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                        item(key = "summary") {
                            Column(Modifier.padding(horizontal = 32.dp)) {
                                Text(
                                    pluralStringResource(R.plurals.duplicate_summary, s.groups.size, s.groups.size, size(s.groups.sumOf { it.wastedBytes })),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                FilledTonalButton(
                                    onClick = {
                                        // The newest copy of each stays; the owner reviews the rest before anything happens.
                                        chosen = s.groups.flatMap { g -> g.files.sortedByDescending { it.modified }.drop(1) }.map { it.path }.toSet()
                                    },
                                    modifier = Modifier.padding(top = 12.dp),
                                ) { Text(stringResource(R.string.choose_all_but_newest)) }
                            }
                        }
                        s.groups.forEach { group ->
                            item(key = "g-" + group.hash + group.size) {
                                SecaSectionLabel(pluralStringResource(R.plurals.copies_of, group.files.size, group.files.size, size(group.size)))
                            }
                            val items = group.files.map { it.toItem() }
                            itemsIndexed(items, key = { _, f -> "d-" + f.path }) { i, item ->
                                DuplicateRow(
                                    item = item,
                                    index = i,
                                    count = items.size,
                                    chosen = item.path in chosen,
                                    onToggle = { chosen = if (item.path in chosen) chosen - item.path else chosen + item.path },
                                    onOpen = { onOpenItem(item, items) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DuplicateRow(item: FileItem, index: Int, count: Int, chosen: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    val context = LocalContext.current
    SecaGroupItem(index = index, count = count) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .semantics { selected = chosen }
                .combinedClickable(onClick = onToggle, onLongClick = onOpen, onLongClickLabel = stringResource(R.string.open))
                .padding(16.dp),
        ) {
            FileIcon(item, chosen)
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 16.dp),
            ) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    placeName(File(item.path).parent.orEmpty()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
                Text(context.date(item.modified), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
