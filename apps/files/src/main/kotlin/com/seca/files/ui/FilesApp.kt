package com.seca.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.seca.core.design.SecaAppIdentity
import com.seca.core.design.SecaMotion
import com.seca.core.design.SecaTheme
import com.seca.core.design.secaPaletteOf
import com.seca.core.files.model.FileItem
import com.seca.core.files.model.FileTypes
import com.seca.core.files.model.PreviewType
import com.seca.core.suite.SecaCrashNotice
import com.seca.files.FilesViewModel
import com.seca.files.R
import com.seca.files.Screen
import com.seca.files.openWith

/** The whole app: the suite's theme, the screens, and the dialogs any of them can ask for. */
@Composable
fun FilesApp(vm: FilesViewModel = viewModel()) {
    val colours by vm.colours.collectAsState()
    SecaTheme(identity = SecaAppIdentity.Files, palette = secaPaletteOf(colours.palette), black = colours.black) {
        // The last crash, offered once, read before it goes anywhere.
        SecaCrashNotice()
        val context = LocalContext.current
        val resources = LocalResources.current
        val snackbar = remember { SnackbarHostState() }
        val dialogs = remember { Dialogs() }
        LifecycleResumeEffect(Unit) {
            vm.onResume()
            onPauseOrDispose { }
        }
        LaunchedEffect(Unit) {
            vm.notices.collect { notice ->
                val action = notice.action
                val result = snackbar.showSnackbar(
                    message = context.resolve(notice.text),
                    actionLabel = action?.let { resources.getString(it.label) },
                    withDismissAction = action == null,
                    duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) action?.run?.invoke()
            }
        }
        BackHandler(enabled = vm.backStack.size > 1) { vm.back() }

        val openItem: (FileItem, List<FileItem>) -> Unit = { item, all ->
            val preview = FileTypes.previewOf(item.name, item.isDirectory)
            when {
                item.isDirectory && item.isDocument -> vm.open(Screen.DocumentFolder(item.path, item.name))
                item.isDirectory -> vm.open(Screen.Folder(item.path))
                // Another app's document, or a kind this app cannot show: the app that can.
                item.isDocument || preview == PreviewType.None -> openWith(context, item)
                preview == PreviewType.Image -> vm.open(
                    Screen.Preview(
                        item.path,
                        all.filter { !it.isDocument && FileTypes.previewOf(it.name, it.isDirectory) == PreviewType.Image }.map { it.path },
                    ),
                )
                else -> vm.open(Screen.Preview(item.path))
            }
        }

        val volumes by vm.volumes.collectAsState()
        CompositionLocalProvider(LocalDialogs provides dialogs, LocalVolumes provides volumes) {
            AnimatedContent(
                targetState = vm.backStack.last() to vm.backStack.size,
                transitionSpec = {
                    val direction = if (targetState.second >= initialState.second) 1 else -1
                    (slideInHorizontally(SecaMotion.emphasized()) { direction * it / 4 } + fadeIn(SecaMotion.standard()))
                        .togetherWith(slideOutHorizontally(SecaMotion.emphasized()) { -direction * it / 4 } + fadeOut(SecaMotion.standard()))
                },
                label = "screens",
            ) { (screen, _) ->
                when (screen) {
                    Screen.Home -> HomeScreen(vm, snackbar, openItem)
                    is Screen.Folder -> FolderScreen(vm, screen.path, null, snackbar, openItem)
                    is Screen.DocumentFolder -> FolderScreen(vm, screen.uri, screen.title, snackbar, openItem)
                    is Screen.Files -> CategoryScreen(vm, screen.category, snackbar, openItem)
                    Screen.Favorites -> FavoritesScreen(vm, snackbar, openItem)
                    is Screen.Search -> FolderSearchScreen(vm, screen.under, snackbar, openItem)
                    Screen.Trash -> TrashScreen(vm, snackbar)
                    Screen.Storage -> StorageScreen(vm, snackbar, openItem)
                    Screen.Duplicates -> DuplicatesScreen(vm, snackbar, openItem)
                    Screen.Settings -> SettingsScreen(vm)
                    is Screen.Preview -> PreviewScreen(vm, screen.path, screen.siblings, snackbar)
                }
            }
            DialogHost(vm, dialogs)
        }
    }
}

@Composable
private fun DialogHost(vm: FilesViewModel, dialogs: Dialogs) {
    val conflict by vm.conflict.collectAsState()
    val settings by vm.settings.collectAsState()
    conflict?.let { pending ->
        ConflictDialog(pending, onAnswer = vm::answerConflict, onCancel = vm::cancelOperation)
    }
    val close = { dialogs.request = null }
    when (val request = dialogs.request) {
        null -> Unit
        is DialogRequest.Delete -> DeleteDialog(
            count = request.items.size,
            name = request.items.singleOrNull()?.name,
            forever = request.forever,
            onConfirm = {
                if (request.forever) vm.deleteForever(request.items) else vm.moveToTrash(request.items)
                close()
            },
            onDismiss = close,
        )
        is DialogRequest.Rename -> NameDialog(
            title = stringResource(R.string.rename),
            initial = request.item.name,
            confirmLabel = stringResource(R.string.rename),
            isDirectory = request.item.isDirectory,
            onConfirm = { name ->
                vm.rename(request.item, name)
                close()
            },
            onDismiss = close,
        )
        is DialogRequest.NewFolder -> NameDialog(
            title = stringResource(R.string.new_folder),
            initial = "",
            confirmLabel = stringResource(R.string.create),
            isDirectory = true,
            onConfirm = { name ->
                vm.createFolder(request.parent, name)
                close()
            },
            onDismiss = close,
        )
        is DialogRequest.Details -> DetailsDialog(request.item, onDismiss = close)
        DialogRequest.Sort -> SortDialog(settings.sort, onChange = vm::setSort, onDismiss = close)
    }
}
