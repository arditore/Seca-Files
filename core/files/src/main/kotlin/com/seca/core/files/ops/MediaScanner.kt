package com.seca.core.files.ops

import android.content.Context
import android.media.MediaScannerConnection

/**
 * Tells Android's media index what changed, so a gallery shows a copied photo and stops showing a
 * deleted one.
 *
 * Most changes made through the file system are already seen by the media provider, which serves
 * shared storage itself on Android 11 and later. Not all: a folder moved in one rename leaves its
 * contents indexed under the old path until something rescans them. Asking costs little.
 */
fun interface MediaScanner {
    fun scan(paths: Collection<String>)
}

class AndroidMediaScanner(context: Context) : MediaScanner {
    private val context = context.applicationContext

    override fun scan(paths: Collection<String>) {
        if (paths.isEmpty()) return
        runCatching { MediaScannerConnection.scanFile(context, paths.distinct().toTypedArray(), null, null) }
    }
}
