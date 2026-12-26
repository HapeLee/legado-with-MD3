package io.legado.app.ui.config.themeConfig

import androidx.compose.runtime.Stable
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.NavigationAnimationStyle
import io.legado.app.domain.model.settings.TextAnimationLevel
import io.legado.app.domain.model.settings.ThemeSettings
import io.legado.app.utils.FileDoc

@Stable
data class ThemeConfigUiState(
    val appShell: AppShellSettings = AppShellSettings(),
    val theme: ThemeSettings = ThemeSettings(),
    val fontFolder: String = "",
    val activeSheet: ThemeConfigSheet? = null,
    val activeDialog: ThemeConfigDialog? = null,
)

sealed interface ThemeConfigSheet {
    data class BackgroundImage(val target: BackgroundImageTarget) : ThemeConfigSheet

    /** 导航栏自定义图标：仍以浮层编辑（每个目的地含两个图标槽）。 */
    data object NavIcons : ThemeConfigSheet
    data object NavigationOrder : ThemeConfigSheet
    data object LauncherIcon : ThemeConfigSheet
    data object DividerColor : ThemeConfigSheet
    data class BaseCardBorderColor(val dark: Boolean) : ThemeConfigSheet
    data object Font : ThemeConfigSheet
}

/** 背景图片类型：应用的背景图片 / 大容器背景图片 / 项目背景图片 */
enum class BackgroundImageTarget { App, LargeContainer, Item }

enum class ContainerBackgroundTarget { LargeContainer, Item }

/**
 * 导航图标槽位键：`route` 后可选 `:selected` 与 `:night` 后缀。
 * 配置面板（产生）与 ViewModel（解析）共用同一格式，避免字面量漂移。
 */
fun navIconSlotKey(route: String, selected: Boolean, night: Boolean): String = buildString {
    append(route)
    if (selected) append(":selected")
    if (night) append(":night")
}

sealed interface ThemeConfigDialog {
    data object ResetDefaults : ThemeConfigDialog
    data class TimePicker(
        val field: ThemeTimeField,
        val currentValue: String,
    ) : ThemeConfigDialog
}

enum class ThemeTimeField {
    EyeProtectionStart,
    EyeProtectionEnd,
}

sealed interface ThemeConfigIntent {
    data class UpdateTheme(
        val transform: (ThemeSettings) -> ThemeSettings,
    ) : ThemeConfigIntent
    data class ShowSheet(val sheet: ThemeConfigSheet) : ThemeConfigIntent
    data object DismissSheet : ThemeConfigIntent
    data class ShowDialog(val dialog: ThemeConfigDialog) : ThemeConfigIntent
    data object DismissDialog : ThemeConfigIntent
    data object ResetDefaults : ThemeConfigIntent
    data class SelectTheme(val value: String) : ThemeConfigIntent
    data class SetThemeMode(val value: String) : ThemeConfigIntent
    data class SetComposeEngine(val value: String) : ThemeConfigIntent
    data class SetEInkGlobalMode(val enabled: Boolean) : ThemeConfigIntent
    data class SetNavigationAnimationStyle(val style: NavigationAnimationStyle) : ThemeConfigIntent
    data class SetTextAnimationLevel(val level: TextAnimationLevel) : ThemeConfigIntent
    data class SetPredictiveBackEnabled(val enabled: Boolean) : ThemeConfigIntent
    data class SetReaderSharedElementEnabled(val enabled: Boolean) : ThemeConfigIntent
    data class SetFontScale(val value: Int) : ThemeConfigIntent
    data class SetShowStatusBar(val visible: Boolean) : ThemeConfigIntent
    data class SetShowBottomView(val visible: Boolean) : ThemeConfigIntent
    data class SetUsePagerTopBar(val enabled: Boolean) : ThemeConfigIntent
    data class SetUseFloatingBottomBar(val enabled: Boolean) : ThemeConfigIntent
    data class SetUseFloatingBottomBarLiquidGlass(val enabled: Boolean) : ThemeConfigIntent
    data class SetTabletInterface(val value: String) : ThemeConfigIntent
    data class SetMultiPaneMode(val value: String) : ThemeConfigIntent
    data class SetLabelVisibilityMode(val value: String) : ThemeConfigIntent
    data class SetMiuixMonet(val enabled: Boolean) : ThemeConfigIntent
    data class SetDynamicColors(val enabled: Boolean) : ThemeConfigIntent
    data class SetBlurEnabled(val enabled: Boolean) : ThemeConfigIntent
    data class SetMainDestinationVisible(
        val route: String,
        val visible: Boolean,
    ) : ThemeConfigIntent
    data class SetMainNavigationOrder(val routes: String) : ThemeConfigIntent
    data class SetDefaultHomePage(val route: String) : ThemeConfigIntent
    data class SelectLauncherIcon(val value: String) : ThemeConfigIntent
    data class SelectNavigationIcon(val destination: String, val path: String) : ThemeConfigIntent
    data class RequestNavigationIcon(val destination: String) : ThemeConfigIntent
    data class RequestBackgroundImage(val dark: Boolean) : ThemeConfigIntent
    data class SelectBackground(val uri: String, val dark: Boolean) : ThemeConfigIntent
    data class RemoveBackground(val dark: Boolean) : ThemeConfigIntent
    data class RequestContainerBackgroundImage(val target: ContainerBackgroundTarget, val dark: Boolean) : ThemeConfigIntent
    data class SelectContainerBackground(val target: ContainerBackgroundTarget, val dark: Boolean, val uri: String) : ThemeConfigIntent
    data class RemoveContainerBackground(
        val target: ContainerBackgroundTarget,
        val dark: Boolean,
    ) : ThemeConfigIntent
    data class SelectAppFont(val file: FileDoc) : ThemeConfigIntent
    data object ClearAppFont : ThemeConfigIntent
    data class SetFontFolder(val path: String) : ThemeConfigIntent
    data object RequestFontFolder : ThemeConfigIntent
    data class RequestTimePicker(
        val field: ThemeTimeField,
        val currentValue: String,
    ) : ThemeConfigIntent
    data class SetTime(val field: ThemeTimeField, val value: String) : ThemeConfigIntent
    data object DismissRefactorTip : ThemeConfigIntent
}

sealed interface ThemeConfigEffect {
    data object ApplyDayNight : ThemeConfigEffect
    data object NotifyMain : ThemeConfigEffect
    data class ChangeLauncherIcon(val value: String) : ThemeConfigEffect
    data object OpenFontFolder : ThemeConfigEffect
    data class OpenNavigationIcon(val destination: String) : ThemeConfigEffect
    data class OpenBackgroundImage(val dark: Boolean) : ThemeConfigEffect
    data class OpenContainerBackgroundImage(val target: ContainerBackgroundTarget, val dark: Boolean) : ThemeConfigEffect
    data class ShowToast(val stringRes: Int) : ThemeConfigEffect
}
