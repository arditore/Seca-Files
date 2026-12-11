package com.seca.files.ui

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import com.seca.core.design.SecaIcons
import com.seca.core.design.component.SecaChoicePill
import com.seca.core.design.component.SecaEmptyState
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.component.SecaSectionLabel
import com.seca.core.design.component.SecaTopBar
import com.seca.core.files.archive.ArchiveEntry
import com.seca.core.files.archive.Archives
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileResult
import com.seca.core.files.model.FileTypes
import com.seca.core.files.model.PreviewType
import com.seca.core.files.preview.DocumentContent
import com.seca.core.files.preview.DocumentText
import com.seca.files.FilesViewModel
import com.seca.files.R
import com.seca.files.container
import com.seca.files.openWith
import com.seca.files.share
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A file shown inside the app, read on the phone with the platform's own decoders. For images,
 * a swipe goes to the next image of the folder. Anything it cannot show is one tap from the app
 * that can.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PreviewScreen(vm: FilesViewModel, path: String, siblings: List<String>) {
    val context = LocalContext.current
    val dialogs = LocalDialogs.current
    val pages = siblings.ifEmpty { listOf(path) }
    val pager = rememberPagerState(initialPage = pages.indexOf(path).coerceAtLeast(0)) { pages.size }
    val current = pages.getOrElse(pager.currentPage) { path }
    val item by produceState<FileItem?>(null, current) { value = withContext(Dispatchers.IO) { context.container.fileSystem.stat(current) } }
    val operation by vm.operation.collectAsState()
    // The file was deleted from here, or by another app: there is nothing left to show.
    LaunchedEffect(operation == null, current) {
        if (operation == null && withContext(Dispatchers.IO) { !File(current).exists() }) vm.back()
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            SecaTopBar(title = File(current).name, onBack = vm::back) {
                val shown = item
                if (shown != null) {
                    IconButton(onClick = { share(context, listOf(shown), dialogs::report) }) { Icon(SecaIcons.Share, contentDescription = stringResource(R.string.share)) }
                    IconButton(onClick = { openWith(context, shown, choose = true, onProblem = dialogs::report) }) {
                        Icon(FilesIcons.OpenWith, contentDescription = stringResource(R.string.open_with))
                    }
                    IconButton(onClick = { dialogs.request = DialogRequest.Details(shown) }) {
                        Icon(FilesIcons.Info, contentDescription = stringResource(R.string.details))
                    }
                    IconButton(onClick = { requestDelete(vm, dialogs, listOf(shown)) }) {
                        Icon(SecaIcons.Delete, contentDescription = stringResource(R.string.delete))
                    }
                }
            }
        },
        bottomBar = { BottomBars { OperationHost(vm) } },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (pages.size > 1) {
                HorizontalPager(state = pager, key = { pages[it] }, modifier = Modifier.fillMaxSize()) { page ->
                    ZoomableImage(pages[page])
                }
            } else {
                val shown = item
                if (shown == null) {
                    LoadingIndicator(Modifier.align(Alignment.Center))
                } else {
                    PreviewBody(vm, shown)
                }
            }
        }
    }
}

@Composable
private fun PreviewBody(vm: FilesViewModel, item: FileItem) {
    when (FileTypes.previewOf(item.name, item.isDirectory)) {
        PreviewType.Image -> ZoomableImage(item.path)
        PreviewType.Video -> VideoPlayer(item.path)
        PreviewType.Audio -> AudioPlayer(item)
        PreviewType.Pdf -> PdfPages(item.path)
        PreviewType.Text, PreviewType.Office -> DocumentView(item)
        PreviewType.Archive -> ArchiveView(vm, item)
        PreviewType.Apk -> ApkView(item)
        PreviewType.None -> NoPreview(item)
    }
}

/** An image at the size of the screen, never larger: a 200-megapixel photo must not fill the memory. */
@Composable
private fun ZoomableImage(path: String) {
    val window = LocalWindowInfo.current.containerSize
    val maxPx = maxOf(window.width, window.height) * 2
    val bitmap by produceState<ImageBitmap?>(null, path) { value = withContext(Dispatchers.IO) { decodeImage(File(path), maxPx) } }
    var scale by remember(path) { mutableFloatStateOf(1f) }
    var offset by remember(path) { mutableStateOf(Offset.Zero) }
    var failed by remember(path) { mutableStateOf(false) }
    LaunchedEffect(bitmap) { if (bitmap == null) { delay(DECODE_PATIENCE); failed = bitmap == null } }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(path) {
                detectTapGestures(
                    onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                    },
                )
            }
            .pointerInput(path) {
                // One finger swipes between images; two fingers, or one on a zoomed image, move the image.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale <= 1f) Offset.Zero else offset + event.calculatePan()
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        val picture = bitmap
        when {
            picture != null -> Image(
                bitmap = picture,
                contentDescription = File(path).name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            failed -> Text(stringResource(R.string.cannot_show_image), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Unit
        }
    }
}

private const val DECODE_PATIENCE = 4_000L

private fun decodeImage(file: File, maxPx: Int): ImageBitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        val largest = maxOf(info.size.width, info.size.height)
        var sample = 1
        while (largest / (sample * 2) >= maxPx) sample *= 2
        decoder.setTargetSampleSize(sample)
    }.asImageBitmap()
}.getOrNull()

@Composable
private fun VideoPlayer(path: String) {
    AndroidView(
        factory = { context ->
            VideoView(context).apply {
                val controls = MediaController(context)
                controls.setAnchorView(this)
                setMediaController(controls)
                setVideoPath(path)
                setOnPreparedListener { start() }
            }
        },
        onRelease = { it.stopPlayback() },
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AudioPlayer(item: FileItem) {
    val player = remember(item.path) { MediaPlayer() }
    var ready by remember(item.path) { mutableStateOf(false) }
    var failed by remember(item.path) { mutableStateOf(false) }
    var playing by remember(item.path) { mutableStateOf(false) }
    var position by remember(item.path) { mutableIntStateOf(0) }
    var duration by remember(item.path) { mutableIntStateOf(0) }
    DisposableEffect(item.path) {
        try {
            player.setDataSource(item.path)
            player.setOnPreparedListener {
                duration = it.duration
                ready = true
            }
            player.setOnCompletionListener { playing = false }
            player.setOnErrorListener { _, _, _ ->
                failed = true
                true
            }
            player.prepareAsync()
        } catch (_: Exception) {
            failed = true
        }
        onDispose { player.release() }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            delay(250)
        }
    }
    val cover by rememberThumbnail(item, 720)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
    ) {
        val art = cover
        if (art != null) {
            Image(
                art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(32.dp)),
            )
        } else {
            KindBadge(FileKind.Audio, size = 160.dp)
        }
        Text(
            item.name,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 24.dp),
        )
        if (failed) {
            Text(stringResource(R.string.cannot_play), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 16.dp))
            return@Column
        }
        Slider(
            value = if (duration > 0) position.toFloat() / duration else 0f,
            onValueChange = { fraction ->
                position = (fraction * duration).toInt()
                player.seekTo(position)
            },
            enabled = ready,
            modifier = Modifier.padding(top = 24.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock(position), style = MaterialTheme.typography.labelMedium)
            Text(clock(duration), style = MaterialTheme.typography.labelMedium)
        }
        FilledIconButton(
            onClick = {
                if (playing) player.pause() else player.start()
                playing = !playing
            },
            enabled = ready,
            modifier = Modifier
                .padding(top = 16.dp)
                .size(72.dp),
        ) {
            Icon(
                if (playing) SecaIcons.Pause else SecaIcons.Play,
                contentDescription = stringResource(if (playing) R.string.pause else R.string.play),
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

private fun clock(millis: Int): String {
    val seconds = millis / 1000
    return if (seconds >= 3600) {
        "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        "%d:%02d".format(seconds / 60, seconds % 60)
    }
}

/** A PDF, page by page, each drawn when it scrolls into view and only then. */
private class PdfDocument(file: File) : Closeable {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(descriptor)
    private val lock = Mutex()
    val pageCount: Int get() = renderer.pageCount

    suspend fun render(index: Int, widthPx: Int): ImageBitmap = lock.withLock {
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                val height = (widthPx.toLong() * page.height / page.width).toInt().coerceAtLeast(1)
                val bitmap = createBitmap(widthPx, height)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap.asImageBitmap()
            }
        }
    }

    override fun close() {
        renderer.close()
        descriptor.close()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PdfPages(path: String) {
    val document = remember(path) { runCatching { PdfDocument(File(path)) }.getOrNull() }
    DisposableEffect(document) { onDispose { document?.close() } }
    if (document == null) {
        SecaEmptyState(title = stringResource(R.string.cannot_show_pdf), description = stringResource(R.string.cannot_show_pdf_hint), icon = FilesIcons.Warning)
        return
    }
    val widthPx = LocalWindowInfo.current.containerSize.width - with(LocalDensity.current) { 32.dp.roundToPx() }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        items(document.pageCount) { index ->
            val page by produceState<ImageBitmap?>(null, index) { value = runCatching { document.render(index, widthPx) }.getOrNull() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(page?.let { it.width.toFloat() / it.height } ?: A4)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White),
            ) {
                val bitmap = page
                if (bitmap != null) {
                    Image(bitmap, contentDescription = stringResource(R.string.page_of, index + 1, document.pageCount), modifier = Modifier.fillMaxSize())
                } else {
                    LoadingIndicator()
                }
            }
        }
    }
}

private const val A4 = 210f / 297f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DocumentView(item: FileItem) {
    val context = LocalContext.current
    val dialogs = LocalDialogs.current
    val content by produceState<FileResult<DocumentContent>?>(null, item.path) { value = DocumentText.read(File(item.path)) }
    when (val result = content) {
        null -> Box(Modifier.fillMaxSize()) { LoadingIndicator(Modifier.align(Alignment.Center)) }
        is FileResult.Err -> SecaEmptyState(
            title = stringResource(R.string.cannot_show_document),
            description = context.failure(result.error),
            icon = FilesIcons.Warning,
            action = { Button(onClick = { openWith(context, item, choose = true, onProblem = dialogs::report) }) { Text(stringResource(R.string.open_with)) } },
        )
        is FileResult.Ok -> when (val doc = result.value) {
            is DocumentContent.Text -> TextLines(doc.text, doc.truncated, monospace = true)
            is DocumentContent.Paragraphs -> Paragraphs(doc.paragraphs, doc.truncated)
            is DocumentContent.Slides -> LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
                doc.slides.forEachIndexed { i, slide ->
                    item { SecaSectionLabel(stringResource(R.string.slide_number, i + 1)) }
                    item {
                        SecaGroupItem(index = 0, count = 1) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                slide.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                            }
                        }
                    }
                }
            }
            is DocumentContent.Sheets -> SheetsView(doc.sheets)
        }
    }
}

/** Text in blocks of lines, so a long file scrolls without laying out all of it at once. */
@Composable
private fun TextLines(text: String, truncated: Boolean, monospace: Boolean) {
    val blocks = remember(text) { text.lines().chunked(LINES_PER_BLOCK).map { it.joinToString("\n") } }
    SelectionContainer {
        LazyColumn(contentPadding = PaddingValues(16.dp), modifier = Modifier.fillMaxSize()) {
            items(blocks) { block ->
                Text(
                    block,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = if (monospace) FontFamily.Monospace else null,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (truncated) item { TruncatedNote() }
        }
    }
}

private const val LINES_PER_BLOCK = 60

@Composable
private fun Paragraphs(paragraphs: List<String>, truncated: Boolean) {
    SelectionContainer {
        LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
            items(paragraphs) { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface) }
            if (truncated) item { TruncatedNote() }
        }
    }
}

@Composable
private fun TruncatedNote() {
    Text(
        stringResource(R.string.preview_truncated),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 16.dp),
    )
}

@Composable
private fun SheetsView(sheets: List<DocumentContent.Sheet>) {
    var shown by remember { mutableIntStateOf(0) }
    val sheet = sheets.getOrNull(shown) ?: return
    val horizontal = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        if (sheets.size > 1) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(sheets) { i, s -> SecaChoicePill(label = s.name, selected = i == shown, onClick = { shown = i }) }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            itemsIndexed(sheet.rows) { r, row ->
                Row(
                    Modifier
                        .horizontalScroll(horizontal)
                        .background(if (r == 0) MaterialTheme.colorScheme.surfaceContainerHigh else if (r % 2 == 0) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 8.dp),
                ) {
                    row.forEach { cell ->
                        Text(
                            cell,
                            style = if (r == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(CELL_WIDTH)
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                        )
                    }
                }
            }
            if (sheet.truncated) item { Box(Modifier.padding(horizontal = 16.dp)) { TruncatedNote() } }
        }
    }
}

private val CELL_WIDTH = 132.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ArchiveView(vm: FilesViewModel, item: FileItem) {
    val context = LocalContext.current
    val dialogs = LocalDialogs.current
    val listing by produceState<FileResult<List<ArchiveEntry>>?>(null, item.path) { value = Archives.list(File(item.path)) }
    when (val result = listing) {
        null -> Box(Modifier.fillMaxSize()) { LoadingIndicator(Modifier.align(Alignment.Center)) }
        is FileResult.Err -> SecaEmptyState(
            title = stringResource(R.string.cannot_open_archive),
            description = context.failure(result.error),
            icon = FilesIcons.Warning,
            action = { Button(onClick = { openWith(context, item, choose = true, onProblem = dialogs::report) }) { Text(stringResource(R.string.open_with)) } },
        )
        is FileResult.Ok -> {
            val entries = result.value
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                item {
                    Column(Modifier.padding(horizontal = 32.dp, vertical = 8.dp)) {
                        Text(
                            pluralStringResource(R.plurals.items_size, entries.size, entries.size, size(entries.sumOf { it.size.coerceAtLeast(0) })),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (item.writable) {
                            Button(onClick = { vm.extract(item) }, modifier = Modifier.padding(top = 12.dp)) {
                                Icon(SecaIcons.Unarchive, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                                Text(stringResource(R.string.extract_here))
                            }
                        }
                    }
                }
                itemsIndexed(entries.take(MAX_ENTRIES_SHOWN), key = { i, e -> "$i/${e.path}" }) { i, entry ->
                    SecaGroupItem(index = i, count = minOf(entries.size, MAX_ENTRIES_SHOWN)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            KindBadge(if (entry.isDirectory) FileKind.Folder else FileTypes.kindOf(entry.name), size = 32.dp)
                            Text(
                                entry.path,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.StartEllipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 12.dp),
                            )
                            if (!entry.isDirectory && entry.size >= 0) {
                                Text(size(entry.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (entries.size > MAX_ENTRIES_SHOWN) {
                    item {
                        Text(
                            pluralStringResource(R.plurals.more_entries, entries.size - MAX_ENTRIES_SHOWN, entries.size - MAX_ENTRIES_SHOWN),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(32.dp),
                        )
                    }
                }
            }
        }
    }
}

private const val MAX_ENTRIES_SHOWN = 2_000

/**
 * An app package: what it is and what it asks for. It is installed only when the owner taps
 * Install, by the phone's own installer, which asks them again.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ApkView(item: FileItem) {
    val context = LocalContext.current
    val dialogs = LocalDialogs.current
    val pm = context.packageManager
    val info by produceState<PackageInfo?>(null, item.path) {
        value = withContext(Dispatchers.IO) {
            runCatching { archiveInfo(pm, item.path) }.getOrNull()
        }
    }
    val icon by rememberThumbnail(item, 192)
    val details = info
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
    ) {
        val picture = icon
        if (picture != null) Image(picture, contentDescription = null, modifier = Modifier.size(96.dp)) else KindBadge(FileKind.Apk, size = 96.dp)
        if (details == null) {
            Text(stringResource(R.string.apk_unreadable), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 24.dp))
            return@Column
        }
        val appInfo = details.applicationInfo?.apply {
            sourceDir = item.path
            publicSourceDir = item.path
        }
        Text(
            appInfo?.loadLabel(pm)?.toString() ?: details.packageName,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 20.dp),
        )
        Text(details.packageName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            stringResource(R.string.apk_version, details.versionName.orEmpty(), details.longVersionCode),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val installed = remember(details.packageName) { runCatching { installedInfo(pm, details.packageName) }.getOrNull() }
        if (installed != null) {
            Text(
                stringResource(R.string.apk_installed, installed.versionName.orEmpty()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        val permissions = details.requestedPermissions.orEmpty()
        Text(
            pluralStringResource(R.plurals.apk_permissions, permissions.size, permissions.size),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            stringResource(R.string.apk_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
        Button(onClick = { openWith(context, item, onProblem = dialogs::report) }, modifier = Modifier.padding(top = 20.dp)) { Text(stringResource(R.string.install)) }
    }
}

/** The flags object Android 13 introduced, and the plain number the versions before it take. */
private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageArchiveInfo(path, PackageManager.GET_PERMISSIONS)
    }

private fun installedInfo(pm: PackageManager, name: String): PackageInfo =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(name, 0)
    }

@Composable
private fun NoPreview(item: FileItem) {
    val context = LocalContext.current
    val dialogs = LocalDialogs.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
    ) {
        KindBadge(item.kind, size = 96.dp)
        Text(item.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 20.dp))
        Text(fileDetail(item), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            stringResource(R.string.no_preview),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
        Button(onClick = { openWith(context, item, choose = true, onProblem = dialogs::report) }, modifier = Modifier.padding(top = 20.dp)) { Text(stringResource(R.string.open_with)) }
    }
}
