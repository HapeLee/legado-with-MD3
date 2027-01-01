package io.legado.app.ui.config.backupConfig

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import io.legado.app.domain.model.settings.BackupSettings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf

@Stable
data class BackupConfigUiState(
    val settings: BackupSettings = BackupSettings(),
    val activeSheet: BackupConfigSheet? = null,
    val activeDialog: BackupConfigDialog? = null,
    val backupNames: ImmutableList<String> = persistentListOf(),
    val ignoreItems: ImmutableList<BackupIgnoreItem> = persistentListOf(),
    val backupIgnoreItems: ImmutableList<BackupIgnoreItem> = persistentListOf(),
    val dbIgnoreItems: ImmutableList<BackupIgnoreItem> = persistentListOf(),
    val backupDbIgnoreItems: ImmutableList<BackupIgnoreItem> = persistentListOf(),
    val restorePreview: RestorePreviewState? = null,
    val showRestorePreview: Boolean = false,
    val restoreResult: RestoreOperationResult? = null,
    val restoreSource: RestoreSource? = null,
    val showRestoreDetails: Boolean = false,
    val backupResult: BackupOperationResult? = null,
    val showBackupManifest: Boolean = false,
    val pendingRestoreMode: RestoreMode = RestoreMode.USE_BACKUP,
)

@Stable
data class RestoreSource(
    val isWebDav: Boolean,
    val detail: String? = null,
)

@Stable
data class RestorePreviewState(
    val uri: String? = null,
    val networkName: String? = null,
    val mode: RestoreMode = RestoreMode.USE_BACKUP,
    val preview: RestorePreview,
    val selectedCategories: ImmutableSet<String> = persistentSetOf(),
    val categoryModes: ImmutableMap<String, RestoreMode> = persistentMapOf(),
    val batchRestoreMode: RestoreMode? = RestoreMode.KEEP_APPLICATION,
)

@Stable
data class BackupIgnoreItem(
    val key: String,
    val title: String,
    val checked: Boolean,
)

sealed interface BackupConfigSheet {
    data object ChooseBackupPath : BackupConfigSheet
    data object BackupOptions : BackupConfigSheet
    data object RestoreOptions : BackupConfigSheet
    data object RestoreFiles : BackupConfigSheet
    data object IgnoreRestoreItems : BackupConfigSheet
    data object IgnoreBackupItems : BackupConfigSheet
}

sealed interface BackupConfigDialog {
    data class WebDavAuth(
        val account: String,
        val password: String,
        val passwordVisible: Boolean = false,
    ) : BackupConfigDialog

    data class ConfirmLocalRestoreFallback(@StringRes val reasonRes: Int) : BackupConfigDialog
    data class ConfirmClearRestore(val selectedCategories: ImmutableSet<String>) : BackupConfigDialog
    data object BackupResult : BackupConfigDialog
    data object RestoreResult : BackupConfigDialog
    data class Loading(
        @StringRes val titleRes: Int,
        val progress: BackupRestoreProgress? = null,
        val operationId: String? = null,
        val trackProgress: Boolean = false,
        val cancellable: Boolean = false,
    ) : BackupConfigDialog
}

sealed interface BackupConfigIntent {
    data class SetWebDavUrl(val value: String) : BackupConfigIntent
    data class SetWebDavDir(val value: String) : BackupConfigIntent
    data class SetWebDavDeviceName(val value: String) : BackupConfigIntent
    data class SetWebDavBackupLimit(val value: Int) : BackupConfigIntent
    data class SetSyncBookProgress(val value: Boolean) : BackupConfigIntent
    data class SetSyncBookProgressPlus(val value: Boolean) : BackupConfigIntent
    data class SetAutoCheckNewBackup(val value: Boolean) : BackupConfigIntent
    data class SetOnlyLatestBackup(val value: Boolean) : BackupConfigIntent
    data class SetBackupSyncMode(val value: String) : BackupConfigIntent
    data class OpenSheet(val sheet: BackupConfigSheet) : BackupConfigIntent
    data object DismissSheet : BackupConfigIntent
    data object OpenWebDavAuth : BackupConfigIntent
    data class EditWebDavAccount(val value: String) : BackupConfigIntent
    data class EditWebDavPassword(val value: String) : BackupConfigIntent
    data object TogglePasswordVisibility : BackupConfigIntent
    data object SaveWebDavAuth : BackupConfigIntent
    data object TestWebDav : BackupConfigIntent
    data object OpenIgnoreDialog : BackupConfigIntent
    data class ToggleIgnoreItem(val key: String, val value: Boolean) : BackupConfigIntent
    data object SaveIgnoreItems : BackupConfigIntent
    data object OpenBackupIgnoreDialog : BackupConfigIntent
    data class ToggleBackupIgnoreItem(val key: String, val value: Boolean) : BackupConfigIntent
    data object SaveBackupIgnoreItems : BackupConfigIntent
    data class ToggleDbIgnoreItem(val key: String, val value: Boolean) : BackupConfigIntent
    data class ToggleBackupDbIgnoreItem(val key: String, val value: Boolean) : BackupConfigIntent
    data object DismissDialog : BackupConfigIntent
    data object CancelActiveOperation : BackupConfigIntent
    data object SelectBackupDirectory : BackupConfigIntent
    data class BackupDirectorySelected(val path: String, val runBackup: Boolean) : BackupConfigIntent
    data object BackupDirectorySelectionCancelled : BackupConfigIntent
    data object RestoreFileSelectionCancelled : BackupConfigIntent
    data class RequestBackup(val mode: String) : BackupConfigIntent
    data class PerformBackup(val path: String, val mode: String) : BackupConfigIntent
    data class RequestLocalRestore(val mode: RestoreMode = RestoreMode.USE_BACKUP) : BackupConfigIntent
    data class RestoreLocal(val uri: String) : BackupConfigIntent
    data class ToggleRestoreCategory(val categoryId: String, val selected: Boolean) : BackupConfigIntent
    data class SetRestoreMode(val mode: RestoreMode) : BackupConfigIntent
    data class SetAllRestoreCategoryModes(val mode: RestoreMode) : BackupConfigIntent
    data class SetRestoreCategoryMode(val categoryId: String, val mode: RestoreMode) : BackupConfigIntent
    data object SelectAllRestoreCategories : BackupConfigIntent
    data object ClearRestoreCategories : BackupConfigIntent
    data object CloseRestorePreview : BackupConfigIntent
    data object OpenRestoreDetails : BackupConfigIntent
    data object CloseRestoreDetails : BackupConfigIntent
    data object DismissRestoreResult : BackupConfigIntent
    data object OpenBackupManifest : BackupConfigIntent
    data object CloseBackupManifest : BackupConfigIntent
    data object DismissBackupResult : BackupConfigIntent
    data object ConfirmRestorePreview : BackupConfigIntent
    data object RequestClearRestore : BackupConfigIntent
    data object ConfirmClearRestore : BackupConfigIntent
    data class RequestNetworkRestore(val mode: RestoreMode = RestoreMode.USE_BACKUP) : BackupConfigIntent
    data class RestoreNetwork(val name: String) : BackupConfigIntent
    data object ConfirmLocalRestoreFallback : BackupConfigIntent
    data object RequestImportOldData : BackupConfigIntent
    data class ImportOldData(val uri: String) : BackupConfigIntent
}

enum class BackupConfigMessageSeverity {
    INFO,
    SUCCESS,
    ERROR,
}

/**
 * Host 框架动作和短暂消息。
 *
 * 这些 Effect 只在当前 Backup/Restore 路由组合期间被消费；文件选择、权限请求和提示消息
 * 都不是持久结果。恢复/备份完成、清空确认等一致性结果必须保存在 UiState，不能依赖 Effect 重放。
 */
sealed interface BackupConfigEffect {
    data object LaunchBackupDirectoryPicker : BackupConfigEffect
    data object LaunchBackupAndRunDirectoryPicker : BackupConfigEffect
    data object BackupDirectorySelectionCancelled : BackupConfigEffect
    data object RestoreFileSelectionCancelled : BackupConfigEffect
    data object LaunchRestoreFilePicker : BackupConfigEffect
    data object LaunchImportOldDataPicker : BackupConfigEffect
    data class RequestStoragePermission(val path: String, val mode: String) : BackupConfigEffect
    data class ShowMessage(
        @StringRes val messageRes: Int,
        val severity: BackupConfigMessageSeverity = BackupConfigMessageSeverity.INFO,
    ) : BackupConfigEffect
}
