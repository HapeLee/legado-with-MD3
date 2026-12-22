package io.legado.app.domain.model.settings

data class AppUiConfiguration(
    val language: String = "auto",
    val appShell: AppShellSettings = AppShellSettings(),
    val theme: ThemeSettings = ThemeSettings(),
    val cover: CoverSettings = CoverSettings(),
    val isSystemDarkTheme: Boolean = false,
) {
    val isDarkTheme: Boolean
        get() = when (appShell.themeMode) {
            "1" -> false
            "2" -> true
            else -> isSystemDarkTheme
        }

    /**
     * 是否应走电纸书 UI：全局电纸书模式，或用户选择了电纸书主题。
     *
     * [applyRuntimeOverrides] 已在全局模式下把 [ThemeSettings.appTheme] 强制为 `"4"`，
     * 这里仍显式判断 [AppShellSettings.eInkGlobalMode]，以覆盖未经 override 的配置（预览、单元测试）。
     */
    val isEInkTheme: Boolean
        get() = appShell.eInkGlobalMode || theme.isEInkAppTheme

    fun applyRuntimeOverrides(): AppUiConfiguration {
        if (!appShell.eInkGlobalMode) return this
        return copy(
            appShell = appShell.copy(
                navigationAnimationEnabled = false,
                textAnimationLevel = TextAnimationLevel.Off,
                predictiveBackEnabled = false,
                readerSharedElementEnabled = false,
                swipeAnimation = false,
                useFloatingBottomBarLiquidGlass = false,
            ),
            theme = theme.copy(
                appTheme = "4",
                enableBlur = false,
                enableProgressiveBlur = false,
                mochiTopBarLiquidGlass = false,
                mochiScrollEdgeBlurEnabled = false,
                miuixTopBarLiquidGlass = false,
            ),
        )
    }
}

data class AppUiConfigurationDiff(
    val localeChanged: Boolean = false,
    val themeChanged: Boolean = false,
    val fontScaleChanged: Boolean = false,
    val windowChanged: Boolean = false,
) {
    val hasChanges: Boolean
        get() = localeChanged || themeChanged || fontScaleChanged || windowChanged

    val requiresLegacyContentRefresh: Boolean
        get() = localeChanged || themeChanged || fontScaleChanged
}

fun AppUiConfiguration.diffFrom(previous: AppUiConfiguration): AppUiConfigurationDiff =
    AppUiConfigurationDiff(
        localeChanged = language != previous.language,
        themeChanged = appShell.themeMode != previous.appShell.themeMode ||
            (appShell.themeMode == "0" && isSystemDarkTheme != previous.isSystemDarkTheme) ||
            theme.requiresLegacyThemeRefresh(previous.theme),
        fontScaleChanged = appShell.fontScale != previous.appShell.fontScale,
        windowChanged = appShell.showStatusBar != previous.appShell.showStatusBar ||
            theme.backgroundImageLight != previous.theme.backgroundImageLight ||
            theme.backgroundImageDark != previous.theme.backgroundImageDark ||
            theme.backgroundImageBlurring != previous.theme.backgroundImageBlurring ||
            theme.backgroundImageDarkBlurring != previous.theme.backgroundImageDarkBlurring,
    )

private fun ThemeSettings.requiresLegacyThemeRefresh(previous: ThemeSettings): Boolean =
    appTheme != previous.appTheme ||
        isPureBlack != previous.isPureBlack ||
        customMode != previous.customMode ||
        appFontPath != previous.appFontPath ||
        customPrimary != previous.customPrimary ||
        customNightPrimary != previous.customNightPrimary
