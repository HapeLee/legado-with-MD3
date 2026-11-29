package io.legado.app.data.repository

import io.legado.app.constant.PageAnim
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.NavigationAnimationStyle
import io.legado.app.domain.model.settings.TextAnimationLevel
import io.legado.app.domain.model.settings.ThemeSettings
import io.legado.app.domain.model.settings.diffFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppUiConfigurationEInkOverrideTest {

    @Test
    fun `开启全局电纸书模式时运行时覆写主题、动画和模糊且保留深浅色与字体`() {
        val raw = AppUiConfiguration(
            appShell = AppShellSettings(
                eInkGlobalMode = true,
                themeMode = "2",
                fontScale = 12,
                navigationAnimationStyle = NavigationAnimationStyle.Miuix,
                textAnimationLevel = TextAnimationLevel.Strong,
                predictiveBackEnabled = true,
                readerSharedElementEnabled = true,
                swipeAnimation = true,
                useFloatingBottomBarLiquidGlass = true,
            ),
            theme = ThemeSettings(
                appTheme = "1",
                appFontPath = "/fonts/custom.ttf",
                enableBlur = true,
                enableProgressiveBlur = true,
                mochiTopBarLiquidGlass = true,
                mochiScrollEdgeBlurEnabled = true,
                miuixTopBarLiquidGlass = true,
            ),
        )

        val effective = raw.applyRuntimeOverrides()

        assertEquals("4", effective.theme.appTheme)
        assertFalse(effective.appShell.navigationAnimationEnabled)
        assertEquals(NavigationAnimationStyle.Miuix, effective.appShell.navigationAnimationStyle)
        assertEquals(TextAnimationLevel.Off, effective.appShell.textAnimationLevel)
        assertFalse(effective.appShell.predictiveBackEnabled)
        assertFalse(effective.appShell.readerSharedElementEnabled)
        assertFalse(effective.appShell.swipeAnimation)
        assertFalse(effective.appShell.useFloatingBottomBarLiquidGlass)
        assertFalse(effective.theme.enableBlur)
        assertFalse(effective.theme.enableProgressiveBlur)
        assertFalse(effective.theme.mochiTopBarLiquidGlass)
        assertFalse(effective.theme.mochiScrollEdgeBlurEnabled)
        assertFalse(effective.theme.miuixTopBarLiquidGlass)

        // 保留用户深浅色与字体设置
        assertEquals("2", effective.appShell.themeMode)
        assertEquals(12, effective.appShell.fontScale)
        assertEquals("/fonts/custom.ttf", effective.theme.appFontPath)
    }

    @Test
    fun `关闭全局电纸书模式时无损还原原始主题与动画配置`() {
        val prefsOff = (
            AppShellSettings(
                eInkGlobalMode = false,
                navigationAnimationStyle = NavigationAnimationStyle.Scale,
                textAnimationLevel = TextAnimationLevel.Standard,
                predictiveBackEnabled = true,
                readerSharedElementEnabled = true,
                swipeAnimation = true,
            ).toPrefMap() + ThemeSettings(
                appTheme = "2",
                enableBlur = true,
            ).toGatewayPrefMap()
            ).toTestPreferences()

        val prefsOn = (
            AppShellSettings(
                eInkGlobalMode = true,
                navigationAnimationStyle = NavigationAnimationStyle.Scale,
                textAnimationLevel = TextAnimationLevel.Standard,
                predictiveBackEnabled = true,
                readerSharedElementEnabled = true,
                swipeAnimation = true,
            ).toPrefMap() + ThemeSettings(
                appTheme = "2",
                enableBlur = true,
            ).toGatewayPrefMap()
            ).toTestPreferences()

        val configOn = prefsOn.toAppUiConfiguration("auto", isSystemDarkTheme = false)
        val configOff = prefsOff.toAppUiConfiguration("auto", isSystemDarkTheme = false)

        assertEquals("4", configOn.theme.appTheme)
        assertFalse(configOn.appShell.navigationAnimationEnabled)
        assertEquals(NavigationAnimationStyle.Scale, configOn.appShell.navigationAnimationStyle)
        assertEquals("2", configOff.theme.appTheme)
        assertTrue(configOff.appShell.navigationAnimationEnabled)
        assertEquals(NavigationAnimationStyle.Scale, configOff.appShell.navigationAnimationStyle)
        assertEquals(TextAnimationLevel.Standard, configOff.appShell.textAnimationLevel)
        assertTrue(configOff.theme.enableBlur)
        assertTrue(configOn.diffFrom(configOff).themeChanged)
    }

    @Test
    fun `开启全局电纸书模式时非滚动翻页动画切换为无动画并保留滚动模式与原配置`() {
        val animatedModes = listOf(
            PageAnim.coverPageAnim,
            PageAnim.slidePageAnim,
            PageAnim.simulationPageAnim,
            PageAnim.fadePageAnim,
            PageAnim.iosCurlPageAnim,
            PageAnim.googleCurlPageAnim,
            PageAnim.parallaxPageAnim,
        )
        animatedModes.forEach { mode ->
            assertEquals(
                "全局电纸书模式下应将翻页动画 $mode 转为无动画",
                PageAnim.noAnim,
                PageAnim.resolveEffectivePageAnim(mode, eInkGlobalMode = true),
            )
            assertEquals(
                "关闭全局电纸书模式时应保留原翻页模式 $mode",
                mode,
                PageAnim.resolveEffectivePageAnim(mode, eInkGlobalMode = false),
            )
        }
        assertEquals(
            "全局电纸书模式下应保留滚动翻页模式",
            PageAnim.scrollPageAnim,
            PageAnim.resolveEffectivePageAnim(PageAnim.scrollPageAnim, eInkGlobalMode = true),
        )
        assertEquals(
            PageAnim.noAnim,
            PageAnim.resolveEffectivePageAnim(PageAnim.noAnim, eInkGlobalMode = true),
        )
    }

    @Test
    fun `全局电纸书模式下关闭顶栏实时背景采样与 Oxygen 默认色板覆盖`() {
        val scaffoldSource = repoSource("app/src/main/java/io/legado/app/ui/widget/components/AppScaffold.kt")
        assertTrue(
            "AppScaffold 原生背景采样入口未受 eInkGlobalMode 门控",
            scaffoldSource.contains("val nativeSamplingSupported = !eInkGlobalMode && !disableContentSampling"),
        )
        assertTrue(
            "AppScaffold Material 顶栏液态玻璃采样未受 eInkGlobalMode 门控",
            scaffoldSource.contains("val liquidGlassEnabled = !eInkGlobalMode && composeEngine == ComposeEngine.Material"),
        )

        val appThemeSource = repoSource("app/src/main/java/io/legado/app/ui/theme/AppTheme.kt")
        assertTrue(
            "AppTheme useBuiltInPalette 未在全局电纸书模式下关闭，Oxygen 默认色板会覆盖电纸书配色",
            appThemeSource.contains("val useBuiltInPalette = !themeSettings.useMiuixMonet && !appShellSettings.eInkGlobalMode && ("),
        )
    }

    private fun repoSource(relativePath: String): String {
        val direct = File(relativePath)
        val file = if (direct.exists()) direct else File("..", relativePath)
        return file.readText()
    }
}
