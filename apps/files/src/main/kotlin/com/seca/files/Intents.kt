package com.seca.files

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.seca.core.design.SecaAppIdentity
import com.seca.core.files.model.FileItem
import java.io.File

/** The authority of this app's FileProvider, through which other apps are lent single files. */
private const val FILES_AUTHORITY = "com.seca.files.fileprovider"

/**
 * The address another app is given for [item]: a `content://` URI that grants it this one file,
 * for as long as it has it open, and nothing else on the phone.
 */
fun Context.shareableUri(item: FileItem): Uri =
    if (item.isDocument) item.path.toUri() else FileProvider.getUriForFile(this, FILES_AUTHORITY, File(item.path))

/**
 * Opens [item] in another app, the one the owner chose for its type or a chooser.
 *
 * Only ever on the owner's tap: nothing downloaded is ever opened, installed or run by itself.
 */
fun openWith(context: Context, item: FileItem, choose: Boolean = false) {
    val uri = runCatching { context.shareableUri(item) }.getOrNull() ?: return toast(context, R.string.cannot_open)
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, item.mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val intent = if (choose) Intent.createChooser(view, context.getString(R.string.open_with)) else view
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        toast(context, R.string.no_app_to_open)
    } catch (_: SecurityException) {
        toast(context, R.string.cannot_open)
    }
}

/** Hands [items] to another app through the system's share sheet. Folders cannot be shared, only files. */
fun share(context: Context, items: List<FileItem>) {
    val files = items.filterNot { it.isDirectory }
    if (files.isEmpty()) return toast(context, R.string.cannot_share_folders)
    val uris = files.mapNotNull { runCatching { context.shareableUri(it) }.getOrNull() }
    if (uris.isEmpty()) return toast(context, R.string.cannot_open)
    val types = files.map { it.mimeType }.distinct()
    val type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The grant has to ride on ClipData too for the share sheet to pass it on to the chosen app.
    send.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        toast(context, R.string.no_app_to_open)
    }
}

/** The page of the phone's settings where "All files access" is granted to this app. */
fun requestAllFilesAccess(context: Context) {
    val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:${context.packageName}".toUri())
    try {
        context.startActivity(own)
    } catch (_: ActivityNotFoundException) {
        // Some phones only have the list of every app.
        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }
}

/** The phone's own storage settings, which can free space in ways no file manager may: app caches. */
fun openStorageSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        toast(context, R.string.cannot_open)
    }
}

/** Opens one of the other Seca apps, or the phone's own app for the same job when it is not installed. */
fun openSibling(context: Context, identity: SecaAppIdentity) {
    val launch = context.packageManager.getLaunchIntentForPackage(identity.packageName)
        ?: when (identity) {
            SecaAppIdentity.Contacts -> Intent(Intent.ACTION_VIEW, "content://com.android.contacts/contacts".toUri())
            SecaAppIdentity.Phone -> Intent(Intent.ACTION_DIAL)
            SecaAppIdentity.Messages -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            SecaAppIdentity.Files -> return
        }
    try {
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        toast(context, R.string.cannot_open)
    }
}

private fun toast(context: Context, text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
