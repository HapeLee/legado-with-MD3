package io.legado.app.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.ThemeSettings
import io.legado.app.domain.usecase.AppStartupMaintenanceUseCase
import io.legado.app.domain.usecase.WebDavBackupUseCase
import io.legado.app.help.classifyWebDavFailure
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.messageRes
import io.legado.app.help.storage.formatQuickRestoreToast
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx
import io.legado.app.ui.main.my.PrefClickEvent
import io.legado.app.utils.eventBus.FlowEventBus
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainViewModel(
    private val appStartupMaintenanceUseCase: AppStartupMaintenanceUseCase,
    private val webDavBackupUseCase: WebDavBackupUseCase,
    private val appShellSettingsGateway: AppShellSettingsGateway,
    private val themeSettingsGateway: ThemeSettingsGateway,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        buildMainUiState(
            appShellSettingsGateway.currentSettings,
            themeSettingsGateway.currentSettings,
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<MainEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    init {
        viewModelScope.launch {
            combine(
                appShellSettingsGateway.settings,
                themeSettingsGateway.settings,
                ::buildMainUiState,
            ).collect { _uiState.value = it }
        }
        viewModelScope.launch { appStartupMaintenanceUseCase.deleteNotShelfBooks() }
    }

    fun onIntent(intent: MainUiIntent) {
        when (intent) {
            is MainUiIntent.SetNavigationRailExpanded -> setNavExtended(intent.expanded)
            is MainUiIntent.HandlePreferenceClick -> handlePrefClick(intent.event)
        }
    }

    var startupBackupSyncChecked = false
    private var startupRestoreDeferred: Deferred<Result<RestoreOperationResult>>? = null
    val isStartupRestoreInFlight: Boolean
        get() = startupRestoreDeferred?.isActive == true

    fun upAllBookToc() {
        FlowEventBus.post(EventBus.UP_ALL_BOOK_TOC, Unit)
    }

    fun startStartupRestore(name: String, lastModify: Long) {
        if (startupRestoreDeferred?.isActive == true) return
        val deferred = viewModelScope.async {
            try {
                Result.success(webDavBackupUseCase.restore(name))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Result.failure(error)
            } finally {
                startupRestoreDeferred = null
            }
        }
        startupRestoreDeferred = deferred
        viewModelScope.launch {
            deferred.await()
                .onSuccess { result ->
                    if (result.success) {
                        if (LocalConfig.lastBackup < lastModify) {
                            LocalConfig.lastBackup = lastModify
                        }
                        appCtx.toastOnUi(R.string.restore_success)
                    } else {
                        appCtx.toastOnUi(result.formatQuickRestoreToast(appCtx))
                    }
                }
                .onFailure { error ->
                    AppLog.put("WebDav恢复出错\n${error.localizedMessage}", error)
                    val reason = appCtx.getString(classifyWebDavFailure(error).kind.messageRes())
                    appCtx.toastOnUi(appCtx.getString(R.string.restore_fail_reason, reason))
                }
        }
    }

    suspend fun getLatestWebDavBackup() = webDavBackupUseCase.getLatestBackup()

    private fun setNavExtended(expanded: Boolean) {
        if (_uiState.value.navExtended == expanded) return
        viewModelScope.launch {
            appShellSettingsGateway.update { it.copy(navExtended = expanded) }
        }
    }

    private fun handlePrefClick(event: PrefClickEvent) {
        when (event) {
            is PrefClickEvent.OpenUrl -> _effects.tryEmit(MainEffect.OpenUrl(event.url))
            is PrefClickEvent.CopyUrl -> _effects.tryEmit(MainEffect.CopyUrl(event.url))
            is PrefClickEvent.StartActivity -> _effects.tryEmit(
                MainEffect.StartActivity(
                    destination = event.destination,
                    configTag = event.configTag,
                )
            )
            PrefClickEvent.ExitApp -> _effects.tryEmit(MainEffect.ExitApp)
            PrefClickEvent.OpenReadRecord -> _effects.tryEmit(MainEffect.NavigateToReadRecord)
            PrefClickEvent.OpenHighlightTagRule ->
                _effects.tryEmit(MainEffect.NavigateToHighlightTagRule)
            PrefClickEvent.OpenAbout -> _effects.tryEmit(MainEffect.NavigateToAbout)
            else -> Unit
        }
    }
}

private fun buildMainUiState(
    appShell: AppShellSettings,
    theme: ThemeSettings,
): MainUiState {
    val destinations = MainDestination.ordered(appShell.mainNavigationOrder).filter {
        when (it) {
            MainDestination.Home -> appShell.showHome
            MainDestination.Explore -> appShell.showDiscovery
            MainDestination.Rss -> appShell.showRss
            else -> true
        }
    }
    return MainUiState(
        destinations = destinations.toImmutableList(),
        defaultHomePage = appShell.defaultHomePage,
        showBottomView = appShell.showBottomView,
        usePagerTopBar = appShell.usePagerTopBar,
        useFloatingBottomBar = appShell.useFloatingBottomBar,
        useFloatingBottomBarLiquidGlass = appShell.useFloatingBottomBarLiquidGlass,
        labelVisibilityMode = appShell.labelVisibilityMode,
        navExtended = appShell.navExtended,
        navIconHome = appShell.navIconHome,
        navIconBookshelf = appShell.navIconBookshelf,
        navIconExplore = appShell.navIconExplore,
        navIconRss = appShell.navIconRss,
        navIconMy = appShell.navIconMy,
        navIconHomeSelected = appShell.navIconHomeSelected,
        navIconBookshelfSelected = appShell.navIconBookshelfSelected,
        navIconExploreSelected = appShell.navIconExploreSelected,
        navIconRssSelected = appShell.navIconRssSelected,
        navIconMySelected = appShell.navIconMySelected,
        navIconHomeNight = appShell.navIconHomeNight,
        navIconBookshelfNight = appShell.navIconBookshelfNight,
        navIconExploreNight = appShell.navIconExploreNight,
        navIconRssNight = appShell.navIconRssNight,
        navIconMyNight = appShell.navIconMyNight,
        navIconHomeNightSelected = appShell.navIconHomeNightSelected,
        navIconBookshelfNightSelected = appShell.navIconBookshelfNightSelected,
        navIconExploreNightSelected = appShell.navIconExploreNightSelected,
        navIconRssNightSelected = appShell.navIconRssNightSelected,
        navIconMyNightSelected = appShell.navIconMyNightSelected,
        deepPersonalizationActive = theme.appTheme == "12" && theme.enableDeepPersonalization,
        secondaryThemeColor = theme.secondaryThemeColor,
        secondaryThemeColorNight = theme.secondaryThemeColorNight,
    )
}
