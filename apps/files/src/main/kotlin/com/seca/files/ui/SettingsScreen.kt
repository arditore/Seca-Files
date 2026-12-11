package com.seca.files.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.seca.core.design.SecaIcons
import com.seca.core.design.SecaPalette
import com.seca.core.design.component.SecaChoicePill
import com.seca.core.design.component.SecaGroupItem
import com.seca.core.design.component.SecaHint
import com.seca.core.design.component.SecaPaletteSection
import com.seca.core.design.component.SecaSectionLabel
import com.seca.core.design.component.SecaSettingRow
import com.seca.core.design.component.SecaSwitchRow
import com.seca.core.design.component.SecaTopBar
import com.seca.core.design.privacy.SecaPrivacySettingsGroup
import com.seca.core.design.secaPaletteOf
import com.seca.core.files.engine.ContentHasher
import com.seca.core.suite.LanguageSection
import com.seca.core.suite.SuiteNamesSection
import com.seca.core.suite.SuiteOrderSection
import com.seca.files.FilesViewModel
import com.seca.files.R
import com.seca.files.data.FilesSettings
import com.seca.files.data.Layout
import com.seca.files.data.ThemeMode
import com.seca.files.requestAllFilesAccess

private enum class SettingsPage(val title: Int) {
    Master(R.string.settings),
    Appearance(R.string.appearance),
    Display(R.string.display),
    Trash(R.string.trash_and_deletion),
    Search(R.string.search),
    Protection(R.string.protection),
    Privacy(R.string.privacy),
    About(R.string.about),
}

/** Seca Files' settings, laid out as the suite's are: a first page of ways in, and one page for each. */
@Composable
fun SettingsScreen(vm: FilesViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val colours by vm.colours.collectAsState()
    val access by vm.hasAccess.collectAsState()
    var page by rememberSaveable { mutableStateOf(SettingsPage.Master) }
    BackHandler(enabled = page != SettingsPage.Master) { page = SettingsPage.Master }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { SecaTopBar(title = "", onBack = { if (page == SettingsPage.Master) vm.back() else page = SettingsPage.Master }) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            Text(
                text = stringResource(page.title),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
            )
            when (page) {
                SettingsPage.Master -> {
                    val entries = listOf(
                        Triple(SettingsPage.Appearance, SecaIcons.Palette, R.string.settings_appearance_hint),
                        Triple(SettingsPage.Display, FilesIcons.Folder, R.string.settings_display_hint),
                        Triple(SettingsPage.Trash, SecaIcons.Delete, R.string.settings_trash_hint),
                        Triple(SettingsPage.Search, SecaIcons.Search, R.string.settings_search_hint),
                        Triple(SettingsPage.Protection, SecaIcons.Lock, R.string.settings_protection_hint),
                        Triple(SettingsPage.Privacy, SecaIcons.Shield, R.string.settings_privacy_hint),
                        Triple(SettingsPage.About, FilesIcons.Info, R.string.settings_about_hint),
                    )
                    entries.forEachIndexed { i, (target, icon, hint) ->
                        Entry(icon, stringResource(target.title), stringResource(hint), i, entries.size) { page = target }
                    }
                    if (!access) {
                        SecaSectionLabel(stringResource(R.string.access))
                        Entry(SecaIcons.Shield, stringResource(R.string.allow_access), stringResource(R.string.access_settings_hint), 0, 1) {
                            requestAllFilesAccess(context)
                        }
                    }
                    LanguageSection()
                }
                SettingsPage.Appearance -> Appearance(vm, settings, colours.palette, colours.black, colours.shared)
                SettingsPage.Display -> Display(vm, settings)
                SettingsPage.Trash -> TrashSettings(vm, settings)
                SettingsPage.Search -> {
                    SecaGroupItem(index = 0, count = 2) {
                        SecaSwitchRow(
                            icon = FilesIcons.Recent,
                            title = stringResource(R.string.search_history),
                            subtitle = stringResource(R.string.search_history_hint),
                            checked = settings.searchHistory,
                            onCheckedChange = vm::setSearchHistory,
                        )
                    }
                    SecaGroupItem(index = 1, count = 2, onClick = { vm.clearSearchHistory() }) {
                        SecaSettingRow(icon = SecaIcons.Delete, title = stringResource(R.string.clear_search_history))
                    }
                    SecaHint(stringResource(R.string.search_local_hint))
                }
                SettingsPage.Protection -> SecaPrivacySettingsGroup(stringResource(R.string.app_name))
                SettingsPage.Privacy -> Privacy()
                SettingsPage.About -> About()
            }
        }
    }
}

@Composable
private fun Entry(icon: ImageVector, title: String, subtitle: String, index: Int, count: Int, onClick: () -> Unit) {
    SecaGroupItem(index = index, count = count, onClick = onClick) {
        SecaSettingRow(icon = icon, title = title, subtitle = subtitle)
    }
}

@Composable
private fun Appearance(vm: FilesViewModel, settings: FilesSettings, paletteName: String?, black: Boolean, shared: Boolean) {
    val palette = secaPaletteOf(paletteName)
    val dynamic = palette == null
    SecaSectionLabel(stringResource(R.string.theme))
    SecaGroupItem(index = 0, count = 1) {
        // The row brings its own padding; only the choices under it need room at the bottom.
        Column(Modifier.padding(bottom = 16.dp)) {
            SecaSettingRow(
                icon = SecaIcons.DarkMode,
                title = stringResource(R.string.theme),
                subtitle = stringResource(R.string.theme_hint),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(ThemeMode.entries) { mode ->
                    SecaChoicePill(
                        label = stringResource(
                            when (mode) {
                                ThemeMode.System -> R.string.theme_system
                                ThemeMode.Light -> R.string.theme_light
                                ThemeMode.Dark -> R.string.theme_dark
                            },
                        ),
                        selected = settings.theme == mode,
                        onClick = { vm.setTheme(mode) },
                    )
                }
            }
        }
    }
    SecaSectionLabel(stringResource(R.string.colors))
    SecaGroupItem(index = 0, count = 3) {
        SecaSettingRow(
            icon = SecaIcons.AutoAwesome,
            title = stringResource(R.string.dynamic_colors),
            subtitle = stringResource(R.string.dynamic_colors_hint),
            modifier = Modifier.toggleable(
                value = dynamic,
                role = Role.Switch,
                onValueChange = { on -> vm.setPalette(if (on) null else SecaPalette.Ocean) },
            ),
            trailing = { Switch(checked = dynamic, onCheckedChange = null) },
        )
    }
    SecaGroupItem(index = 1, count = 3) {
        SecaSwitchRow(
            icon = SecaIcons.DarkMode,
            title = stringResource(R.string.black_theme),
            subtitle = stringResource(R.string.black_theme_hint),
            checked = black,
            onCheckedChange = { vm.setBlack(it) },
        )
    }
    SecaGroupItem(index = 2, count = 3) {
        SecaPaletteSection(palette, dynamic, { vm.setPalette(it) })
    }
    SecaHint(stringResource(if (shared) R.string.colors_shared_hint else R.string.colors_local_hint))
    SuiteOrderSection()
    SuiteNamesSection()
}

@Composable
private fun Display(vm: FilesViewModel, settings: FilesSettings) {
    SecaGroupItem(index = 0, count = 3) {
        SecaSwitchRow(
            icon = FilesIcons.Grid,
            title = stringResource(R.string.grid_view),
            subtitle = stringResource(R.string.grid_view_hint),
            checked = settings.layout == Layout.Grid,
            onCheckedChange = { vm.setLayout(if (it) Layout.Grid else Layout.List) },
        )
    }
    SecaGroupItem(index = 1, count = 3) {
        SecaSwitchRow(
            icon = FilesIcons.Visible,
            title = stringResource(R.string.show_hidden),
            subtitle = stringResource(R.string.show_hidden_hint),
            checked = settings.showHidden,
            onCheckedChange = vm::setShowHidden,
        )
    }
    SecaGroupItem(index = 2, count = 3) {
        SecaSwitchRow(
            icon = FilesIcons.Folder,
            title = stringResource(R.string.folders_first),
            subtitle = stringResource(R.string.folders_first_hint),
            checked = settings.sort.foldersFirst,
            onCheckedChange = { vm.setSort(settings.sort.copy(foldersFirst = it)) },
        )
    }
    SecaHint(stringResource(R.string.sort_hint))
}

@Composable
private fun TrashSettings(vm: FilesViewModel, settings: FilesSettings) {
    SecaGroupItem(index = 0, count = 2) {
        SecaSwitchRow(
            icon = SecaIcons.Delete,
            title = stringResource(R.string.confirm_trash),
            subtitle = stringResource(R.string.confirm_trash_hint),
            checked = settings.confirmTrash,
            onCheckedChange = vm::setConfirmTrash,
        )
    }
    SecaGroupItem(index = 1, count = 2) {
        // The row brings its own padding; only the choices under it need room at the bottom.
        Column(Modifier.padding(bottom = 16.dp)) {
            SecaSettingRow(
                icon = FilesIcons.Recent,
                title = stringResource(R.string.trash_keep),
                subtitle = stringResource(R.string.trash_keep_hint),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(FilesSettings.TrashChoices) { days ->
                    SecaChoicePill(
                        label = if (days == 0) stringResource(R.string.trash_keep_forever) else pluralStringResource(R.plurals.days, days, days),
                        selected = settings.trashDays == days,
                        onClick = { vm.setTrashDays(days) },
                    )
                }
            }
        }
    }
    SecaHint(stringResource(R.string.trash_how_hint))
    SecaHint(stringResource(R.string.secure_erase_hint))
}

@Composable
private fun Privacy() {
    val lines = listOf(
        R.string.privacy_no_network,
        R.string.privacy_no_tracking,
        R.string.privacy_index,
        R.string.privacy_storage,
        R.string.privacy_thumbnails,
    )
    lines.forEachIndexed { i, line ->
        SecaGroupItem(index = i, count = lines.size) {
            SecaSettingRow(icon = SecaIcons.Shield, title = stringResource(line))
        }
    }
    SecaSectionLabel(stringResource(R.string.permissions_used))
    val permissions = listOf(
        Triple(FilesIcons.Storage, R.string.permission_all_files, R.string.permission_all_files_hint),
        Triple(FilesIcons.Package, R.string.permission_install, R.string.permission_install_hint),
        Triple(SecaIcons.Lock, R.string.permission_biometric, R.string.permission_biometric_hint),
        Triple(SecaIcons.Palette, R.string.permission_suite, R.string.permission_suite_hint),
    )
    permissions.forEachIndexed { i, (icon, title, hint) ->
        SecaGroupItem(index = i, count = permissions.size) {
            SecaSettingRow(icon = icon, title = stringResource(title), subtitle = stringResource(hint))
        }
    }
}

@Composable
private fun About() {
    val context = LocalContext.current
    val engine = ContentHasher.engineVersion
    val version = remember {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }.versionName
        }.getOrNull().orEmpty()
    }
    SecaGroupItem(index = 0, count = 3) {
        SecaSettingRow(icon = FilesIcons.Info, title = stringResource(R.string.version), subtitle = version)
    }
    SecaGroupItem(index = 1, count = 3) {
        SecaSettingRow(
            icon = FilesIcons.Hash,
            title = stringResource(R.string.engine),
            subtitle = if (engine != null) stringResource(R.string.engine_native, engine) else stringResource(R.string.engine_kotlin),
        )
    }
    SecaGroupItem(index = 2, count = 3) {
        SecaSettingRow(icon = SecaIcons.Subject, title = stringResource(R.string.licence), subtitle = stringResource(R.string.licence_hint))
    }
    SecaSectionLabel(stringResource(R.string.third_party))
    SecaHint(stringResource(R.string.third_party_list))
    SecaHint(stringResource(R.string.trademark_hint))
}
