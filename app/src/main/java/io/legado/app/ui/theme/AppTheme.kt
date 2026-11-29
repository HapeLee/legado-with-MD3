package io.legado.app.ui.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Density
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.materialkolor.PaletteStyle
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.customColors
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import ui.feice.mochi.basic.mochiSheetBackdrop

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTheme(
    configuration: AppUiConfiguration,
    darkTheme: Boolean = configuration.isDarkTheme,
    applyBackground: Boolean = true,
    content: @Composable () -> Unit
) {
    val currentContent by rememberUpdatedState(content)
    val themedContent = remember { movableContentOf { currentContent() } }
    CompositionLocalProvider(LocalAppUiConfiguration provides configuration) {
        if (LocalInspectionMode.current) {
            AppThemePreview(darkTheme, applyBackground, themedContent)
        } else {
            AppThemeActual(configuration, darkTheme, applyBackground, themedContent)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppThemePreview(
    darkTheme: Boolean,
    applyBackground: Boolean,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme()
    val themeColors = LegadoThemeMode(
        colorScheme = colorScheme,
        isDark = darkTheme,
        seedColor = Color.Unspecified,
        paletteStyle = PaletteStyle.TonalSpot,
        themeMode = if (darkTheme) ColorSchemeMode.Dark else ColorSchemeMode.Light,
        useDynamicColor = false,
        composeEngine = ComposeEngine.Material
    )
    CompositionLocalProvider(
        LocalLegadoThemeColors provides themeColors,
    ) {
        MaterialThemeWrapper(
            themeColors = themeColors,
            customFontFamily = null,
            applyBackground = applyBackground,
            content = content
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppThemeActual(
    configuration: AppUiConfiguration,
    darkTheme: Boolean,
    applyBackground: Boolean,
    content: @Composable () -> Unit
) {
    val appShellSettings = configuration.appShell
    val themeSettings = configuration.theme
    val context = LocalContext.current
    
    // 1. 获取基础配置
    val appThemeMode = ThemeResolver.resolveThemeMode(themeSettings.appTheme)
    val effectiveDarkTheme = darkTheme
    val isPureBlack = themeSettings.isPureBlack
    val paletteStyleValue = themeSettings.paletteStyle
    val materialVersion = themeSettings.materialVersion
    val customContrast = themeSettings.customContrast
    val composeEngine = ThemeResolver.resolveComposeEngine(appShellSettings.composeEngine)
    // Oxygen 关闭「自定义主题色」时始终使用默认系列；COUI 保留 Dynamic 档内置预设。
    // 开启后首项
    // （AppThemeMode.Dynamic）恢复真正的系统动态取色，其余档位仍按 appTheme 正常解析。
    val useBuiltInPalette = !themeSettings.useMiuixMonet && !appShellSettings.eInkGlobalMode && (
        composeEngine == ComposeEngine.Oxygen ||
            composeEngine == ComposeEngine.Coui && appThemeMode == AppThemeMode.Dynamic
        )
    val customPrimary = themeSettings.customPrimary
    val customNightPrimary = themeSettings.customNightPrimary
    val appFontPath = themeSettings.appFontPath
    val currentDensity = LocalDensity.current
    val fontScale = resolveAppFontScale(appShellSettings.fontScale)
    val appDensity = remember(currentDensity.density, fontScale) {
        Density(currentDensity.density, fontScale)
    }

    // 2. 深度个性化配置
    val enableDeepPersonalization = themeSettings.enableDeepPersonalization
    val customColors = themeSettings.customColors(effectiveDarkTheme)

    // 3. 加载自定义字体
    val customFontFamily = rememberCustomFont(appFontPath)

    // 4. 解析配色方案 (Material 3 ColorScheme)
    val colorScheme = remember(
        context, appThemeMode, effectiveDarkTheme, isPureBlack, customPrimary, customNightPrimary,
        enableDeepPersonalization, customColors,
        paletteStyleValue, materialVersion, customContrast, composeEngine, useBuiltInPalette,
    ) {
        if (!useBuiltInPalette && appThemeMode == AppThemeMode.Custom &&
            enableDeepPersonalization &&
            customColors.hasCustomColor
        ) {
            val userPalette = UserColorPalette(
                primaryColor = if (customColors.primary != 0) Color(customColors.primary) else Color(0xFF6750A4),
                secondaryColor = if (customColors.secondary != 0) Color(customColors.secondary) else Color(0xFF625B71),
                backgroundColor = if (customColors.background != 0) Color(customColors.background) else Color(0xFFFEF7FF),
                primaryFontColor = if (customColors.primaryText != 0) Color(customColors.primaryText) else Color(0xFF1C1B1F),
                secondaryFontColor = if (customColors.secondaryText != 0) Color(customColors.secondaryText) else Color(0xFF49454F),
                labelContainerColor = if (customColors.labelContainer != 0) Color(customColors.labelContainer) else Color(0xFFF7F2FA)
            )
            generateColorScheme(userPalette, effectiveDarkTheme)
        } else {
            val customSeedColor = if (effectiveDarkTheme) customNightPrimary else customPrimary
            ThemeEngine.getColorScheme(
                context = context,
                mode = appThemeMode,
                darkTheme = effectiveDarkTheme,
                isAmoled = isPureBlack,
                paletteStyle = paletteStyleValue,
                materialVersion = materialVersion,
                customSeedColor = customSeedColor,
                customContrast = customContrast,
                composeEngine = composeEngine,
                useBuiltInPalette = useBuiltInPalette,
            )
        }
    }

    // 5. 确定种子颜色
    val themeSeedColor = remember(
        appThemeMode, colorScheme.primary, effectiveDarkTheme, customPrimary, customNightPrimary, useBuiltInPalette
    ) {
        if (!useBuiltInPalette && appThemeMode == AppThemeMode.Custom) {
            val seed = if (effectiveDarkTheme) customNightPrimary else customPrimary
            if (seed != 0) Color(seed) else colorScheme.primary
        } else {
            colorScheme.primary
        }
    }

    // 6. 构造 Legado 主题模式数据
    // themeMode 用 effectiveDarkTheme 归一化（System 已在上面解析成明确的深浅色），
    // 这样"跟随系统"和"深色"在系统深色下产生相等的 LegadoThemeMode，
    // staticCompositionLocalOf 不会触发全树重组
    val themeColors = remember(
        colorScheme, effectiveDarkTheme, themeSeedColor, paletteStyleValue, composeEngine,
        appThemeMode, useBuiltInPalette
    ) {
        val paletteStyle = ThemeResolver.resolvePaletteStyle(paletteStyleValue)
        val colorSchemeMode =
            if (effectiveDarkTheme) ColorSchemeMode.Dark else ColorSchemeMode.Light
        LegadoThemeMode(
            colorScheme = colorScheme,
            isDark = effectiveDarkTheme,
            seedColor = themeSeedColor,
            paletteStyle = paletteStyle,
            themeMode = colorSchemeMode,
            useDynamicColor = appThemeMode == AppThemeMode.Dynamic && !useBuiltInPalette,
            composeEngine = composeEngine
        )
    }

    val effectiveContent: @Composable () -> Unit = if (appShellSettings.eInkGlobalMode) {
        {
            CompositionLocalProvider(
                LocalIndication provides NoIndication,
                LocalRippleConfiguration provides null,
            ) {
                content()
            }
        }
    } else {
        content
    }

    // 7. 提供主题数据并根据引擎渲染
    CompositionLocalProvider(
        LocalLegadoThemeColors provides themeColors,
        LocalDensity provides appDensity,
    ) {
        when (themeColors.composeEngine) {
            ComposeEngine.Miuix -> {
                MiuixThemeWrapper(
                    themeColors = themeColors,
                    customFontFamily = customFontFamily,
                    applyBackground = applyBackground,
                    content = effectiveContent
                )
            }
            ComposeEngine.Mochi -> {
                val parentRegistry = LocalMochiBackdropRegistry.current
                val registry = parentRegistry ?: remember { MochiBackdropRegistry() }
                CompositionLocalProvider(LocalMochiBackdropRegistry provides registry) {
                    val themedContent: @Composable () -> Unit = {
                        MaterialThemeWrapper(themeColors, customFontFamily, applyBackground) {
                            ProvideMochiTheme(themeColors.colorScheme, themeColors.isDark, content = effectiveContent)
                        }
                    }
                    if (parentRegistry == null) {
                        val backdrop = registry.currentSheet?.let { Modifier.mochiSheetBackdrop(it) }
                        Box(backdrop ?: Modifier, propagateMinConstraints = true) { themedContent() }
                    } else {
                        themedContent()
                    }
                }
            }
            ComposeEngine.Oxygen, ComposeEngine.Material, ComposeEngine.Coui -> {
                MaterialThemeWrapper(
                    themeColors = themeColors,
                    customFontFamily = customFontFamily,
                    applyBackground = applyBackground,
                ) {
                    if (themeColors.composeEngine == ComposeEngine.Oxygen) {
                        ProvideOxygenTheme(useDefaultColors = useBuiltInPalette, content = effectiveContent)
                    } else if (themeColors.composeEngine == ComposeEngine.Coui && ThemeResolver.isCouiSupported()) {
                        ProvideCouiTheme(themeColors.isDark, useBuiltInPalette) {
                            if (appShellSettings.eInkGlobalMode) {
                                effectiveContent()
                            } else {
                                // COUI 菜单的玻璃材质要采样所属窗口的内容根；单参数版保留隔离，
                                // 与 Mochi 分支一样用 propagateMinConstraints 保持内容测量不变。
                                ProvideCouiMenuBackdrop { backdropModifier ->
                                    Box(backdropModifier, propagateMinConstraints = true) {
                                        effectiveContent()
                                    }
                                }
                            }
                        }
                    } else {
                        effectiveContent()
                    }
                }
            }
        }
    }
}

private object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        object : Modifier.Node() {}

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = System.identityHashCode(this)
}
