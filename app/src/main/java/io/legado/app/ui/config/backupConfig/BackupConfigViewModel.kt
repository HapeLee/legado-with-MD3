package io.legado.app.ui.config.backupConfig

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.usecase.BackupRestoreUseCase
import io.legado.app.domain.usecase.WebDavBackupUseCase
import io.legado.app.utils.isContentScheme
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BackupConfigViewModel(
    private val settingsGateway: BackupSettingsGateway,
    private val webDavBackupUseCase: WebDavBackupUseCase,
    private val backupRestoreUseCase: BackupRestoreUseCase,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        BackupConfigUiState(
            settings = settingsGateway.currentSettings,
            ignoreItems = loadIgnoreItems(),
            backupIgnoreItems = loadBackupIgnoreItems(),
            dbIgnoreItems = loadDbIgnoreItems(),
            backupDbIgnoreItems = loadBackupDbIgnoreItems(),
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<BackupConfigEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    init {
        viewModelScope.launch {
            settingsGateway.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
    }

    fun onIntent(intent: BackupConfigIntent) {
        when (intent) {
            is BackupConfigIntent.SetWebDavUrl -> update { it.copy(webDavUrl = intent.value) }
            is BackupConfigIntent.SetWebDavDir -> update { it.copy(webDavDir = intent.value) }
            is BackupConfigIntent.SetWebDavDeviceName ->
                update { it.copy(webDavDeviceName = intent.value) }
            is BackupConfigIntent.SetSyncBookProgress -> setSyncBookProgress(intent.value)
            is BackupConfigIntent.SetSyncBookProgressPlus ->
                update { it.copy(syncBookProgressPlus = intent.value) }
            is BackupConfigIntent.SetAutoCheckNewBackup ->
                update { it.copy(autoCheckNewBackup = intent.value) }
            is BackupConfigIntent.SetOnlyLatestBackup ->
                update { it.copy(onlyLatestBackup = intent.value) }
            is BackupConfigIntent.SetBackupSyncMode ->
                update { it.copy(backupSyncMode = intent.value) }
            is BackupConfigIntent.OpenSheet -> _uiState.update { it.copy(activeSheet = intent.sheet) }
            BackupConfigIntent.DismissSheet -> _uiState.update { it.copy(activeSheet = null) }
            BackupConfigIntent.OpenWebDavAuth -> openWebDavAuth()
            is BackupConfigIntent.EditWebDavAccount -> updateAuth { it.copy(account = intent.value) }
            is BackupConfigIntent.EditWebDavPassword -> updateAuth { it.copy(password = intent.value) }
            BackupConfigIntent.TogglePasswordVisibility ->
                updateAuth { it.copy(passwordVisible = !it.passwordVisible) }
            BackupConfigIntent.SaveWebDavAuth -> saveWebDavAuth()
            BackupConfigIntent.TestWebDav -> testWebDav()
            BackupConfigIntent.OpenIgnoreDialog ->
                _uiState.update { it.copy(activeSheet = BackupConfigSheet.IgnoreRestoreItems) }
            is BackupConfigIntent.ToggleIgnoreItem -> toggleIgnoreItem(intent.key, intent.value)
            BackupConfigIntent.SaveIgnoreItems -> saveIgnoreItems()
            BackupConfigIntent.OpenBackupIgnoreDialog ->
                _uiState.update { it.copy(activeSheet = BackupConfigSheet.IgnoreBackupItems) }

            is BackupConfigIntent.ToggleBackupIgnoreItem -> toggleBackupIgnoreItem(
                intent.key,
                intent.value
            )

            BackupConfigIntent.SaveBackupIgnoreItems -> saveBackupIgnoreItems()
            is BackupConfigIntent.ToggleDbIgnoreItem -> toggleDbIgnoreItem(intent.key, intent.value)
            BackupConfigIntent.SaveDbIgnoreItems -> saveDbIgnoreItems()
            is BackupConfigIntent.ToggleBackupDbIgnoreItem -> toggleBackupDbIgnoreItem(
                intent.key,
                intent.value
            )

            BackupConfigIntent.SaveBackupDbIgnoreItems -> saveBackupDbIgnoreItems()
            BackupConfigIntent.DismissDialog -> _uiState.update { it.copy(activeDialog = null) }
            BackupConfigIntent.SelectBackupDirectory -> launchDirectoryPicker(runBackup = false)
            BackupConfigIntent.SelectBackupAndRunDirectory -> launchDirectoryPicker(runBackup = true)
            is BackupConfigIntent.BackupDirectorySelected -> saveBackupPath(intent.path, intent.runBackup)
            is BackupConfigIntent.RequestBackup -> requestBackup(intent.mode)
            is BackupConfigIntent.PerformBackup -> performBackup(intent.path, intent.mode)
            BackupConfigIntent.RequestLocalRestore -> requestLocalRestore()
            is BackupConfigIntent.RestoreLocal -> restoreLocal(intent.uri)
            is BackupConfigIntent.ToggleRestoreCategory -> toggleRestoreCategory(
                intent.categoryId,
                intent.selected,
            )
            is BackupConfigIntent.SetRestoreMode ->
                _uiState.update { state ->
                    state.restorePreview?.let { preview ->
                        state.copy(restorePreview = preview.copy(mode = intent.mode))
                    } ?: state
                }
            BackupConfigIntent.SelectAllRestoreCategories -> selectAllRestoreCategories()
            BackupConfigIntent.ClearRestoreCategories -> clearRestoreCategories()
            BackupConfigIntent.DismissRestorePreview ->
                _uiState.update { it.copy(restorePreview = null) }
            BackupConfigIntent.DismissRestoreResult ->
                _uiState.update { it.copy(restoreResult = null) }
            BackupConfigIntent.DismissBackupResult ->
                _uiState.update { it.copy(backupResult = null) }
            BackupConfigIntent.ConfirmRestorePreview -> confirmRestorePreview()
            BackupConfigIntent.ConfirmClearRestore -> executeRestorePreview()
            BackupConfigIntent.RequestNetworkRestore -> loadNetworkBackups()
            is BackupConfigIntent.RestoreNetwork -> previewNetwork(intent.name)
            BackupConfigIntent.ConfirmLocalRestoreFallback -> requestLocalRestore()
            BackupConfigIntent.RequestImportOldData ->
                _effects.tryEmit(BackupConfigEffect.LaunchImportOldDataPicker)
        }
    }

    private fun update(transform: (BackupSettings) -> BackupSettings) {
        viewModelScope.launch { settingsGateway.update(transform) }
    }

    private fun setSyncBookProgress(value: Boolean) {
        viewModelScope.launch {
            settingsGateway.update {
                it.copy(
                    syncBookProgress = value,
                    syncBookProgressPlus = it.syncBookProgressPlus && value,
                )
            }
        }
    }

    private fun openWebDavAuth() {
        val settings = _uiState.value.settings
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.WebDavAuth(
                    account = settings.webDavAccount,
                    password = settings.webDavPassword,
                )
            )
        }
    }

    private fun updateAuth(transform: (BackupConfigDialog.WebDavAuth) -> BackupConfigDialog.WebDavAuth) {
        _uiState.update { state ->
            val dialog = state.activeDialog as? BackupConfigDialog.WebDavAuth ?: return@update state
            state.copy(activeDialog = transform(dialog))
        }
    }

    private fun saveWebDavAuth() {
        val dialog = _uiState.value.activeDialog as? BackupConfigDialog.WebDavAuth ?: return
        viewModelScope.launch {
            settingsGateway.update {
                it.copy(webDavAccount = dialog.account, webDavPassword = dialog.password)
            }
            // testWebDav() 内部会调 upConfig() 重建 authorization，故这里不需要额外触发。
            testWebDav()
        }
    }

    private fun testWebDav() {
        _uiState.update { it.copy(activeDialog = BackupConfigDialog.Loading(R.string.test_sync_loading_text)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { webDavBackupUseCase.test() }
            }
            _uiState.update { it.copy(activeDialog = null) }
            val messageRes = result.exceptionOrNull()
                ?.let(::webDavFailureMessageRes)
                ?: if (result.getOrDefault(false)) {
                    R.string.test_sync_status_success
                } else {
                    R.string.webdav_test_unknown_failure
                }
            _effects.tryEmit(BackupConfigEffect.ShowMessage(messageRes))
        }
    }

    private fun webDavFailureMessageRes(error: Throwable): Int = when {
        error is WebDavFailureException -> webDavFailureMessageRes(error.kind)
        else -> webDavFailureMessageRes(error.localizedMessage.orEmpty())
    }

    private fun webDavFailureMessageRes(kind: WebDavFailureKind): Int = when (kind) {
            WebDavFailureKind.INVALID_ADDRESS -> R.string.webdav_test_invalid_address
            WebDavFailureKind.ACCOUNT_EMPTY -> R.string.webdav_test_account_empty
            WebDavFailureKind.PASSWORD_EMPTY -> R.string.webdav_test_password_empty
            WebDavFailureKind.AUTHENTICATION -> R.string.webdav_test_authentication_failed
            WebDavFailureKind.NETWORK -> R.string.webdav_test_network_failed
            WebDavFailureKind.REMOTE_SERVICE -> R.string.webdav_test_remote_failed
            WebDavFailureKind.UNKNOWN -> R.string.webdav_test_unknown_failure
        }

    private fun webDavFailureMessageRes(message: String): Int {
        val normalized = message.lowercase()
        return when {
                "401" in normalized || "认证" in normalized || "授权" in normalized ||
                    "authentication" in normalized || "unauthorized" in normalized ->
                    R.string.webdav_test_authentication_failed
                "timeout" in normalized || "unknownhost" in normalized ||
                    "连接" in normalized || "network" in normalized ->
                    R.string.webdav_test_network_failed
                "501" in normalized || "405" in normalized || "not implemented" in normalized ->
                    R.string.webdav_test_remote_failed
                else -> R.string.webdav_test_unknown_failure
            }
    }

    private fun toggleIgnoreItem(key: String, value: Boolean) {
        _uiState.update { state ->
            state.copy(
                ignoreItems = state.ignoreItems.map { item ->
                    if (item.key == key) item.copy(checked = value) else item
                }.toImmutableList()
            )
        }
    }

    private fun saveIgnoreItems() {
        _uiState.value.ignoreItems.forEach { item ->
            io.legado.app.help.storage.BackupConfig.ignoreConfig[item.key] = item.checked
        }
        _uiState.value.dbIgnoreItems.forEach { item ->
            io.legado.app.help.storage.BackupConfig.dbIgnoreConfig[item.key] = item.checked
        }
        io.legado.app.help.storage.BackupConfig.saveIgnoreConfig()
        io.legado.app.help.storage.BackupConfig.saveDbIgnoreConfig()
        _uiState.update { it.copy(activeSheet = null) }
    }

    private fun toggleBackupIgnoreItem(key: String, value: Boolean) {
        _uiState.update { state ->
            state.copy(
                backupIgnoreItems = state.backupIgnoreItems.map { item ->
                    if (item.key == key) item.copy(checked = value) else item
                }.toImmutableList()
            )
        }
    }

    private fun saveBackupIgnoreItems() {
        _uiState.value.backupIgnoreItems.forEach { item ->
            io.legado.app.help.storage.BackupConfig.backupIgnoreConfig[item.key] = item.checked
        }
        _uiState.value.backupDbIgnoreItems.forEach { item ->
            io.legado.app.help.storage.BackupConfig.backupDbIgnoreConfig[item.key] = item.checked
        }
        io.legado.app.help.storage.BackupConfig.saveBackupIgnoreConfig()
        io.legado.app.help.storage.BackupConfig.saveBackupDbIgnoreConfig()
        _uiState.update { it.copy(activeSheet = null) }
    }

    private fun toggleDbIgnoreItem(key: String, value: Boolean) {
        _uiState.update { state ->
            state.copy(
                dbIgnoreItems = state.dbIgnoreItems.map { item ->
                    if (item.key == key) item.copy(checked = value) else item
                }.toImmutableList()
            )
        }
    }

    private fun saveDbIgnoreItems() {
        _uiState.value.dbIgnoreItems.forEach { item ->
            io.legado.app.help.storage.BackupConfig.dbIgnoreConfig[item.key] = item.checked
        }
        io.legado.app.help.storage.BackupConfig.saveDbIgnoreConfig()
    }

    private fun toggleBackupDbIgnoreItem(key: String, value: Boolean) {
        _uiState.update { state ->
            state.copy(
                backupDbIgnoreItems = state.backupDbIgnoreItems.map { item ->
                    if (item.key == key) item.copy(checked = value) else item
                }.toImmutableList()
            )
        }
    }

    private fun saveBackupDbIgnoreItems() {
        _uiState.value.backupDbIgnoreItems.forEach { item ->
            io.legado.app.help.storage.BackupConfig.backupDbIgnoreConfig[item.key] = item.checked
        }
        io.legado.app.help.storage.BackupConfig.saveBackupDbIgnoreConfig()
    }

    private fun launchDirectoryPicker(runBackup: Boolean) {
        _uiState.update { it.copy(activeSheet = null) }
        _effects.tryEmit(
            if (runBackup) BackupConfigEffect.LaunchBackupAndRunDirectoryPicker
            else BackupConfigEffect.LaunchBackupDirectoryPicker
        )
    }

    private fun saveBackupPath(path: String, runBackup: Boolean) {
        viewModelScope.launch {
            settingsGateway.update { it.copy(backupPath = path) }
            if (runBackup && path.isNotEmpty()) requestBackup("both", path)
        }
    }

    private fun requestBackup(mode: String, selectedPath: String? = null) {
        _uiState.update { it.copy(activeSheet = null) }
        val path = selectedPath ?: _uiState.value.settings.backupPath.orEmpty()
        if (path.isEmpty() && mode != "webdav") return
        if (path.isNotEmpty() && !path.isContentScheme()) {
            _effects.tryEmit(BackupConfigEffect.RequestStoragePermission(path, mode))
        } else {
            performBackup(path, mode)
        }
    }

    private fun performBackup(path: String, mode: String) {
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(R.string.backup),
                backupResult = null,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { backupRestoreUseCase.backup(path, mode) }
                .onSuccess { result ->
                    withContext(Dispatchers.Main) {
                        _uiState.update { it.copy(activeDialog = null, backupResult = result) }
                        result.webDavFailureKind?.let { kind ->
                            _effects.tryEmit(
                                BackupConfigEffect.ShowMessage(webDavFailureMessageRes(kind))
                            )
                        }
                    }
                }
                .onFailure { error ->
                    withContext(Dispatchers.Main) {
                        _uiState.update { it.copy(activeDialog = null) }
                        _effects.tryEmit(
                            if (mode == "webdav") {
                                BackupConfigEffect.ShowMessage(webDavFailureMessageRes(error))
                            } else {
                                BackupConfigEffect.ShowMessage(
                                    R.string.backup_fail,
                                    error.localizedMessage,
                                )
                            }
                        )
                    }
                }
        }
    }

    private fun requestLocalRestore() {
        _uiState.update { it.copy(activeSheet = null, activeDialog = null) }
        _effects.tryEmit(BackupConfigEffect.LaunchRestoreFilePicker)
    }

    private fun restoreLocal(uri: String) {
        _uiState.update { it.copy(activeDialog = BackupConfigDialog.Loading(R.string.on_restore), restoreResult = null) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { backupRestoreUseCase.previewLocal(Uri.parse(uri).toString()) }
                .fold(
                    onSuccess = { preview ->
                        withContext(Dispatchers.Main) {
                            _uiState.update {
                                it.copy(
                                    activeDialog = null,
                                    restorePreview = RestorePreviewState(
                                        uri = uri,
                                        preview = preview,
                                        selectedCategories = preview.categories.keys.toImmutableSet(),
                                    ),
                                )
                            }
                        }
                    },
                    onFailure = { finishRestoreFailure(it) },
                )
        }
    }

    private fun confirmRestorePreview() {
        val previewState = _uiState.value.restorePreview ?: return
        if (previewState.selectedCategories.isEmpty()) return
        if (previewState.mode == RestoreMode.CLEAR_THEN_RESTORE) {
            _uiState.update {
                it.copy(activeDialog = BackupConfigDialog.ConfirmClearRestore(previewState.selectedCategories.size))
            }
        } else {
            executeRestorePreview()
        }
    }

    private fun executeRestorePreview() {
        val previewState = _uiState.value.restorePreview ?: return
        if (previewState.selectedCategories.isEmpty()) return
        _uiState.update { it.copy(activeDialog = null, restorePreview = null) }
        previewState.networkName?.let { name ->
            restoreNetworkDirect(name, previewState.mode, previewState.selectedCategories)
        } ?: previewState.uri?.let { uri ->
            restoreLocalDirect(uri, previewState.mode, previewState.selectedCategories)
        }
    }

    private fun restoreLocalDirect(uri: String, mode: RestoreMode, selectedCategories: Set<String>) {
        _uiState.update { it.copy(activeDialog = BackupConfigDialog.Loading(R.string.on_restore), restoreResult = null) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                backupRestoreUseCase.restoreLocal(
                    Uri.parse(uri).toString(),
                    mode,
                    selectedCategories,
                )
            }
                .fold(
                    onSuccess = { result -> finishRestoreSuccess(result) },
                    onFailure = { finishRestoreFailure(it, showResult = true) },
                )
        }
    }

    private fun toggleRestoreCategory(categoryId: String, selected: Boolean) {
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            val categories = preview.selectedCategories.toMutableSet().apply {
                if (selected) add(categoryId) else remove(categoryId)
            }
            state.copy(restorePreview = preview.copy(selectedCategories = categories.toImmutableSet()))
        }
    }

    private fun selectAllRestoreCategories() {
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            state.copy(
                restorePreview = preview.copy(
                    selectedCategories = preview.preview.categories.keys.toImmutableSet(),
                )
            )
        }
    }

    private fun clearRestoreCategories() {
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            state.copy(restorePreview = preview.copy(selectedCategories = emptySet<String>().toImmutableSet()))
        }
    }

    private fun loadNetworkBackups() {
        _uiState.update {
            it.copy(activeSheet = null, activeDialog = BackupConfigDialog.Loading(R.string.loading))
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { webDavBackupUseCase.getBackupNames() }
                .onSuccess { names ->
                    withContext(Dispatchers.Main) {
                        _uiState.update {
                            it.copy(
                                activeDialog = null,
                                activeSheet = names.takeIf { it.isNotEmpty() }?.let {
                                    BackupConfigSheet.RestoreFiles
                                },
                                backupNames = names.toImmutableList(),
                            )
                        }
                        if (names.isEmpty()) {
                            _effects.tryEmit(
                                BackupConfigEffect.ShowMessage(R.string.webdav_no_backup_file)
                            )
                        }
                    }
                }
                .onFailure { error ->
                    withContext(Dispatchers.Main) {
                        _uiState.update {
                            it.copy(
                                activeDialog = BackupConfigDialog.ConfirmLocalRestoreFallback(
                                    webDavFailureMessageRes(error)
                                )
                            )
                        }
                    }
                }
        }
    }

    private fun previewNetwork(name: String) {
        _uiState.update {
            it.copy(activeSheet = null, activeDialog = BackupConfigDialog.Loading(R.string.on_restore))
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { webDavBackupUseCase.preview(name) }
                .fold(
                    onSuccess = { preview ->
                        withContext(Dispatchers.Main) {
                            _uiState.update {
                                it.copy(
                                    activeDialog = null,
                                    restorePreview = RestorePreviewState(
                                        networkName = name,
                                        preview = preview,
                                        selectedCategories = preview.categories.keys.toImmutableSet(),
                                    ),
                                )
                            }
                        }
                    },
                    onFailure = { finishRestoreFailure(it, webDav = true) },
                )
        }
    }

    private fun restoreNetworkDirect(name: String, mode: RestoreMode, selectedCategories: Set<String>) {
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(R.string.on_restore),
                restoreResult = null,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                webDavBackupUseCase.restore(
                    name,
                    mode,
                    selectedCategories,
                )
            }
                .fold(
                    onSuccess = { result -> finishRestoreSuccess(result) },
                    onFailure = { finishRestoreFailure(it, webDav = true, showResult = true) },
                )
        }
    }

    private suspend fun finishRestoreSuccess(result: RestoreOperationResult) = withContext(Dispatchers.Main) {
        _uiState.update { it.copy(activeDialog = null, restoreResult = result) }
        _effects.tryEmit(BackupConfigEffect.ShowMessage(R.string.restore_success))
    }

    private suspend fun finishRestoreFailure(
        error: Throwable,
        webDav: Boolean = false,
        showResult: Boolean = false,
    ) = withContext(Dispatchers.Main) {
            _uiState.update {
                it.copy(
                    activeDialog = null,
                    restoreResult = if (showResult) {
                        RestoreOperationResult(success = false, message = error.localizedMessage)
                    } else {
                        it.restoreResult
                    },
                )
            }
            if (webDav) {
                _effects.tryEmit(BackupConfigEffect.ShowMessage(webDavFailureMessageRes(error)))
            } else {
                _effects.tryEmit(
                    BackupConfigEffect.ShowMessage(
                        R.string.restore_fail_with_error,
                        error.localizedMessage,
                    )
                )
            }
        }

    private companion object {
        fun loadIgnoreItems() = io.legado.app.help.storage.BackupConfig.ignoreKeys
            .mapIndexed { index, key ->
                BackupIgnoreItem(
                    key = key,
                    title = io.legado.app.help.storage.BackupConfig.ignoreTitle[index],
                    checked = io.legado.app.help.storage.BackupConfig.ignoreConfig[key] ?: false,
                )
            }
            .toImmutableList()

        fun loadBackupIgnoreItems() = io.legado.app.help.storage.BackupConfig.backupIgnoreKeys
            .mapIndexed { index, key ->
                BackupIgnoreItem(
                    key = key,
                    title = io.legado.app.help.storage.BackupConfig.backupIgnoreTitle[index],
                    checked = io.legado.app.help.storage.BackupConfig.backupIgnoreConfig[key]
                        ?: false,
                )
            }
            .toImmutableList()

        fun loadDbIgnoreItems() = io.legado.app.help.storage.BackupConfig.dbIgnoreKeys
            .mapIndexed { index, key ->
                BackupIgnoreItem(
                    key = key,
                    title = io.legado.app.help.storage.BackupConfig.dbIgnoreTitle[index],
                    checked = io.legado.app.help.storage.BackupConfig.dbIgnoreConfig[key] ?: false,
                )
            }
            .toImmutableList()

        fun loadBackupDbIgnoreItems() = io.legado.app.help.storage.BackupConfig.backupDbIgnoreKeys
            .mapIndexed { index, key ->
                BackupIgnoreItem(
                    key = key,
                    title = io.legado.app.help.storage.BackupConfig.backupDbIgnoreTitle[index],
                    checked = io.legado.app.help.storage.BackupConfig.backupDbIgnoreConfig[key]
                        ?: false,
                )
            }
            .toImmutableList()
    }
}
