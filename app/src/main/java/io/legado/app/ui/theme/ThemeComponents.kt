package io.legado.app.ui.theme

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import io.legado.app.domain.model.settings.customColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import io.legado.app.ui.widget.components.AppGlassOverlayLayer
import io.legado.app.ui.widget.components.AppGlassOverlayState
import io.legado.app.ui.widget.components.LocalAppGlassOverlay
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors as MiuixColors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme as miuixDarkColorScheme
import top.yukonga.miuix.kmp.theme.defaultTextStyles
import top.yukonga.miuix.kmp.theme.lightColorScheme as miuixLightColorScheme
import java.io.File

@Composable
fun rememberCustomFont(fontPath: String?): FontFamily? {
    val context = LocalContext.current.applicationContext
    val path = fontPath?.takeIf(String::isNotBlank)
    val cachedFont = remember(path) {
        path?.let { synchronized(customFontCache) { customFontCache.get(it) } }
    }
    // 加载结果跨 path 保留：切换字体时旧字体一直用到新字体就位，
    // 中途不回落默认字体。
    var loadedFont by remember(context) { mutableStateOf<FontFamily?>(null) }
    LaunchedEffect(path, context) {
        if (path == null || cachedFont != null) return@LaunchedEffect
        loadedFont = withContext(Dispatchers.IO) {
            loadCustomFont(context, path)?.also { family ->
                // Font(File) 是 Blocking 加载策略：首次 resolve 同步读盘，且发生在
                // 文本布局线程。加载期在 IO 线程预热（Font 实例内部缓存构建好的
                // Typeface），冷启动/切换字体的首帧布局不再读盘；失败不抛出，
                // 届时组合内解析回落默认字体（与缺失字体同一兜底）
                runCatching { createFontFamilyResolver(context).preload(family) }
                synchronized(customFontCache) { customFontCache.put(path, family) }
            }
        }
    }
    // path 为空即"清除"，必须当帧生效，不能受 loadedFont 影响。
    return if (path == null) null else cachedFont ?: loadedFont
}

private val customFontCache = LruCache<String, FontFamily>(4)

// FontFamily(typeface) 对所有字重请求原样返回该 Typeface（LoadedFontFamily
// 不进 FontList 的 synthesizeTypeface 合成路径），Bold 样式会静默降为
// Regular；包成单 Normal 声明的 FontList 后，Bold 请求经 Typeface.create
// 合成假粗——与平台默认字体（FontFamily.Default）的加粗渲染同机制。
// internal 供单测锚定 FontList 构造形态
internal fun loadCustomFont(context: Context, fontPath: String): FontFamily? =
    runCatching {
        val uri = Uri.parse(fontPath)
        val fontFile = if (uri.scheme == "content") {
            // Font(fileDescriptor) 的实际读取在 Compose 解析期（懒加载），use
            // 关闭后的 PFD 会加载失败；历史 content:// 值复制到缓存文件走稳定
            // 的懒加载路径（现行选择流程 appFontPath 恒为 AppFontStore 拷贝
            // 的纯路径，不进本分支）
            val target = File(context.cacheDir, "appfont-${uri.hashCode()}.ttf")
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { input.copyTo(it) }
            } ?: return@runCatching null
            target
        } else {
            // 缺失文件回退 null（走系统默认字体）：Font(File) 构造不读盘，
            // 不在此拦截会把失败推迟到布局期
            uri.path?.let(::File)?.takeIf { it.isFile } ?: return@runCatching null
        }
        FontFamily(Font(fontFile))
    }.getOrNull()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiuixThemeWrapper(
    themeColors: LegadoThemeMode,
    customFontFamily: FontFamily?,
    applyBackground: Boolean = true,
    content: @Composable () -> Unit
) {
    val configuration = LocalAppUiConfiguration.current
    val themeSettings = configuration.theme
    val isEInkTheme = configuration.appShell.eInkGlobalMode || themeSettings.appTheme == "4"
    val useMiuixMonet = themeSettings.useMiuixMonet
    val paletteStyleValue = themeSettings.paletteStyle
    val materialVersion = themeSettings.materialVersion
    val darkTheme = themeColors.isDark

    // AppTheme has already resolved system mode to an explicit light/dark value.
    // Do not pass System/MonetSystem to Miuix here: MainActivity handles uiMode
    // changes without recreation, so Miuix must not read a second, stale system mode.
    // Miuix only applies keyColor in Monet modes. Keep its built-in Light/Dark
    // palette until the user explicitly enables useMiuixMonet, except in E-Ink mode
    // where monochrome high-contrast colors must override the default blue accent.
    val miuixColorSchemeMode = remember(darkTheme, useMiuixMonet, isEInkTheme) {
        when {
            isEInkTheme && darkTheme -> ColorSchemeMode.Dark
            isEInkTheme -> ColorSchemeMode.Light
            useMiuixMonet && darkTheme -> ColorSchemeMode.MonetDark
            useMiuixMonet -> ColorSchemeMode.MonetLight
            darkTheme -> ColorSchemeMode.Dark
            else -> ColorSchemeMode.Light
        }
    }
    val miuixPaletteStyle = remember(paletteStyleValue) {
        ThemeResolver.resolveMiuixPaletteStyle(paletteStyleValue)
    }
    val miuixColorSpec = remember(materialVersion, paletteStyleValue) {
        ThemeResolver.resolveMiuixColorSpec(materialVersion, paletteStyleValue)
    }

    val keyColor = themeColors.seedColor

    val controller = remember(
        miuixColorSchemeMode,
        useMiuixMonet,
        isEInkTheme,
        keyColor,
        miuixPaletteStyle,
        miuixColorSpec,
        darkTheme
    ) {
        if (isEInkTheme) {
            ThemeController(
                colorSchemeMode = miuixColorSchemeMode,
                lightColors = miuixEInkLightColors(),
                darkColors = miuixEInkDarkColors(),
                isDark = darkTheme,
            )
        } else if (useMiuixMonet) {
            ThemeController(
                colorSchemeMode = miuixColorSchemeMode,
                keyColor = keyColor,
                paletteStyle = miuixPaletteStyle,
                colorSpec = miuixColorSpec,
                isDark = darkTheme
            )
        } else {
            ThemeController(
                colorSchemeMode = miuixColorSchemeMode,
                isDark = darkTheme
            )
        }
    }

    val miuixTextStyles = remember(customFontFamily) {
        defaultTextStyles()
            .withFont(customFontFamily)
            .withMaterialLineHeights()
    }

    MiuixTheme(
        controller = controller,
        textStyles = miuixTextStyles,
    ) {
        val miuixStyles = MiuixTheme.textStyles
        val legadoTypography = remember(miuixStyles, customFontFamily) {
            miuixStylesToM3Typography(miuixStyles)
                .toLegadoTypography()
                .withFont(customFontFamily)
        }

        val miuixColorScheme = MiuixTheme.colorScheme
        val customColors = themeSettings.customColors(darkTheme)
        val isDeepPersonalizationActive =
            themeSettings.appTheme == "12" && themeSettings.enableDeepPersonalization
        // MiuixTheme keeps one Colors instance and updates its state-backed fields in place.
        // Caching by miuixColorScheme would therefore retain an obsolete LegadoColorScheme
        // after a light/dark change.
        val mappedColorScheme = run {
            val customBgColor = if (isDeepPersonalizationActive && customColors.background != 0) {
                Color(customColors.background)
            } else {
                miuixColorScheme.background
            }
            val customFontColor = if (isDeepPersonalizationActive && customColors.primaryText != 0) {
                Color(customColors.primaryText)
            } else {
                miuixColorScheme.onSurface
            }

            LegadoColorScheme(
                primary = miuixColorScheme.primary,
                onPrimary = miuixColorScheme.onPrimary,
                primaryContainer = miuixColorScheme.primaryContainer,
                onPrimaryContainer = miuixColorScheme.onPrimaryContainer,
                inversePrimary = miuixColorScheme.primaryVariant,

                secondary = miuixColorScheme.secondary,
                onSecondary = miuixColorScheme.onSecondary,
                secondaryContainer = miuixColorScheme.secondaryContainer,
                onSecondaryContainer = miuixColorScheme.onSecondaryContainer,

                tertiary = miuixColorScheme.primary,
                onTertiary = miuixColorScheme.onPrimary,
                tertiaryContainer = miuixColorScheme.primaryContainer,
                onTertiaryContainer = miuixColorScheme.primaryVariant,

                background = customBgColor,
                onBackground = customFontColor,

                surface = miuixColorScheme.surface,
                onSurface = customFontColor,
                surfaceVariant = miuixColorScheme.surfaceVariant,
                onSurfaceVariant = customFontColor,
                surfaceTint = miuixColorScheme.primary,
                inverseSurface = miuixColorScheme.onSurface,
                inverseOnSurface = miuixColorScheme.surface,

                error = miuixColorScheme.error,
                onError = miuixColorScheme.onError,
                errorContainer = miuixColorScheme.errorContainer,
                onErrorContainer = miuixColorScheme.onErrorContainer,

                outline = miuixColorScheme.outline,
                outlineVariant = if (isEInkTheme) {
                    miuixColorScheme.outline
                } else {
                    miuixColorScheme.secondary.copy(alpha = 0.32f)
                },
                scrim = miuixColorScheme.windowDimming,

                surfaceBright = miuixColorScheme.surface,
                surfaceDim = miuixColorScheme.background,
                surfaceContainer = miuixColorScheme.surfaceContainer,
                surfaceContainerHigh = miuixColorScheme.surfaceContainerHigh,
                surfaceContainerHighest = miuixColorScheme.surfaceContainerHighest,
                surfaceContainerLow = miuixColorScheme.surfaceContainer,
                surfaceContainerLowest = miuixColorScheme.background,

                primaryFixed = miuixColorScheme.primaryContainer,
                primaryFixedDim = miuixColorScheme.primary,
                onPrimaryFixed = miuixColorScheme.onPrimaryContainer,
                onPrimaryFixedVariant = miuixColorScheme.onPrimary,
                secondaryFixed = miuixColorScheme.secondaryContainer,
                secondaryFixedDim = miuixColorScheme.secondary,
                onSecondaryFixed = miuixColorScheme.onSecondaryContainer,
                onSecondaryFixedVariant = miuixColorScheme.onSecondary,
                tertiaryFixed = miuixColorScheme.tertiaryContainer,
                tertiaryFixedDim = miuixColorScheme.tertiaryContainerVariant,
                onTertiaryFixed = miuixColorScheme.onTertiaryContainer,
                onTertiaryFixedVariant = miuixColorScheme.onTertiaryContainer,

                cardContainer = miuixColorScheme.surfaceContainer,
                onCardContainer = miuixColorScheme.onSurface,
                onSheetContent = miuixColorScheme.surface.copy(alpha = 0.5f),
                cardPrimaryContainer = miuixColorScheme.primary.copy(alpha = 0.1f)
                    .compositeOver(miuixColorScheme.surface),
                surfaceInput = if (themeSettings.bookInfoInputColor != 0) {
                    Color(themeSettings.bookInfoInputColor)
                } else {
                    Color.Unspecified
                }
            )
        }

        val glassOverlay = if (!isEInkTheme && themeSettings.useHyperOs4Components && applyBackground &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            remember { AppGlassOverlayState() }
        } else null

        CompositionLocalProvider(
            LocalLegadoTypography provides legadoTypography,
            LocalLegadoColorScheme provides mappedColorScheme,
            LocalHasMiuixPopupHost provides (glassOverlay != null),
            LocalMiuixBarBackdrop provides glassOverlay?.backdrop,
            LocalAppGlassOverlay provides glassOverlay,
        ) {
            if (glassOverlay != null) {
                Box(Modifier.fillMaxSize()) {
                    MiuixScaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = Color.Transparent,
                        contentWindowInsets = WindowInsets(0),
                    ) {
                        AppBackground(darkTheme = darkTheme) { content() }
                    }
                    // Menus opened inside a native sheet or dialog must draw above that surface.
                    AppGlassOverlayLayer(glassOverlay)
                }
            } else if (applyBackground) {
                AppBackground(darkTheme = darkTheme) { content() }
            } else {
                content()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MaterialThemeWrapper(
    themeColors: LegadoThemeMode,
    customFontFamily: FontFamily?,
    applyBackground: Boolean = true,
    content: @Composable () -> Unit
) {
    val themeSettings = LocalAppUiConfiguration.current.theme
    val darkTheme = themeColors.isDark
    val colorScheme = themeColors.colorScheme
    
    val materialTypography = remember(customFontFamily) {
        val base = Typography()
        if (customFontFamily != null) {
            base.copy(
                headlineLarge = base.headlineLarge.copy(fontFamily = customFontFamily),
                headlineMedium = base.headlineMedium.copy(fontFamily = customFontFamily),
                headlineSmall = base.headlineSmall.copy(fontFamily = customFontFamily),
                titleLarge = base.titleLarge.copy(fontFamily = customFontFamily),
                titleMedium = base.titleMedium.copy(fontFamily = customFontFamily),
                titleSmall = base.titleSmall.copy(fontFamily = customFontFamily),
                bodyLarge = base.bodyLarge.copy(fontFamily = customFontFamily),
                bodyMedium = base.bodyMedium.copy(fontFamily = customFontFamily),
                bodySmall = base.bodySmall.copy(fontFamily = customFontFamily),
                labelLarge = base.labelLarge.copy(fontFamily = customFontFamily),
                labelMedium = base.labelMedium.copy(fontFamily = customFontFamily),
                labelSmall = base.labelSmall.copy(fontFamily = customFontFamily)
            )
        } else {
            base
        }
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        typography = materialTypography,
        motionScheme = MotionScheme.expressive(),
        shapes = Shapes()
    ) {
        val legadoTypography = remember(materialTypography, customFontFamily) {
            materialTypography.toLegadoTypography().withFont(customFontFamily)
        }
        val surfaceInput = themeSettings.bookInfoInputColor
            .takeIf { it != 0 }
            ?.let(::Color)
            ?: Color.Unspecified
        val semanticColors = remember(colorScheme, surfaceInput) {
            colorScheme.toLegadoColorScheme(
                customBgColor = colorScheme.background,
                customFontColor = colorScheme.onSurface,
                customTopBarColor = colorScheme.surface,
                customNavBarColor = colorScheme.surface,
                surfaceInput = surfaceInput,
            )
        }

        CompositionLocalProvider(
            LocalLegadoTypography provides legadoTypography,
            LocalLegadoColorScheme provides semanticColors
        ) {
            if (applyBackground) AppBackground(darkTheme = darkTheme) { content() } else content()
        }
    }
}

internal fun miuixEInkLightColors(): MiuixColors = miuixLightColorScheme(
    primary = Color.Black,
    onPrimary = Color.White,
    primaryVariant = Color.Black,
    onPrimaryVariant = Color.White,
    disabledPrimary = Color(0xFFBDBDBD),
    disabledOnPrimary = Color(0xFFF5F5F5),
    disabledPrimaryButton = Color(0xFFBDBDBD),
    disabledOnPrimaryButton = Color.White,
    disabledPrimarySlider = Color(0xFFBDBDBD),
    primaryContainer = Color.Black,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFE0E0E0),
    onSecondary = Color.Black,
    secondaryVariant = Color(0xFFEBEBEB),
    onSecondaryVariant = Color.Black,
    disabledSecondary = Color(0xFFF0F0F0),
    disabledOnSecondary = Color(0xFF9E9E9E),
    disabledSecondaryVariant = Color(0xFFF2F2F2),
    disabledOnSecondaryVariant = Color(0xFF9E9E9E),
    secondaryContainer = Color(0xFF808080),
    onSecondaryContainer = Color.White,
    secondaryContainerVariant = Color(0xFFE0E0E0),
    onSecondaryContainerVariant = Color.Black,
    tertiaryContainer = Color(0xFFEAEAEA),
    onTertiaryContainer = Color.Black,
    tertiaryContainerVariant = Color(0xFFEAEAEA),
    background = Color.White,
    onBackground = Color.Black,
    onBackgroundVariant = Color(0xFF424242),
    surface = Color.White,
    onSurface = Color.Black,
    surfaceVariant = Color.White,
    onSurfaceSecondary = Color(0xCC000000),
    onSurfaceVariantSummary = Color(0x99000000),
    onSurfaceVariantActions = Color(0x8A000000),
    disabledOnSurface = Color(0xFF8C8C8C),
    surfaceContainer = Color.White,
    onSurfaceContainer = Color.Black,
    onSurfaceContainerVariant = Color(0xFF616161),
    surfaceContainerHigh = Color(0xFFF0F0F0),
    onSurfaceContainerHigh = Color(0xFF424242),
    surfaceContainerHighest = Color(0xFFE0E0E0),
    onSurfaceContainerHighest = Color.Black,
    outline = Color.Black,
    dividerLine = Color(0xFFBDBDBD),
    windowDimming = Color.Black.copy(alpha = 0.25f),
    sliderKeyPoint = Color(0xFF616161),
    sliderKeyPointForeground = Color.Black,
    sliderBackground = Color(0x1F000000),
)

internal fun miuixEInkDarkColors(): MiuixColors = miuixDarkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    primaryVariant = Color.White,
    onPrimaryVariant = Color.Black,
    disabledPrimary = Color(0xFF555555),
    disabledOnPrimary = Color(0xFF1F1F1F),
    disabledPrimaryButton = Color(0xFF555555),
    disabledOnPrimaryButton = Color.Black,
    disabledPrimarySlider = Color(0xFF555555),
    primaryContainer = Color.White,
    onPrimaryContainer = Color.Black,
    secondary = Color(0xFF424242),
    onSecondary = Color.White,
    secondaryVariant = Color(0xFF2E2E2E),
    onSecondaryVariant = Color.White,
    disabledSecondary = Color(0xFF2B2B2B),
    disabledOnSecondary = Color(0xFF757575),
    disabledSecondaryVariant = Color(0xFF2B2B2B),
    disabledOnSecondaryVariant = Color(0xFF757575),
    secondaryContainer = Color(0xFF808080),
    onSecondaryContainer = Color.White,
    secondaryContainerVariant = Color(0xFF3A3A3A),
    onSecondaryContainerVariant = Color.White,
    tertiaryContainer = Color(0xFF2A2A2A),
    onTertiaryContainer = Color.White,
    tertiaryContainerVariant = Color(0xFF3A3A3A),
    background = Color.Black,
    onBackground = Color.White,
    onBackgroundVariant = Color(0xFFC4C7C5),
    surface = Color.Black,
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1E1E1E),
    onSurfaceSecondary = Color(0xCCFFFFFF),
    onSurfaceVariantSummary = Color(0xB3FFFFFF),
    onSurfaceVariantActions = Color(0x99FFFFFF),
    disabledOnSurface = Color(0xFF757575),
    surfaceContainer = Color.Black,
    onSurfaceContainer = Color.White,
    onSurfaceContainerVariant = Color(0xFFA0A0A0),
    surfaceContainerHigh = Color(0xFF1E1E1E),
    onSurfaceContainerHigh = Color(0xFFBDBDBD),
    surfaceContainerHighest = Color(0xFF2C2C2C),
    onSurfaceContainerHighest = Color.White,
    outline = Color(0xFF8E918F),
    dividerLine = Color(0xFF444846),
    windowDimming = Color.Black.copy(alpha = 0.5f),
    sliderKeyPoint = Color(0xFFBDBDBD),
    sliderKeyPointForeground = Color.White,
    sliderBackground = Color(0x2EFFFFFF),
)
