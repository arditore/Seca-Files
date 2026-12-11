package com.seca.core.files.model

/**
 * The outcome of one operation on one file: what it produced, or why it did not.
 *
 * Not `kotlin.Result`, which carries a `Throwable` and would let a raw exception message reach the
 * screen; this carries a [FileError], which the interface knows how to say in every language.
 */
sealed interface FileResult<out T> {
    data class Ok<T>(val value: T) : FileResult<T>
    data class Err(val error: FileError) : FileResult<Nothing>

    val isOk: Boolean get() = this is Ok

    fun valueOrNull(): T? = (this as? Ok)?.value

    fun errorOrNull(): FileError? = (this as? Err)?.error
}
