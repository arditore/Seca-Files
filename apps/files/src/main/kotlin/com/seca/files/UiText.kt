package com.seca.files

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.seca.core.files.model.FileError

/**
 * Words decided by the model and written by the screen, in whatever language the screen is in
 * when it shows them, rather than in the language the app was in when they were decided.
 */
sealed interface UiText {
    data class Res(@param:StringRes val id: Int, val args: List<Any> = emptyList()) : UiText

    data class Plural(@param:PluralsRes val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText

    /** What went wrong, and with how many more items it went wrong too. */
    data class Failure(val error: FileError, val others: Int = 0) : UiText
}
