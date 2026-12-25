package io.legado.app.base

import android.animation.ValueAnimator
import android.content.ContentResolver
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.core.graphics.drawable.toDrawable
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.BuildConfig
import io.legado.app.constant.EventBus
import io.legado.app.constant.Theme
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.AppUiConfigurationGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.diffFrom
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.ui.book.read.eyeProtectionColorFilter
import io.legado.app.ui.book.read.rememberEyeProtectionActive
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.rememberOpaqueColorScheme
import io.legado.app.utils.LogUtils
import io.legado.app.utils.applyAppSystemBars
import io.legado.app.utils.disableAutoFill
import io.legado.app.utils.isNightMode
import io.legado.app.utils.observeEvent
import io.legado.app.utils.sysConfiguration
import io.legado.app.utils.themeColor
import io.legado.app.utils.windowSize
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import top.yukonga.miuix.kmp.theme.MiuixTheme

abstract class BaseComposeActivity(
    private val toolBarTheme: Theme = Theme.Auto,
    private val transparent: Boolean = false,
    private val imageBg: Boolean = true
) : AppCompatActivity() {

    private val appLocaleGateway by inject<AppLocaleGateway>()
    private val appUiConfigurationGateway by inject<AppUiConfigurationGateway>()
    private val themeSettingsGateway by inject<ThemeSettingsGateway>()
    private var lastUiConfiguration: AppUiConfiguration? = null
    private var latestSystemDarkTheme: Boolean? = null

    @Composable
    protected abstract fun Content()

    override fun onCreate(savedInstanceState: Bundle?) {
        window.decorView.disableAutoFill()
        AppContextWrapper.applyFont(this)

        super.onCreate(savedInstanceState)
        synchronizeSystemDarkTheme()
        lastUiConfiguration = appUiConfigurationGateway.currentConfiguration
        // Prevent ViewRootImpl from falling back to SOFT_INPUT_ADJUST_PAN on top of Compose IME insets.
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        setupSystemBar()
        // Compose 入口
        val initialUiConfiguration = appUiConfigurationGateway.currentConfiguration
        val initialThemeSettings = themeSettingsGateway.currentSettings
        if (initialUiConfiguration.appShell.eInkGlobalMode) {
            applyZeroActivityTransition(isOpen = true)
        }
        val durationScale = DynamicMotionDurationScale(
            contentResolver = contentResolver,
            initialDisabled = initialUiConfiguration.appShell.eInkGlobalMode,
        )
        window.decorView.compositionContext = window.decorView.createLifecycleAwareWindowRecomposer(
            coroutineContext = durationScale,
            lifecycle = lifecycle,
        )
        setContent {
            val uiConfiguration by appUiConfigurationGateway.configuration
                .collectAsStateWithLifecycle(initialUiConfiguration)
            SideEffect {
                durationScale.disableAnimations = uiConfiguration.appShell.eInkGlobalMode
            }
            AppTheme(configuration = uiConfiguration) {
                SyncWindowBackground()
                val themeSettings by themeSettingsGateway.settings
                    .collectAsStateWithLifecycle(initialThemeSettings)
                val eyeProtectionActive = rememberEyeProtectionActive(
                    enabled = themeSettings.eyeProtectionEnabled,
                    autoNight = themeSettings.eyeProtectionAutoNight,
                    isDark = uiConfiguration.isDarkTheme,
                    schedule = themeSettings.eyeProtectionSchedule,
                    startTime = themeSettings.eyeProtectionStartTime,
                    endTime = themeSettings.eyeProtectionEndTime,
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .eyeProtectionColorFilter(
                            enabled = eyeProtectionActive,
                            intensity = themeSettings.colorTemperature,
                        )
                ) {
                    Content()
                }
            }
        }

        if (imageBg) {
            upBackgroundImage()
        }

        observeLiveBus()
        observeAppUiConfiguration()
        traceConfiguration("onCreate")
    }

    override fun onStart() {
        // 息屏或退到后台时可能错过配置回调，在 Compose 恢复收集前校准系统模式。
        synchronizeSystemDarkTheme()
        super.onStart()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        synchronizeSystemDarkTheme()
        super.onConfigurationChanged(newConfig)
        // manifest 声明 locale/layoutDirection/screenLayout/uiMode configChanges 后，Compose 主壳
        // 可直接响应语言与深浅色变化，无需销毁 Activity。AppCompat 手动回调本方法时
        // 不会走 View 树分发，需要自己同步给 Compose（LocalConfiguration），并刷新
        // 系统栏与背景图。
        // 系统在窗口尺寸变化（小窗/分屏/全屏切换）时会重建 Activity 的 resources 配置，
        // onCreate 里写入的字体缩放被重置，需要重新应用。
        AppContextWrapper.applyFont(this)
        window.decorView.dispatchConfigurationChanged(newConfig)
        appLocaleGateway.synchronizeFromPlatform()
        setupSystemBar()
        if (imageBg) {
            upBackgroundImage()
        }
        traceConfiguration("onConfigurationChanged")
    }

    override fun onLocalesChanged(locales: LocaleListCompat) {
        super.onLocalesChanged(locales)
        appLocaleGateway.synchronizeFromPlatform()
    }

    private fun synchronizeSystemDarkTheme() {
        val nextSystemDark = sysConfiguration.isNightMode
        latestSystemDarkTheme = nextSystemDark
        appUiConfigurationGateway.synchronizeSystemDarkTheme(nextSystemDark)
        if (appUiConfigurationGateway.currentConfiguration.isSystemDarkTheme == nextSystemDark) {
            latestSystemDarkTheme = null
        }
    }

    protected fun isAppDarkTheme(): Boolean = resolveComposeAppDarkTheme(
        configuration = appUiConfigurationGateway.currentConfiguration,
        latestSystemDarkTheme = latestSystemDarkTheme,
    )

    open fun setupSystemBar() {
        applyAppSystemBars(
            isLightBar = !isAppDarkTheme(),
            showSystemBars = appUiConfigurationGateway.currentConfiguration.appShell.showStatusBar,
        )
    }

    private var windowBgImage: Bitmap? = null
    private var windowBgColor: Int? = null

    open fun upBackgroundImage() {
        val image = try {
            ThemeConfigStore.getBgImage(this, windowManager.windowSize)
        } catch (e: Exception) {
            LogUtils.e("UiConfiguration", "加载窗口背景图失败：${e.message}")
            null
        }
        // 从未设置背景图时保留原窗口背景；移除旧图或加载失败时仍需清除旧图。
        if (image == null && windowBgImage == null) return
        windowBgImage = image
        applyWindowBackground()
    }

    private fun applyWindowBackground() {
        val image = windowBgImage
        fun colorDrawable() =
            (windowBgColor ?: themeColor(com.google.android.material.R.attr.colorSurface)).toDrawable()

        val background = when (resolveWindowBackgroundMode(transparent, image?.hasAlpha())) {
            WindowBackgroundMode.Transparent -> Color.Transparent.toArgb().toDrawable()
            WindowBackgroundMode.Color -> colorDrawable()
            WindowBackgroundMode.Image -> checkNotNull(image).toDrawable(resources)
            WindowBackgroundMode.ImageOnColor -> LayerDrawable(
                arrayOf(colorDrawable(), checkNotNull(image).toDrawable(resources))
            )
        }
        window.setBackgroundDrawable(background)
    }

    /**
     * 窗口背景色与 Compose 主题背景色同步。
     * 窗口背景默认来自 XML 主题，与运行时计算的 Compose 主题色存在色差；
     * 转场淡出、启动交接等场景露出窗口背景时会出现颜色跳变。
     */
    @Composable
    private fun SyncWindowBackground() {
        if (transparent) return
        val color = windowBackgroundColor().toArgb()
        SideEffect {
            if (windowBgColor != color) {
                windowBgColor = color
                applyWindowBackground()
            }
        }
    }

    open fun observeLiveBus() {
        observeEvent<Boolean>(EventBus.NOTIFY_MAIN) {
            setupSystemBar()
        }
    }

    private fun observeAppUiConfiguration() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appUiConfigurationGateway.configuration.collect { configuration ->
                    val previous = lastUiConfiguration
                    lastUiConfiguration = configuration
                    if (latestSystemDarkTheme == configuration.isSystemDarkTheme) {
                        latestSystemDarkTheme = null
                    }
                    if (previous == null) return@collect
                    val diff = configuration.diffFrom(previous)
                    if (diff.fontScaleChanged) {
                        // Compose 树通过 AppTheme/ProvideAppDensity 自行响应；这里同步 resources
                        // 配置，供仍读取平台字体缩放的组件（三方弹窗内部、legacy View）使用。
                        AppContextWrapper.applyFont(this@BaseComposeActivity)
                    }
                    if (diff.windowChanged || configuration.isDarkTheme != previous.isDarkTheme) {
                        setupSystemBar()
                        if (imageBg) upBackgroundImage()
                    }
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        if (appUiConfigurationGateway.currentConfiguration.appShell.eInkGlobalMode) {
            applyZeroActivityTransition(isOpen = false)
        }
    }

    private fun applyZeroActivityTransition(isOpen: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                if (isOpen) OVERRIDE_TRANSITION_OPEN else OVERRIDE_TRANSITION_CLOSE,
                0,
                0,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onDestroy() {
        traceConfiguration(
            "onDestroy changingConfigurations=0x${changingConfigurations.toString(16)} " +
                "isChangingConfigurations=$isChangingConfigurations isFinishing=$isFinishing"
        )
        super.onDestroy()
    }

    private fun traceConfiguration(event: String) {
        if (!BuildConfig.DEBUG) return
        LogUtils.d(
            "UiConfiguration",
            "${javaClass.simpleName}@${System.identityHashCode(this)} $event",
        )
    }

    internal class DynamicMotionDurationScale(
        private val contentResolver: ContentResolver,
        initialDisabled: Boolean,
    ) : MotionDurationScale {
        @Volatile
        var disableAnimations: Boolean = initialDisabled

        override val scaleFactor: Float
            get() = if (disableAnimations) {
                0f
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ValueAnimator.getDurationScale()
            } else {
                runCatching {
                    Settings.Global.getFloat(
                        contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE,
                        1f,
                    )
                }.getOrDefault(1f)
            }
    }

}

internal enum class WindowBackgroundMode { Transparent, Color, Image, ImageOnColor }

/** [imageHasAlpha] 为 null 表示没有可用的背景图。 */
internal fun resolveWindowBackgroundMode(
    transparent: Boolean,
    imageHasAlpha: Boolean?,
): WindowBackgroundMode = when {
    imageHasAlpha == null -> if (transparent) WindowBackgroundMode.Transparent else WindowBackgroundMode.Color
    transparent || !imageHasAlpha -> WindowBackgroundMode.Image
    else -> WindowBackgroundMode.ImageOnColor
}

@Composable
internal fun windowBackgroundColor(): Color {
    val background = when (LegadoTheme.composeEngine) {
        ComposeEngine.Miuix -> MiuixTheme.colorScheme.surface
        ComposeEngine.Oxygen, ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui ->
            LegadoTheme.colorScheme.background
    }
    // 透明主题只让内容透出背景图，普通窗口需有不透明底色，避免滚动时残留上一帧。
    return if (background.alpha < 1f) {
        rememberOpaqueColorScheme().background.copy(alpha = 1f)
    } else {
        background
    }
}

internal fun resolveComposeAppDarkTheme(
    configuration: AppUiConfiguration,
    latestSystemDarkTheme: Boolean?,
): Boolean = configuration
    .copy(isSystemDarkTheme = latestSystemDarkTheme ?: configuration.isSystemDarkTheme)
    .isDarkTheme
