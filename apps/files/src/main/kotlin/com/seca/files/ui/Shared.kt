package com.seca.files.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.SecaChoiceAction
import com.seca.core.design.component.SecaChoiceBar
import com.seca.core.design.component.SecaChoicePill
import com.seca.core.design.component.SecaEmptyState
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.component.SecaSectionLabel
import com.seca.core.design.component.SecaSettingRow
import com.seca.core.files.archive.Archives
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.files.FilesViewModel
import com.seca.files.R
import com.seca.files.UiText
import com.seca.files.openWith
import com.seca.files.share
import kotlinx.coroutines.delay

/** A dialog some screen asked for; one at a time, drawn above every screen. */
sealed interface DialogRequest {
    data class Delete(val items: List<FileItem>, val forever: Boolean) : DialogRequest
    data class Rename(val item: FileItem) : DialogRequest
    data class NewFolder(val parent: String) : DialogRequest
    data class Details(val item: FileItem) : DialogRequest
    data object Sort : DialogRequest
}

class Dialogs {
    var request by mutableStateOf<DialogRequest?>(null)

    /** Something that did not go through, said in a dialog until it is read. */
    var problem by mutableStateOf<UiText?>(null)
        private set

    fun report(problem: UiText) {
        this.problem = problem
    }

    fun dismissProblem() {
        problem = null
    }
}

val LocalDialogs = staticCompositionLocalOf { Dialogs() }

/**
 * Asks for [items] to be deleted the right way: straight to the trash, which can give them
 * back, when it can take them all; after a confirmation when the owner asked for one; and
 * always after a plain warning when they would be gone for good.
 */
fun requestDelete(vm: FilesViewModel, dialogs: Dialogs, items: List<FileItem>) {
    if (items.isEmpty()) return
    val forever = !vm.canTrash(items.map { it.path })
    if (forever || vm.settings.value.confirmTrash) {
        dialogs.request = DialogRequest.Delete(items, forever)
    } else {
        vm.moveToTrash(items)
    }
}

/** The ids of the rows chosen in one list, kept across a rotation. */
@Composable
fun rememberChosen() = rememberSaveable { mutableStateOf(emptySet<String>()) }

/** The bar that stands in for the top bar while files are chosen, with what can be done to them. */
@Composable
fun FileChoiceBar(
    vm: FilesViewModel,
    chosen: List<FileItem>,
    all: List<FileItem>,
    onClear: () -> Unit,
    onChooseAll: () -> Unit,
    extra: List<SecaChoiceAction> = emptyList(),
) {
    val context = LocalContext.current
    val dialogs = LocalDialogs.current
    val favorites by vm.favoritePaths.collectAsState()
    val single = chosen.singleOrNull()
    val actions = buildList {
        if (chosen.none { it.isDirectory }) add(SecaChoiceAction(SecaIcons.Share, stringResource(R.string.share)) { share(context, chosen, dialogs::report) })
        add(
            SecaChoiceAction(SecaIcons.Delete, stringResource(R.string.delete)) {
                requestDelete(vm, dialogs, chosen)
                onClear()
            },
        )
        add(
            SecaChoiceAction(SecaIcons.ContentCopy, stringResource(R.string.copy)) {
                vm.copy(chosen)
                onClear()
            },
        )
        add(
            SecaChoiceAction(FilesIcons.Cut, stringResource(R.string.cut)) {
                vm.cut(chosen)
                onClear()
            },
        )
        if (single != null) {
            add(
                SecaChoiceAction(SecaIcons.Edit, stringResource(R.string.rename)) {
                    dialogs.request = DialogRequest.Rename(single)
                    onClear()
                },
            )
            if (!single.isDocument) {
                val starred = single.path in favorites
                add(
                    SecaChoiceAction(if (starred) SecaIcons.StarOutline else SecaIcons.Star, stringResource(if (starred) R.string.unfavorite else R.string.add_favorite)) {
                        vm.toggleFavorite(single)
                        onClear()
                    },
                )
            }
            if (!single.isDirectory) {
                add(
                    SecaChoiceAction(FilesIcons.OpenWith, stringResource(R.string.open_with)) {
                        openWith(context, single, choose = true, onProblem = dialogs::report)
                        onClear()
                    },
                )
            }
            if (!single.isDocument && !single.isDirectory && Archives.canOpen(single.name) && single.kind == FileKind.Archive) {
                add(
                    SecaChoiceAction(SecaIcons.Unarchive, stringResource(R.string.extract)) {
                        vm.extract(single)
                        onClear()
                    },
                )
            }
            add(
                SecaChoiceAction(FilesIcons.Info, stringResource(R.string.details)) {
                    dialogs.request = DialogRequest.Details(single)
                    onClear()
                },
            )
        }
        addAll(extra)
    }
    SecaChoiceBar(
        count = chosen.size,
        onClear = onClear,
        actions = actions,
        onChooseAll = onChooseAll,
        allChosen = chosen.size == all.size,
    )
}

/** The kinds of file, as pills that narrow a search to them. */
@Composable
fun KindFilters(kinds: Set<FileKind>, onToggle: (FileKind) -> Unit, modifier: Modifier = Modifier) {
    val shown = listOf(FileKind.Image, FileKind.Video, FileKind.Audio, FileKind.Document, FileKind.Archive, FileKind.Apk, FileKind.Folder)
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(shown, key = { it.name }) { kind ->
            SecaChoicePill(
                label = kindName(kind),
                selected = kind in kinds,
                onClick = { onToggle(kind) },
                leading = { KindBadge(kind, size = 28.dp) },
            )
        }
    }
}

/**
 * What a search found, or the history of searches while nothing is typed yet. The rows chosen
 * are the caller's, whose top bar turns into the choice bar.
 */
@Composable
fun SearchResults(
    vm: FilesViewModel,
    chosen: Set<String>,
    onChosenChange: (Set<String>) -> Unit,
    onOpenItem: (FileItem, List<FileItem>) -> Unit,
) {
    val results by vm.results.collectAsState()
    val settings by vm.settings.collectAsState()
    val favorites by vm.favoritePaths.collectAsState()
    val history by vm.history.collectAsState()
    val query by vm.query.collectAsState()
    val found = results
    if (found == null) {
        if (history.isNotEmpty() && query.isBlank()) {
            LazyColumn(Modifier.fillMaxSize()) {
                item { SecaSectionLabel(stringResource(R.string.recent_searches)) }
                items(history.size) { i ->
                    val text = history[i]
                    SecaGroupItem(
                        index = i,
                        count = history.size,
                        onClick = { vm.setQuery(text) },
                        onLongClick = { vm.forgetQuery(text) },
                        onLongClickLabel = stringResource(R.string.forget_search),
                    ) {
                        SecaSettingRow(icon = FilesIcons.Recent, title = text)
                    }
                }
            }
        }
        return
    }
    if (found.isEmpty()) {
        SecaEmptyState(
            title = stringResource(R.string.no_results),
            description = stringResource(R.string.no_results_hint),
            icon = SecaIcons.Search,
        )
        return
    }
    FileCollection(
        items = found,
        layout = settings.layout,
        actions = FileActions(
            chosen = chosen,
            favorites = favorites,
            onOpen = { item ->
                vm.rememberQuery()
                onOpenItem(item, found)
            },
            onToggle = { item -> onChosenChange(if (item.path in chosen) chosen - item.path else chosen + item.path) },
        ),
    )
}

/**
 * Shows the operation under way once it has lasted long enough to be worth reading, and the
 * clipboard's paste bar when something is waiting to be pasted.
 */
@Composable
fun OperationHost(vm: FilesViewModel, modifier: Modifier = Modifier) {
    val operation by vm.operation.collectAsState()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(operation != null) {
        if (operation != null) {
            delay(OPERATION_BAR_DELAY)
            shown = true
        } else {
            shown = false
        }
    }
    AnimatedVisibility(
        visible = shown && operation != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier,
    ) {
        operation?.let { OperationBar(it, onCancel = vm::cancelOperation) }
    }
}

private const val OPERATION_BAR_DELAY = 350L

/**
 * What stands along the bottom of a screen: the paste bar, the operation under way. Kept above
 * the phone's own navigation bar, which the app draws behind; without this the gesture handle
 * sat on top of the card.
 */
@Composable
fun BottomBars(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.navigationBarsPadding(), content = content)
}

/**
 * A share of a whole as a flat, rounded bar: the storage used, a folder against the largest.
 * Still, because what it shows is still; the wavy indicator is for work under way.
 */
@Composable
fun UsageMeter(fraction: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val share = fraction.coerceIn(0f, 1f)
    Canvas(
        modifier
            .fillMaxWidth()
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f) },
    ) {
        val radius = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(color = colors.primaryContainer, cornerRadius = radius)
        if (share > 0f) {
            // Never thinner than it is tall: a sliver that rounds to nothing would read as empty.
            val width = (size.width * share).coerceAtLeast(size.height)
            drawRoundRect(
                color = colors.primary,
                topLeft = Offset(if (rtl) size.width - width else 0f, 0f),
                size = Size(width, size.height),
                cornerRadius = radius,
            )
        }
    }
}

/** The bar along the bottom of a folder while something waits to be pasted. */
@Composable
fun PasteBar(count: Int, move: Boolean, canPaste: Boolean, onPaste: () -> Unit, onCancel: () -> Unit) {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Icon(if (move) FilesIcons.Cut else SecaIcons.ContentCopy, contentDescription = null)
            Text(
                text = pluralStringResource(if (move) R.plurals.waiting_move else R.plurals.waiting_copy, count, count),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            )
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            TextButton(onClick = onPaste, enabled = canPaste) {
                Text(stringResource(if (move) R.string.move_here else R.string.paste_here))
            }
        }
    }
}
