package io.legado.app.ui.config.backupConfig

import io.legado.app.feature.settings.search.SearchableSetting
import io.legado.app.feature.settings.search.SearchableSettingsList
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.help.storage.ImportOldData
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.SplicedColumnGroup
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.card.SelectionItemCard
import io.legado.app.ui.widget.components.checkBox.CheckboxItem
import io.legado.app.ui.widget.components.filePicker.FilePickerSheet
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.DropdownListSettingItem
import io.legado.app.ui.widget.components.settingItem.InputSettingItem
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.tabRow.CardTabRow
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.takePersistablePermissionSafely
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.collectLatest
import org.koin.androidx.compose.koinViewModel

@Composable
fun BackupConfigRouteScreen(
    onBackClick: () -> Unit,
    viewModel: BackupConfigViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val state = viewModel.uiState.collectAsStateWithLifecycle().value
    val snackbarHostState = remember { SnackbarHostState() }
    val selectBackupPathLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        uri.takePersistablePermissionSafely(context)
        val path = if (uri.isContentScheme()) uri.toString() else uri.path.orEmpty()
        viewModel.onIntent(BackupConfigIntent.BackupDirectorySelected(path, runBackup = false))
    }
    val backupAndSelectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        uri.takePersistablePermissionSafely(context)
        val path = if (uri.isContentScheme()) uri.toString() else uri.path.orEmpty()
        viewModel.onIntent(BackupConfigIntent.BackupDirectorySelected(path, runBackup = true))
    }
    val restoreFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.onIntent(BackupConfigIntent.RestoreLocal(it.toString())) } }
    val importOldLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { ImportOldData.importUri(context, it) } }

    LaunchedEffect(Unit) {
        viewModel.effects.collectLatest { effect ->
            when (effect) {
                BackupConfigEffect.LaunchBackupDirectoryPicker -> selectBackupPathLauncher.launch(null)
                BackupConfigEffect.LaunchBackupAndRunDirectoryPicker ->
                    backupAndSelectLauncher.launch(null)
                BackupConfigEffect.LaunchRestoreFilePicker ->
                    restoreFileLauncher.launch(arrayOf("application/zip"))
                BackupConfigEffect.LaunchImportOldDataPicker -> importOldLauncher.launch(arrayOf("*/*"))
                is BackupConfigEffect.RequestStoragePermission -> {
                    PermissionsCompat.Builder()
                        .addPermissions(*Permissions.Group.STORAGE)
                        .rationale(R.string.tip_perm_request_storage)
                        .onGranted {
                            viewModel.onIntent(
                                BackupConfigIntent.PerformBackup(effect.path, effect.mode)
                            )
                        }
                        .request()
                }
                is BackupConfigEffect.ShowMessage -> {
                    val message = effect.argument?.let {
                        context.getString(effect.messageRes, it)
                    } ?: context.getString(effect.messageRes)
                    snackbarHostState.showSnackbar(message)
                }
            }
        }
    }

    BackupConfigScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onBackClick = onBackClick,
        snackbarHostState = snackbarHostState,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupConfigScreen(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
    onBackClick: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val settings = state.settings
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.backup_restore),
                scrollBehavior = scrollBehavior,
                navigationIcon = { TopBarNavigationButton(onClick = onBackClick) },
            )
        },
    ) { paddingValues ->
        SearchableSettingsList(
            modifier = Modifier.fillMaxSize(),
            contentPadding = adaptiveContentPadding(
                top = paddingValues.calculateTopPadding(),
                bottom = 120.dp,
            ),
        ) {
            item {
                SplicedColumnGroup(title = stringResource(R.string.web_dav_set)) {
                    SearchableSetting("backup.web_dav_url") {
                        InputSettingItem(
                            title = stringResource(R.string.web_dav_url),
                            description = stringResource(R.string.web_dav_url_s),
                            value = settings.webDavUrl,
                            defaultValue = "",
                            onConfirm = { onIntent(BackupConfigIntent.SetWebDavUrl(it)) },
                        )
                    }
                    SearchableSetting("backup.web_dav_account") {
                        ClickableSettingItem(
                            title = stringResource(R.string.web_dav_account),
                            description = stringResource(R.string.web_dav_account_d),
                            onClick = { onIntent(BackupConfigIntent.OpenWebDavAuth) },
                        )
                    }
                    SearchableSetting("backup.sub_dir") {
                        InputSettingItem(
                            title = stringResource(R.string.sub_dir),
                            value = settings.webDavDir,
                            defaultValue = "legado",
                            onConfirm = { onIntent(BackupConfigIntent.SetWebDavDir(it)) },
                        )
                    }
                    SearchableSetting("backup.webdav_device_name") {
                        InputSettingItem(
                            title = stringResource(R.string.webdav_device_name),
                            value = settings.webDavDeviceName,
                            defaultValue = "",
                            onConfirm = { onIntent(BackupConfigIntent.SetWebDavDeviceName(it)) },
                        )
                    }
                    SearchableSetting("backup.test_sync_t") {
                        ClickableSettingItem(
                            title = stringResource(R.string.test_sync_t),
                            description = stringResource(R.string.test_sync_d),
                            onClick = { onIntent(BackupConfigIntent.TestWebDav) },
                        )
                    }
                    SearchableSetting("backup.sync_book_progress_t") {
                        SwitchSettingItem(
                            title = stringResource(R.string.sync_book_progress_t),
                            description = stringResource(R.string.sync_book_progress_s),
                            checked = settings.syncBookProgress,
                            onCheckedChange = { onIntent(BackupConfigIntent.SetSyncBookProgress(it)) },
                        )
                    }
                    if (settings.syncBookProgress) {
                        SearchableSetting("backup.sync_book_progress_plus_t") {
                            SwitchSettingItem(
                                title = stringResource(R.string.sync_book_progress_plus_t),
                                description = stringResource(R.string.sync_book_progress_plus_s),
                                checked = settings.syncBookProgressPlus,
                                onCheckedChange = {
                                    onIntent(BackupConfigIntent.SetSyncBookProgressPlus(it))
                                },
                            )
                        }
                    }
                    SearchableSetting("backup.auto_check_new_backup_t") {
                        SwitchSettingItem(
                            title = stringResource(R.string.auto_check_new_backup_t),
                            description = stringResource(R.string.auto_check_new_backup_s),
                            checked = settings.autoCheckNewBackup,
                            onCheckedChange = {
                                onIntent(BackupConfigIntent.SetAutoCheckNewBackup(it))
                            },
                        )
                    }
                    SearchableSetting("backup.backup_sync_mode") {
                        DropdownListSettingItem(
                            title = stringResource(R.string.backup_sync_mode),
                            description = stringResource(R.string.backup_sync_mode_summary),
                            selectedValue = settings.backupSyncMode,
                            displayEntries = stringArrayResource(R.array.backup_sync_mode),
                            entryValues = stringArrayResource(R.array.backup_sync_mode_value),
                            onValueChange = { onIntent(BackupConfigIntent.SetBackupSyncMode(it)) },
                        )
                    }
                }
                SplicedColumnGroup(title = stringResource(R.string.backup_restore)) {
                    SearchableSetting("backup.backup_path") {
                        ClickableSettingItem(
                            title = stringResource(R.string.backup_path),
                            description = settings.backupPath ?: stringResource(R.string.select_backup_path),
                            onClick = {
                                onIntent(BackupConfigIntent.OpenSheet(BackupConfigSheet.ChooseBackupPath))
                            },
                        )
                    }
                    SearchableSetting("backup.backup") {
                        ClickableSettingItem(
                            title = stringResource(R.string.backup),
                            description = stringResource(R.string.backup_summary),
                            onClick = {
                                onIntent(BackupConfigIntent.OpenSheet(BackupConfigSheet.BackupOptions))
                            },
                        )
                    }
                    SearchableSetting("backup.restore") {
                        ClickableSettingItem(
                            title = stringResource(R.string.restore),
                            description = stringResource(R.string.restore_summary),
                            onClick = {
                                onIntent(BackupConfigIntent.OpenSheet(BackupConfigSheet.RestoreOptions))
                            },
                        )
                    }
                    SearchableSetting("backup.restore_ignore") {
                        ClickableSettingItem(
                            title = stringResource(R.string.restore_ignore),
                            description = stringResource(R.string.restore_ignore_summary),
                            onClick = { onIntent(BackupConfigIntent.OpenIgnoreDialog) },
                        )
                    }
                    SearchableSetting("backup.backup_ignore") {
                        ClickableSettingItem(
                            title = stringResource(R.string.backup_ignore),
                            description = stringResource(R.string.backup_ignore_summary),
                            onClick = { onIntent(BackupConfigIntent.OpenBackupIgnoreDialog) },
                        )
                    }
                    SearchableSetting("backup.menu_import_old_version") {
                        ClickableSettingItem(
                            title = stringResource(R.string.menu_import_old_version),
                            description = stringResource(R.string.import_old_summary),
                            onClick = { onIntent(BackupConfigIntent.RequestImportOldData) },
                        )
                    }
                    SearchableSetting("backup.only_latest_backup_t") {
                        SwitchSettingItem(
                            title = stringResource(R.string.only_latest_backup_t),
                            description = stringResource(R.string.only_latest_backup_s),
                            checked = settings.onlyLatestBackup,
                            onCheckedChange = { onIntent(BackupConfigIntent.SetOnlyLatestBackup(it)) },
                        )
                    }
                }
            }
        }
    }

    BackupConfigSheets(state, onIntent)
    BackupConfigDialogs(state, onIntent)
    RestorePreviewDialog(state, onIntent)
    RestoreResultDialog(state, onIntent)
    BackupResultDialog(state, onIntent)
}

@Composable
private fun BackupConfigSheets(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    FilePickerSheet(
        show = state.activeSheet == BackupConfigSheet.ChooseBackupPath,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onSelectSysDir = { onIntent(BackupConfigIntent.SelectBackupDirectory) },
    )
    FilePickerSheet(
        show = state.activeSheet == BackupConfigSheet.ChooseBackupAndRun,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onSelectSysDir = { onIntent(BackupConfigIntent.SelectBackupAndRunDirectory) },
    )
    BackupOptionSheet(
        show = state.activeSheet == BackupConfigSheet.BackupOptions,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onBackupToLocal = { onIntent(BackupConfigIntent.RequestBackup("local")) },
        onBackupToNetwork = { onIntent(BackupConfigIntent.RequestBackup("webdav")) },
        onBackupToLocalAndNetwork = { onIntent(BackupConfigIntent.RequestBackup("both")) },
    )
    RestoreOptionSheet(
        show = state.activeSheet == BackupConfigSheet.RestoreOptions,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        onRestoreFromLocal = { onIntent(BackupConfigIntent.RequestLocalRestore) },
        onRestoreFromNetwork = { onIntent(BackupConfigIntent.RequestNetworkRestore) },
    )
    AppModalBottomSheet(
        show = state.activeSheet == BackupConfigSheet.RestoreFiles && state.backupNames.isNotEmpty(),
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        title = stringResource(R.string.select_restore_file),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.backupNames, key = { it }) { name ->
                SelectionItemCard(
                    title = name,
                    containerColor = LegadoTheme.colorScheme.surface,
                    onToggleSelection = { onIntent(BackupConfigIntent.RestoreNetwork(name)) },
                )
            }
        }
    }
    IgnoreItemsSheet(
        show = state.activeSheet == BackupConfigSheet.IgnoreRestoreItems,
        title = stringResource(R.string.restore_ignore),
        ignoreItems = state.ignoreItems,
        dbIgnoreItems = state.dbIgnoreItems,
        onToggleIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleIgnoreItem(
                    key,
                    value
                )
            )
        },
        onToggleDbIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleDbIgnoreItem(
                    key,
                    value
                )
            )
        },
        onConfirm = { onIntent(BackupConfigIntent.SaveIgnoreItems) },
        onDismissRequest = { onIntent(BackupConfigIntent.SaveIgnoreItems) },
    )
    IgnoreItemsSheet(
        show = state.activeSheet == BackupConfigSheet.IgnoreBackupItems,
        title = stringResource(R.string.backup_ignore),
        ignoreItems = state.backupIgnoreItems,
        dbIgnoreItems = state.backupDbIgnoreItems,
        onToggleIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleBackupIgnoreItem(
                    key,
                    value
                )
            )
        },
        onToggleDbIgnoreItem = { key, value ->
            onIntent(
                BackupConfigIntent.ToggleBackupDbIgnoreItem(
                    key,
                    value
                )
            )
        },
        onConfirm = { onIntent(BackupConfigIntent.SaveBackupIgnoreItems) },
        onDismissRequest = { onIntent(BackupConfigIntent.SaveBackupIgnoreItems) },
    )
}

@Composable
private fun IgnoreItemsSheet(
    show: Boolean,
    title: String,
    ignoreItems: ImmutableList<BackupIgnoreItem>,
    dbIgnoreItems: ImmutableList<BackupIgnoreItem>,
    onToggleIgnoreItem: (String, Boolean) -> Unit,
    onToggleDbIgnoreItem: (String, Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = title,
        endAction = {
            MediumTonalButton(
                onClick = onConfirm,
                icon = Icons.Default.Save,
                contentDescription = stringResource(R.string.save),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CardTabRow(
                tabTitles = listOf(
                    stringResource(R.string.config_ignore),
                    stringResource(R.string.database_ignore),
                ),
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
            )
            when (selectedTab) {
                0 -> {
                    ignoreItems.forEach { item: BackupIgnoreItem ->
                        CheckboxItem(
                            title = item.title,
                            checked = item.checked,
                            onCheckedChange = { onToggleIgnoreItem(item.key, it) },
                        )
                    }
                }

                1 -> {
                    dbIgnoreItems.forEach { item: BackupIgnoreItem ->
                        CheckboxItem(
                            title = item.title,
                            checked = item.checked,
                            onCheckedChange = { onToggleDbIgnoreItem(item.key, it) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RestorePreviewDialog(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    val previewState = state.restorePreview ?: return
    val preview = previewState.preview
    val selectedCount = previewState.selectedCategories.size
    val totalCount = preview.categories.size
    AppAlertDialog(
        show = true,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissRestorePreview) },
        title = stringResource(R.string.restore_preview),
        text = buildString {
            append(stringResource(R.string.restore_preview_summary, totalCount, preview.categories.values.sum()))
            append("\n")
            append(stringResource(R.string.restore_preview_selected, selectedCount, totalCount))
            if (preview.legacyFormat) {
                append("\n")
                append(stringResource(R.string.restore_preview_legacy))
            }
        },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(
                        when (previewState.mode) {
                            io.legado.app.domain.model.RestoreMode.USE_BACKUP -> R.string.restore_mode_use_backup
                            io.legado.app.domain.model.RestoreMode.KEEP_APPLICATION -> R.string.restore_mode_keep_application
                            io.legado.app.domain.model.RestoreMode.CLEAR_THEN_RESTORE -> R.string.restore_mode_clear_then_restore
                        }
                    ),
                    color = LegadoTheme.colorScheme.primary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediumTonalButton(
                        text = stringResource(R.string.restore_preview_select_all),
                        onClick = { onIntent(BackupConfigIntent.SelectAllRestoreCategories) },
                        modifier = Modifier.weight(1f),
                    )
                    MediumTonalButton(
                        text = stringResource(R.string.restore_preview_clear_all),
                        onClick = { onIntent(BackupConfigIntent.ClearRestoreCategories) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediumTonalButton(
                        text = stringResource(R.string.restore_mode_use_backup),
                        onClick = {
                            onIntent(BackupConfigIntent.SetRestoreMode(io.legado.app.domain.model.RestoreMode.USE_BACKUP))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    MediumTonalButton(
                        text = stringResource(R.string.restore_mode_keep_application),
                        onClick = {
                            onIntent(BackupConfigIntent.SetRestoreMode(io.legado.app.domain.model.RestoreMode.KEEP_APPLICATION))
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                MediumTonalButton(
                    text = stringResource(R.string.restore_mode_clear_then_restore),
                    onClick = {
                        onIntent(BackupConfigIntent.SetRestoreMode(io.legado.app.domain.model.RestoreMode.CLEAR_THEN_RESTORE))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                preview.categories.toSortedMap().forEach { (categoryId, count) ->
                    CheckboxItem(
                        title = restorePreviewCategoryTitle(categoryId, count),
                        checked = categoryId in previewState.selectedCategories,
                        onCheckedChange = { selected ->
                            onIntent(BackupConfigIntent.ToggleRestoreCategory(categoryId, selected))
                        },
                    )
                }
            }
        },
        confirmText = stringResource(R.string.restore),
        confirmEnabled = selectedCount > 0,
        onConfirm = { onIntent(BackupConfigIntent.ConfirmRestorePreview) },
        dismissText = stringResource(R.string.close),
        onDismiss = { onIntent(BackupConfigIntent.DismissRestorePreview) },
    )
}

@Composable
private fun restorePreviewCategoryTitle(categoryId: String, count: Int): String =
    stringResource(R.string.restore_preview_category, restoreCategoryName(categoryId), count)

@Composable
private fun RestoreResultDialog(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    val result = state.restoreResult ?: return
    var expandedIds by remember(result) { mutableStateOf(result.categories.map { it.categoryId }.toSet()) }
    AppAlertDialog(
        show = true,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissRestoreResult) },
        title = stringResource(R.string.restore_result),
        text = if (result.success) {
            stringResource(R.string.restore_result_summary, result.categories.size)
        } else {
            stringResource(R.string.restore_result_failed_summary, result.message.orEmpty())
        },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!result.success) {
                    Text(
                        text = stringResource(R.string.restore_result_failed),
                        color = LegadoTheme.colorScheme.error,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediumTonalButton(
                        text = stringResource(R.string.restore_result_expand_all),
                        onClick = { expandedIds = result.categories.map { it.categoryId }.toSet() },
                        modifier = Modifier.weight(1f),
                    )
                    MediumTonalButton(
                        text = stringResource(R.string.restore_result_collapse_all),
                        onClick = { expandedIds = emptySet() },
                        modifier = Modifier.weight(1f),
                    )
                }
                result.categories.forEach { item ->
                    val title = restoreCategoryName(item.categoryId)
                    val statusText = when (item.status) {
                        RestoreCategoryStatus.RESTORED -> stringResource(R.string.restore_result_restored)
                        RestoreCategoryStatus.UNCHANGED -> stringResource(R.string.restore_result_unchanged)
                        RestoreCategoryStatus.EMPTY -> stringResource(R.string.restore_result_empty)
                        RestoreCategoryStatus.NOT_SELECTED -> stringResource(R.string.restore_result_not_selected)
                        RestoreCategoryStatus.IGNORED -> stringResource(R.string.restore_result_ignored)
                        RestoreCategoryStatus.FAILED -> stringResource(R.string.restore_result_failed)
                    }
                    val statusColor = if (item.status == RestoreCategoryStatus.FAILED) {
                        LegadoTheme.colorScheme.error
                    } else {
                        LegadoTheme.colorScheme.onSurface
                    }
                    val expanded = item.categoryId in expandedIds
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                expandedIds = expandedIds.toMutableSet().apply {
                                    if (expanded) remove(item.categoryId) else add(item.categoryId)
                                }
                            }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.restore_result_category_title, title, statusText),
                            color = statusColor,
                        )
                        if (expanded) {
                            Text(
                                text = stringResource(
                                    R.string.restore_result_category_detail,
                                    item.backupCount,
                                    item.beforeCount,
                                    item.afterCount,
                                ),
                                color = LegadoTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmText = stringResource(R.string.close),
        onConfirm = { onIntent(BackupConfigIntent.DismissRestoreResult) },
        dismissText = stringResource(R.string.close),
        onDismiss = { onIntent(BackupConfigIntent.DismissRestoreResult) },
    )
}

@Composable
private fun BackupResultDialog(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    val result = state.backupResult ?: return
    var expandedIds by remember(result) { mutableStateOf(result.categories.map { it.categoryId }.toSet()) }
    AppAlertDialog(
        show = true,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissBackupResult) },
        title = stringResource(R.string.backup_result),
        text = when {
            !result.success -> stringResource(R.string.backup_result_failed, result.message.orEmpty())
            result.webDavFailureKind != null -> stringResource(
                R.string.backup_result_webdav_failed,
                result.categories.size,
            )
            else -> stringResource(R.string.backup_result_summary, result.categories.size)
        },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediumTonalButton(
                        text = stringResource(R.string.restore_result_expand_all),
                        onClick = { expandedIds = result.categories.map { it.categoryId }.toSet() },
                        modifier = Modifier.weight(1f),
                    )
                    MediumTonalButton(
                        text = stringResource(R.string.restore_result_collapse_all),
                        onClick = { expandedIds = emptySet() },
                        modifier = Modifier.weight(1f),
                    )
                }
                result.categories.forEach { item ->
                    val title = restoreCategoryName(item.categoryId)
                    val expanded = item.categoryId in expandedIds
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                expandedIds = expandedIds.toMutableSet().apply {
                                    if (expanded) remove(item.categoryId) else add(item.categoryId)
                                }
                            }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(text = stringResource(R.string.backup_result_category, title))
                        if (expanded) {
                            Text(
                                text = stringResource(R.string.backup_result_count, item.itemCount),
                                color = LegadoTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmText = stringResource(R.string.close),
        onConfirm = { onIntent(BackupConfigIntent.DismissBackupResult) },
        dismissText = stringResource(R.string.close),
        onDismiss = { onIntent(BackupConfigIntent.DismissBackupResult) },
    )
}

@Composable
private fun restoreCategoryName(categoryId: String): String = when (categoryId) {
    "bookshelf" -> stringResource(R.string.bookshelf)
    "bookmark" -> stringResource(R.string.bookmark)
    "bookSource" -> stringResource(R.string.book_source)
    "rssSource" -> stringResource(R.string.rss_source)
    "readRecord" -> stringResource(R.string.read_record)
    "themeConfig" -> stringResource(R.string.theme)
    "backgroundResources" -> stringResource(R.string.restore_background_resources)
    "configResources" -> stringResource(R.string.restore_config_resources)
    else -> categoryId
}

@Composable
private fun BackupConfigDialogs(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    val dialog = state.activeDialog
    val auth = dialog as? BackupConfigDialog.WebDavAuth
    AppAlertDialog(
        show = auth != null,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissDialog) },
        title = stringResource(R.string.web_dav_account),
        content = {
            auth?.let {
                Column {
                    AppTextField(
                        value = it.account,
                        onValueChange = { value ->
                            onIntent(BackupConfigIntent.EditWebDavAccount(value))
                        },
                        backgroundColor = LegadoTheme.colorScheme.surface,
                        label = stringResource(R.string.web_dav_account),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    AppTextField(
                        value = it.password,
                        onValueChange = { value ->
                            onIntent(BackupConfigIntent.EditWebDavPassword(value))
                        },
                        backgroundColor = LegadoTheme.colorScheme.surface,
                        label = stringResource(R.string.web_dav_pw),
                        visualTransformation = if (it.passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = {
                                onIntent(BackupConfigIntent.TogglePasswordVisibility)
                            }) {
                                Icon(
                                    imageVector = if (it.passwordVisible) {
                                        Icons.Filled.Visibility
                                    } else {
                                        Icons.Filled.VisibilityOff
                                    },
                                    contentDescription = stringResource(
                                        if (it.passwordVisible) R.string.hide_password
                                        else R.string.show_password
                                    ),
                                )
                            }
                        },
                    )
                }
            }
        },
        confirmText = stringResource(R.string.ok),
        onConfirm = { onIntent(BackupConfigIntent.SaveWebDavAuth) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )

    val fallback = dialog as? BackupConfigDialog.ConfirmLocalRestoreFallback
    ConfirmDialog(
        show = fallback != null,
        title = stringResource(R.string.restore),
        text = fallback?.let {
            stringResource(
                R.string.webdav_restore_fallback_message,
                stringResource(it.reasonRes),
            )
        }.orEmpty(),
        onConfirm = { onIntent(BackupConfigIntent.ConfirmLocalRestoreFallback) },
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )

    val clearRestore = dialog as? BackupConfigDialog.ConfirmClearRestore
    ConfirmDialog(
        show = clearRestore != null,
        title = stringResource(R.string.restore_mode_clear_then_restore),
        text = stringResource(R.string.restore_clear_confirm),
        onConfirm = { onIntent(BackupConfigIntent.ConfirmClearRestore) },
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )

    val loading = dialog as? BackupConfigDialog.Loading
    AppAlertDialog(
        show = loading != null,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissDialog) },
        title = loading?.let { stringResource(it.titleRes) }.orEmpty(),
    )
}

@Composable
fun ConfirmDialog(
    show: Boolean,
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppAlertDialog(
        show = show,
        onDismissRequest = onDismiss,
        title = title,
        text = text,
        confirmText = stringResource(R.string.ok),
        onConfirm = onConfirm,
        dismissText = stringResource(R.string.cancel),
        onDismiss = onDismiss,
    )
}
