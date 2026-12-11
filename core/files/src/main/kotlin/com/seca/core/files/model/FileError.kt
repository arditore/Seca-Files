package com.seca.core.files.model

import android.system.ErrnoException
import android.system.OsConstants
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.CancellationException

/**
 * Everything that can go wrong with a file, in the words the screen will use.
 *
 * Every failure in the engine ends up as one of these, so the interface has one place to turn an
 * error into a sentence and can never show a success for something that did not happen. [path] is
 * the file the error is about, which is not always the one the owner chose: copying a folder can
 * fail on the thirtieth file inside it.
 */
sealed class FileError(open val path: String?) {
    data class NotFound(override val path: String?) : FileError(path)
    data class AccessDenied(override val path: String?) : FileError(path)
    data class AlreadyExists(override val path: String?) : FileError(path)
    data class NoSpace(override val path: String?, val needed: Long = 0, val available: Long = 0) : FileError(path)
    data class InvalidName(override val path: String?, val reason: NameProblem) : FileError(path)

    /** Copying or moving a folder into itself, or onto itself. */
    data class IntoItself(override val path: String?) : FileError(path)

    /** The place has no trash: a document provider, a read-only card. */
    data class TrashUnavailable(override val path: String?) : FileError(path)

    /** The storage it was on has gone: a card taken out, a USB stick pulled. */
    data class Unmounted(override val path: String?) : FileError(path)
    data class ReadOnly(override val path: String?) : FileError(path)
    data class Cancelled(override val path: String?) : FileError(path)
    data class Io(override val path: String?, val detail: String?) : FileError(path)

    /** A file whose content this app cannot read: a format it has no decoder for, a password, damage. */
    data class Unreadable(override val path: String?, val problem: ContentProblem) : FileError(path)

    companion object {
        /** Reads an exception for what it means. The message is kept only where nothing better is known. */
        fun from(error: Throwable, path: String? = null): FileError {
            val errno = generateSequence(error) { it.cause }.filterIsInstance<ErrnoException>().firstOrNull()?.errno
            return when {
                error is CancellationException -> Cancelled(path)
                errno == OsConstants.ENOSPC || errno == OsConstants.EDQUOT -> NoSpace(path)
                errno == OsConstants.EROFS -> ReadOnly(path)
                errno == OsConstants.EACCES || errno == OsConstants.EPERM -> AccessDenied(path)
                errno == OsConstants.ENOENT -> NotFound(path)
                errno == OsConstants.EEXIST -> AlreadyExists(path)
                error is NoSuchFileException -> NotFound(path ?: error.file)
                error is FileAlreadyExistsException -> AlreadyExists(path ?: error.file)
                error is AccessDeniedException -> AccessDenied(path ?: error.file)
                error is SecurityException -> AccessDenied(path)
                error is DirectoryNotEmptyException -> Io(path ?: error.file, error.message)
                error is FileNotFoundException -> if (error.message?.contains("EACCES") == true || error.message?.contains("Permission denied") == true) {
                    AccessDenied(path)
                } else {
                    NotFound(path)
                }
                error.message?.contains("No space left", ignoreCase = true) == true -> NoSpace(path)
                error.message?.contains("Read-only file system", ignoreCase = true) == true -> ReadOnly(path)
                error is FileSystemException -> Io(path ?: error.file, error.reason ?: error.message)
                error is IOException -> Io(path, error.message)
                else -> Io(path, error.message ?: error.javaClass.simpleName)
            }
        }
    }
}

/** Why the content of a file could not be read. */
enum class ContentProblem {
    /** A format the platform has no decoder for: RAR, 7z, bzip2, xz. Another app may open it. */
    Unsupported,

    /** Protected by a password, which this app does not ask for. */
    Encrypted,

    /** Not what its name says, or cut short. */
    Damaged,
}

/** Why a name cannot be given to a file. */
enum class NameProblem {
    Empty,

    /** `.` and `..` mean this folder and the one above it, everywhere. */
    Reserved,

    /** A slash would make it a path; the NUL character ends it early. */
    ForbiddenCharacter,

    /** Memory cards and USB sticks are formatted FAT or exFAT, which refuse `\ : * ? " < > |`. */
    ForbiddenOnCard,

    /** Linux allows 255 bytes, not 255 letters: a name in Chinese or Persian hits it sooner. */
    TooLong,
}

/** What became of an operation on several files, told honestly: what worked, what did not, and why. */
data class OperationReport(
    /** Where each item that succeeded now is. */
    val done: List<String> = emptyList(),
    val skipped: Int = 0,
    val failures: List<FileError> = emptyList(),
    val cancelled: Boolean = false,
) {
    val succeeded: Boolean get() = failures.isEmpty() && !cancelled

    operator fun plus(other: OperationReport) = OperationReport(
        done = done + other.done,
        skipped = skipped + other.skipped,
        failures = failures + other.failures,
        cancelled = cancelled || other.cancelled,
    )
}
