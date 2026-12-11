package com.seca.core.files.saf

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import com.seca.core.files.fs.FileNames
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileItem.Companion.DIRECTORY_MIME
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.FileResult
import com.seca.core.files.model.FileTypes
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A folder another app lent this one through the system's picker. */
data class DocumentRoot(val treeUri: Uri, val name: String)

/**
 * Folders reached through the Storage Access Framework: a USB stick on a phone that does not mount
 * it, the folders other apps share as document providers, or the whole storage for an owner who
 * would rather not give "all files" access.
 *
 * The provider decides what is possible, and this class asks rather than assumes: a rename, a
 * delete or a new folder is offered only when the document says it supports it. There is no trash
 * here — Android has none for documents — so deleting is permanent and the screen says so before.
 */
class Documents(private val context: Context) {

    private val resolver: ContentResolver get() = context.contentResolver

    /** The folders the owner has lent this app, kept across restarts. */
    fun roots(): List<DocumentRoot> = resolver.persistedUriPermissions
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        .map { DocumentRoot(it.uri, nameOf(it.uri)) }

    /** Keeps the access the picker gave, so the folder is still there after a restart. */
    fun keep(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(treeUri, flags) }
            .recoverCatching { resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun forget(treeUri: Uri) {
        runCatching {
            resolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    /** The document that stands for the top of [treeUri]. */
    fun rootDocument(treeUri: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))

    suspend fun list(folder: Uri, showHidden: Boolean): FileResult<List<FileItem>> = withContext(Dispatchers.IO) {
        try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getDocumentId(folder))
            val items = ArrayList<FileItem>()
            resolver.query(children, Columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    ensureActive()
                    val item = cursor.toItem(folder) ?: continue
                    if (showHidden || !item.hidden) items += item
                }
            } ?: return@withContext FileResult.Err(FileError.NotFound(folder.toString()))
            FileResult.Ok(items)
        } catch (e: SecurityException) {
            FileResult.Err(FileError.AccessDenied(folder.toString()))
        } catch (e: IllegalArgumentException) {
            FileResult.Err(FileError.NotFound(folder.toString()))
        } catch (e: Exception) {
            FileResult.Err(FileError.from(e, folder.toString()))
        }
    }

    suspend fun stat(document: Uri): FileItem? = withContext(Dispatchers.IO) {
        runCatching {
            resolver.query(document, Columns, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.toItem(document, self = true) else null
            }
        }.getOrNull()
    }

    suspend fun createFolder(parent: Uri, name: String): FileResult<Uri> = withContext(Dispatchers.IO) {
        FileNames.problemWith(name)?.let { return@withContext FileResult.Err(FileError.InvalidName(name, it)) }
        attempt(parent) { DocumentsContract.createDocument(resolver, parent, Document.MIME_TYPE_DIR, name) }
    }

    suspend fun rename(document: Uri, name: String): FileResult<Uri> = withContext(Dispatchers.IO) {
        FileNames.problemWith(name)?.let { return@withContext FileResult.Err(FileError.InvalidName(name, it)) }
        attempt(document) { DocumentsContract.renameDocument(resolver, document, name) }
    }

    /** Deletes for good: documents have no trash. */
    suspend fun delete(document: Uri): FileResult<Unit> = withContext(Dispatchers.IO) {
        attempt(document) { if (DocumentsContract.deleteDocument(resolver, document)) Unit else null }
    }

    /**
     * Copies a document, or a folder of them, onto this phone's storage under [destination],
     * with a free name.
     */
    suspend fun copyToLocal(document: FileItem, destination: File): FileResult<File> = withContext(Dispatchers.IO) {
        try {
            val target = File(destination, FileNames.firstFree(document.name, document.isDirectory) { File(destination, it).exists() })
            copyDown(document.path.toUri(), document.isDirectory, target)
            FileResult.Ok(target)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            FileResult.Err(FileError.from(e, document.path))
        }
    }

    private suspend fun copyDown(document: Uri, isDirectory: Boolean, target: File) {
        if (isDirectory) {
            if (!target.mkdirs()) throw IOException("Could not create ${target.path}")
            val children = (list(document, showHidden = true) as? FileResult.Ok)?.value ?: throw IOException("Could not list $document")
            for (child in children) copyDown(child.path.toUri(), child.isDirectory, File(target, child.name))
            return
        }
        val partial = File(target.parentFile, ".${target.name}.seca-part")
        try {
            resolver.openInputStream(document)?.use { input ->
                FileOutputStream(partial).use { output ->
                    input.copyTo(output, 256 * 1024)
                    output.fd.sync()
                }
            } ?: throw IOException("Could not open $document")
            if (!partial.renameTo(target)) throw IOException("Could not name ${target.path}")
        } finally {
            if (partial.exists()) partial.delete()
        }
    }

    /** Copies a file or folder from this phone's storage into the folder [parent] of a provider. */
    suspend fun copyFromLocal(source: File, parent: Uri): FileResult<Uri> = withContext(Dispatchers.IO) {
        try {
            FileResult.Ok(copyUp(source, parent))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            FileResult.Err(FileError.from(e, source.path))
        }
    }

    private fun copyUp(source: File, parent: Uri): Uri {
        val mime = if (source.isDirectory) Document.MIME_TYPE_DIR else FileTypes.mimeOf(source.name)
        val created = DocumentsContract.createDocument(resolver, parent, mime, source.name)
            ?: throw IOException("The provider refused to create ${source.name}")
        try {
            if (source.isDirectory) {
                source.listFiles()?.forEach { copyUp(it, created) }
            } else {
                resolver.openOutputStream(created, "w")?.use { output ->
                    FileInputStream(source).use { it.copyTo(output, 256 * 1024) }
                } ?: throw IOException("Could not write ${source.name}")
            }
        } catch (e: Exception) {
            // A half-written document is not left behind looking whole.
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            throw e
        }
        return created
    }

    private inline fun <T : Any> attempt(document: Uri, block: () -> T?): FileResult<T> = try {
        block()?.let { FileResult.Ok(it) } ?: FileResult.Err(FileError.Io(document.toString(), null))
    } catch (_: SecurityException) {
        FileResult.Err(FileError.AccessDenied(document.toString()))
    } catch (_: UnsupportedOperationException) {
        FileResult.Err(FileError.ReadOnly(document.toString()))
    } catch (e: Exception) {
        FileResult.Err(FileError.from(e, document.toString()))
    }

    private fun nameOf(treeUri: Uri): String = runCatching {
        resolver.query(rootDocument(treeUri), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: treeUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/') ?: treeUri.toString()

    private fun android.database.Cursor.toItem(parent: Uri, self: Boolean = false): FileItem? {
        val id = getString(0) ?: return null
        val name = getString(1) ?: return null
        val mime = getString(2) ?: FileTypes.mimeOf(name)
        val directory = mime == Document.MIME_TYPE_DIR
        val flags = getInt(5)
        val uri = if (self) parent else DocumentsContract.buildDocumentUriUsingTree(parent, id)
        return FileItem(
            path = uri.toString(),
            name = name,
            isDirectory = directory,
            size = if (directory || isNull(3)) 0L else getLong(3),
            modified = if (isNull(4)) 0L else getLong(4),
            kind = if (directory) FileKind.Folder else FileTypes.kindOf(name, mime = mime),
            mimeType = if (directory) DIRECTORY_MIME else mime,
            hidden = name.startsWith("."),
            writable = flags and (Document.FLAG_SUPPORTS_WRITE or Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_RENAME) != 0,
        )
    }

    private companion object {
        val Columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
        )
    }
}
