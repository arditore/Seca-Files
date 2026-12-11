package com.seca.files.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.SecaDialog
import com.seca.core.design.component.secaCopy
import com.seca.core.files.engine.ContentHasher
import com.seca.core.files.engine.Sha256Hasher
import com.seca.core.files.engine.toHex
import com.seca.core.files.fs.FileNames
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileTypes
import com.seca.core.files.model.SortKey
import com.seca.core.files.model.SortOrder
import com.seca.core.files.ops.ConflictChoice
import com.seca.core.files.ops.Resolution
import com.seca.files.PendingConflict
import com.seca.files.R
import com.seca.files.RunningOperation
import com.seca.files.UiText
import com.seca.files.container
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Asks for a name: a new folder's, or a new name for a file. The part before the extension is
 * selected, so typing replaces the name and keeps `.jpg`.
 */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    isDirectory: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val stem = if (isDirectory) initial.length else initial.length - FileTypes.extensionOf(initial).let { if (it.isEmpty()) 0 else it.length + 1 }
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, stem))) }
    val problem = value.text.trim().takeIf { it != initial }?.let { FileNames.problemWith(it) }
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    val submit = { if (problem == null && value.text.isNotBlank()) onConfirm(value.text.trim()) }
    SecaDialog(
        onDismiss = onDismiss,
        title = title,
        confirmLabel = confirmLabel,
        onConfirm = submit,
        dismissLabel = stringResource(R.string.cancel),
        icon = if (isDirectory) FilesIcons.NewFolder else SecaIcons.Edit,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            singleLine = true,
            isError = problem != null,
            supportingText = problem?.let { p -> { Text(context.failure(FileError.InvalidName(null, p))) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus),
        )
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/**
 * Confirms a delete. Going to the trash says it can be undone; deleting for good says plainly that
 * it cannot, and the button turns to the error colours.
 */
@Composable
fun DeleteDialog(count: Int, name: String?, forever: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    SecaDialog(
        onDismiss = onDismiss,
        title = if (name != null && count == 1) {
            stringResource(if (forever) R.string.delete_forever_one else R.string.trash_one, name)
        } else {
            pluralStringResource(if (forever) R.plurals.delete_forever_many else R.plurals.trash_many, count, count)
        },
        message = stringResource(if (forever) R.string.delete_forever_message else R.string.trash_message),
        confirmLabel = stringResource(if (forever) R.string.delete_forever else R.string.move_to_trash),
        onConfirm = onConfirm,
        dismissLabel = stringResource(R.string.cancel),
        icon = if (forever) FilesIcons.DeleteForever else SecaIcons.Delete,
        destructive = forever,
    )
}

/**
 * What did not go through, and why, in one sentence. The only thing the app says after the fact:
 * what worked is already on the screen.
 */
@Composable
fun ProblemDialog(problem: UiText, onDismiss: () -> Unit) {
    val context = LocalContext.current
    SecaDialog(
        onDismiss = onDismiss,
        title = context.resolve(problem),
        confirmLabel = stringResource(R.string.close),
        onConfirm = onDismiss,
        icon = FilesIcons.Warning,
    )
}

/** Something already stands where a file is going: what now. */
@Composable
fun ConflictDialog(pending: PendingConflict, onAnswer: (Resolution) -> Unit, onCancel: () -> Unit) {
    val conflict = pending.conflict
    var forAll by remember(pending) { mutableStateOf(false) }
    val choices = buildList {
        if (conflict.canMerge) add(ConflictChoice.Merge)
        add(ConflictChoice.KeepBoth)
        add(ConflictChoice.Replace)
        add(ConflictChoice.Skip)
    }
    var chosen by remember(pending) { mutableStateOf(choices.first()) }
    SecaDialog(
        onDismiss = onCancel,
        title = stringResource(R.string.conflict_title, conflict.name),
        message = stringResource(if (conflict.targetIsDirectory) R.string.conflict_folder_message else R.string.conflict_message),
        confirmLabel = stringResource(R.string.go_on),
        onConfirm = { onAnswer(Resolution(chosen, forAll)) },
        dismissLabel = stringResource(R.string.stop),
        icon = FilesIcons.Warning,
    ) {
        Column(Modifier.fillMaxWidth()) {
            choices.forEach { choice ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip12()
                        .selectable(selected = choice == chosen, role = Role.RadioButton, onClick = { chosen = choice })
                        .padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = choice == chosen, onClick = null)
                    Text(
                        text = stringResource(
                            when (choice) {
                                ConflictChoice.Merge -> R.string.conflict_merge
                                ConflictChoice.KeepBoth -> R.string.conflict_keep_both
                                ConflictChoice.Replace -> R.string.conflict_replace
                                ConflictChoice.Skip -> R.string.conflict_skip
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip12()
                    .toggleable(value = forAll, role = Role.Checkbox, onValueChange = { forAll = it })
                    .padding(vertical = 4.dp),
            ) {
                Checkbox(checked = forAll, onCheckedChange = null)
                Text(stringResource(R.string.conflict_for_all), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

private fun Modifier.clip12() = clip(RoundedCornerShape(12.dp))

@Composable
fun SortDialog(order: SortOrder, onChange: (SortOrder) -> Unit, onDismiss: () -> Unit) {
    SecaDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.sort_by),
        confirmLabel = stringResource(R.string.done),
        onConfirm = onDismiss,
        icon = FilesIcons.Sort,
    ) {
        Column(Modifier.fillMaxWidth()) {
            SortKey.entries.forEach { key ->
                val selected = order.key == key
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip12()
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onChange(order.withKey(key)) })
                        .padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Text(
                        text = stringResource(
                            when (key) {
                                SortKey.Name -> R.string.sort_name
                                SortKey.Modified -> R.string.sort_date
                                SortKey.Size -> R.string.sort_size
                                SortKey.Type -> R.string.sort_type
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                    )
                    if (selected) {
                        Icon(
                            if (order.descending) SecaIcons.ArrowDown else SecaIcons.ArrowUp,
                            contentDescription = stringResource(if (order.descending) R.string.descending else R.string.ascending),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip12()
                    .toggleable(value = order.foldersFirst, role = Role.Switch, onValueChange = { onChange(order.copy(foldersFirst = it)) })
                    .padding(vertical = 8.dp),
            ) {
                Text(stringResource(R.string.folders_first), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = order.foldersFirst, onCheckedChange = null)
            }
        }
    }
}

/** Everything known about one file or folder, and its checksum on request. */
@Composable
fun DetailsDialog(item: FileItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var total by remember(item.path) { mutableStateOf<Long?>(null) }
    var count by remember(item.path) { mutableStateOf<Int?>(null) }
    if (item.isDirectory && !item.isDocument) {
        LaunchedEffect(item.path) {
            count = withContext(Dispatchers.IO) { context.container.fileSystem.childCount(item.path, showHidden = true) }
            total = context.container.fileSystem.totalSize(item.path)
        }
    }
    var checksum by remember(item.path) { mutableStateOf<Pair<String, String>?>(null) }
    var hashWith by remember(item.path) { mutableStateOf<ContentHasher?>(null) }
    SecaDialog(
        onDismiss = onDismiss,
        title = item.name,
        confirmLabel = stringResource(R.string.done),
        onConfirm = onDismiss,
        icon = FilesIcons.Info,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val location = if (item.isDocument) item.path else File(item.path).parent.orEmpty()
            // Shown as the owner knows the place; copied as the path other apps understand.
            val locationLabel = stringResource(R.string.detail_location)
            DetailLine(locationLabel, if (item.isDocument) location else placeName(location)) { secaCopy(context, locationLabel, location) }
            DetailLine(stringResource(R.string.detail_kind), if (item.isDirectory) stringResource(R.string.kind_folder) else item.mimeType)
            val sizeText = when {
                !item.isDirectory -> "${context.size(item.size)} (${pluralStringResource(R.plurals.bytes, item.size.toBytesCount(), item.size)})"
                total != null -> context.size(total ?: 0)
                item.isDocument -> ""
                else -> stringResource(R.string.measuring)
            }
            if (sizeText.isNotEmpty()) DetailLine(stringResource(R.string.detail_size), sizeText)
            count?.let { DetailLine(stringResource(R.string.detail_contents), pluralStringResource(R.plurals.items, it, it)) }
            DetailLine(stringResource(R.string.detail_modified), context.fullDate(item.modified))
            if (!item.isDirectory && !item.isDocument) {
                val result = checksum
                when {
                    result != null -> DetailLine(result.first, result.second) { secaCopy(context, result.first, result.second) }
                    hashWith != null -> Text(stringResource(R.string.checksum_working), style = MaterialTheme.typography.bodyMedium)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // SHA-256 is what download pages publish; BLAKE3, when the engine is there, is faster.
                        HashButton(Sha256Hasher.algorithm) { hashWith = Sha256Hasher }
                        if (ContentHasher.Default.algorithm != Sha256Hasher.algorithm) {
                            HashButton(ContentHasher.Default.algorithm) { hashWith = ContentHasher.Default }
                        }
                    }
                }
                val hasher = hashWith
                val checksumFailed = stringResource(R.string.checksum_failed)
                if (hasher != null && checksum == null) {
                    LaunchedEffect(item.path, hasher) {
                        checksum = withContext(Dispatchers.IO) {
                            runCatching { hasher.algorithm to hasher.full(File(item.path)).toHex() }.getOrNull()
                        } ?: (hasher.algorithm to checksumFailed)
                        hashWith = null
                    }
                }
            }
        }
    }
}

@Composable
private fun HashButton(algorithm: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(FilesIcons.Hash, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
        Text(algorithm)
    }
}

@Composable
private fun DetailLine(label: String, value: String, onCopy: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip12()
            .then(if (onCopy != null) Modifier.clickable(onClickLabel = stringResource(R.string.copy_text), onClick = onCopy) else Modifier),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun Long.toBytesCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

/**
 * The operation under way, along the bottom of the screen, with a way to stop it. Shown only for
 * work that takes a moment: a rename that is over before the bar could be read would only flash.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OperationBar(operation: RunningOperation, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val progress = operation.progress
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(operationName(operation.kind), style = MaterialTheme.typography.titleMedium)
                    val detail = progress?.let { p ->
                        when {
                            p.totalBytes > 0 -> "${size(p.doneBytes)} / ${size(p.totalBytes)}"
                            p.totalItems > 0 -> "${p.doneItems} / ${p.totalItems}"
                            else -> null
                        }
                    }
                    Text(
                        text = listOfNotNull(detail, progress?.current).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                TextButton(onClick = onCancel) { Text(stringResource(R.string.stop)) }
            }
            val fraction = progress?.fraction
            if (fraction != null && fraction > 0f) {
                LinearWavyProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, end = 12.dp),
                )
            } else {
                LinearWavyProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, end = 12.dp),
                )
            }
        }
    }
}
