package io.legado.app.data.repository

import androidx.datastore.preferences.core.Preferences
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.AppUiConfigurationGateway
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.help.config.AppConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AppUiConfigurationRepository internal constructor(
    private val appLocaleGateway: AppLocaleGateway,
    preferencesFlow: StateFlow<Preferences> = AppConfigStore.preferencesFlow,
    processScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    initialSystemDarkTheme: Boolean = false,
) : AppUiConfigurationGateway {

    private val _configuration = MutableStateFlow(
        preferencesFlow.value.toAppUiConfiguration(
            language = appLocaleGateway.currentLanguage,
            isSystemDarkTheme = initialSystemDarkTheme,
        )
    )

    override val configuration = _configuration.asStateFlow()
    override val currentConfiguration: AppUiConfiguration
        get() = configuration.value

    init {
        processScope.launch {
            combine(appLocaleGateway.language, preferencesFlow, ::Pair).collect { (language, preferences) ->
                _configuration.update { current ->
                    preferences.toAppUiConfiguration(language, current.isSystemDarkTheme)
                }
            }
        }
    }

    override fun synchronizeSystemDarkTheme(isDarkTheme: Boolean) {
        // 窗口恢复后会立即读取配置，不能等后台收集偏好时才发布系统模式。
        _configuration.update { current ->
            if (current.isSystemDarkTheme == isDarkTheme) current
            else current.copy(isSystemDarkTheme = isDarkTheme)
        }
    }
}

internal fun Preferences.toAppUiConfiguration(
    language: String,
    isSystemDarkTheme: Boolean,
): AppUiConfiguration =
    AppUiConfiguration(
        language = language,
        appShell = toAppShellSettings(),
        theme = toThemeSettings(),
        cover = toCoverSettings(),
        isSystemDarkTheme = isSystemDarkTheme,
    ).applyRuntimeOverrides()
