package io.legado.app.ui.config.themeConfig

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.CoverSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ThemeSettingsGateway
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.CoverSettings
import io.legado.app.domain.model.settings.ThemeSettings
import io.legado.app.ui.main.MainDestination
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.inputStream
import io.legado.app.utils.openInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.Uuid

class ThemeConfigViewModel(
    private val appShellSettingsGateway: AppShellSettingsGateway,
    private val coverSettingsGateway: CoverSettingsGateway,
    private val readSettingsGateway: ReadSettingsGateway,
    private val themeSettingsGateway: ThemeSettingsGateway,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ThemeConfigUiState(
            appShell = appShellSettingsGateway.currentSettings,
            theme = themeSettingsGateway.currentSettings,
        )
    )
    val uiState = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<ThemeConfigEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    private var fontJob: Job? = null

    init {
        viewModelScope.launch {
            appShellSettingsGateway.settings.collect { settings ->
                _uiState.update { it.copy(appShell = settings) }
            }
        }
        viewModelScope.launch {
            themeSettingsGateway.settings.collect { settings ->
                _uiState.update { it.copy(theme = settings) }
            }
        }
        viewModelScope.launch {
            readSettingsGateway.settings.collect { settings ->
                _uiState.update { it.copy(fontFolder = settings.fontFolder) }
            }
        }
    }

    fun onIntent(intent: ThemeConfigIntent) {
        when (intent) {
            is ThemeConfigIntent.UpdateTheme -> updateTheme(intent.transform)
            is ThemeConfigIntent.ShowSheet ->
                _uiState.update { it.copy(activeSheet = intent.sheet) }
            ThemeConfigIntent.DismissSheet ->
                _uiState.update { it.copy(activeSheet = null) }
            is ThemeConfigIntent.ShowDialog ->
                _uiState.update { it.copy(activeDialog = intent.dialog) }
            ThemeConfigIntent.DismissDialog ->
                _uiState.update { it.copy(activeDialog = null) }
            ThemeConfigIntent.ResetDefaults -> resetDefaults()
            is ThemeConfigIntent.SelectTheme -> selectTheme(intent.value)
            is ThemeConfigIntent.SetThemeMode -> updateAppShell(
                transform = { it.copy(themeMode = intent.value) },
                effect = ThemeConfigEffect.ApplyDayNight,
            )
            is ThemeConfigIntent.SetComposeEngine -> updateAppShell {
                it.copy(composeEngine = intent.value)
            }
            is ThemeConfigIntent.SetEInkGlobalMode -> updateAppShell {
                it.copy(eInkGlobalMode = intent.enabled)
            }
            is ThemeConfigIntent.SetNavigationAnimationStyle -> updateAppShell {
                it.copy(navigationAnimationStyle = intent.style)
            }
            is ThemeConfigIntent.SetTextAnimationLevel -> updateAppShell {
                it.copy(textAnimationLevel = intent.level)
            }
            is ThemeConfigIntent.SetPredictiveBackEnabled -> updateAppShell {
                it.copy(predictiveBackEnabled = intent.enabled)
            }
            is ThemeConfigIntent.SetReaderSharedElementEnabled -> updateAppShell {
                it.copy(readerSharedElementEnabled = intent.enabled)
            }
            is ThemeConfigIntent.SetFontScale -> updateAppShell {
                it.copy(fontScale = intent.value)
            }
            is ThemeConfigIntent.SetShowStatusBar -> updateAppShell(
                transform = { it.copy(showStatusBar = intent.visible) },
                effect = ThemeConfigEffect.NotifyMain,
            )
            is ThemeConfigIntent.SetShowBottomView -> updateAppShell {
                it.copy(showBottomView = intent.visible)
            }
            is ThemeConfigIntent.SetUsePagerTopBar -> updateAppShell {
                it.copy(usePagerTopBar = intent.enabled)
            }
            is ThemeConfigIntent.SetUseFloatingBottomBar -> updateAppShell {
                it.copy(useFloatingBottomBar = intent.enabled)
            }
            is ThemeConfigIntent.SetUseFloatingBottomBarLiquidGlass -> updateAppShell {
                it.copy(useFloatingBottomBarLiquidGlass = intent.enabled)
            }
            is ThemeConfigIntent.SetTabletInterface -> updateAppShell {
                it.copy(tabletInterface = intent.value)
            }
            is ThemeConfigIntent.SetMultiPaneMode -> updateAppShell {
                it.copy(multiPaneMode = intent.value)
            }
            is ThemeConfigIntent.SetLabelVisibilityMode -> updateAppShell {
                it.copy(labelVisibilityMode = intent.value)
            }
            is ThemeConfigIntent.SetMiuixMonet -> setMiuixMonet(intent.enabled)
            is ThemeConfigIntent.SetDynamicColors -> setDynamicColors(intent.enabled)
            is ThemeConfigIntent.SetBlurEnabled -> setBlurEnabled(intent.enabled)
            is ThemeConfigIntent.SetMainDestinationVisible -> setMainDestinationVisible(intent)
            is ThemeConfigIntent.SetMainNavigationOrder -> updateAppShell {
                it.copy(mainNavigationOrder = intent.routes)
            }
            is ThemeConfigIntent.SetDefaultHomePage -> updateAppShell {
                it.copy(defaultHomePage = intent.route)
            }
            is ThemeConfigIntent.SelectLauncherIcon -> selectLauncherIcon(intent.value)
            is ThemeConfigIntent.SelectNavigationIcon -> selectNavigationIcon(intent)
            is ThemeConfigIntent.RequestNavigationIcon -> _effects.tryEmit(
                ThemeConfigEffect.OpenNavigationIcon(intent.destination)
            )
            is ThemeConfigIntent.RequestBackgroundImage -> _effects.tryEmit(
                ThemeConfigEffect.OpenBackgroundImage(intent.dark)
            )
            is ThemeConfigIntent.SelectBackground -> setBackground(intent.uri, intent.dark)
            is ThemeConfigIntent.RemoveBackground -> removeBackground(intent.dark)
            is ThemeConfigIntent.RequestContainerBackgroundImage -> _effects.tryEmit(ThemeConfigEffect.OpenContainerBackgroundImage(intent.target, intent.dark))
            is ThemeConfigIntent.SelectContainerBackground -> setContainerBackground(
                uriString = intent.uri,
                target = intent.target,
                dark = intent.dark,
            )
            is ThemeConfigIntent.RemoveContainerBackground -> removeContainerBackground(
                target = intent.target,
                dark = intent.dark,
            )
            is ThemeConfigIntent.SelectAppFont -> setAppFont(intent.file)
            ThemeConfigIntent.ClearAppFont -> clearAppFont()
            is ThemeConfigIntent.SetFontFolder -> viewModelScope.launch {
                readSettingsGateway.update { it.copy(fontFolder = intent.path) }
            }
            ThemeConfigIntent.RequestFontFolder -> _effects.tryEmit(ThemeConfigEffect.OpenFontFolder)
            is ThemeConfigIntent.RequestTimePicker -> _uiState.update {
                it.copy(
                    activeDialog = ThemeConfigDialog.TimePicker(
                        field = intent.field,
                        currentValue = intent.currentValue,
                    )
                )
            }
            is ThemeConfigIntent.SetTime -> setTime(intent.field, intent.value)
            ThemeConfigIntent.DismissRefactorTip -> updateTheme {
                it.copy(showRefactorTip = false)
            }
        }
    }

    private fun updateAppShell(
        effect: ThemeConfigEffect? = null,
        transform: (AppShellSettings) -> AppShellSettings,
    ) {
        viewModelScope.launch {
            appShellSettingsGateway.update(transform)
            effect?.let(_effects::tryEmit)
        }
    }

    private fun updateTheme(transform: (ThemeSettings) -> ThemeSettings) {
        viewModelScope.launch { themeSettingsGateway.update(transform) }
    }

    private fun resetDefaults() {
        viewModelScope.launch(Dispatchers.IO) {
            val defaultShell = AppShellSettings()
            val defaultCover = CoverSettings()
            val defaultTheme = ThemeSettings()
            val currentTheme = _uiState.value.theme

            listOf(
                currentTheme.backgroundImageLight,
                currentTheme.backgroundImageDark,
                currentTheme.largeContainerBackgroundImageLight,
                currentTheme.largeContainerBackgroundImageDark,
                currentTheme.itemBackgroundImageLight,
                currentTheme.itemBackgroundImageDark,
            )
                .filterNotNull()
                .map(::File)
                .filter { it.absolutePath.startsWith(appCtx.externalFiles.absolutePath) }
                .forEach { it.delete() }
            // 图标文件现在按内容摘要命名，直接清空整个目录
            File(appCtx.filesDir, "nav_icons").deleteRecursively()
            currentTheme.appFontPath?.let { path ->
                File(path)
                    .takeIf { it.absolutePath.startsWith(appCtx.filesDir.absolutePath) }
                    ?.delete()
            }

            appShellSettingsGateway.update { defaultShell }
            coverSettingsGateway.update { defaultCover }
            themeSettingsGateway.update { defaultTheme }
            _effects.tryEmit(ThemeConfigEffect.ApplyDayNight)
            _effects.tryEmit(ThemeConfigEffect.NotifyMain)
            _effects.tryEmit(ThemeConfigEffect.ChangeLauncherIcon(defaultShell.launcherIcon))
            _effects.tryEmit(ThemeConfigEffect.ShowToast(R.string.theme_config_reset_success))
            _uiState.update { it.copy(activeDialog = null) }
        }
    }

    private fun selectTheme(value: String) {
        val theme = _uiState.value.theme
        if (value == "13" &&
            (theme.backgroundImageLight.isNullOrEmpty() || theme.backgroundImageDark.isNullOrEmpty())
        ) {
            _effects.tryEmit(ThemeConfigEffect.ShowToast(R.string.transparent_theme_alarm))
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

    private fun setMiuixMonet(enabled: Boolean) {
        viewModelScope.launch {
            themeSettingsGateway.update {
                it.copy(
                    useMiuixMonet = enabled,
                    appTheme = if (enabled && it.appTheme != "0" && it.appTheme != "12") {
                        "0"
                    } else {
                        it.appTheme
                    },
                )
            }
        }
    }

    private fun setDynamicColors(enabled: Boolean) {
        val value = if (enabled) "0" else "12"
        if (value != _uiState.value.theme.appTheme) selectTheme(value)
    }

    private fun setBlurEnabled(enabled: Boolean) {
        viewModelScope.launch {
            themeSettingsGateway.update {
                it.copy(
                    enableBlur = enabled,
                    enableProgressiveBlur = if (enabled) {
                        it.enableProgressiveBlur
                    } else {
                        false
                    },
                )
            }
        }
    }

    private fun setMainDestinationVisible(intent: ThemeConfigIntent.SetMainDestinationVisible) {
        val transform: (AppShellSettings) -> AppShellSettings = when (intent.route) {
            MainDestination.Home.route -> { current ->
                current.copy(
                    showHome = intent.visible,
                    defaultHomePage = current.fallbackHomePage(intent),
                )
            }
            MainDestination.Explore.route -> { current ->
                current.copy(
                    showDiscovery = intent.visible,
                    defaultHomePage = current.fallbackHomePage(intent),
                )
            }
            MainDestination.Rss.route -> { current ->
                current.copy(
                    showRss = intent.visible,
                    defaultHomePage = current.fallbackHomePage(intent),
                )
            }
            else -> return
        }
        updateAppShell(transform = transform)
    }

    private fun AppShellSettings.fallbackHomePage(
        intent: ThemeConfigIntent.SetMainDestinationVisible,
    ): String = if (!intent.visible && defaultHomePage == intent.route) {
        MainDestination.Bookshelf.route
    } else {
        defaultHomePage
    }

    private fun selectLauncherIcon(value: String) {
        viewModelScope.launch {
            appShellSettingsGateway.update { it.copy(launcherIcon = value) }
            _effects.tryEmit(ThemeConfigEffect.ChangeLauncherIcon(value))
        }
    }

    private fun selectNavigationIcon(intent: ThemeConfigIntent.SelectNavigationIcon) {
        val field = navIconFields[intent.destination] ?: return
        val current = appShellSettingsGateway.currentSettings
        val oldPath = field.read(current)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                // 文件按内容摘要命名，多个槽位可能引用同一文件；
                // 只有不再被任何槽位引用时才删除，避免误删共享图片。
                if (oldPath.isNotEmpty() && oldPath != intent.path &&
                    current.navIconFileUsage(oldPath) <= 1
                ) {
                    File(oldPath).delete()
                }
            }
            appShellSettingsGateway.update { settings -> field.write(settings, intent.path) }
        }
    }

    private fun AppShellSettings.navIconFileUsage(path: String): Int = listOf(
        navIconHome,
        navIconBookshelf,
        navIconExplore,
        navIconRss,
        navIconMy,
        navIconHomeSelected,
        navIconBookshelfSelected,
        navIconExploreSelected,
        navIconRssSelected,
        navIconMySelected,
        navIconHomeNight,
        navIconBookshelfNight,
        navIconExploreNight,
        navIconRssNight,
        navIconMyNight,
        navIconHomeNightSelected,
        navIconBookshelfNightSelected,
        navIconExploreNightSelected,
        navIconRssNightSelected,
        navIconMyNightSelected,
    ).count { it == path }

    private fun setTime(field: ThemeTimeField, value: String) {
        updateTheme {
            when (field) {
                ThemeTimeField.EyeProtectionStart -> it.copy(eyeProtectionStartTime = value)
                ThemeTimeField.EyeProtectionEnd -> it.copy(eyeProtectionEndTime = value)
            }
        }
    }

    private fun setBackground(uriString: String, dark: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val preferenceKey = if (dark) PreferKey.bgImageN else PreferKey.bgImage
                updateBackgroundPath(
                    dark = dark,
                    newPath = copyBackgroundImage(uriString, preferenceKey),
                )
            }.onFailure(Throwable::printStackTrace)
        }
    }

    private fun setContainerBackground(
        uriString: String,
        target: ContainerBackgroundTarget,
        dark: Boolean,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val folderName = buildString {
                    append("container_background/")
                    append(if (target == ContainerBackgroundTarget.LargeContainer) "large" else "item")
                    append(if (dark) "_dark" else "_light")
                }
                val newPath = copyBackgroundImage(uriString, folderName)
                val oldPath = when (target) {
                    ContainerBackgroundTarget.LargeContainer -> if (dark) {
                        _uiState.value.theme.largeContainerBackgroundImageDark
                    } else {
                        _uiState.value.theme.largeContainerBackgroundImageLight
                    }
                    ContainerBackgroundTarget.Item -> if (dark) {
                        _uiState.value.theme.itemBackgroundImageDark
                    } else {
                        _uiState.value.theme.itemBackgroundImageLight
                    }
                }
                themeSettingsGateway.update { theme ->
                    when (target) {
                        ContainerBackgroundTarget.LargeContainer -> if (dark) {
                            theme.copy(largeContainerBackgroundImageDark = newPath)
                        } else {
                            theme.copy(largeContainerBackgroundImageLight = newPath)
                        }
                        ContainerBackgroundTarget.Item -> if (dark) {
                            theme.copy(itemBackgroundImageDark = newPath)
                        } else {
                            theme.copy(itemBackgroundImageLight = newPath)
                        }
                    }
                }
                deleteOwnedBackground(oldPath, newPath)
            }.onFailure(Throwable::printStackTrace)
        }
    }

    private fun copyBackgroundImage(uriString: String, folderName: String): String {
        val uri = Uri.parse(uriString)
        val fileDoc = FileDoc.fromUri(uri, false)
        val suffix = if (fileDoc.name.endsWith(".9.png", ignoreCase = true)) {
            "9.png"
        } else {
            fileDoc.name.substringAfterLast(".", "jpg")
        }
        val md5 = uri.inputStream(appCtx).getOrThrow().use(MD5Utils::md5Encode)
        val file = File(File(appCtx.externalFiles, folderName), "$md5.$suffix")
        if (!file.exists()) {
            FileUtils.createFileIfNotExist(file.absolutePath)
            uri.inputStream(appCtx).getOrThrow().use { input ->
                FileOutputStream(file).use(input::copyTo)
            }
        }
        return file.absolutePath
    }

    private fun removeContainerBackground(
        target: ContainerBackgroundTarget,
        dark: Boolean,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var oldPath: String? = null
            themeSettingsGateway.update { theme ->
                when (target) {
                    ContainerBackgroundTarget.LargeContainer -> if (dark) {
                        oldPath = theme.largeContainerBackgroundImageDark
                        theme.copy(largeContainerBackgroundImageDark = null)
                    } else {
                        oldPath = theme.largeContainerBackgroundImageLight
                        theme.copy(largeContainerBackgroundImageLight = null)
                    }
                    ContainerBackgroundTarget.Item -> if (dark) {
                        oldPath = theme.itemBackgroundImageDark
                        theme.copy(itemBackgroundImageDark = null)
                    } else {
                        oldPath = theme.itemBackgroundImageLight
                        theme.copy(itemBackgroundImageLight = null)
                    }
                }
            }
            deleteOwnedBackground(oldPath, null)
        }
    }

    private fun deleteOwnedBackground(oldPath: String?, newPath: String?) {
        if (oldPath == null || oldPath == newPath) return
        File(oldPath)
            .takeIf { it.absolutePath.startsWith(appCtx.externalFiles.absolutePath) }
            ?.delete()
    }

    private fun removeBackground(dark: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { updateBackgroundPath(dark, null) }
    }

    private suspend fun updateBackgroundPath(dark: Boolean, newPath: String?) {
        val oldPath = if (dark) {
            _uiState.value.theme.backgroundImageDark
        } else {
            _uiState.value.theme.backgroundImageLight
        }
        deleteOwnedBackground(oldPath, newPath)
        themeSettingsGateway.update {
            if (dark) it.copy(backgroundImageDark = newPath)
            else it.copy(backgroundImageLight = newPath)
        }
    }

    private fun setAppFont(fileDoc: FileDoc) {
        launchFontJob {
            val extension = fileDoc.name.substringAfterLast('.', "ttf")
                .lowercase()
                .takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }
                ?: "ttf"
            val fontDir = appFontDir()
            val temp = File(fontDir, "app_font_${Uuid.random()}.tmp")
            val target = try {
                fileDoc.openInputStream().getOrThrow().use { input ->
                    FileOutputStream(temp).use(input::copyTo)
                }
                // 以内容摘要命名：同一字体无论导入多少次都指向同一路径，
                // 既不会留下重复副本，字体缓存也能按路径命中。
                val digest = temp.inputStream().use(MD5Utils::md5Encode)
                File(fontDir, "app_font_$digest.$extension").also { target ->
                    if (target.isFile) {
                        temp.delete()
                    } else if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                }
            } catch (e: Throwable) {
                temp.delete()
                throw e
            }
            // 复制期间可能已被新的选择或清除取代，此时不能写回路径。
            ensureActive()
            themeSettingsGateway.update { it.copy(appFontPath = target.absolutePath) }
            pruneCopiedFonts(keep = target)
        }
    }

    private fun clearAppFont() {
        launchFontJob {
            themeSettingsGateway.update { it.copy(appFontPath = null) }
            pruneCopiedFonts()
        }
    }

    /**
     * 字体的选择与清除串行执行：新任务先取消并等待上一个结束，
     * 避免未完成的复制晚于清除写回 appFontPath。
     */
    private fun launchFontJob(block: suspend CoroutineScope.() -> Unit) {
        val previous = fontJob
        fontJob = viewModelScope.launch(Dispatchers.IO) {
            previous?.cancelAndJoin()
            runCatching { block() }
                .onFailure { if (it !is CancellationException) it.printStackTrace() }
        }
    }

    private fun appFontDir() = File(appCtx.filesDir, "fonts").apply { mkdirs() }

    /**
     * 清理私有目录里已经用不到的字体副本，只认本应用复制的 app_font 前缀，
     * 不碰主题包导入的 theme_ 资源。
     */
    private fun pruneCopiedFonts(keep: File? = null) {
        appFontDir().listFiles()?.forEach { file ->
            if (file.name.startsWith("app_font") && file != keep) file.delete()
        }
    }
}

/** 导航图标单个槽位的读写入口。 */
private class NavIconField(
    val read: (AppShellSettings) -> String,
    val write: (AppShellSettings, String) -> AppShellSettings,
)

private fun navIconField(
    read: (AppShellSettings) -> String,
    write: (AppShellSettings, String) -> AppShellSettings,
) = NavIconField(read = read, write = write)

/**
 * 20 个槽位（5 个目的地 × 日间/夜间 × 未选中/选中）到字段的映射。
 * route 用字面量：若在此处访问 MainDestination.Home.route，会先触发子对象初始化，
 * 使 companion 的 mainDestinations 在 object 尚未赋值时构建，列表混入 null。
 */
private val navIconFields: Map<String, NavIconField> = buildMap {
    fun slot(route: String, night: Boolean, selected: Boolean, field: NavIconField) {
        put(navIconSlotKey(route, selected = selected, night = night), field)
    }

    val home = "home"
    slot(home, false, false, navIconField({ it.navIconHome }, { s, p -> s.copy(navIconHome = p) }))
    slot(
        home, false, true,
        navIconField({ it.navIconHomeSelected }, { s, p -> s.copy(navIconHomeSelected = p) }),
    )
    slot(
        home, true, false,
        navIconField({ it.navIconHomeNight }, { s, p -> s.copy(navIconHomeNight = p) }),
    )
    slot(
        home, true, true,
        navIconField(
            { it.navIconHomeNightSelected },
            { s, p -> s.copy(navIconHomeNightSelected = p) },
        ),
    )

    val bookshelf = "bookshelf"
    slot(
        bookshelf, false, false,
        navIconField({ it.navIconBookshelf }, { s, p -> s.copy(navIconBookshelf = p) }),
    )
    slot(
        bookshelf, false, true,
        navIconField(
            { it.navIconBookshelfSelected },
            { s, p -> s.copy(navIconBookshelfSelected = p) },
        ),
    )
    slot(
        bookshelf, true, false,
        navIconField(
            { it.navIconBookshelfNight },
            { s, p -> s.copy(navIconBookshelfNight = p) },
        ),
    )
    slot(
        bookshelf, true, true,
        navIconField(
            { it.navIconBookshelfNightSelected },
            { s, p -> s.copy(navIconBookshelfNightSelected = p) },
        ),
    )

    val explore = "explore"
    slot(
        explore, false, false,
        navIconField({ it.navIconExplore }, { s, p -> s.copy(navIconExplore = p) }),
    )
    slot(
        explore, false, true,
        navIconField(
            { it.navIconExploreSelected },
            { s, p -> s.copy(navIconExploreSelected = p) },
        ),
    )
    slot(
        explore, true, false,
        navIconField({ it.navIconExploreNight }, { s, p -> s.copy(navIconExploreNight = p) }),
    )
    slot(
        explore, true, true,
        navIconField(
            { it.navIconExploreNightSelected },
            { s, p -> s.copy(navIconExploreNightSelected = p) },
        ),
    )

    val rss = "rss"
    slot(rss, false, false, navIconField({ it.navIconRss }, { s, p -> s.copy(navIconRss = p) }))
    slot(
        rss, false, true,
        navIconField({ it.navIconRssSelected }, { s, p -> s.copy(navIconRssSelected = p) }),
    )
    slot(
        rss, true, false,
        navIconField({ it.navIconRssNight }, { s, p -> s.copy(navIconRssNight = p) }),
    )
    slot(
        rss, true, true,
        navIconField(
            { it.navIconRssNightSelected },
            { s, p -> s.copy(navIconRssNightSelected = p) },
        ),
    )

    val my = "my"
    slot(my, false, false, navIconField({ it.navIconMy }, { s, p -> s.copy(navIconMy = p) }))
    slot(
        my, false, true,
        navIconField({ it.navIconMySelected }, { s, p -> s.copy(navIconMySelected = p) }),
    )
    slot(
        my, true, false,
        navIconField({ it.navIconMyNight }, { s, p -> s.copy(navIconMyNight = p) }),
    )
    slot(
        my, true, true,
        navIconField(
            { it.navIconMyNightSelected },
            { s, p -> s.copy(navIconMyNightSelected = p) },
        ),
    )
}
