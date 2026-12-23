package io.legado.app.help.storage

import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import splitties.init.appCtx

internal val alwaysIgnoredPreferenceKeys = setOf(
    PreferKey.defaultCover,
    PreferKey.defaultCoverDark,
    PreferKey.backupPath,
    PreferKey.defaultBookTreeUri,
    PreferKey.webDavDeviceName,
    PreferKey.launcherIcon,
    PreferKey.bitmapCacheSize,
    PreferKey.webServiceWakeLock,
    PreferKey.readAloudWakeLock,
    PreferKey.audioPlayWakeLock,
    LocalPreferencesKeys.PASSWORD.name,
    LocalPreferencesKeys.MIGRATED_TO_SETTINGS.name,
    // 私密内容解锁的派生凭据。salt + verifier 是"可离线爆破的产物"：密码往往很短，
    // PBKDF2 的迭代次数挡不住 GPU，进云备份等于把口令强度降了一个数量级。
    // 生物信封（含 iv）与开关同样排除：换了设备 Keystore 密钥并不通用，导出只会得到一个
    // "开关亮着、信封解不开"的假状态，不如让用户在新设备上重新开启一次。
    LocalPreferencesKeys.PRIVATE_PASSWORD_SALT.name,
    LocalPreferencesKeys.PRIVATE_PASSWORD_VERIFIER.name,
    LocalPreferencesKeys.PRIVATE_BIOMETRIC_ENABLED.name,
    LocalPreferencesKeys.PRIVATE_BIOMETRIC_ENVELOPE.name,
    LocalPreferencesKeys.PRIVATE_BIOMETRIC_IV.name,
)

/**
 * 备份配置
 */
@Suppress("ConstPropertyName")
object BackupConfig {

    private val ignoreConfigPath = FileUtils.getPath(appCtx.filesDir, "restoreIgnore.json")
    val ignoreConfig: HashMap<String, Boolean> by lazy {
        val file = FileUtils.createFileIfNotExist(ignoreConfigPath)
        val json = file.readText()
        GSON.fromJsonObject<HashMap<String, Boolean>>(json).getOrNull() ?: hashMapOf()
    }

    private val backupIgnoreConfigPath = FileUtils.getPath(appCtx.filesDir, "backupIgnore.json")
    val backupIgnoreConfig: HashMap<String, Boolean> by lazy {
        val file = FileUtils.createFileIfNotExist(backupIgnoreConfigPath)
        val json = file.readText()
        GSON.fromJsonObject<HashMap<String, Boolean>>(json).getOrNull() ?: hashMapOf()
    }

    private val dbIgnoreConfigPath = FileUtils.getPath(appCtx.filesDir, "dbIgnore.json")
    val dbIgnoreConfig: HashMap<String, Boolean> by lazy {
        val file = FileUtils.createFileIfNotExist(dbIgnoreConfigPath)
        val json = file.readText()
        GSON.fromJsonObject<HashMap<String, Boolean>>(json).getOrNull() ?: hashMapOf()
    }

    private val backupDbIgnoreConfigPath = FileUtils.getPath(appCtx.filesDir, "backupDbIgnore.json")
    val backupDbIgnoreConfig: HashMap<String, Boolean> by lazy {
        val file = FileUtils.createFileIfNotExist(backupDbIgnoreConfigPath)
        val json = file.readText()
        GSON.fromJsonObject<HashMap<String, Boolean>>(json).getOrNull() ?: hashMapOf()
    }

    private const val readConfigKey = "readConfig"
    private const val themeConfigKey = "themeConfig"
    private const val coverConfigKey = "coverConfig"
    private const val localBookKey = "localBook"
    private const val mangaKey = "mangaConfig"

    //数据库忽略key
    private const val dbKeyBookmark = "bookmark"
    private const val dbKeyBookGroup = "bookGroup"
    private const val dbKeyBookSource = "bookSource"
    private const val dbKeyRssSource = "rssSource"
    private const val dbKeyRssStar = "rssStar"
    private const val dbKeyReplaceRule = "replaceRule"
    private const val dbKeyReadRecord = "readRecord"
    private const val dbKeySearchHistory = "searchHistory"
    private const val dbKeySourceSub = "sourceSub"
    private const val dbKeyTxtTocRule = "txtTocRule"
    private const val dbKeyHttpTts = "httpTTS"
    private const val dbKeyKeyboardAssists = "keyboardAssists"
    private const val dbKeyDictRule = "dictRule"
    private const val dbKeyHomepageModules = "homepageModules"
    private const val dbKeyHomepageCustomSets = "homepageCustomSets"
    private const val dbKeyHighlightRule = "highlightRule"
    private const val dbKeyHighlightTagRule = "highlightTagRule"
    private const val dbKeyTagGroupRule = "tagGroupRule"
    private const val dbKeyServer = "server"
    private const val dbKeyBookSeries = "bookSeries"
    private const val dbKeyReadAloudConfig = "readAloudConfig"

    val dbIgnoreKeys = arrayOf(
        dbKeyBookmark, dbKeyBookGroup, dbKeyBookSource, dbKeyRssSource,
        dbKeyRssStar, dbKeyReplaceRule, dbKeyReadRecord, dbKeySearchHistory,
        dbKeySourceSub, dbKeyTxtTocRule, dbKeyHttpTts, dbKeyKeyboardAssists,
        dbKeyDictRule, dbKeyHomepageModules, dbKeyHomepageCustomSets,
        dbKeyHighlightRule, dbKeyHighlightTagRule, dbKeyTagGroupRule, dbKeyServer,
        dbKeyBookSeries, dbKeyReadAloudConfig
    )

    val dbIgnoreTitle = arrayOf(
        appCtx.getString(R.string.bookmark),
        appCtx.getString(R.string.book_group),
        appCtx.getString(R.string.book_source),
        appCtx.getString(R.string.rss_source),
        appCtx.getString(R.string.rss_star),
        appCtx.getString(R.string.replace_rule),
        appCtx.getString(R.string.read_record),
        appCtx.getString(R.string.search_history),
        appCtx.getString(R.string.source_sub),
        appCtx.getString(R.string.txt_toc_rule),
        appCtx.getString(R.string.http_tts),
        appCtx.getString(R.string.keyboard_assists),
        appCtx.getString(R.string.dict_rule),
        appCtx.getString(R.string.homepage_modules),
        appCtx.getString(R.string.homepage_custom_sets),
        appCtx.getString(R.string.highlight_rule_config),
        appCtx.getString(R.string.highlight_tag_config),
        appCtx.getString(R.string.tag_group_rules),
        appCtx.getString(R.string.server_config),
        appCtx.getString(R.string.bookshelf_series),
        appCtx.getString(R.string.read_aloud_config)
    )

    val backupDbIgnoreKeys = dbIgnoreKeys
    val backupDbIgnoreTitle = dbIgnoreTitle

    fun dbIsNotIgnored(key: String, isBackup: Boolean = false): Boolean {
        val config = if (isBackup) backupDbIgnoreConfig else dbIgnoreConfig
        return config[key] != true
    }

    fun saveDbIgnoreConfig() {
        val json = GSON.toJson(dbIgnoreConfig)
        FileUtils.createFileIfNotExist(dbIgnoreConfigPath).writeText(json)
    }

    fun saveBackupDbIgnoreConfig() {
        val json = GSON.toJson(backupDbIgnoreConfig)
        FileUtils.createFileIfNotExist(backupDbIgnoreConfigPath).writeText(json)
    }

    //配置忽略key
    val ignoreKeys = arrayOf(
        readConfigKey,
        PreferKey.themeMode,
        themeConfigKey,
        coverConfigKey,
        PreferKey.bookshelfLayout,
        PreferKey.showRss,
        PreferKey.threadCount,
        localBookKey,
        mangaKey
    )

    //配置忽略标题
    val ignoreTitle = arrayOf(
        appCtx.getString(R.string.read_config),
        appCtx.getString(R.string.theme_mode),
        appCtx.getString(R.string.theme_config),
        appCtx.getString(R.string.cover_config),
        appCtx.getString(R.string.bookshelf_layout),
        appCtx.getString(R.string.show_rss),
        appCtx.getString(R.string.thread_count),
        appCtx.getString(R.string.local_book),
        appCtx.getString(R.string.manga_config)
    )

    //备份忽略key
    val backupIgnoreKeys = arrayOf(
        readConfigKey,
        PreferKey.themeMode,
        themeConfigKey,
        coverConfigKey,
        PreferKey.bookshelfLayout,
        PreferKey.showRss,
        PreferKey.threadCount,
        localBookKey,
        mangaKey
    )

    //备份忽略标题
    val backupIgnoreTitle = arrayOf(
        appCtx.getString(R.string.read_config),
        appCtx.getString(R.string.theme_mode),
        appCtx.getString(R.string.theme_config),
        appCtx.getString(R.string.cover_config),
        appCtx.getString(R.string.bookshelf_layout),
        appCtx.getString(R.string.show_rss),
        appCtx.getString(R.string.thread_count),
        appCtx.getString(R.string.local_book),
        appCtx.getString(R.string.manga_config)
    )

    //阅读配置
    private val readPrefKeys = arrayOf(
        PreferKey.readStyleSelect,
        PreferKey.comicStyleSelect,
        PreferKey.shareLayout,
        PreferKey.hideStatusBar,
        PreferKey.hideNavigationBar,
        PreferKey.autoReadSpeed,
        PreferKey.readBrightnessMode,
        PreferKey.readBrightnessControlPosition,
        PreferKey.clickActionTL,
        PreferKey.clickActionTC,
        PreferKey.clickActionTR,
        PreferKey.clickActionML,
        PreferKey.clickActionMC,
        PreferKey.clickActionMR,
        PreferKey.clickActionBL,
        PreferKey.clickActionBC,
        PreferKey.clickActionBR,
        // 阅读进度条
        PreferKey.readBarStyle,
        PreferKey.readBarStyleFollowPage,
        // 阅读菜单
        PreferKey.readMenuBgColor,
        PreferKey.readMenuAccentColor,
        PreferKey.readMenuContainerColor,
        PreferKey.readMenuBgColorNight,
        PreferKey.readMenuAccentColorNight,
        PreferKey.readMenuContainerColorNight,
        PreferKey.readMenuTextColor,
        PreferKey.readMenuTextColorNight,
        PreferKey.readMenuColorMode,
        PreferKey.readMenuIconShowText,
        PreferKey.readMenuIconStyle,
        PreferKey.readMenuIconItemsPerRow,
        PreferKey.readMenuIconRowCount,
        PreferKey.readMenuBottomCornerRadius,
        PreferKey.readMenuFloatingBottomBar,
        PreferKey.readMenuTopBarBlurMode,
        PreferKey.readMenuBottomBarBlurMode,
        PreferKey.readMenuTopBarLiquidGlassButtons,
        PreferKey.readMenuTopBarMergeButtons,
        PreferKey.readMenuTopBarTitleCapsule,
        PreferKey.readMenuBottomBarLiquidGlassButtons,
        PreferKey.readMenuFloatingIconLiquidGlass,
        PreferKey.readMenuTopBarBlurStyle,
        PreferKey.readMenuBottomBarBlurStyle,
        PreferKey.readMenuBlurRadius,
        PreferKey.readMenuBlurAlpha,
        PreferKey.readMenuBlurColor,
        PreferKey.readMenuBlurColorNight,
        PreferKey.readMenuPaletteStyle,
        PreferKey.readMenuLensRadius,
        PreferKey.readMenuBorderWidth,
        PreferKey.readMenuBorderColor,
        PreferKey.readMenuBorderColorNight,
        PreferKey.readMenuCustomIcons,
        PreferKey.titleBarButtons,
        PreferKey.bottomBarButtons,
        PreferKey.titleBarActions,
        // 标题栏
        PreferKey.titleBarIconStyle,
        PreferKey.titleBarCustomIcons,
        PreferKey.titleBarIconPosition,
        PreferKey.showTitleBarIcons,
        PreferKey.showMenuIcon,
        PreferKey.moreActionsConfig,
        PreferKey.titleBarMode,
        PreferKey.shouldShowExpandButton,
    )

    private val themePrefKeys = arrayOf(
        PreferKey.appTheme,
        PreferKey.pureBlack,
        PreferKey.cPrimary,
        PreferKey.cNPrimary,
        PreferKey.cAccent,
        PreferKey.cNAccent,
        PreferKey.bgImage,
        PreferKey.bgImageBlurring,
        PreferKey.bgImageN,
        PreferKey.bgImageNBlurring,
        PreferKey.themeColor,
        PreferKey.secondaryThemeColor,
        PreferKey.themeColorNight,
        PreferKey.secondaryThemeColorNight,
        PreferKey.paletteStyle,
        PreferKey.materialVersion,
        PreferKey.composeEngine,
        PreferKey.navigationAnimationStyle,
        PreferKey.textAnimationLevel,
        PreferKey.eInkGlobalMode,
        PreferKey.customContrast,
        PreferKey.customMode,
        PreferKey.useMiuixMonet,
        PreferKey.containerOpacity,
        PreferKey.topBarOpacity,
        PreferKey.bottomBarOpacity,
        PreferKey.enableBlur,
        PreferKey.enableProgressiveBlur,
        PreferKey.topBarBlurRadius,
        PreferKey.bottomBarBlurRadius,
        PreferKey.topBarBlurAlpha,
        PreferKey.bottomBarBlurAlpha,
        PreferKey.bottomBarLensRadius,
        // 浮动底栏与液态玻璃（主题设置的顶栏/底栏面板可改）
        PreferKey.useFloatingBottomBar,
        PreferKey.useFloatingBottomBarLiquidGlass,
        PreferKey.useFlexibleTopAppBar,
        PreferKey.topBarButtonStyle,
        PreferKey.mergeTopBarActions,
        PreferKey.mochiTopBarLiquidGlass,
        PreferKey.mochiScrollEdgeBlurEnabled,
        PreferKey.miuixTopBarLiquidGlass,
        PreferKey.useHyperOs4Components,
        PreferKey.bookInfoFollowCoverColor,
        PreferKey.bookInfoBackgroundBlur,
        PreferKey.bookInfoNetworkCoverBackground,
        PreferKey.bookInfoDefaultCoverBackground,
        PreferKey.bookInfoAuthorSearchFallback,
        PreferKey.bookInfoInputColor,
        PreferKey.cBackground,
        PreferKey.cBBackground,
        PreferKey.cNBackground,
        PreferKey.cNBBackground,
        PreferKey.enableDeepPersonalization,
        PreferKey.primaryTextColor,
        PreferKey.secondaryTextColor,
        PreferKey.themeBackgroundColor,
        PreferKey.labelContainerColor,
        PreferKey.primaryTextColorNight,
        PreferKey.secondaryTextColorNight,
        PreferKey.themeBackgroundColorNight,
        PreferKey.labelContainerColorNight,
        PreferKey.eyeProtectionEnabled,
        PreferKey.colorTemperature,
        PreferKey.eyeProtectionAutoNight,
        PreferKey.eyeProtectionSchedule,
        PreferKey.eyeProtectionStartTime,
        PreferKey.eyeProtectionEndTime,
        // 字体与预测返回
        PreferKey.fontScale,
        PreferKey.appFontPath,
        PreferKey.isPredictiveBackEnabled,
        // 卡片圆角/边框与分组样式
        PreferKey.overrideBaseCardCornerRadius,
        PreferKey.baseCardCornerRadius,
        PreferKey.overrideBaseCardBorder,
        PreferKey.baseCardBorderWidth,
        PreferKey.baseCardBorderColor,
        PreferKey.baseCardBorderColorNight,
        PreferKey.disableSplicedColumnGroupCornerRadius,
        // 分隔线
        PreferKey.enableItemDivider,
        PreferKey.itemDividerWidth,
        PreferKey.itemDividerLength,
        PreferKey.itemDividerColor,
        // 容器背景图与透明度
        PreferKey.enableContainerBackgroundImage,
        PreferKey.appColumnBackgroundOpacity,
        PreferKey.glassCardBackgroundOpacity,
        PreferKey.largeContainerBackgroundImageLight,
        PreferKey.largeContainerBackgroundImageDark,
        PreferKey.itemBackgroundImageLight,
        PreferKey.itemBackgroundImageDark,
        // 自定义标签色
        PreferKey.enableCustomTagColors,
        PreferKey.customTagColors,
        // 底部导航自定义图标（缺组会导致恢复后被清空）
        PreferKey.navIconHome,
        PreferKey.navIconBookshelf,
        PreferKey.navIconExplore,
        PreferKey.navIconRss,
        PreferKey.navIconMy,
        PreferKey.navIconHomeSelected,
        PreferKey.navIconBookshelfSelected,
        PreferKey.navIconExploreSelected,
        PreferKey.navIconRssSelected,
        PreferKey.navIconMySelected,
    )

    private val bookshelfPrefKeys = arrayOf(
        PreferKey.bookshelfLayout,
        PreferKey.bookshelfLayoutModePortrait,
        PreferKey.bookshelfLayoutModeLandscape,
        PreferKey.bookshelfLayoutCompact,
        PreferKey.bookshelfListCoverCenter,
        PreferKey.bookshelfListIntroBelowContent,
        PreferKey.bookshelfShowDivider,
        PreferKey.bookshelfGridLayout,
        PreferKey.bookshelfSort,
        PreferKey.bookshelfSortOrder,
        PreferKey.bookshelfLayoutGridLandscape,
        PreferKey.bookshelfLayoutGridPortrait,
        PreferKey.bookshelfLayoutListLandscape,
        PreferKey.bookshelfLayoutListPortrait,
        PreferKey.bookshelfFolderLayoutModePortrait,
        PreferKey.bookshelfFolderLayoutModeLandscape,
        PreferKey.bookshelfFolderLayoutGridPortrait,
        PreferKey.bookshelfFolderLayoutGridLandscape,
        PreferKey.bookshelfFolderLayoutListPortrait,
        PreferKey.bookshelfFolderLayoutListLandscape,
        PreferKey.bookshelfTitleSmallFont,
        PreferKey.bookshelfTitleCenter,
        PreferKey.bookshelfTitleMaxLines,
        PreferKey.bookshelfCoverShadow,
        PreferKey.bookshelfDimensionalShelf,
        PreferKey.bookshelfHeaderStyle,
        PreferKey.bookshelfSearchActionDirectToSearch,
        PreferKey.bookshelfCardColor,
        PreferKey.bookshelfCardColorDark,
        PreferKey.bookshelfGroupListStyle,
        PreferKey.bookshelfGroupCoverCount,
        PreferKey.bookshelfListCoverWidth,
        PreferKey.bookshelfGridCoverWidth,
        PreferKey.bookshelfGridFixedColumns,
        PreferKey.bookshelfGridFixedCoverWidth,
        PreferKey.bookshelfGridImmersive,
        PreferKey.bookshelfRefreshingLimit,
        PreferKey.bookshelfShowIntro,
        PreferKey.bookshelfShowTag,
        PreferKey.bookshelfShowCustomTags,
        PreferKey.bookshelfShowSourceTags,
        PreferKey.bookshelfShowWordCount,
        PreferKey.bookshelfShowLatestChapter,
        PreferKey.bookshelfIntroMaxLines
    )

    private val mangaPrefKeys = arrayOf(
        PreferKey.showMangaUi,
        PreferKey.mangaScrollMode,
        PreferKey.webtoonSidePaddingDp,
        PreferKey.mangaPreDownloadNum,
        PreferKey.mangaChapterPrefetchCount,
        PreferKey.mangaAutoOfflineCache,
        PreferKey.mangaAutoPageSpeed,
        PreferKey.mangaFooterConfig,
        PreferKey.disableClickScroll,
        PreferKey.hideMangaTitle,
        PreferKey.mangaColorFilter,
        PreferKey.enableMangaEInk,
        PreferKey.mangaEInkThreshold,
        PreferKey.enableMangaGray,
        PreferKey.doublePageHorizontal,
        PreferKey.mouseWheelPage,
        PreferKey.disableMangaScale,
        PreferKey.disableMangaScrollAnimation,
        PreferKey.disableMangaCrossFade,
        PreferKey.mangaVolumeKeyPage,
        PreferKey.reverseVolumeKeyPage,
        PreferKey.mangaLongClick,
        PreferKey.mangaBackground,
        PreferKey.mangaClickActionTL,
        PreferKey.mangaClickActionTC,
        PreferKey.mangaClickActionTR,
        PreferKey.mangaClickActionML,
        PreferKey.mangaClickActionMC,
        PreferKey.mangaClickActionMR,
        PreferKey.mangaClickActionBL,
        PreferKey.mangaClickActionBC,
        PreferKey.mangaClickActionBR
    )

    private val coverPrefKeys = arrayOf(
        PreferKey.useDefaultCover,
        PreferKey.loadCoverOnlyWifi,
        PreferKey.coverShowName,
        PreferKey.coverShowAuthor,
        PreferKey.coverShowNameN,
        PreferKey.coverShowAuthorN,
        PreferKey.coverShowShadow,
        PreferKey.coverShowStroke,
        PreferKey.coverTextColor,
        PreferKey.coverTextColorN,
        PreferKey.coverShadowColor,
        PreferKey.coverShadowColorN,
        PreferKey.coverDefaultColor,
        PreferKey.coverInfoOrientation
    )

    fun keyIsNotIgnore(key: String, isBackup: Boolean = false): Boolean {
        if (key in alwaysIgnoredPreferenceKeys) return false
        if (isBackup) {
            return when {
                backupIgnoreReadConfig && readPrefKeys.contains(key) -> false
                backupIgnoreThemeConfig && themePrefKeys.contains(key) -> false
                backupIgnoreCoverConfig && coverPrefKeys.contains(key) -> false
                backupIgnoreBookshelfLayout && bookshelfPrefKeys.contains(key) -> false
                backupIgnoreManga && mangaPrefKeys.contains(key) -> false
                PreferKey.themeMode == key && backupIgnoreThemeMode -> false
                PreferKey.showRss == key && backupIgnoreShowRss -> false
                PreferKey.threadCount == key && backupIgnoreThreadCount -> false
                else -> true
            }
        }
        return when {
            ignoreReadConfig && readPrefKeys.contains(key) -> false
            ignoreThemeConfig && themePrefKeys.contains(key) -> false
            ignoreCoverConfig && coverPrefKeys.contains(key) -> false
            ignoreBookshelfLayout && bookshelfPrefKeys.contains(key) -> false
            ignoreManga && mangaPrefKeys.contains(key) -> false
            PreferKey.themeMode == key && ignoreThemeMode -> false
            PreferKey.showRss == key && ignoreShowRss -> false
            PreferKey.threadCount == key && ignoreThreadCount -> false
            else -> true
        }
    }

    val ignoreReadConfig: Boolean
        get() = ignoreConfig[readConfigKey] == true
    val ignoreThemeMode: Boolean
        get() = ignoreConfig[PreferKey.themeMode] == true
    val ignoreThemeConfig: Boolean
        get() = ignoreConfig[themeConfigKey] == true
    val ignoreCoverConfig: Boolean
        get() = ignoreConfig[coverConfigKey] == true
    val ignoreBookshelfLayout: Boolean
        get() = ignoreConfig[PreferKey.bookshelfLayout] == true
    val ignoreShowRss: Boolean
        get() = ignoreConfig[PreferKey.showRss] == true
    val ignoreThreadCount: Boolean
        get() = ignoreConfig[PreferKey.threadCount] == true
    val ignoreLocalBook: Boolean
        get() = ignoreConfig[localBookKey] == true
    val ignoreManga: Boolean
        get() = ignoreConfig[mangaKey] == true

    val backupIgnoreReadConfig: Boolean
        get() = backupIgnoreConfig[readConfigKey] == true
    val backupIgnoreThemeMode: Boolean
        get() = backupIgnoreConfig[PreferKey.themeMode] == true
    val backupIgnoreThemeConfig: Boolean
        get() = backupIgnoreConfig[themeConfigKey] == true
    val backupIgnoreCoverConfig: Boolean
        get() = backupIgnoreConfig[coverConfigKey] == true
    val backupIgnoreBookshelfLayout: Boolean
        get() = backupIgnoreConfig[PreferKey.bookshelfLayout] == true
    val backupIgnoreShowRss: Boolean
        get() = backupIgnoreConfig[PreferKey.showRss] == true
    val backupIgnoreThreadCount: Boolean
        get() = backupIgnoreConfig[PreferKey.threadCount] == true
    val backupIgnoreLocalBook: Boolean
        get() = backupIgnoreConfig[localBookKey] == true
    val backupIgnoreManga: Boolean
        get() = backupIgnoreConfig[mangaKey] == true

    fun saveIgnoreConfig() {
        val json = GSON.toJson(ignoreConfig)
        FileUtils.createFileIfNotExist(ignoreConfigPath).writeText(json)
    }

    fun saveBackupIgnoreConfig() {
        val json = GSON.toJson(backupIgnoreConfig)
        FileUtils.createFileIfNotExist(backupIgnoreConfigPath).writeText(json)
    }

}
