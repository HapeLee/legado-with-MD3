package io.legado.app.data.repository

import io.legado.app.constant.PreferKey
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.NavigationAnimationStyle
import io.legado.app.domain.model.settings.TextAnimationLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class AppShellSettingsMappingTest {

    @Test
    fun `主题风格保留原始字符串以兼容旧配置和后续版本`() {
        listOf("material", "miuix", "MIUIX", "mochi", "unknown").forEach { engine ->
            val values = captureAtomicUpdateValues(
                current = AppShellSettings(composeEngine = "previous"),
                read = { it.toAppShellSettings() },
                toPrefMap = AppShellSettings::toPrefMap,
                transform = { it.copy(composeEngine = engine) },
            )
            assertEquals(mapOf(PreferKey.composeEngine to engine), values)
            assertEquals(engine, values.toTestPreferences().toAppShellSettings().composeEngine)
        }
    }

    @Test
    fun `阅读共享元素旧配置默认开启且开关可独立持久化`() {
        assertEquals(
            true,
            emptyMap<String, Any?>().toTestPreferences()
                .toAppShellSettings().readerSharedElementEnabled,
        )
        listOf(false, true).forEach { enabled ->
            val values = captureAtomicUpdateValues(
                current = AppShellSettings(readerSharedElementEnabled = !enabled),
                read = { it.toAppShellSettings() },
                toPrefMap = AppShellSettings::toPrefMap,
                transform = { it.copy(readerSharedElementEnabled = enabled) },
            )
            assertEquals(mapOf(PreferKey.readerSharedElementEnabled to enabled), values)
            assertEquals(
                enabled,
                values.toTestPreferences().toAppShellSettings().readerSharedElementEnabled,
            )
        }
    }

    @Test
    fun `导航动画与主题风格独立保存且未知值回退到默认`() {
        val values = captureAtomicUpdateValues(
            current = AppShellSettings(composeEngine = "miuix"),
            read = { it.toAppShellSettings() },
            toPrefMap = AppShellSettings::toPrefMap,
            transform = { it.copy(navigationAnimationStyle = NavigationAnimationStyle.Miuix) },
        )
        assertEquals(mapOf(PreferKey.navigationAnimationStyle to "miuix"), values)
        assertEquals(
            NavigationAnimationStyle.Miuix,
            mapOf(PreferKey.navigationAnimationStyle to "mochi")
                .toTestPreferences().toAppShellSettings().navigationAnimationStyle,
        )
        NavigationAnimationStyle.entries.forEach { style ->
            assertEquals(
                style,
                AppShellSettings(navigationAnimationStyle = style).toPrefMap()
                    .toTestPreferences().toAppShellSettings().navigationAnimationStyle,
            )
        }
        assertEquals(
            NavigationAnimationStyle.Scale,
            mapOf(PreferKey.navigationAnimationStyle to "aosp")
                .toTestPreferences().toAppShellSettings().navigationAnimationStyle,
        )
        for (storedValue in listOf("classic", "unknown")) {
            assertEquals(
                NavigationAnimationStyle.Default,
                mapOf(PreferKey.navigationAnimationStyle to storedValue)
                    .toTestPreferences().toAppShellSettings().navigationAnimationStyle,
            )
        }
    }

    @Test
    fun `文字动画等级独立保存且旧配置默认滑动`() {
        val values = captureAtomicUpdateValues(
            current = AppShellSettings(composeEngine = "mochi"),
            read = { it.toAppShellSettings() },
            toPrefMap = AppShellSettings::toPrefMap,
            transform = { it.copy(textAnimationLevel = TextAnimationLevel.Strong) },
        )
        assertEquals(mapOf(PreferKey.textAnimationLevel to "strong"), values)
        assertEquals(TextAnimationLevel.Strong, values.toTestPreferences().toAppShellSettings().textAnimationLevel)
        assertEquals(TextAnimationLevel.Slide, emptyMap<String, Any?>().toTestPreferences().toAppShellSettings().textAnimationLevel)
        assertEquals(TextAnimationLevel.Slide, TextAnimationLevel.fromStoredValue("unknown"))
    }

    @Test
    fun `AppShell 写读映射逐字段对应`() {
        appShellMappingSamples().forEach { expected ->
            assertEquals(expected.expectedPrefMap(), expected.toPrefMap())
            assertEquals(
                expected,
                expected.expectedPrefMap().toTestPreferences().toAppShellSettings(),
            )
        }
    }

    @Test
    fun `旧配置默认自动多栏且与平板导航设置独立`() {
        val settings = mapOf<String, Any?>(PreferKey.tabletInterface to "off")
            .toTestPreferences().toAppShellSettings()
        assertEquals("auto", settings.multiPaneMode)
        assertEquals("off", settings.tabletInterface)
    }

    @Test
    fun `多栏模式单独原子写入并可以重新读取`() {
        listOf("auto", "landscape", "always", "off").forEach { mode ->
            val values = captureAtomicUpdateValues(
                current = AppShellSettings(multiPaneMode = "old-mode", tabletInterface = "off"),
                read = { it.toAppShellSettings() },
                toPrefMap = AppShellSettings::toPrefMap,
                transform = { it.copy(multiPaneMode = mode) },
            )
            assertEquals(mapOf(PreferKey.multiPaneMode to mode), values)
            assertEquals(mode, values.toTestPreferences().toAppShellSettings().multiPaneMode)
        }
    }

    @Test
    fun `导航可见性与默认首页通过真实原子路径单批写入`() {
        val values = captureAtomicUpdateValues(
            current = AppShellSettings(showHome = true, defaultHomePage = "home"),
            read = { it.toAppShellSettings() },
            toPrefMap = AppShellSettings::toPrefMap,
            transform = {
                it.copy(
                    showHome = false,
                    defaultHomePage = "bookshelf",
                )
            },
        )

        assertEquals(
            mapOf(
                PreferKey.showHome to false,
                PreferKey.defaultHomePage to "bookshelf",
            ),
            values,
        )
    }

    @Test
    fun `全局电纸书模式默认关闭且可独立原子写入并读取`() {
        assertEquals(
            false,
            emptyMap<String, Any?>().toTestPreferences()
                .toAppShellSettings().eInkGlobalMode,
        )
        listOf(true, false).forEach { enabled ->
            val values = captureAtomicUpdateValues(
                current = AppShellSettings(eInkGlobalMode = !enabled),
                read = { it.toAppShellSettings() },
                toPrefMap = AppShellSettings::toPrefMap,
                transform = { it.copy(eInkGlobalMode = enabled) },
            )
            assertEquals(mapOf(PreferKey.eInkGlobalMode to enabled), values)
            assertEquals(
                enabled,
                values.toTestPreferences().toAppShellSettings().eInkGlobalMode,
            )
        }
    }
}

private fun appShellMappingSamples(): List<AppShellSettings> {
    val base = AppShellSettings(
        themeMode = "theme-mode",
        fontScale = 13,
        composeEngine = "compose-engine",
        tabletInterface = "tablet-interface",
        multiPaneMode = "multi-pane-mode",
        labelVisibilityMode = "label-mode",
        defaultHomePage = "default-page",
        mainNavigationOrder = "navigation-order",
        navIconHome = "icon-home",
        navIconBookshelf = "icon-bookshelf",
        navIconExplore = "icon-explore",
        navIconRss = "icon-rss",
        navIconMy = "icon-my",
        navIconHomeSelected = "icon-home-selected",
        navIconBookshelfSelected = "icon-bookshelf-selected",
        navIconExploreSelected = "icon-explore-selected",
        navIconRssSelected = "icon-rss-selected",
        navIconMySelected = "icon-my-selected",
        navIconHomeNight = "icon-home-night",
        navIconBookshelfNight = "icon-bookshelf-night",
        navIconExploreNight = "icon-explore-night",
        navIconRssNight = "icon-rss-night",
        navIconMyNight = "icon-my-night",
        navIconHomeNightSelected = "icon-home-night-selected",
        navIconBookshelfNightSelected = "icon-bookshelf-night-selected",
        navIconExploreNightSelected = "icon-explore-night-selected",
        navIconRssNightSelected = "icon-rss-night-selected",
        navIconMyNightSelected = "icon-my-night-selected",
        launcherIcon = "launcher-icon",
    )
    return listOf(
        base,
        base.copy(showHome = false),
        base.copy(showDiscovery = false),
        base.copy(showRss = false),
        base.copy(showStatusBar = false),
        base.copy(swipeAnimation = false),
        base.copy(predictiveBackEnabled = false),
        base.copy(readerSharedElementEnabled = false),
        base.copy(showBottomView = false),
        base.copy(usePagerTopBar = true),
        base.copy(useFloatingBottomBar = true),
        base.copy(useFloatingBottomBarLiquidGlass = true),
        base.copy(navExtended = true),
        base.copy(eInkGlobalMode = true),
    )
}

private fun AppShellSettings.expectedPrefMap(): Map<String, Any?> = mapOf(
    PreferKey.themeMode to themeMode,
    PreferKey.fontScale to fontScale,
    PreferKey.composeEngine to composeEngine,
    PreferKey.showHome to showHome,
    PreferKey.showDiscovery to showDiscovery,
    PreferKey.showRss to showRss,
    PreferKey.showStatusBar to showStatusBar,
    PreferKey.swipeAnimation to swipeAnimation,
    PreferKey.isPredictiveBackEnabled to predictiveBackEnabled,
    PreferKey.navigationAnimationStyle to navigationAnimationStyle.storedValue,
    PreferKey.textAnimationLevel to textAnimationLevel.storedValue,
    PreferKey.readerSharedElementEnabled to readerSharedElementEnabled,
    PreferKey.showBottomView to showBottomView,
    PreferKey.usePagerTopBar to usePagerTopBar,
    PreferKey.useFloatingBottomBar to useFloatingBottomBar,
    PreferKey.useFloatingBottomBarLiquidGlass to useFloatingBottomBarLiquidGlass,
    PreferKey.tabletInterface to tabletInterface,
    PreferKey.multiPaneMode to multiPaneMode,
    PreferKey.labelVisibilityMode to labelVisibilityMode,
    PreferKey.defaultHomePage to defaultHomePage,
    PreferKey.mainNavigationOrder to mainNavigationOrder,
    PreferKey.navExtended to navExtended,
    PreferKey.navIconHome to navIconHome,
    PreferKey.navIconBookshelf to navIconBookshelf,
    PreferKey.navIconExplore to navIconExplore,
    PreferKey.navIconRss to navIconRss,
    PreferKey.navIconMy to navIconMy,
    PreferKey.navIconHomeSelected to navIconHomeSelected,
    PreferKey.navIconBookshelfSelected to navIconBookshelfSelected,
    PreferKey.navIconExploreSelected to navIconExploreSelected,
    PreferKey.navIconRssSelected to navIconRssSelected,
    PreferKey.navIconMySelected to navIconMySelected,
    PreferKey.navIconHomeNight to navIconHomeNight,
    PreferKey.navIconBookshelfNight to navIconBookshelfNight,
    PreferKey.navIconExploreNight to navIconExploreNight,
    PreferKey.navIconRssNight to navIconRssNight,
    PreferKey.navIconMyNight to navIconMyNight,
    PreferKey.navIconHomeNightSelected to navIconHomeNightSelected,
    PreferKey.navIconBookshelfNightSelected to navIconBookshelfNightSelected,
    PreferKey.navIconExploreNightSelected to navIconExploreNightSelected,
    PreferKey.navIconRssNightSelected to navIconRssNightSelected,
    PreferKey.navIconMyNightSelected to navIconMyNightSelected,
    PreferKey.launcherIcon to launcherIcon,
    PreferKey.eInkGlobalMode to eInkGlobalMode,
)
