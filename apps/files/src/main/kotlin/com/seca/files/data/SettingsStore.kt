package com.seca.files.data

import android.app.UiModeManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.seca.core.files.model.SortOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Light, dark, or as the phone is. */
enum class ThemeMode(val uiMode: Int) {
    System(UiModeManager.MODE_NIGHT_AUTO),
    Light(UiModeManager.MODE_NIGHT_NO),
    Dark(UiModeManager.MODE_NIGHT_YES),
}

enum class Layout { List, Grid }

/** Seca Files' own settings: the ones that are about files rather than about the suite's look. */
data class FilesSettings(
    val theme: ThemeMode = ThemeMode.System,
    val layout: Layout = Layout.List,
    val showHidden: Boolean = false,
    val sort: SortOrder = SortOrder(),
    /** Ask before moving to the trash. Deleting for good is always asked, whatever this says. */
    val confirmTrash: Boolean = false,
    /** Days a file stays in the trash before it is deleted for good; 0 keeps it until emptied. */
    val trashDays: Int = DEFAULT_TRASH_DAYS,
    /**
     * Off until the owner turns it on: a list of what somebody searched their files for is
     * itself something they may not want kept.
     */
    val searchHistory: Boolean = false,
) {
    companion object {
        const val DEFAULT_TRASH_DAYS = 30
        val TrashChoices = listOf(7, 30, 90, 0)
    }
}

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "files_settings")

/**
 * Where those settings are kept: in this app's private storage, on this phone. They are left out
 * of Android's backups like everything else the app keeps.
 */
class SettingsStore(private val context: Context) {

    val settings: Flow<FilesSettings> = context.store.data.map { p ->
        FilesSettings(
            theme = ThemeMode.entries.firstOrNull { it.name == p[THEME] } ?: ThemeMode.System,
            layout = Layout.entries.firstOrNull { it.name == p[LAYOUT] } ?: Layout.List,
            showHidden = p[SHOW_HIDDEN] ?: false,
            sort = SortOrder.of(p[SORT]),
            confirmTrash = p[CONFIRM_TRASH] ?: false,
            trashDays = p[TRASH_DAYS]?.takeIf { it in FilesSettings.TrashChoices } ?: FilesSettings.DEFAULT_TRASH_DAYS,
            searchHistory = p[SEARCH_HISTORY] ?: false,
        )
    }

    suspend fun setTheme(mode: ThemeMode) {
        context.store.edit { it[THEME] = mode.name }
        // The phone keeps the choice for this app alone and applies it before the first frame,
        // so there is no flash of the other theme on the next start.
        context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode.uiMode)
    }

    suspend fun setLayout(layout: Layout) = context.store.edit { it[LAYOUT] = layout.name }

    suspend fun setShowHidden(show: Boolean) = context.store.edit { it[SHOW_HIDDEN] = show }

    suspend fun setSort(sort: SortOrder) = context.store.edit { it[SORT] = sort.stored() }

    suspend fun setConfirmTrash(confirm: Boolean) = context.store.edit { it[CONFIRM_TRASH] = confirm }

    suspend fun setTrashDays(days: Int) = context.store.edit { it[TRASH_DAYS] = days }

    suspend fun setSearchHistory(on: Boolean) = context.store.edit { it[SEARCH_HISTORY] = on }

    private companion object {
        val THEME = stringPreferencesKey("theme")
        val LAYOUT = stringPreferencesKey("layout")
        val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        val SORT = stringPreferencesKey("sort")
        val CONFIRM_TRASH = booleanPreferencesKey("confirm_trash")
        val TRASH_DAYS = intPreferencesKey("trash_days")
        val SEARCH_HISTORY = booleanPreferencesKey("search_history")
    }
}
