package com.seca.files

import com.seca.core.files.index.Category

/** Where the owner is. The back stack is a list of these, and back takes the last one off. */
sealed interface Screen {
    data object Home : Screen

    /** A folder on the phone's storage. */
    data class Folder(val path: String) : Screen

    /** A folder lent by another app through the system's picker. [uri] is its document. */
    data class DocumentFolder(val uri: String, val title: String) : Screen

    data class Files(val category: Category) : Screen

    data object Favorites : Screen

    /** Search, everywhere or under one folder. */
    data class Search(val under: String? = null) : Screen

    data object Trash : Screen

    data object Storage : Screen

    data object Duplicates : Screen

    data object Settings : Screen

    /**
     * A file shown inside the app. [siblings] are the files a swipe moves between: the other
     * images of the folder for an image, nothing for anything else.
     */
    data class Preview(val path: String, val siblings: List<String> = emptyList()) : Screen
}
