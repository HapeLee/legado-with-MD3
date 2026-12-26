package io.legado.app.ui.config.backupConfig

import io.legado.app.feature.settings.search.SearchableSetting
import io.legado.app.feature.settings.search.SearchableSettingsList
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.domain.model.BackupRestoreStage
import io.legado.app.domain.model.settings.parseWebDavBackupLimitInput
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
import io.legado.app.ui.widget.components.lazylist.FastScrollLazyColumn
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.modalBottomSheet.SheetAction
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.DropdownListSettingItem
import io.legado.app.ui.widget.components.settingItem.InputSettingItem
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.tabRow.CardTabRow
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarScrollBehavior
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.takePersistablePermissionSafely
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupConfigRouteScreen(
    onBackClick: () -> Unit,
    viewModel: BackupConfigViewModel = koinViewModel(),
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val backupRestoreListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    // 与列表滚动位置同级提升，避免进入清单/预览/结果页返回后顶栏重置为展开大标题与已滚动列表重叠。
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()

    BackupRestoreWorkflowHost(
        viewModel = viewModel,
        onShowMessage = { message, severity ->
            snackbarHostState.showSnackbar(
                BackupConfigSnackbarVisuals(
                    message = message,
                    severity = severity,
                )
            )
        },
    ) { state, onIntent ->
        BackupConfigScreen(
            state = state,
            listState = backupRestoreListState,
            scrollBehavior = scrollBehavior,
            onIntent = onIntent,
            onBackClick = onBackClick,
            snackbarHostState = snackbarHostState,
        )
    }
}

/**
 * 备份与恢复的统一宿主流程。
 *
 * 供备份配置页和首页 WebDAV 组件共用，确保目录选择、权限申请、进度反馈、
 * 备份清单、恢复预览与恢复结果在所有入口保持完全一致。
 */
@Composable
fun BackupRestoreWorkflowHost(
    viewModel: BackupConfigViewModel,
    onShowMessage: suspend (message: String, severity: BackupConfigMessageSeverity) -> Unit,
    content: @Composable (state: BackupConfigUiState, onIntent: (BackupConfigIntent) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val state = viewModel.uiState.collectAsStateWithLifecycle().value
    val currentOnShowMessage by rememberUpdatedState(onShowMessage)
    val selectBackupPathLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri ?: run {
            viewModel.onIntent(BackupConfigIntent.BackupDirectorySelectionCancelled)
            return@rememberLauncherForActivityResult
        }
        uri.takePersistablePermissionSafely(context)
        val path = if (uri.isContentScheme()) uri.toString() else uri.path.orEmpty()
        viewModel.onIntent(BackupConfigIntent.BackupDirectorySelected(path, runBackup = false))
    }
    val backupAndSelectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri ?: run {
            viewModel.onIntent(BackupConfigIntent.BackupDirectorySelectionCancelled)
            return@rememberLauncherForActivityResult
        }
        uri.takePersistablePermissionSafely(context)
        val path = if (uri.isContentScheme()) uri.toString() else uri.path.orEmpty()
        viewModel.onIntent(BackupConfigIntent.BackupDirectorySelected(path, runBackup = true))
    }
    val restoreFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            viewModel.onIntent(BackupConfigIntent.RestoreFileSelectionCancelled)
        } else {
            viewModel.onIntent(BackupConfigIntent.RestoreLocal(uri.toString()))
        }
    }
    val importOldLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        uri.takePersistablePermissionSafely(context)
        viewModel.onIntent(BackupConfigIntent.ImportOldData(uri.toString()))
    }

    // Host Effect 生命周期：effects 是选择文件、权限、提示等一次性宿主动作。
    // 当前宿主进入组合时开始收集，离开组合后协程取消。
    LaunchedEffect(viewModel) {
        var messageJob: Job? = null
        fun showTransientMessage(message: String, severity: BackupConfigMessageSeverity) {
            messageJob?.cancel()
            messageJob = launch { currentOnShowMessage(message, severity) }
        }
        viewModel.effects.collect { effect ->
            when (effect) {
                BackupConfigEffect.LaunchBackupDirectoryPicker -> selectBackupPathLauncher.launch(null)
                BackupConfigEffect.LaunchBackupAndRunDirectoryPicker ->
                    backupAndSelectLauncher.launch(null)
                BackupConfigEffect.BackupDirectorySelectionCancelled ->
                    showTransientMessage(
                        resources.getString(R.string.backup_directory_not_selected),
                        BackupConfigMessageSeverity.INFO,
                    )
                BackupConfigEffect.RestoreFileSelectionCancelled ->
                    showTransientMessage(
                        resources.getString(R.string.restore_file_not_selected),
                        BackupConfigMessageSeverity.INFO,
                    )
                BackupConfigEffect.LaunchRestoreFilePicker ->
                    restoreFileLauncher.launch(arrayOf("application/zip"))
                BackupConfigEffect.LaunchImportOldDataPicker -> importOldLauncher.launch(null)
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
                    val message = resources.getString(effect.messageRes)
                    showTransientMessage(message, effect.severity)
                }
            }
        }
    }

    val onIntent = viewModel::onIntent
    when {
        state.showBackupManifest && state.backupResult != null -> BackupManifestScreen(
            result = state.backupResult,
            onBackClick = { onIntent(BackupConfigIntent.CloseBackupManifest) },
        )
        state.showRestoreDetails && state.restoreResult != null -> RestoreResultScreen(
            result = state.restoreResult,
            source = state.restoreSource,
            onBackClick = { onIntent(BackupConfigIntent.CloseRestoreDetails) },
        )
        state.showRestorePreview && state.restorePreview != null -> RestorePreviewScreen(
            state = state.restorePreview,
            onIntent = onIntent,
        )
        else -> content(state, onIntent)
    }
    // 选择页、结果弹窗和确认/加载弹窗属于宿主层，页面切换时也必须继续显示。
    BackupConfigSheets(state, onIntent)
    BackupConfigDialogs(state, onIntent)
    BackupResultDialog(state, onIntent)
    RestoreResultDialog(state, onIntent)
}

private data class BackupConfigSnackbarVisuals(
    override val message: String,
    val severity: BackupConfigMessageSeverity,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Short,
) : SnackbarVisuals

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupConfigScreen(
    state: BackupConfigUiState,
    listState: LazyListState,
    scrollBehavior: GlassTopAppBarScrollBehavior,
    onIntent: (BackupConfigIntent) -> Unit,
    onBackClick: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val settings = state.settings
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { snackbarData ->
                val severity = (snackbarData.visuals as? BackupConfigSnackbarVisuals)?.severity
                    ?: BackupConfigMessageSeverity.INFO
                val colors = when (severity) {
                    BackupConfigMessageSeverity.INFO ->
                        LegadoTheme.colorScheme.inverseSurface to LegadoTheme.colorScheme.inverseOnSurface
                    BackupConfigMessageSeverity.SUCCESS ->
                        LegadoTheme.colorScheme.tertiaryContainer to LegadoTheme.colorScheme.onTertiaryContainer
                    BackupConfigMessageSeverity.ERROR ->
                        LegadoTheme.colorScheme.errorContainer to LegadoTheme.colorScheme.onErrorContainer
                }
                Snackbar(
                    snackbarData = snackbarData,
                    containerColor = colors.first,
                    contentColor = colors.second,
                )
            }
        },
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.backup_restore),
                scrollBehavior = scrollBehavior,
                navigationIcon = { TopBarNavigationButton(onClick = onBackClick) },
            )
        },
    ) { paddingValues ->
        SearchableSettingsList(
            modifier = Modifier.fillMaxSize().imePadding(),
            state = listState,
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
                    SearchableSetting("backup.webdav_backup_limit") {
                        val currentLimit = settings.webDavBackupLimit.coerceAtLeast(0)
                        val unlimitedLabel = stringResource(R.string.webdav_backup_limit_unlimited)
                        InputSettingItem(
                            title = stringResource(R.string.webdav_backup_limit),
                            description = stringResource(R.string.webdav_backup_limit_summary),
                            value = if (currentLimit > 0) currentLimit.toString() else "",
                            defaultValue = "",
                            displayValue = if (currentLimit > 0) currentLimit.toString() else unlimitedLabel,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            inputTransformation = InputTransformation {
                                val input = asCharSequence().trim()
                                if (input.isNotEmpty() && (input.any { !it.isDigit() } ||
                                        input.toString().toIntOrNull() == null)
                                ) {
                                    revertAllChanges()
                                }
                            },
                            onConfirm = { input ->
                                onIntent(
                                    BackupConfigIntent.SetWebDavBackupLimit(
                                        parseWebDavBackupLimitInput(input)
                                    )
                                )
                            },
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
        onRestoreFromLocal = {
            onIntent(BackupConfigIntent.RequestLocalRestore())
        },
        onRestoreFromNetwork = {
            onIntent(BackupConfigIntent.RequestNetworkRestore())
        },
    )
    AppModalBottomSheet(
        show = state.activeSheet == BackupConfigSheet.RestoreFiles,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissSheet) },
        title = stringResource(R.string.select_restore_file),
    ) {
        if (state.backupNames.isEmpty()) {
            AppText(
                text = stringResource(R.string.webdav_no_backup_file),
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
            )
        } else {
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
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = title,
        endSheetAction = SheetAction(
            onClick = onConfirm,
            icon = Icons.Default.Save,
            contentDescription = stringResource(R.string.save),
        ),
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
// AppTextField 兼容 Miuix 和 COUI，当前仍通过 VisualTransformation 统一处理密码显示。
@Suppress("DEPRECATION")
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
    AppAlertDialog(
        show = fallback != null,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissDialog) },
        title = stringResource(R.string.restore),
        text = fallback?.let {
            stringResource(
                R.string.webdav_restore_fallback_message,
                stringResource(it.reasonRes),
            )
        }.orEmpty(),
        confirmText = stringResource(R.string.restore_from_local),
        onConfirm = { onIntent(BackupConfigIntent.ConfirmLocalRestoreFallback) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )

    val clearRestore = dialog as? BackupConfigDialog.ConfirmClearRestore
    val clearCategories = clearRestore?.selectedCategories
        .orEmpty()
        .filterNot { it in associatedResourceCategoryIds }
        .sorted()
    var clearCategoriesExpanded by rememberSaveable(clearCategories) {
        mutableStateOf(false)
    }
    AppAlertDialog(
        show = clearRestore != null,
        contentMaxHeight = adaptiveBackupDialogHeight(
            fraction = 0.45f,
            chromeReserve = 160.dp,
            minHeight = 180.dp,
        ),
        fixedContentHeight = true,
        actionTopPadding = 8.dp,
        onDismissRequest = { onIntent(BackupConfigIntent.DismissDialog) },
        title = stringResource(R.string.restore_clear_confirm_title),
        text = null,
        content = {
            val clearListState = rememberLazyListState()
            FastScrollLazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = clearListState,
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                item(key = "clear-message") {
                    AppText(
                        text = stringResource(R.string.restore_clear_confirm_message),
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                item(key = "clear-count") {
                    AppText(
                        text = stringResource(R.string.restore_clear_confirm_count, clearCategories.size),
                        color = stableRestoreErrorColor(),
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                if (clearCategoriesExpanded) {
                    items(clearCategories, key = { "clear-cat:$it" }) { category ->
                        AppText(
                            text = "• ${restoreCategoryTitle(category)}",
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                } else {
                    item(key = "collapsed-clear-scope") {
                        AppText(
                            text = stringResource(R.string.restore_clear_confirm_collapsed_hint),
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        )
                    }
                }
                item(key = "clear-toggle-button") {
                    MediumTonalButton(
                        text = stringResource(
                            if (clearCategoriesExpanded) {
                                R.string.restore_clear_confirm_collapse
                            } else {
                                R.string.restore_clear_confirm_view_all
                            }
                        ),
                        textStyle = LegadoTheme.typography.labelLarge,
                        enabled = clearCategories.isNotEmpty(),
                        onClick = { clearCategoriesExpanded = !clearCategoriesExpanded },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                    )
                }
            }
        },
        confirmText = stringResource(R.string.restore_clear_confirm_action),
        onConfirm = { onIntent(BackupConfigIntent.ConfirmClearRestore) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(BackupConfigIntent.DismissDialog) },
    )

    val loading = dialog as? BackupConfigDialog.Loading
    AppAlertDialog(
        show = loading != null,
        dismissible = loading?.cancellable == true,
        onDismissRequest = {
            if (loading?.cancellable == true) {
                onIntent(BackupConfigIntent.CancelActiveOperation)
            }
        },
        title = loading?.progress?.stage?.localizedTitle()
            ?: loading?.let { stringResource(it.titleRes) }.orEmpty(),
        text = loading?.progress?.let { progress ->
            val category = progress.category?.takeIf { it.isNotBlank() }
            if (progress.total > 0 || progress.current > 0) {
                if (category == null) {
                    stringResource(
                        R.string.backup_restore_progress_summary,
                        progress.current,
                        progress.total,
                    )
                } else if (progress.categoryTotal > 0) {
                    stringResource(
                        R.string.backup_restore_progress_category_summary,
                        restoreCategoryTitle(category),
                        progress.categoryCurrent,
                        progress.categoryTotal,
                    ) + "\n" + stringResource(
                        R.string.backup_restore_progress_summary,
                        progress.current,
                        progress.total,
                    )
                } else {
                    stringResource(
                        R.string.backup_restore_progress_summary_with_category,
                        progress.current,
                        progress.total,
                        restoreCategoryTitle(category),
                    )
                }
            } else {
                stringResource(R.string.backup_restore_progress_preparing)
            }
        } ?: stringResource(R.string.backup_restore_progress_preparing),
        content = {
            val progressValue = loading?.progress
                ?.takeIf { it.total > 0 }
                ?.let { it.current.toFloat() / it.total }
                ?.coerceIn(0f, 1f)
            AppLinearProgressIndicator(
                progress = progressValue,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        dismissText = if (loading?.cancellable == true) stringResource(R.string.cancel) else "",
        onDismiss = if (loading?.cancellable == true) {
            { onIntent(BackupConfigIntent.CancelActiveOperation) }
        } else null,
    )
}

@Composable
private fun BackupRestoreStage.localizedTitle(): String = stringResource(
    when (this) {
        BackupRestoreStage.PREPARE -> R.string.backup_stage_prepare
        BackupRestoreStage.EXPORT_DATABASE -> R.string.backup_stage_database
        BackupRestoreStage.GENERATE_MANIFEST -> R.string.backup_stage_manifest
        BackupRestoreStage.GENERATE_ZIP -> R.string.backup_stage_zip
        BackupRestoreStage.WRITE_LOCAL -> R.string.backup_stage_local
        BackupRestoreStage.UPLOAD_WEBDAV -> R.string.backup_stage_webdav
        BackupRestoreStage.READ_BACKUP -> R.string.restore_stage_read
        BackupRestoreStage.RESTORE_DATABASE -> R.string.restore_stage_database
        BackupRestoreStage.RESTORE_CONFIG -> R.string.restore_stage_config
        BackupRestoreStage.RESTORE_RESOURCES -> R.string.restore_stage_resources
        BackupRestoreStage.REFRESH_RUNTIME -> R.string.restore_stage_refresh
        BackupRestoreStage.COMPLETE -> R.string.restore_stage_complete
    }
)
