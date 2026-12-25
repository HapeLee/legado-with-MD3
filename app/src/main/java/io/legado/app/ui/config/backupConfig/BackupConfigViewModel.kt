package io.legado.app.ui.config.backupConfig

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.BackupRestoreProgressMerger
import io.legado.app.domain.model.RestoreFailureReason
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestorePreview
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.usecase.BackupRestoreUseCase
import io.legado.app.domain.usecase.WebDavBackupUseCase
import io.legado.app.help.classifyWebDavFailure
import io.legado.app.help.messageRes
import io.legado.app.help.storage.BackupRestoreCategoryCatalog
import io.legado.app.help.storage.RestoreModeResolver
import io.legado.app.utils.isContentScheme
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.database.sqlite.SQLiteException
import com.google.gson.JsonParseException
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipException

private val restoreResourceDependencies: Map<String, Set<String>>
    get() = BackupRestoreCategoryCatalog.resourceDependenciesByCategory

class BackupConfigViewModel(
    private val settingsGateway: BackupSettingsGateway,
    private val webDavBackupUseCase: WebDavBackupUseCase,
    private val backupRestoreUseCase: BackupRestoreUseCase,
) : ViewModel() {
    /** 保留界面协程的取消语义，避免离开页面后把取消误报成备份或恢复失败。 */
    private suspend inline fun <T> operationRunCatching(
        crossinline action: suspend () -> T,
    ): Result<T> {
        return try {
            Result.success(action())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private val _uiState = MutableStateFlow(
        BackupConfigUiState(
            settings = settingsGateway.currentSettings,
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<BackupConfigEffect>(extraBufferCapacity = 16)

    // 未设置本地路径时，记住用户选择的备份方式，选完目录后立即继续操作；取消时清空避免误触发。
    private var pendingPathBackupMode: String? = null
    private var activeOperationJob: Job? = null
    private val pendingEffectsLock = Any()
    private val pendingEffects = ArrayDeque<BackupConfigEffect>()
    private var pendingEffectDrainJob: Job? = null
    val effects = _effects.asSharedFlow()

    /**
     * 遵循仓库 `MutableSharedFlow` 约定；当订阅者尚未挂载（例如 Activity 重建期间
     * `ActivityResultLauncher` 同步回调先于 `LaunchedEffect` 订阅）时按 FIFO 暂存并等待订阅建立后投递，
     * 避免零订阅时 `tryEmit` 静默丢事件。
     */
    private fun emitEffect(effect: BackupConfigEffect) {
        val jobToStart = synchronized(pendingEffectsLock) {
            if (
                pendingEffectDrainJob?.isActive != true &&
                pendingEffects.isEmpty() &&
                _effects.subscriptionCount.value > 0 &&
                _effects.tryEmit(effect)
            ) {
                return
            }
            pendingEffects.addLast(effect)
            if (pendingEffectDrainJob?.isActive == true) {
                null
            } else {
                viewModelScope.launch(start = CoroutineStart.LAZY) {
                    while (true) {
                        _effects.subscriptionCount.first { it > 0 }
                        val next = synchronized(pendingEffectsLock) {
                            if (pendingEffects.isEmpty()) {
                                pendingEffectDrainJob = null
                                return@launch
                            }
                            pendingEffects.removeFirst()
                        }
                        _effects.emit(next)
                    }
                }.also { pendingEffectDrainJob = it }
            }
        }
        jobToStart?.start()
    }

    private fun isOperationRunning(): Boolean =
        activeOperationJob?.isActive == true || _uiState.value.activeDialog is BackupConfigDialog.Loading

    init {
        viewModelScope.launch {
            settingsGateway.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
        viewModelScope.launch {
            val ignoreSnapshot = backupRestoreUseCase.loadIgnoreConfig()
            _uiState.update { state ->
                state.copy(
                    ignoreItems = ignoreSnapshot.restoreConfigItems.map {
                        BackupIgnoreItem(it.key, it.title, it.checked)
                    }.toImmutableList(),
                    backupIgnoreItems = ignoreSnapshot.backupConfigItems.map {
                        BackupIgnoreItem(it.key, it.title, it.checked)
                    }.toImmutableList(),
                    dbIgnoreItems = ignoreSnapshot.restoreDbItems.map {
                        BackupIgnoreItem(it.key, it.title, it.checked)
                    }.toImmutableList(),
                    backupDbIgnoreItems = ignoreSnapshot.backupDbItems.map {
                        BackupIgnoreItem(it.key, it.title, it.checked)
                    }.toImmutableList(),
                )
            }
        }
        viewModelScope.launch {
            backupRestoreUseCase.progressEvents.collect { progress ->
                _uiState.update { state ->
                    val loading = state.activeDialog as? BackupConfigDialog.Loading
                        ?: return@update state
                    if (!loading.trackProgress) {
                        return@update state
                    }
                    if (loading.operationId != progress.operationId) {
                        return@update state
                    }
                    val merged = BackupRestoreProgressMerger.merge(loading.progress, progress)
                    state.copy(
                        activeDialog = loading.copy(
                            progress = merged,
                        ),
                    )
                }
            }
        }
    }

    fun onIntent(intent: BackupConfigIntent) {
        when (intent) {
            is BackupConfigIntent.SetWebDavUrl -> update { it.copy(webDavUrl = intent.value) }
            is BackupConfigIntent.SetWebDavDir -> update { it.copy(webDavDir = intent.value) }
            is BackupConfigIntent.SetWebDavDeviceName ->
                update { it.copy(webDavDeviceName = intent.value) }
            is BackupConfigIntent.SetWebDavBackupLimit ->
                update { it.copy(webDavBackupLimit = intent.value.coerceAtLeast(0)) }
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
            is BackupConfigIntent.ToggleBackupDbIgnoreItem -> toggleBackupDbIgnoreItem(
                intent.key,
                intent.value
            )

            BackupConfigIntent.DismissDialog -> _uiState.update { state ->
                if (state.activeDialog is BackupConfigDialog.Loading) return@update state
                // 清空确认取消后应回到恢复预览，而不是直接退回备份设置页。
                val returnToRestorePreview = state.activeDialog is BackupConfigDialog.ConfirmClearRestore
                state.copy(
                    activeDialog = null,
                    showRestorePreview = returnToRestorePreview,
                    showRestoreDetails = false,
                    showBackupManifest = false,
                    restoreSource = if (returnToRestorePreview) state.restoreSource else null,
                )
            }
            BackupConfigIntent.CancelActiveOperation -> cancelActiveOperation()
            BackupConfigIntent.SelectBackupDirectory -> launchDirectoryPicker(runBackup = false)
            is BackupConfigIntent.BackupDirectorySelected -> saveBackupPath(intent.path, intent.runBackup)
            BackupConfigIntent.BackupDirectorySelectionCancelled -> {
                pendingPathBackupMode = null
                emitEffect(BackupConfigEffect.BackupDirectorySelectionCancelled)
            }
            BackupConfigIntent.RestoreFileSelectionCancelled ->
                emitEffect(BackupConfigEffect.RestoreFileSelectionCancelled)
            is BackupConfigIntent.RequestBackup -> requestBackup(intent.mode)
            is BackupConfigIntent.PerformBackup -> performBackup(intent.path, intent.mode)
            is BackupConfigIntent.RequestLocalRestore -> requestLocalRestore(intent.mode)
            is BackupConfigIntent.RestoreLocal -> restoreLocal(intent.uri)
            is BackupConfigIntent.ToggleRestoreCategory -> toggleRestoreCategory(
                intent.categoryId,
                intent.selected,
            )
            is BackupConfigIntent.SetRestoreMode ->
                _uiState.update { state ->
                    state.restorePreview?.let { preview ->
                        val nextSelected = if (
                            intent.mode == RestoreMode.CLEAR_THEN_RESTORE ||
                            preview.mode == RestoreMode.CLEAR_THEN_RESTORE
                        ) {
                            preview.preview.defaultSelectedCategories(intent.mode).toImmutableSet()
                        } else {
                            preview.selectedCategories
                        }
                        val baseModes = if (
                            intent.mode == RestoreMode.BY_CATEGORY &&
                            preview.categoryModes.isEmpty()
                        ) {
                            preview.preview.categoryModesFor(intent.mode)
                        } else {
                            preview.categoryModes
                        }
                        val nextModes = withDerivedAssociatedResourceModes(
                            mode = intent.mode,
                            visibleSelected = nextSelected.filterNotTo(linkedSetOf()) {
                                it in associatedResourceCategoryIds
                            },
                            availableCategories = preview.preview.categories.keys,
                            categoryModes = baseModes,
                        )
                        val updatedPreview = preview.copy(
                            mode = intent.mode,
                            selectedCategories = nextSelected,
                            categoryModes = nextModes.toImmutableMap(),
                        )
                        state.copy(
                            restorePreview = updatedPreview.copy(
                                batchRestoreMode = recomputeBatchRestoreMode(updatedPreview),
                            )
                        )
                    } ?: state
                }
            is BackupConfigIntent.SetAllRestoreCategoryModes -> setAllRestoreCategoryModes(intent.mode)
            is BackupConfigIntent.SetRestoreCategoryMode -> setRestoreCategoryMode(
                intent.categoryId,
                intent.mode,
            )
            BackupConfigIntent.SelectAllRestoreCategories -> selectAllRestoreCategories()
            BackupConfigIntent.ClearRestoreCategories -> clearRestoreCategories()
            BackupConfigIntent.CloseRestorePreview ->
                _uiState.update { it.copy(restorePreview = null, showRestorePreview = false) }
            BackupConfigIntent.OpenRestoreDetails ->
                _uiState.update { it.copy(showRestoreDetails = true, activeDialog = null) }
            BackupConfigIntent.CloseRestoreDetails ->
                _uiState.update { it.copy(showRestoreDetails = false, activeDialog = BackupConfigDialog.RestoreResult) }
            BackupConfigIntent.DismissRestoreResult ->
                _uiState.update {
                    it.copy(
                        restoreResult = null,
                        restoreSource = null,
                        showRestoreDetails = false,
                        activeDialog = null,
                    )
                }
            BackupConfigIntent.OpenBackupManifest ->
                _uiState.update { it.copy(showBackupManifest = true, activeDialog = null) }
            BackupConfigIntent.CloseBackupManifest ->
                _uiState.update { it.copy(showBackupManifest = false, activeDialog = BackupConfigDialog.BackupResult) }
            BackupConfigIntent.DismissBackupResult ->
                _uiState.update { it.copy(backupResult = null, showBackupManifest = false, activeDialog = null) }
            BackupConfigIntent.ConfirmRestorePreview -> confirmRestorePreview()
            BackupConfigIntent.RequestClearRestore -> requestClearRestore()
            BackupConfigIntent.ConfirmClearRestore -> confirmClearRestore()
            is BackupConfigIntent.RequestNetworkRestore -> loadNetworkBackups(intent.mode)
            is BackupConfigIntent.RestoreNetwork -> previewNetwork(intent.name)
            BackupConfigIntent.ConfirmLocalRestoreFallback ->
                requestLocalRestore(_uiState.value.pendingRestoreMode)
            BackupConfigIntent.RequestImportOldData ->
                emitEffect(BackupConfigEffect.LaunchImportOldDataPicker)
            is BackupConfigIntent.ImportOldData -> viewModelScope.launch {
                operationRunCatching {
                    backupRestoreUseCase.importOldData(intent.uri)
                }.onFailure { error ->
                    runCatching {
                        AppLog.put("导入旧版数据失败\n${error.localizedMessage}", error)
                    }
                    emitEffect(
                        BackupConfigEffect.ShowMessage(
                            R.string.restore_fail,
                            BackupConfigMessageSeverity.ERROR,
                        )
                    )
                }
            }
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
        if (isOperationRunning()) return
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.test_sync_loading_text,
                    trackProgress = false,
                    cancellable = true,
                )
            )
        }
        activeOperationJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                operationRunCatching {
                    settingsGateway.update {
                        it.copy(webDavAccount = dialog.account, webDavPassword = dialog.password)
                    }
                    // test() 内部会以 force = true 重建 authorization，无需重复初始化。
                    webDavBackupUseCase.test()
                }
            }
            _uiState.update { it.copy(activeDialog = null) }
            emitWebDavTestResult(result)
        }
    }

    private fun cancelActiveOperation() {
        val loading = _uiState.value.activeDialog as? BackupConfigDialog.Loading ?: return
        if (!loading.cancellable) return
        activeOperationJob?.cancel()
        activeOperationJob = null
        _uiState.update { it.copy(activeDialog = null) }
    }

    private fun testWebDav() {
        if (isOperationRunning()) return
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.test_sync_loading_text,
                    trackProgress = false,
                    cancellable = true,
                )
            )
        }
        activeOperationJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                operationRunCatching { webDavBackupUseCase.test() }
            }
            _uiState.update { it.copy(activeDialog = null) }
            emitWebDavTestResult(result)
        }
    }

    private fun emitWebDavTestResult(result: Result<Boolean>) {
        val error = result.exceptionOrNull()
        val messageRes = error
            ?.let { classifyWebDavFailure(it).kind.messageRes() }
            ?: if (result.getOrDefault(false)) {
                R.string.test_sync_status_success
            } else {
                R.string.webdav_failure_unknown
            }
        emitEffect(
            BackupConfigEffect.ShowMessage(
                messageRes,
                severity = if (error == null && result.getOrDefault(false)) {
                    BackupConfigMessageSeverity.SUCCESS
                } else {
                    BackupConfigMessageSeverity.ERROR
                },
            )
        )
    }

    /** 只把异常映射为用户可理解的大类；原始 localizedMessage/类名只用于内部分类和日志。 */
    private fun restoreFailureReason(
        error: Throwable,
        webDav: Boolean = false,
    ): RestoreFailureReason {
        if (webDav) {
            return when (classifyWebDavFailure(error).kind) {
                WebDavFailureKind.INVALID_ADDRESS -> RestoreFailureReason.WEBDAV_INVALID_ADDRESS
                WebDavFailureKind.CREDENTIALS_EMPTY,
                WebDavFailureKind.ACCOUNT_EMPTY,
                WebDavFailureKind.PASSWORD_EMPTY -> RestoreFailureReason.WEBDAV_NOT_CONFIGURED
                WebDavFailureKind.AUTHENTICATION -> RestoreFailureReason.WEBDAV_AUTHENTICATION
                WebDavFailureKind.NETWORK -> RestoreFailureReason.NETWORK
                WebDavFailureKind.REMOTE_SERVICE -> RestoreFailureReason.REMOTE_SERVICE
                WebDavFailureKind.CONFIG_CHANGED -> RestoreFailureReason.WEBDAV_CONFIG_CHANGED
                WebDavFailureKind.UNKNOWN -> RestoreFailureReason.WEBDAV_UNKNOWN
            }
        }
        val detail = error.localizedMessage.orEmpty()
        return when {
            error is SecurityException || error is FileNotFoundException -> RestoreFailureReason.FILE_ACCESS
            error is ZipException ||
                error is JsonParseException ||
                detail.contains("ZIP", ignoreCase = true) ||
                detail.contains("压缩包") ||
                detail.contains("格式") -> RestoreFailureReason.INVALID_BACKUP
            error is IOException -> RestoreFailureReason.STORAGE
            error is SQLiteException -> RestoreFailureReason.DATABASE
            else -> RestoreFailureReason.UNKNOWN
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
        val state = _uiState.value
        val configIgnored = state.ignoreItems.associate { it.key to it.checked }
        val dbIgnored = state.dbIgnoreItems.associate { it.key to it.checked }
        _uiState.update { it.copy(activeSheet = null) }
        viewModelScope.launch {
            backupRestoreUseCase.saveRestoreIgnoreConfig(configIgnored, dbIgnored)
        }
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
        val state = _uiState.value
        val configIgnored = state.backupIgnoreItems.associate { it.key to it.checked }
        val dbIgnored = state.backupDbIgnoreItems.associate { it.key to it.checked }
        _uiState.update { it.copy(activeSheet = null) }
        viewModelScope.launch {
            backupRestoreUseCase.saveBackupIgnoreConfig(configIgnored, dbIgnored)
        }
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

    private fun toggleBackupDbIgnoreItem(key: String, value: Boolean) {
        _uiState.update { state ->
            state.copy(
                backupDbIgnoreItems = state.backupDbIgnoreItems.map { item ->
                    if (item.key == key) item.copy(checked = value) else item
                }.toImmutableList()
            )
        }
    }

    private fun launchDirectoryPicker(runBackup: Boolean) {
        _uiState.update { it.copy(activeSheet = null) }
        emitEffect(
            if (runBackup) BackupConfigEffect.LaunchBackupAndRunDirectoryPicker
            else BackupConfigEffect.LaunchBackupDirectoryPicker
        )
    }

    private fun saveBackupPath(path: String, runBackup: Boolean) {
        val mode = if (runBackup) pendingPathBackupMode else null
        pendingPathBackupMode = null
        viewModelScope.launch {
            settingsGateway.update { it.copy(backupPath = path) }
            if (mode != null && path.isNotBlank()) requestBackup(mode, path)
        }
    }

    private fun requestBackup(mode: String, selectedPath: String? = null) {
        _uiState.update { it.copy(activeSheet = null) }
        val path = selectedPath ?: _uiState.value.settings.backupPath.orEmpty()
        if (mode == "webdav") {
            performBackup("", mode)
        } else if (path.isBlank()) {
            pendingPathBackupMode = mode
            emitEffect(BackupConfigEffect.LaunchBackupAndRunDirectoryPicker)
        } else if (!path.isContentScheme()) {
            emitEffect(BackupConfigEffect.RequestStoragePermission(path, mode))
        } else {
            performBackup(path, mode)
        }
    }

    private fun performBackup(path: String, mode: String) {
        if (isOperationRunning()) return
        val opId = UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.backup,
                    operationId = opId,
                    trackProgress = true,
                    cancellable = false,
                ),
                backupResult = null,
            )
        }
        activeOperationJob = viewModelScope.launch(Dispatchers.IO) {
            operationRunCatching { backupRestoreUseCase.backup(path, mode, operationId = opId) }
                .fold(
                    onSuccess = { result ->
                        withContext(Dispatchers.Main) {
                            _uiState.update {
                                it.copy(
                                    activeDialog = BackupConfigDialog.BackupResult,
                                    backupResult = result,
                                    showBackupManifest = false,
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        val detail = error.localizedMessage ?: error::class.simpleName
                        val isWebDavFailure = mode == "webdav" || (mode == "both" && error is WebDavFailureException)
                        AppLog.put("备份失败\n$detail", error)
                        withContext(Dispatchers.Main) {
                            _uiState.update {
                                it.copy(
                                    activeDialog = BackupConfigDialog.BackupResult,
                                    backupResult = BackupOperationResult(
                                        success = false,
                                        localBackupAttempted = mode == "both" || mode == "local",
                                        webDavUploadAttempted = mode == "both" || mode == "webdav",
                                        webDavFailureKind = if (isWebDavFailure) {
                                            classifyWebDavFailure(error).kind
                                        } else {
                                            null
                                        },
                                        localBackupError = if (!isWebDavFailure) detail else null,
                                        webDavError = if (isWebDavFailure) detail else null,
                                    ),
                                    showBackupManifest = false,
                                )
                            }
                        }
                    },
                )
        }
    }

    /** 基于用户勾选的可见类别实时推导所需配置关联资源，避免隐藏资源在反选后残留。 */
    private fun withDerivedAssociatedResources(
        visibleSelected: Set<String>,
        availableCategories: Set<String>,
    ): Set<String> {
        val resolved = linkedSetOf<String>()
        visibleSelected.forEach { category ->
            if (category !in associatedResourceCategoryIds) {
                resolved += category
                restoreResourceDependencies[category]?.forEach { dependency ->
                    if (dependency in availableCategories) resolved += dependency
                }
            }
        }
        return resolved
    }

    private fun withDerivedAssociatedResourceModes(
        mode: RestoreMode,
        visibleSelected: Set<String>,
        availableCategories: Set<String>,
        categoryModes: Map<String, RestoreMode>,
    ): Map<String, RestoreMode> {
        if (mode != RestoreMode.BY_CATEGORY) return categoryModes
        val updated = categoryModes.toMutableMap()
        associatedResourceCategoryIds.forEach { resourceCategory ->
            if (resourceCategory in availableCategories) {
                val needsRestore = visibleSelected.any { category ->
                    val dependencies = restoreResourceDependencies[category].orEmpty()
                    resourceCategory in dependencies && (
                        category == "highlightRule" ||
                            (updated[category] ?: RestoreMode.KEEP_APPLICATION) != RestoreMode.KEEP_APPLICATION
                        )
                }
                updated[resourceCategory] = if (needsRestore) {
                    RestoreMode.USE_BACKUP
                } else {
                    RestoreMode.KEEP_APPLICATION
                }
            }
        }
        return updated
    }

    private fun RestorePreview.defaultSelectedCategories(
        mode: RestoreMode,
    ): Set<String> = RestoreModeResolver.selectDefaultRestoreCategories(
        categories = categories,
        emptyCategories = emptyCategories,
        missingCategories = missingCategories,
        invalidCategories = invalidCategories,
        ignoredCategories = ignoredCategories,
        associatedResourceCategoryIds = associatedResourceCategoryIds,
        resourceDependencies = restoreResourceDependencies,
        mode = mode,
    )

    private fun RestorePreview.categoryModesFor(
        mode: RestoreMode,
    ): Map<String, RestoreMode> = if (mode == RestoreMode.BY_CATEGORY) {
        categories.keys.associateWith { RestoreMode.KEEP_APPLICATION }
    } else {
        emptyMap()
    }

    private fun requestLocalRestore(mode: RestoreMode) {
        _uiState.update {
            it.copy(
                activeSheet = null,
                activeDialog = null,
                pendingRestoreMode = mode,
            )
        }
        emitEffect(BackupConfigEffect.LaunchRestoreFilePicker)
    }

    private fun restoreLocal(uri: String) {
        if (isOperationRunning()) return
        val mode = _uiState.value.pendingRestoreMode
        val opId = UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.restore_preview_loading,
                    operationId = opId,
                    trackProgress = true,
                    cancellable = true,
                ),
                restoreResult = null,
            )
        }
        activeOperationJob = viewModelScope.launch(Dispatchers.IO) {
            operationRunCatching {
                backupRestoreUseCase.previewLocal(uri, operationId = opId)
            }
                .fold(
                    onSuccess = { preview ->
                        withContext(Dispatchers.Main) {
                            val selectedCategories = preview.defaultSelectedCategories(mode)
                            val initialPreview = RestorePreviewState(
                                uri = uri,
                                mode = mode,
                                preview = preview,
                                selectedCategories = selectedCategories.toImmutableSet(),
                                categoryModes = preview.categoryModesFor(mode).toImmutableMap(),
                            )
                            val restorePreview = initialPreview.copy(
                                batchRestoreMode = recomputeBatchRestoreMode(initialPreview),
                            )
                            _uiState.update {
                                it.copy(
                                    activeDialog = null,
                                    showRestorePreview = true,
                                    restorePreview = restorePreview,
                                )
                            }
                        }
                    },
                    onFailure = { finishRestoreFailure(it) },
                )
        }
    }

    /** 清空恢复是破坏性入口；无论当前选择数量都必须停留在二次确认边界。 */
    private fun requestClearRestore() {
        val previewState = _uiState.value.restorePreview ?: return
        _uiState.update {
            it.copy(
                restorePreview = previewState.copy(mode = RestoreMode.CLEAR_THEN_RESTORE),
                activeDialog = BackupConfigDialog.ConfirmClearRestore(previewState.selectedCategories),
            )
        }
    }

    private fun confirmClearRestore() {
        val previewState = _uiState.value.restorePreview
        if (previewState?.selectedCategories?.isEmpty() != false) {
            _uiState.update { it.copy(activeDialog = null) }
        } else {
            executeRestorePreview()
        }
    }
    private fun confirmRestorePreview() {
        val previewState = _uiState.value.restorePreview ?: return
        if (previewState.selectedCategories.isEmpty()) return
        if (previewState.mode == RestoreMode.CLEAR_THEN_RESTORE) {
            _uiState.update {
                it.copy(activeDialog = BackupConfigDialog.ConfirmClearRestore(previewState.selectedCategories))
            }
        } else {
            executeRestorePreview()
        }
    }

    private fun executeRestorePreview() {
        val previewState = _uiState.value.restorePreview ?: return
        if (previewState.selectedCategories.isEmpty()) return
        _uiState.update {
            it.copy(
                activeDialog = null,
                showRestorePreview = false,
                restorePreview = null,
                restoreSource = previewState.networkName?.let { name ->
                    RestoreSource(isWebDav = true, detail = name)
                } ?: RestoreSource(isWebDav = false),
            )
        }
        previewState.networkName?.let { name ->
            restoreNetworkDirect(
                name,
                previewState.mode,
                previewState.categoryModes,
                previewState.selectedCategories,
            )
        } ?: previewState.uri?.let { uri ->
            restoreLocalDirect(
                uri,
                previewState.mode,
                previewState.categoryModes,
                previewState.selectedCategories,
            )
        }
    }

    private fun restoreLocalDirect(
        uri: String,
        mode: RestoreMode,
        categoryModes: Map<String, RestoreMode>,
        selectedCategories: Set<String>,
    ) {
        if (isOperationRunning()) return
        val opId = UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.on_restore,
                    operationId = opId,
                    trackProgress = true,
                    cancellable = false,
                ),
                restoreResult = null,
            )
        }
        activeOperationJob = viewModelScope.launch(Dispatchers.IO) {
            operationRunCatching {
                backupRestoreUseCase.restoreLocal(
                    uri,
                    mode,
                    selectedCategories,
                    categoryModes,
                    operationId = opId,
                )
            }.fold(
                onSuccess = { finishRestoreResult(it) },
                onFailure = { finishRestoreFailure(it, showResult = true) },
            )
        }
    }

    private fun recomputeBatchRestoreMode(preview: RestorePreviewState): RestoreMode? {
        if (preview.mode != RestoreMode.BY_CATEGORY) return null
        val emptySet = preview.preview.emptyCategories +
            preview.preview.categories.filterValues { it <= 0 }.keys
        val targetCategories = RestoreModeResolver.resolveBatchRestoreModeTargets(
            availableCategories = preview.preview.categories.keys,
            selectedCategories = preview.selectedCategories,
            emptyCategories = emptySet,
            missingCategories = preview.preview.missingCategories,
            invalidCategories = preview.preview.invalidCategories,
            ignoredCategories = preview.preview.ignoredCategories,
            associatedResourceCategoryIds = associatedResourceCategoryIds,
        )
        return targetCategories
            .map { preview.categoryModes[it] ?: RestoreMode.KEEP_APPLICATION }
            .distinct()
            .singleOrNull()
    }

    private fun toggleRestoreCategory(categoryId: String, selected: Boolean) {
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            if (selected && (categoryId in preview.preview.missingCategories ||
                    categoryId in preview.preview.invalidCategories ||
                    categoryId in preview.preview.ignoredCategories)
            ) {
                return@update state
            }
            val visibleSelected = preview.selectedCategories
                .filterNotTo(linkedSetOf()) { it in associatedResourceCategoryIds }
            if (selected) {
                visibleSelected += categoryId
            } else {
                visibleSelected -= categoryId
            }
            val updated = withDerivedAssociatedResources(
                visibleSelected = visibleSelected,
                availableCategories = preview.preview.categories.keys,
            )
            val updatedModes = withDerivedAssociatedResourceModes(
                mode = preview.mode,
                visibleSelected = visibleSelected,
                availableCategories = preview.preview.categories.keys,
                categoryModes = preview.categoryModes,
            )
            val updatedPreview = preview.copy(
                selectedCategories = updated.toImmutableSet(),
                categoryModes = updatedModes.toImmutableMap(),
            )
            state.copy(
                restorePreview = updatedPreview.copy(
                    batchRestoreMode = recomputeBatchRestoreMode(updatedPreview),
                )
            )
        }
    }

    private fun selectAllRestoreCategories() {
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            val allowEmpty = preview.mode == RestoreMode.CLEAR_THEN_RESTORE
            val visibleSelected = preview.preview.categories.asSequence()
                .filter { (category, count) ->
                    category !in associatedResourceCategoryIds &&
                        category !in preview.preview.missingCategories &&
                        category !in preview.preview.invalidCategories &&
                        category !in preview.preview.ignoredCategories &&
                        (allowEmpty || (count > 0 && category !in preview.preview.emptyCategories))
                }
                .mapTo(linkedSetOf()) { it.key }
            val updated = withDerivedAssociatedResources(
                visibleSelected = visibleSelected,
                availableCategories = preview.preview.categories.keys,
            )
            val updatedModes = withDerivedAssociatedResourceModes(
                mode = preview.mode,
                visibleSelected = visibleSelected,
                availableCategories = preview.preview.categories.keys,
                categoryModes = preview.categoryModes,
            )
            val updatedPreview = preview.copy(
                selectedCategories = updated.toImmutableSet(),
                categoryModes = updatedModes.toImmutableMap(),
            )
            state.copy(
                restorePreview = updatedPreview.copy(
                    batchRestoreMode = recomputeBatchRestoreMode(updatedPreview),
                )
            )
        }
    }

    private fun clearRestoreCategories() {
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            val updatedModes = withDerivedAssociatedResourceModes(
                mode = preview.mode,
                visibleSelected = emptySet(),
                availableCategories = preview.preview.categories.keys,
                categoryModes = preview.categoryModes,
            )
            val updatedPreview = preview.copy(
                selectedCategories = emptySet<String>().toImmutableSet(),
                categoryModes = updatedModes.toImmutableMap(),
            )
            state.copy(
                restorePreview = updatedPreview.copy(
                    batchRestoreMode = recomputeBatchRestoreMode(updatedPreview),
                )
            )
        }
    }

    /**
     * 批量恢复方式只改变类别策略，不改变勾选状态，也不执行恢复。
     * 未选择或处于全选可恢复类别状态时更新所有显示类别（包含 0 项类别）；
     * 手动勾选部分子集时仅更新所选类别，保证顶部批量按钮与类别按钮始终一致。
     */
    private fun setAllRestoreCategoryModes(mode: RestoreMode) {
        if (mode == RestoreMode.CLEAR_THEN_RESTORE) return
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            val emptySet = preview.preview.emptyCategories +
                preview.preview.categories.filterValues { it <= 0 }.keys
            val targetCategories = RestoreModeResolver.resolveBatchRestoreModeTargets(
                availableCategories = preview.preview.categories.keys,
                selectedCategories = preview.selectedCategories,
                emptyCategories = emptySet,
                missingCategories = preview.preview.missingCategories,
                invalidCategories = preview.preview.invalidCategories,
                ignoredCategories = preview.preview.ignoredCategories,
                associatedResourceCategoryIds = associatedResourceCategoryIds,
            )
            val modes = preview.categoryModes.toMutableMap()
            targetCategories.forEach { category -> modes[category] = mode }
            val visibleSelected = preview.selectedCategories
                .filterNotTo(linkedSetOf()) { it in associatedResourceCategoryIds }
            val updatedModes = withDerivedAssociatedResourceModes(
                mode = preview.mode,
                visibleSelected = visibleSelected,
                availableCategories = preview.preview.categories.keys,
                categoryModes = modes,
            )
            state.copy(
                restorePreview = preview.copy(
                    categoryModes = updatedModes.toImmutableMap(),
                    batchRestoreMode = mode,
                ),
            )
        }
    }

    private fun setRestoreCategoryMode(categoryId: String, mode: RestoreMode) {
        if (mode == RestoreMode.CLEAR_THEN_RESTORE) return
        _uiState.update { state ->
            val preview = state.restorePreview ?: return@update state
            val visibleSelected = preview.selectedCategories
                .filterNotTo(linkedSetOf()) { it in associatedResourceCategoryIds }
            val updatedModes = withDerivedAssociatedResourceModes(
                mode = preview.mode,
                visibleSelected = visibleSelected,
                availableCategories = preview.preview.categories.keys,
                categoryModes = preview.categoryModes + (categoryId to mode),
            )
            val emptySet = preview.preview.emptyCategories +
                preview.preview.categories.filterValues { it <= 0 }.keys
            val visibleCategories = RestoreModeResolver.resolveBatchRestoreModeTargets(
                availableCategories = preview.preview.categories.keys,
                selectedCategories = preview.selectedCategories,
                emptyCategories = emptySet,
                missingCategories = preview.preview.missingCategories,
                invalidCategories = preview.preview.invalidCategories,
                ignoredCategories = preview.preview.ignoredCategories,
                associatedResourceCategoryIds = associatedResourceCategoryIds,
            )
            val resolvedBatchMode = visibleCategories
                .map { updatedModes[it] ?: RestoreMode.KEEP_APPLICATION }
                .distinct()
                .singleOrNull()
            state.copy(
                restorePreview = preview.copy(
                    categoryModes = updatedModes.toImmutableMap(),
                    batchRestoreMode = resolvedBatchMode,
                ),
            )
        }
    }

    private fun loadNetworkBackups(mode: RestoreMode) {
        if (isOperationRunning()) return
        _uiState.update {
            it.copy(
                activeSheet = null,
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.loading,
                    trackProgress = false,
                    cancellable = true,
                ),
                pendingRestoreMode = mode,
            )
        }
        activeOperationJob = viewModelScope.launch(Dispatchers.IO) {
            operationRunCatching { webDavBackupUseCase.getBackupNames() }
                .onSuccess { names ->
                    withContext(Dispatchers.Main) {
                        _uiState.update {
                            it.copy(
                                activeDialog = null,
                                activeSheet = BackupConfigSheet.RestoreFiles,
                                backupNames = names.toImmutableList(),
                            )
                        }
                    }
                }
                .onFailure { error ->
                    withContext(Dispatchers.Main) {
                        _uiState.update {
                            it.copy(
                                activeDialog = BackupConfigDialog.ConfirmLocalRestoreFallback(
                                    classifyWebDavFailure(error).kind.messageRes()
                                )
                            )
                        }
                    }
                }
        }
    }

    private fun previewNetwork(name: String) {
        if (isOperationRunning()) return
        val mode = _uiState.value.pendingRestoreMode
        val opId = UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                activeSheet = null,
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.restore_preview_loading,
                    operationId = opId,
                    trackProgress = true,
                    cancellable = true,
                ),
            )
        }
        activeOperationJob = viewModelScope.launch(Dispatchers.IO) {
            operationRunCatching { webDavBackupUseCase.preview(name, operationId = opId) }
                .fold(
                    onSuccess = { preview ->
                        withContext(Dispatchers.Main) {
                            val selectedCategories = preview.defaultSelectedCategories(mode)
                            val initialPreview = RestorePreviewState(
                                networkName = name,
                                mode = mode,
                                preview = preview,
                                selectedCategories = selectedCategories.toImmutableSet(),
                                categoryModes = preview.categoryModesFor(mode).toImmutableMap(),
                            )
                            val restorePreview = initialPreview.copy(
                                batchRestoreMode = recomputeBatchRestoreMode(initialPreview),
                            )
                            _uiState.update {
                                it.copy(
                                    activeDialog = null,
                                    showRestorePreview = true,
                                    restorePreview = restorePreview,
                                )
                            }
                        }
                    },
                    onFailure = { finishRestoreFailure(it, webDav = true) },
                )
        }
    }

    private fun restoreNetworkDirect(
        name: String,
        mode: RestoreMode,
        categoryModes: Map<String, RestoreMode>,
        selectedCategories: Set<String>,
    ) {
        if (isOperationRunning()) return
        val opId = UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                activeDialog = BackupConfigDialog.Loading(
                    titleRes = R.string.on_restore,
                    operationId = opId,
                    trackProgress = true,
                    cancellable = false,
                ),
                restoreResult = null,
            )
        }
        activeOperationJob = viewModelScope.launch(Dispatchers.IO) {
            operationRunCatching {
                webDavBackupUseCase.restore(
                    name,
                    mode,
                    selectedCategories,
                    categoryModes,
                    operationId = opId,
                )
            }.fold(
                onSuccess = { finishRestoreResult(it) },
                onFailure = { finishRestoreFailure(it, webDav = true, showResult = true) },
            )
        }
    }

    private suspend fun finishRestoreResult(result: RestoreOperationResult) =
        withContext(Dispatchers.Main) {
            _uiState.update {
                it.copy(
                    activeDialog = BackupConfigDialog.RestoreResult,
                    restoreResult = result,
                    showRestoreDetails = false,
                )
            }
        }

    private suspend fun finishRestoreFailure(
        error: Throwable,
        webDav: Boolean = false,
        showResult: Boolean = false,
    ) = withContext(Dispatchers.Main) {
        AppLog.put("恢复失败\n${error.localizedMessage ?: error::class.simpleName}", error)
        _uiState.update {
            it.copy(
                activeDialog = if (showResult) BackupConfigDialog.RestoreResult else null,
                restoreResult = if (showResult) {
                    RestoreOperationResult(
                        success = false,
                        failureReason = restoreFailureReason(error, webDav),
                    )
                } else {
                    it.restoreResult
                },
            )
        }
        // 已展示结果弹窗时由弹窗给出唯一失败反馈，避免弹窗和 Snackbar 重复提示。
        if (!showResult) {
            emitEffect(
                BackupConfigEffect.ShowMessage(
                    if (webDav) classifyWebDavFailure(error).kind.messageRes()
                    else R.string.restore_fail,
                    severity = BackupConfigMessageSeverity.ERROR,
                )
            )
        }
    }
}
