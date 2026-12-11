package com.seca.files.ui

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.seca.core.files.fs.StorageVolumeInfo
import com.seca.core.files.index.Category
import com.seca.core.files.model.ContentProblem
import com.seca.core.files.model.FileError
import com.seca.core.files.model.FileKind
import com.seca.core.files.model.NameProblem
import com.seca.core.files.ops.OperationKind
import com.seca.files.R
import com.seca.files.UiText

/** A size as the phone's own settings write it: "1.2 GB", in the reader's language. */
fun Context.size(bytes: Long): String = Formatter.formatShortFileSize(this, bytes.coerceAtLeast(0))

@Composable
fun size(bytes: Long): String = LocalContext.current.size(bytes)

/** "14:32" today, "12 Mar" this year, "12/03/2023" before, as the phone writes dates. */
fun Context.date(millis: Long): String {
    if (millis <= 0) return ""
    val flags = when {
        DateUtils.isToday(millis) -> DateUtils.FORMAT_SHOW_TIME
        System.currentTimeMillis() - millis < YEAR -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
        else -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_SHOW_YEAR
    }
    return DateUtils.formatDateTime(this, millis, flags)
}

/** The full date and time, for the details of one file. */
fun Context.fullDate(millis: Long): String =
    if (millis <= 0) "" else DateUtils.formatDateTime(this, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)

private const val YEAR = 365L * 24 * 60 * 60 * 1000

@Composable
fun UiText.resolve(): String = when (this) {
    is UiText.Res -> stringResource(id, *args.toTypedArray())
    is UiText.Plural -> pluralStringResource(id, count, *args.toTypedArray())
    is UiText.Failure -> LocalContext.current.failure(error, others)
}

fun Context.resolve(text: UiText): String = when (text) {
    is UiText.Res -> getString(text.id, *text.args.toTypedArray())
    is UiText.Plural -> resources.getQuantityString(text.id, text.count, *text.args.toTypedArray())
    is UiText.Failure -> failure(text.error, text.others)
}

/** One sentence that says what went wrong and with which file; never a stack trace. */
fun Context.failure(error: FileError, others: Int = 0): String {
    val name = error.path?.trimEnd('/')?.substringAfterLast('/')?.substringAfterLast("%2F")?.takeIf { it.isNotBlank() } ?: ""
    val sentence = when (error) {
        is FileError.NotFound -> getString(R.string.error_not_found, name)
        is FileError.AccessDenied -> getString(R.string.error_access_denied, name)
        is FileError.AlreadyExists -> getString(R.string.error_exists, name)
        is FileError.NoSpace -> if (error.needed > 0) {
            getString(R.string.error_no_space_needed, size(error.needed), size(error.available))
        } else {
            getString(R.string.error_no_space)
        }
        is FileError.InvalidName -> getString(
            when (error.reason) {
                NameProblem.Empty -> R.string.error_name_empty
                NameProblem.Reserved -> R.string.error_name_reserved
                NameProblem.ForbiddenCharacter -> R.string.error_name_slash
                NameProblem.ForbiddenOnCard -> R.string.error_name_card
                NameProblem.TooLong -> R.string.error_name_long
            },
        )
        is FileError.IntoItself -> getString(R.string.error_into_itself, name)
        is FileError.TrashUnavailable -> getString(R.string.error_no_trash, name)
        is FileError.Unmounted -> getString(R.string.error_unmounted)
        is FileError.ReadOnly -> getString(R.string.error_read_only, name)
        is FileError.Cancelled -> getString(R.string.error_cancelled)
        is FileError.Unreadable -> getString(
            when (error.problem) {
                ContentProblem.Unsupported -> R.string.error_unsupported
                ContentProblem.Encrypted -> R.string.error_encrypted
                ContentProblem.Damaged -> R.string.error_damaged
            },
            name,
        )
        is FileError.Io -> getString(R.string.error_io, name)
    }
    return if (others > 0) sentence + " " + resources.getQuantityString(R.plurals.and_others, others, others) else sentence
}

@Composable
fun categoryName(category: Category): String = stringResource(
    when (category) {
        Category.Images -> R.string.category_images
        Category.Videos -> R.string.category_videos
        Category.Audio -> R.string.category_audio
        Category.Documents -> R.string.category_documents
        Category.Archives -> R.string.category_archives
        Category.Apks -> R.string.category_apks
        Category.Downloads -> R.string.category_downloads
        Category.Large -> R.string.category_large
        Category.Recent -> R.string.category_recent
    },
)

@Composable
fun kindName(kind: FileKind): String = stringResource(
    when (kind) {
        FileKind.Folder -> R.string.kind_folder
        FileKind.Image -> R.string.category_images
        FileKind.Video -> R.string.category_videos
        FileKind.Audio -> R.string.category_audio
        FileKind.Document -> R.string.category_documents
        FileKind.Archive -> R.string.category_archives
        FileKind.Apk -> R.string.category_apks
        FileKind.Other -> R.string.kind_other
    },
)

@Composable
fun operationName(kind: OperationKind): String = stringResource(
    when (kind) {
        OperationKind.Copy -> R.string.operation_copy
        OperationKind.Move -> R.string.operation_move
        OperationKind.Trash -> R.string.operation_trash
        OperationKind.Delete -> R.string.operation_delete
        OperationKind.Restore -> R.string.operation_restore
        OperationKind.EmptyTrash -> R.string.operation_delete
        OperationKind.Extract -> R.string.operation_extract
    },
)

/** The volumes the phone has mounted, for the screens that name a place rather than a path. */
val LocalVolumes = compositionLocalOf { emptyList<StorageVolumeInfo>() }

/** A volume as the phone's owner calls it: "Internal storage", or the card's own label. */
@Composable
fun volumeName(volume: StorageVolumeInfo): String =
    if (volume.primary) stringResource(R.string.internal_storage) else volume.label

/**
 * A folder as its owner knows it, "Internal storage/Download", rather than where Android mounts
 * it. A path on no known volume (a card since removed, say) is shown as it is.
 */
@Composable
fun placeName(path: String): String {
    val volume = LocalVolumes.current
        .filter { path == it.root || path.startsWith(it.root.trimEnd('/') + "/") }
        .maxByOrNull { it.root.length }
        ?: return path
    return volumeName(volume) + path.removePrefix(volume.root.trimEnd('/'))
}
