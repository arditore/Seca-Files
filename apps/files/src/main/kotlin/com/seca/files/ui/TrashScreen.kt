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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.seca.core.design.component.SecaDialog
import com.seca.core.design.component.SecaEmptyState
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.component.SecaTopBar
import com.seca.core.files.trash.TrashEntry
import com.seca.files.FilesViewModel
import com.seca.files.R
import java.io.File

/**
 * The trash: what was deleted, when, and from where, with the way back for each.
 *
 * Nothing here is gone until the owner says so, or until the number of days they chose has
 * passed; and what "delete for good" does is said before it is done.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TrashScreen(vm: FilesViewModel, snackbar: SnackbarHostState) {
    val entries by vm.trash.collectAsState()
    val settings by vm.settings.collectAsState()
    LaunchedEffect(Unit) { vm.refreshTrash() }
    var chosen by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val list = entries.orEmpty()
    val chosenEntries = list.filter { it.key in chosen }
    var confirm by remember { mutableStateOf<List<TrashEntry>?>(null) }
    BackHandler(enabled = chosenEntries.isNotEmpty()) { chosen = emptySet() }

    confirm?.let { going ->
        val all = going.size == list.size && going.size > 1
        SecaDialog(
            onDismiss = { confirm = null },
            title = when {
                all -> stringResource(R.string.empty_trash_title)
                going.size == 1 -> stringResource(R.string.delete_forever_one, going.first().name)
                else -> pluralStringResource(R.plurals.delete_forever_many, going.size, going.size)
            },
            message = stringResource(R.string.delete_forever_message),
            confirmLabel = stringResource(if (all) R.string.empty_trash else R.string.delete_forever),
            onConfirm = {
                vm.deleteFromTrash(going)
                chosen = emptySet()
                confirm = null
            },
            dismissLabel = stringResource(R.string.cancel),
            icon = FilesIcons.DeleteForever,
            destructive = true,
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { FilesSnackbarHost(snackbar) },
        topBar = {
            if (chosenEntries.isNotEmpty()) {
                SecaChoiceBar(
                    count = chosenEntries.size,
                    onClear = { chosen = emptySet() },
                    actions = listOf(
                        SecaChoiceAction(FilesIcons.Restore, stringResource(R.string.restore)) {
                            vm.restore(chosenEntries)
                            chosen = emptySet()
                        },
                        SecaChoiceAction(FilesIcons.DeleteForever, stringResource(R.string.delete_forever)) { confirm = chosenEntries },
                    ),
                    onChooseAll = { chosen = list.map { it.key }.toSet() },
                    allChosen = chosenEntries.size == list.size,
                )
                return@Scaffold
            }
            SecaTopBar(title = stringResource(R.string.trash), onBack = vm::back) {
                if (list.isNotEmpty()) TextButton(onClick = { confirm = list }) { Text(stringResource(R.string.empty_trash)) }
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
                entries == null -> LoadingIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> SecaEmptyState(
                    title = stringResource(R.string.trash_empty),
                    description = trashRule(settings.trashDays),
                    icon = SecaIcons.Delete,
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                    item(key = "rule") {
                        Text(
                            text = trashRule(settings.trashDays) + " " + pluralStringResource(
                                R.plurals.items_size,
                                list.size,
                                list.size,
                                size(list.sumOf { it.size }),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 16.dp),
                        )
                    }
                    itemsIndexed(list, key = { _, e -> e.key }) { i, entry ->
                        TrashRow(
                            entry = entry,
                            index = i,
                            count = list.size,
                            chosen = entry.key in chosen,
                            choosing = chosen.isNotEmpty(),
                            onToggle = { chosen = if (entry.key in chosen) chosen - entry.key else chosen + entry.key },
                            onRestore = { vm.restore(listOf(entry)) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun trashRule(days: Int): String =
    if (days > 0) pluralStringResource(R.plurals.trash_rule_days, days, days) else stringResource(R.string.trash_rule_forever)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrashRow(
    entry: TrashEntry,
    index: Int,
    count: Int,
    chosen: Boolean,
    choosing: Boolean,
    onToggle: () -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    SecaGroupItem(index = index, count = count, modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .semantics { selected = chosen }
                .combinedClickable(
                    onClick = onToggle,
                    onLongClick = onToggle,
                    onLongClickLabel = stringResource(R.string.choose),
                )
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                KindBadge(entry.kind)
                if (chosen) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(SecaIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 16.dp),
            ) {
                Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    text = stringResource(R.string.deleted_on, context.date(entry.deletedAt), context.size(entry.size)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                val from = entry.originalPath?.let { File(it).parent }?.let { placeName(it) }
                Text(
                    text = from ?: stringResource(R.string.origin_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
            }
            if (!choosing) {
                TextButton(onClick = onRestore) { Text(stringResource(R.string.restore)) }
            }
        }
    }
}
