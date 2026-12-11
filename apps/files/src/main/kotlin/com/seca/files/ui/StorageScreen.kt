package com.seca.files.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.component.SecaSectionLabel
import com.seca.core.design.component.SecaTopBar
import com.seca.core.files.index.StorageBreakdown
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.files.FilesViewModel
import com.seca.files.R
import com.seca.files.Screen
import com.seca.files.openStorageSettings
import java.io.File
import java.text.NumberFormat

/**
 * One part of a volume, as drawn on its bar and named in the list under it. [ring] outlines a
 * swatch whose colour is the card's own neighbour, so free space still shows in the list.
 */
private class Part(val label: String, val bytes: Long, val color: Color, val ring: Boolean = false)

/**
 * What fills each volume, measured on the phone from the index: by kind of file, what no app can
 * see (the system, installed apps and their data), and what is free; then the folders and the
 * files that take the most room, each a way to go and look.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StorageScreen(vm: FilesViewModel, snackbar: SnackbarHostState, onOpenItem: (FileItem, List<FileItem>) -> Unit) {
    val context = LocalContext.current
    val breakdowns by vm.storage.collectAsState()
    LaunchedEffect(Unit) { vm.refreshIndex(maxAgeMillis = 60_000) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { FilesSnackbarHost(snackbar) },
        topBar = {
            SecaTopBar(title = stringResource(R.string.storage_analysis), onBack = vm::back)
        },
        bottomBar = { OperationHost(vm) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val list = breakdowns
            if (list == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    LoadingIndicator()
                    Text(
                        stringResource(R.string.measuring),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                return@Box
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                list.forEach { breakdown -> volumeSection(breakdown, vm, onOpenItem) }
                item(key = "note") {
                    Text(
                        text = stringResource(R.string.storage_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp),
                    )
                }
                // What this app cannot measure, the phone can: apps, their data, the system.
                item(key = "system") {
                    OutlinedButton(
                        onClick = { openStorageSettings(context) },
                        modifier = Modifier.padding(horizontal = 32.dp),
                    ) { Text(stringResource(R.string.system_storage)) }
                }
            }
        }
    }
}

private fun LazyListScope.volumeSection(
    breakdown: StorageBreakdown,
    vm: FilesViewModel,
    onOpenItem: (FileItem, List<FileItem>) -> Unit,
) {
    val volume = breakdown.volume
    item(key = "head-" + volume.id) { VolumeHead(breakdown) }
    if (breakdown.largestFolders.isNotEmpty()) {
        item(key = "folders-label-" + volume.id) { SecaSectionLabel(stringResource(R.string.largest_folders)) }
        val largest = breakdown.largestFolders.first().bytes
        itemsIndexed(breakdown.largestFolders, key = { _, f -> "folder-" + f.path }) { i, folder ->
            SecaGroupItem(index = i, count = breakdown.largestFolders.size, onClick = { vm.open(Screen.Folder(folder.path)) }) {
                MeterRow(folder.name, placeName(File(folder.path).parent.orEmpty()), folder.bytes, largest)
            }
        }
    }
    if (breakdown.largestFiles.isNotEmpty()) {
        item(key = "files-label-" + volume.id) { SecaSectionLabel(stringResource(R.string.largest_files)) }
        val files = breakdown.largestFiles.map { it.toItem() }
        itemsIndexed(files, key = { _, f -> "file-" + f.path }) { i, file ->
            SecaGroupItem(index = i, count = files.size, onClick = { onOpenItem(file, files) }) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
                    FileIcon(file, chosen = false)
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(start = 16.dp),
                    ) {
                        Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(
                            placeName(File(file.path).parent.orEmpty()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.StartEllipsis,
                        )
                    }
                    Text(size(file.size), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun VolumeHead(breakdown: StorageBreakdown) {
    val volume = breakdown.volume
    val colors = MaterialTheme.colorScheme
    val parts = buildList {
        breakdown.slices.forEach { slice ->
            // Files of no known kind have a neutral badge, too faint for a swatch on this card.
            val color = if (slice.kind == FileKind.Other) colors.outlineVariant else kindColors(slice.kind).first
            add(Part(kindName(slice.kind), slice.bytes, color))
        }
        if (breakdown.trashBytes > 0) add(Part(stringResource(R.string.trash), breakdown.trashBytes, colors.secondary))
        if (breakdown.unseenBytes > 0) add(Part(stringResource(R.string.storage_unseen), breakdown.unseenBytes, colors.outline))
    }
    val free = Part(stringResource(R.string.storage_free), volume.freeBytes, colors.surfaceContainerHighest, ring = true)
    Column(Modifier.padding(horizontal = 16.dp)) {
        SecaSectionLabel(
            text = volumeName(volume),
            modifier = Modifier.padding(start = 0.dp),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.extraLarge)
                .background(colors.surfaceContainer)
                .padding(20.dp),
        ) {
            Text(
                text = size(volume.usedBytes),
                style = MaterialTheme.typography.displaySmall,
                color = colors.onSurface,
            )
            Text(
                text = stringResource(R.string.used_of_total, size(volume.totalBytes)),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            SegmentedBar(
                parts = parts + free,
                total = volume.totalBytes,
                modifier = Modifier
                    .padding(top = 16.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .height(8.dp),
            )
            (parts + free).forEach { part -> LegendRow(part, volume.totalBytes) }
        }
    }
}

/**
 * One whole split into its parts, proportional, with a gap of the surface between them and round
 * ends: the figures are in the list under it, so the bar carries no text of its own.
 */
@Composable
private fun SegmentedBar(parts: List<Part>, total: Long, modifier: Modifier = Modifier) {
    val gap = with(LocalDensity.current) { 2.dp.toPx() }
    val description = parts.joinToString(", ") { "${it.label} ${percent(it.bytes, total)}" }
    Canvas(modifier.semantics { contentDescription = description }) {
        if (total <= 0) return@Canvas
        // A part thinner than the gap around it would draw as a stray line: it is left to the list,
        // which names it with its "<1%".
        val shown = parts.filter { size.width * it.bytes / total.toFloat() >= gap }
        val usable = size.width - gap * (shown.size - 1).coerceAtLeast(0)
        var x = 0f
        shown.forEach { part ->
            val width = usable * part.bytes / total.toFloat()
            drawRoundRect(
                color = part.color,
                topLeft = Offset(x, 0f),
                size = Size(width.coerceAtMost(size.width - x), size.height),
                cornerRadius = CornerRadius(size.height / 2, size.height / 2),
            )
            x += width + gap
        }
    }
}

@Composable
private fun LegendRow(part: Part, total: Long) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(part.color)
                .then(if (part.ring) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape) else Modifier),
        )
        Text(
            text = part.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        )
        // Both figures in columns of their own, so the eye runs down them.
        Text(
            text = percent(part.bytes, total),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 56.dp),
        )
        Text(
            text = size(part.bytes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 80.dp),
        )
    }
}

/** A name, its figure, and a bar against the largest of the list, all the bars on one baseline. */
@Composable
private fun MeterRow(name: String, place: String, bytes: Long, largest: Long) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f),
            )
            Text(size(bytes), style = MaterialTheme.typography.labelLarge, color = colors.onSurface, modifier = Modifier.padding(start = 12.dp))
        }
        // Two folders called "media" are told apart by where they are.
        Text(
            place,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
        Canvas(
            Modifier
                .padding(top = 8.dp)
                .fillMaxWidth()
                .height(8.dp),
        ) {
            val radius = CornerRadius(size.height / 2, size.height / 2)
            drawRoundRect(color = colors.primaryContainer, cornerRadius = radius)
            val fraction = if (largest > 0) bytes.toFloat() / largest else 0f
            drawRoundRect(color = colors.primary, size = Size(size.width * fraction, size.height), cornerRadius = radius)
        }
    }
}

/** A share as the reader's language writes one: "12%", "12 %", "%12". */
private fun percent(bytes: Long, total: Long): String {
    if (total <= 0) return ""
    val share = bytes.toDouble() / total
    val format = NumberFormat.getPercentInstance()
    return if (share > 0 && share < 0.01) "<" + format.format(0.01) else format.format(share)
}
