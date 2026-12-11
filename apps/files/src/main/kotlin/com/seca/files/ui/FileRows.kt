package com.seca.files.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.secaToneColors
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.files.R
import com.seca.files.data.Layout

/** The icon that stands for a kind of file when there is no picture of it. */
fun FileKind.icon(): ImageVector = when (this) {
    FileKind.Folder -> FilesIcons.Folder
    FileKind.Image -> FilesIcons.Image
    FileKind.Video -> FilesIcons.Video
    FileKind.Audio -> FilesIcons.Audio
    FileKind.Document -> FilesIcons.Document
    FileKind.Archive -> SecaIcons.Archive
    FileKind.Apk -> FilesIcons.Package
    FileKind.Other -> FilesIcons.File
}

/**
 * Each kind keeps one tone of the palette, so a colour says "photo" or "document" at a glance, in
 * every palette. A palette gives six tones that stay apart (the accent and five more), and there
 * are seven kinds: packages share the accent with folders, which never stand beside them in the
 * categories, and keep a shape and an icon of their own in a folder.
 */
private fun FileKind.tone(): Int = when (this) {
    FileKind.Folder -> 0
    FileKind.Image -> 1
    FileKind.Video -> 2
    FileKind.Audio -> 3
    FileKind.Document -> 4
    FileKind.Archive -> 5
    FileKind.Apk -> 0
    FileKind.Other -> -1
}

/**
 * Each kind keeps one of the Expressive shapes too, as the suite's avatars do: the shape tells a
 * kind apart for somebody who does not tell the colours apart.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FileKind.shape(): Shape = when (this) {
    FileKind.Folder -> RoundedCornerShape(12.dp)
    FileKind.Image -> MaterialShapes.Cookie6Sided.toShape()
    FileKind.Video -> MaterialShapes.Pill.toShape()
    FileKind.Audio -> MaterialShapes.Sunny.toShape()
    FileKind.Document -> MaterialShapes.Square.toShape()
    FileKind.Archive -> MaterialShapes.Bun.toShape()
    FileKind.Apk -> MaterialShapes.Clover4Leaf.toShape()
    FileKind.Other -> CircleShape
}

@Composable
fun kindColors(kind: FileKind): Pair<Color, Color> =
    if (kind.tone() < 0) {
        MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        secaToneColors(kind.tone())
    }

/** A kind's icon on its shape and tone. */
@Composable
fun KindBadge(kind: FileKind, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val (container, content) = kindColors(kind)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(kind.shape())
            .background(container),
    ) {
        Icon(kind.icon(), contentDescription = null, tint = content, modifier = Modifier.size(size * 0.55f))
    }
}

/** The picture of a file where one can be made, its kind's badge otherwise, and a tick when it is chosen. */
@Composable
fun FileIcon(item: FileItem, chosen: Boolean, modifier: Modifier = Modifier, size: Dp = 40.dp, pages: Boolean = false) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    // A document's first page is a white square at the size of a row, which says less than its
    // badge and glares in the dark theme: pages are drawn only where they are large enough to read.
    val picture = if (pages || item.kind != FileKind.Document) rememberThumbnail(item, px).value else null
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(
                bitmap = picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(size / 4)),
            )
        } else {
            KindBadge(item.kind, size = size)
        }
        if (chosen) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            ) {
                Icon(SecaIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

/** What a row says under the name: when, and how big for a file. */
@Composable
fun fileDetail(item: FileItem): String {
    val context = LocalContext.current
    val date = context.date(item.modified)
    return if (item.isDirectory) date else listOf(context.size(item.size), date).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** What a tap and a long press do on any row of files, gathered so every list behaves alike. */
class FileActions(
    val chosen: Set<String>,
    val favorites: Set<String>,
    val onOpen: (FileItem) -> Unit,
    val onToggle: (FileItem) -> Unit,
) {
    val choosing: Boolean get() = chosen.isNotEmpty()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(item: FileItem, index: Int, count: Int, actions: FileActions, modifier: Modifier = Modifier) {
    val chosen = item.path in actions.chosen
    val chosenText = stringResource(R.string.chosen)
    SecaGroupItem(index = index, count = count, modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .semantics {
                    selected = chosen
                    if (chosen) stateDescription = chosenText
                }
                .combinedClickable(
                    onClick = { if (actions.choosing) actions.onToggle(item) else actions.onOpen(item) },
                    onLongClick = { actions.onToggle(item) },
                    onLongClickLabel = stringResource(R.string.choose),
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            FileIcon(item, chosen)
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 16.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                val detail = fileDetail(item)
                if (detail.isNotEmpty()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            if (item.path in actions.favorites) {
                Icon(
                    SecaIcons.Star,
                    contentDescription = stringResource(R.string.favorite),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileTile(item: FileItem, actions: FileActions, modifier: Modifier = Modifier) {
    val chosen = item.path in actions.chosen
    val chosenText = stringResource(R.string.chosen)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .semantics {
                selected = chosen
                if (chosen) stateDescription = chosenText
            }
            .combinedClickable(
                onClick = { if (actions.choosing) actions.onToggle(item) else actions.onOpen(item) },
                onLongClick = { actions.onToggle(item) },
                onLongClickLabel = stringResource(R.string.choose),
            )
            .padding(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            contentAlignment = Alignment.Center,
        ) {
            if (Thumbnails.hasThumbnail(item)) {
                FileIcon(item, chosen, size = 120.dp, modifier = Modifier.fillMaxSize(), pages = true)
            } else {
                FileIcon(item, chosen, size = 56.dp)
            }
        }
        Text(
            text = item.name,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            text = if (item.isDirectory) LocalContext.current.date(item.modified) else size(item.size),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * Files as a list or as a grid, the same everywhere: a folder, a category, the search results.
 *
 * [header] goes above the files in either layout, scrolling with them.
 */
@Composable
fun FileCollection(
    items: List<FileItem>,
    layout: Layout,
    actions: FileActions,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    gridState: LazyGridState = rememberLazyGridState(),
    bottomPadding: Dp = 112.dp,
    header: (@Composable () -> Unit)? = null,
) {
    when (layout) {
        Layout.List -> LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomPadding),
        ) {
            if (header != null) item(key = "header", contentType = "header") { header() }
            fileRows(items, actions)
        }
        Layout.Grid -> LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 108.dp),
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (header != null) item(key = "header", span = { GridItemSpan(maxLineSpan) }, contentType = "header") { header() }
            fileTiles(items, actions)
        }
    }
}

fun LazyListScope.fileRows(items: List<FileItem>, actions: FileActions) {
    itemsIndexed(items, key = { _, item -> item.path }, contentType = { _, _ -> "file" }) { index, item ->
        FileRow(item, index, items.size, actions, Modifier.animateItem())
    }
}

fun LazyGridScope.fileTiles(items: List<FileItem>, actions: FileActions) {
    itemsIndexed(items, key = { _, item -> item.path }, contentType = { _, _ -> "tile" }) { _, item ->
        FileTile(item, actions, Modifier.animateItem())
    }
}
