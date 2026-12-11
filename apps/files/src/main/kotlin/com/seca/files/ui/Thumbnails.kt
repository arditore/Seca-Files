package com.seca.files.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileTypes
import com.seca.files.container
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Small pictures of files: photos, videos, album covers, the first page of a PDF, an app's icon.
 *
 * Made by the platform's own decoders, on this phone, and kept in memory only: nothing is written
 * to disk, so no copy of a photo outlives the photo. A few at a time, so scrolling fast through a
 * folder of five thousand photos does not queue five thousand decodes; the ones scrolled past are
 * cancelled before they start.
 */
class Thumbnails(private val context: Context) {

    private val cache = object : LruCache<String, Bitmap>(cacheBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private val running = Semaphore(PARALLEL)

    fun cached(item: FileItem, px: Int): ImageBitmap? = cache.get(key(item, px))?.asImageBitmap()

    suspend fun load(item: FileItem, px: Int): ImageBitmap? {
        if (!hasThumbnail(item)) return null
        val key = key(item, px)
        cache.get(key)?.let { return it.asImageBitmap() }
        return running.withPermit {
            withContext(Dispatchers.IO) {
                ensureActive()
                val bitmap = cancellable { signal -> decode(item, px, signal) } ?: return@withContext null
                cache.put(key, bitmap)
                bitmap.asImageBitmap()
            }
        }
    }

    /** Drops what was made for [path], which has changed or gone. */
    fun forget(path: String) {
        cache.snapshot().keys.filter { it.startsWith("$path|") }.forEach(cache::remove)
    }

    private fun decode(item: FileItem, px: Int, signal: CancellationSignal): Bitmap? {
        val file = File(item.path)
        val size = Size(px, px)
        return try {
            when (item.kind) {
                FileKind.Image -> ThumbnailUtils.createImageThumbnail(file, size, signal)
                FileKind.Video -> ThumbnailUtils.createVideoThumbnail(file, size, signal)
                FileKind.Audio -> ThumbnailUtils.createAudioThumbnail(file, size, signal)
                FileKind.Apk -> apkIcon(file, px)
                FileKind.Document -> if (FileTypes.extensionOf(item.name) == "pdf") pdfPage(file, px) else null
                else -> null
            }
        } catch (_: IOException) {
            // No picture to make: a song without a cover, a damaged photo. The icon stands in.
            null
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            // Some decoders throw on files that only look like what they say they are.
            null
        }
    }

    private fun apkIcon(file: File, px: Int): Bitmap? {
        val pm = context.packageManager
        val info = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(file.path, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(file.path, 0)
        }?.applicationInfo ?: return null
        info.sourceDir = file.path
        info.publicSourceDir = file.path
        return info.loadIcon(pm)?.toBitmap(px, px)
    }

    private fun pdfPage(file: File, px: Int): Bitmap? =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                if (renderer.pageCount == 0) return null
                renderer.openPage(0).use { page ->
                    val scale = px.toFloat() / maxOf(page.width, page.height)
                    val bitmap = createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1))
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }

    private suspend fun <T> cancellable(block: (CancellationSignal) -> T): T = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        continuation.resume(block(signal))
    }

    private fun key(item: FileItem, px: Int) = "${item.path}|${item.modified}|${item.size}|$px"

    companion object {
        private const val PARALLEL = 4

        fun hasThumbnail(item: FileItem): Boolean = !item.isDocument && when (item.kind) {
            FileKind.Image, FileKind.Video, FileKind.Audio, FileKind.Apk -> true
            FileKind.Document -> FileTypes.extensionOf(item.name) == "pdf"
            else -> false
        }

        /** An eighth of what the app may use, the usual share for a cache of pictures. */
        private fun cacheBytes(): Int = (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}

/** The thumbnail of [item], null until it is made, or for good when there is none to make. */
@Composable
fun rememberThumbnail(item: FileItem, px: Int): State<ImageBitmap?> {
    val thumbnails = LocalContext.current.container.thumbnails
    return produceState(initialValue = thumbnails.cached(item, px), item.path, item.modified, item.size, px) {
        if (value == null) value = thumbnails.load(item, px)
    }
}
