package io.legado.app.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.usecase.BackupRestoreUseCase
import io.legado.app.domain.usecase.WebDavBackupUseCase
import io.legado.app.help.classifyWebDavFailure
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.messageRes
import io.legado.app.help.storage.formatQuickRestoreToast
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

class OnboardingViewModel(
    private val themeSettingsGateway: ThemeSettingsGateway,
    private val appShellSettingsGateway: AppShellSettingsGateway,
    private val otherSettingsGateway: OtherSettingsGateway,
    private val backupSettingsGateway: BackupSettingsGateway,
    private val webDavBackupUseCase: WebDavBackupUseCase,
    private val backupRestoreUseCase: BackupRestoreUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        OnboardingUiState(
            webDavUrl = backupSettingsGateway.currentSettings.webDavUrl,
            webDavAccount = backupSettingsGateway.currentSettings.webDavAccount,
            webDavPassword = backupSettingsGateway.currentSettings.webDavPassword,
            appAccessPassword = LocalConfig.password ?: "",
            bookFolderUri = otherSettingsGateway.currentSettings.defaultBookTreeUri,
            theme = themeSettingsGateway.currentSettings,
            themeMode = appShellSettingsGateway.currentSettings.themeMode,
            eInkGlobalMode = appShellSettingsGateway.currentSettings.eInkGlobalMode,
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<OnboardingEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    private var busyJob: Job? = null
    @Volatile
    private var busyToken: Long = 0L

    init {
        viewModelScope.launch {
            val privacy = withContext(Dispatchers.IO) {
                runCatching { appCtx.assets.open("privacyPolicy.md").readBytes().decodeToString() }
                    .getOrDefault("")
            }
            val disclaimer = withContext(Dispatchers.IO) {
                runCatching { appCtx.assets.open("disclaimer.md").readBytes().decodeToString() }
                    .getOrDefault("")
            }
            _uiState.update { it.copy(privacyPolicy = privacy, disclaimer = disclaimer) }
        }
        viewModelScope.launch {
            themeSettingsGateway.settings.collect { theme ->
                _uiState.update { it.copy(theme = theme) }
            }
        }
        viewModelScope.launch {
            appShellSettingsGateway.settings.collect { shell ->
                _uiState.update {
                    it.copy(
                        themeMode = shell.themeMode,
                        eInkGlobalMode = shell.eInkGlobalMode,
                    )
                }
            }
        }
    }

    fun onIntent(intent: OnboardingIntent) {
        when (intent) {
            OnboardingIntent.Next -> nextPage()
            OnboardingIntent.Prev -> previousPage()
            is OnboardingIntent.UpdateWebDavUrl ->
                _uiState.update { it.copy(webDavUrl = intent.value) }
            is OnboardingIntent.UpdateWebDavAccount ->
                _uiState.update { it.copy(webDavAccount = intent.value) }
            is OnboardingIntent.UpdateWebDavPassword ->
                _uiState.update { it.copy(webDavPassword = intent.value) }
            is OnboardingIntent.UpdateAppAccessPassword -> {
                LocalConfig.password = intent.value
                _uiState.update { it.copy(appAccessPassword = intent.value) }
            }
            OnboardingIntent.SaveAndTestWebDav -> saveAndTestWebDav()
            OnboardingIntent.FetchBackups -> fetchBackups()
            is OnboardingIntent.RestoreBackup -> restoreWebDav(intent.name)
            OnboardingIntent.DismissBackupSelector ->
                _uiState.update { it.copy(backupNames = null) }
            OnboardingIntent.StartLocalRestore -> {
                _uiState.update { it.copy(restoreErrorMessage = null) }
                _effects.tryEmit(OnboardingEffect.OpenRestoreFilePicker)
            }
            is OnboardingIntent.RestoreLocalFile -> restoreLocal(intent.uri)
            OnboardingIntent.SelectFolder -> _effects.tryEmit(OnboardingEffect.OpenBookFolderPicker)
            is OnboardingIntent.SelectBookFolder -> viewModelScope.launch {
                otherSettingsGateway.update {
                    it.copy(defaultBookTreeUri = intent.uri)
                }
                _uiState.update { it.copy(bookFolderUri = intent.uri) }
            }
            is OnboardingIntent.SelectTheme -> selectTheme(intent.value)
            is OnboardingIntent.SetThemeMode -> viewModelScope.launch {
                appShellSettingsGateway.update { it.copy(themeMode = intent.value) }
                _uiState.update { it.copy(themeMode = intent.value) }
                _effects.tryEmit(OnboardingEffect.ApplyDayNight)
            }
            is OnboardingIntent.SetEInkGlobalMode -> viewModelScope.launch {
                appShellSettingsGateway.update { it.copy(eInkGlobalMode = intent.enabled) }
                _uiState.update { it.copy(eInkGlobalMode = intent.enabled) }
            }
            OnboardingIntent.DismissRestoreError ->
                _uiState.update { it.copy(restoreErrorMessage = null) }
            OnboardingIntent.CancelBusy -> {
                if (!_uiState.value.busyCancellable) return
                busyToken++
                busyJob?.cancel()
                busyJob = null
                _uiState.update { it.copy(busyText = null, busyCancellable = true) }
            }
        }
    }

    private fun nextPage() {
        val state = _uiState.value
        if (state.page == 0) {
            LocalConfig.privacyPolicyOk = true
        } else if (state.page == 1) {
            val saved = backupSettingsGateway.currentSettings
            if (state.webDavUrl != saved.webDavUrl ||
                state.webDavAccount != saved.webDavAccount ||
                state.webDavPassword != saved.webDavPassword
            ) {
                viewModelScope.launch { saveWebDavConfig() }
            }
        }
        if (state.page >= state.pageCount - 1) {
            _effects.tryEmit(OnboardingEffect.NavigateHome)
        } else {
            _uiState.update { it.copy(page = it.page + 1) }
        }
    }

    private fun previousPage() {
        val state = _uiState.value
        if (state.page > 0) {
            _uiState.update { it.copy(page = it.page - 1) }
        } else {
            _effects.tryEmit(OnboardingEffect.Finish)
        }
    }

    private suspend fun saveWebDavConfig() {
        val state = _uiState.value
        backupSettingsGateway.update {
            it.copy(
                webDavUrl = state.webDavUrl,
                webDavAccount = state.webDavAccount,
                webDavPassword = state.webDavPassword,
            )
        }
    }

    private fun saveAndTestWebDav() {
        if (busyJob?.isActive == true) return
        val token = ++busyToken
        busyJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busyText = appCtx.getString(R.string.test_sync_loading_text),
                    busyCancellable = true,
                )
            }
            try {
                saveWebDavConfig()
                if (webDavBackupUseCase.test()) {
                    appCtx.toastOnUi(R.string.test_sync_status_success)
                } else {
                    appCtx.toastOnUi(
                        appCtx.getString(
                            R.string.onboarding_webdav_test_error,
                            appCtx.getString(R.string.webdav_failure_unknown),
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val failure = classifyWebDavFailure(e)
                AppLog.put("WebDav测试连接出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(
                    appCtx.getString(
                        R.string.onboarding_webdav_test_error,
                        appCtx.getString(failure.kind.messageRes()),
                    )
                )
            } finally {
                if (token == busyToken) {
                    _uiState.update { it.copy(busyText = null, busyCancellable = true) }
                }
            }
        }
    }

    private fun fetchBackups() {
        if (busyJob?.isActive == true && !_uiState.value.busyCancellable) return
        val token = ++busyToken
        busyJob?.cancel()
        busyJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busyText = appCtx.getString(R.string.loading),
                    busyCancellable = true,
                    backupNames = null,
                )
            }
            try {
                saveWebDavConfig()
                val names = webDavBackupUseCase.getBackupNames()
                if (webDavBackupUseCase.isJianGuoYun && names.size > 700) {
                    appCtx.toastOnUi(R.string.onboarding_jianguoyun_limit)
                }
                if (token != busyToken) return@launch
                if (names.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            busyText = null,
                            restoreErrorMessage = appCtx.getString(
                                R.string.webdav_restore_fallback_message,
                                appCtx.getString(R.string.webdav_no_backup_file),
                            ),
                        )
                    }
                    return@launch
                }
                ensureActive()
                _uiState.update {
                    it.copy(busyText = null, backupNames = names.toImmutableList())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token != busyToken) return@launch
                val failure = classifyWebDavFailure(e)
                AppLog.put("恢复备份出错WebDavError\n${e.localizedMessage}", e)
                _uiState.update {
                    it.copy(
                        busyText = null,
                        restoreErrorMessage = appCtx.getString(
                            R.string.onboarding_restore_error_dialog,
                            appCtx.getString(failure.kind.messageRes()),
                        ),
                    )
                }
            } finally {
                if (token == busyToken && _uiState.value.busyText != null) {
                    _uiState.update { it.copy(busyText = null, busyCancellable = true) }
                }
            }
        }
    }

    private fun restoreWebDav(name: String) {
        if (busyJob?.isActive == true && !_uiState.value.busyCancellable) return
        val token = ++busyToken
        busyJob?.cancel()
        busyJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    backupNames = null,
                    busyText = appCtx.getString(R.string.onboarding_restoring),
                    busyCancellable = false,
                )
            }
            try {
                val result = webDavBackupUseCase.restore(name)
                appCtx.toastOnUi(result.formatQuickRestoreToast(appCtx))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = classifyWebDavFailure(e)
                AppLog.put("WebDav恢复出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(
                    appCtx.getString(
                        R.string.onboarding_webdav_restore_error,
                        appCtx.getString(failure.kind.messageRes()),
                    )
                )
            } finally {
                if (token == busyToken) {
                    _uiState.update { it.copy(busyText = null, busyCancellable = true) }
                }
            }
        }
    }

    private fun restoreLocal(uriString: String) {
        if (busyJob?.isActive == true && !_uiState.value.busyCancellable) return
        val token = ++busyToken
        busyJob?.cancel()
        busyJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busyText = appCtx.getString(R.string.onboarding_restoring),
                    busyCancellable = false,
                )
            }
            try {
                val result = backupRestoreUseCase.restoreLocal(uriString)
                appCtx.toastOnUi(result.formatQuickRestoreToast(appCtx))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("本地恢复出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(
                    appCtx.getString(
                        R.string.onboarding_local_restore_error,
                        e.localizedMessage ?: ""
                    )
                )
            } finally {
                if (token == busyToken) {
                    _uiState.update { it.copy(busyText = null, busyCancellable = true) }
                }
            }
        }
    }

    private fun selectTheme(value: String) {
        val theme = _uiState.value.theme
        if (value == "13" &&
            (theme.backgroundImageLight.isNullOrEmpty() || theme.backgroundImageDark.isNullOrEmpty())
        ) {
            _effects.tryEmit(OnboardingEffect.ShowToast(R.string.transparent_theme_alarm))
            return
        }
        viewModelScope.launch {
            themeSettingsGateway.update {
                it.copy(
                    appTheme = value,
                    containerOpacity = if (value == "13") 0 else it.containerOpacity,
                )
            }
        }
    }
}
