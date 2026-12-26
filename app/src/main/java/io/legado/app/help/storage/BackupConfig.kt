package io.legado.app.help.storage

import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import io.legado.app.domain.model.BackupIgnoreConfigSnapshot
import io.legado.app.domain.model.BackupIgnoreEntry
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.collections.immutable.toImmutableList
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

    private val ignoreConfigPath by lazy { FileUtils.getPath(appCtx.filesDir, "restoreIgnore.json") }
    val ignoreConfig: HashMap<String, Boolean> by lazy {
        val file = FileUtils.createFileIfNotExist(ignoreConfigPath)
        val json = file.readText()
        GSON.fromJsonObject<HashMap<String, Boolean>>(json).getOrNull() ?: hashMapOf()
    }

    private val backupIgnoreConfigPath by lazy { FileUtils.getPath(appCtx.filesDir, "backupIgnore.json") }
    val backupIgnoreConfig: HashMap<String, Boolean> by lazy {
        val file = FileUtils.createFileIfNotExist(backupIgnoreConfigPath)
        val json = file.readText()
        GSON.fromJsonObject<HashMap<String, Boolean>>(json).getOrNull() ?: hashMapOf()
    }

    private val dbIgnoreConfigPath by lazy { FileUtils.getPath(appCtx.filesDir, "dbIgnore.json") }
    val dbIgnoreConfig: HashMap<String, Boolean> by lazy {
        val file = FileUtils.createFileIfNotExist(dbIgnoreConfigPath)
        val json = file.readText()
        GSON.fromJsonObject<HashMap<String, Boolean>>(json).getOrNull() ?: hashMapOf()
    }

    private val backupDbIgnoreConfigPath by lazy { FileUtils.getPath(appCtx.filesDir, "backupDbIgnore.json") }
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
    private const val mainNavigationKey = "mainNavigation"
    private const val homepageSettingsKey = "homepageSettings"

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

    val dbIgnoreKeys = arrayOf(
        dbKeyBookmark, dbKeyBookGroup, dbKeyBookSource, dbKeyRssSource,
        dbKeyRssStar, dbKeyReplaceRule, dbKeyReadRecord, dbKeySearchHistory,
        dbKeySourceSub, dbKeyTxtTocRule, dbKeyHttpTts, dbKeyKeyboardAssists,
        dbKeyDictRule, dbKeyHomepageModules, dbKeyHomepageCustomSets,
        dbKeyHighlightRule, dbKeyHighlightTagRule, dbKeyTagGroupRule, dbKeyServer,
        dbKeyBookSeries
    )

    val dbIgnoreTitle: Array<String>
        get() = arrayOf(
            appCtx.getString(R.string.backup_bookmark),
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
            appCtx.getString(R.string.backup_homepage_modules),
            appCtx.getString(R.string.backup_homepage_custom_sets),
            appCtx.getString(R.string.highlight_rule_config),
            appCtx.getString(R.string.highlight_tag_config),
            appCtx.getString(R.string.tag_group_rules),
            appCtx.getString(R.string.server_config),
            appCtx.getString(R.string.bookshelf_series)
        )

    val backupDbIgnoreKeys = dbIgnoreKeys
    val backupDbIgnoreTitle: Array<String>
        get() = dbIgnoreTitle

    fun dbIsNotIgnored(key: String, isBackup: Boolean = false): Boolean = synchronized(ignoreLock) {
        val config = if (isBackup) backupDbIgnoreConfig else dbIgnoreConfig
        config[key] != true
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
        mangaKey,
        mainNavigationKey,
        homepageSettingsKey,
    )

    //配置忽略标题
    val ignoreTitle: Array<String>
        get() = arrayOf(
            appCtx.getString(R.string.read_config),
            appCtx.getString(R.string.theme_mode),
            appCtx.getString(R.string.theme_config),
            appCtx.getString(R.string.cover_config),
            appCtx.getString(R.string.bookshelf_layout),
            appCtx.getString(R.string.show_rss),
            appCtx.getString(R.string.thread_count),
            appCtx.getString(R.string.local_book),
            appCtx.getString(R.string.manga_config),
            appCtx.getString(R.string.main_navigation_settings),
            appCtx.getString(R.string.backup_homepage_settings),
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
        mangaKey,
        mainNavigationKey,
        homepageSettingsKey,
    )

    //备份忽略标题
    val backupIgnoreTitle: Array<String>
        get() = ignoreTitle

    // 首页组件与布局配置：覆盖首页组件显示开关、默认集合、阅读目标与隐藏集合。
    private val homepagePrefKeys = arrayOf(
        LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS.name,
        LocalPreferencesKeys.HOME_HEADER_STYLE.name,
        LocalPreferencesKeys.HOME_SOURCE_SET_URL.name,
        LocalPreferencesKeys.DAILY_READING_GOAL_MINUTES.name,
        "homepageSourceHidden",
    )

    // 主界面导航配置：与 AppShellSettings.toPrefMap 保持一致。
    private val mainNavigationPrefKeys = arrayOf(
        PreferKey.showHome,
        PreferKey.showDiscovery,
        PreferKey.showRss,
        PreferKey.showBottomView,
        PreferKey.defaultHomePage,
        PreferKey.mainNavigationOrder,
        PreferKey.navExtended,
        PreferKey.labelVisibilityMode,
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
        PreferKey.navIconHomeNight,
        PreferKey.navIconBookshelfNight,
        PreferKey.navIconExploreNight,
        PreferKey.navIconRssNight,
        PreferKey.navIconMyNight,
        PreferKey.navIconHomeNightSelected,
        PreferKey.navIconBookshelfNightSelected,
        PreferKey.navIconExploreNightSelected,
        PreferKey.navIconRssNightSelected,
        PreferKey.navIconMyNightSelected,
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
        // 旧版 XML 兼容键；新版 readerSettings.json 以 readBrightness* 键为准，
        // 但扫描/忽略旧备份时仍必须把它们归入阅读界面与操作设置。
        PreferKey.showBrightnessView,
        PreferKey.brightnessVwPos,
        PreferKey.clickActionTL,
        PreferKey.clickActionTC,
        PreferKey.clickActionTR,
        PreferKey.clickActionML,
        PreferKey.clickActionMC,
        PreferKey.clickActionMR,
        PreferKey.clickActionBL,
        PreferKey.clickActionBC,
        PreferKey.clickActionBR,
        // 阅读界面与操作：必须与 ReadSettings.toGatewayPrefMap 保持完整覆盖。
        PreferKey.screenOrientation,
        PreferKey.keepLight,
        PreferKey.paddingDisplayCutouts,
        PreferKey.menuAlpha,
        PreferKey.readBodyToLh,
        PreferKey.defaultSourceChangeAll,
        PreferKey.textFullJustify,
        PreferKey.textBottomJustify,
        PreferKey.adaptSpecialStyle,
        PreferKey.useZhLayout,
        PreferKey.brightness,
        PreferKey.brightnessAuto,
        PreferKey.useUnderline,
        PreferKey.readSliderMode,
        PreferKey.doublePageHorizontal,
        PreferKey.progressBarBehavior,
        PreferKey.mouseWheelPage,
        PreferKey.volumeKeyPage,
        PreferKey.volumeKeyPageOnPlay,
        PreferKey.keyPageOnLongPress,
        PreferKey.swipeToAddBookmark,
        PreferKey.bookmarkBadgeImage,
        PreferKey.bookmarkBadgeSize,
        PreferKey.bookmarkBadgePosition,
        PreferKey.bookmarkBadgeOffsetX,
        PreferKey.bookmarkBadgeOffsetY,
        PreferKey.pageTouchSlop,
        PreferKey.sliderVibrator,
        PreferKey.useNewTocSheet,
        PreferKey.maxLengthWithNoToc,
        PreferKey.selectVibrator,
        PreferKey.autoChangeSource,
        PreferKey.autoSuggestDayNight,
        PreferKey.readingAnchorEnabled,
        PreferKey.readAloudDetachReminderEnabled,
        PreferKey.selectText,
        PreferKey.noAnimScrollPage,
        PreferKey.clickImgWay,
        PreferKey.optimizeRender,
        PreferKey.disableReturnKey,
        PreferKey.expandTextMenu,
        PreferKey.showSelectMenuIcon,
        PreferKey.textSelectMenuConfig,
        PreferKey.lastMarkingStyle,
        PreferKey.showReadTitleAddition,
        PreferKey.systemTypefaces,
        PreferKey.preDownloadNum,
        PreferKey.preDownloadNumPrev,
        PreferKey.prevKeys,
        PreferKey.nextKeys,
        PreferKey.tocUiUseReplace,
        PreferKey.tocCountWords,
        PreferKey.readUrlOpenInBrowser,
        PreferKey.fontFolder,
        PreferKey.themeGridColumns,
        PreferKey.paragraphBubblePackage,
        PreferKey.forceSoftwareParagraphBubble,
        PreferKey.paragraphCommentHeightPercent,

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
        PreferKey.titleBarMode,
        PreferKey.titleBarCompact,
        PreferKey.titleBarIconStyle,
        PreferKey.titleBarCustomIcons,
        PreferKey.titleBarIconPosition,
        PreferKey.showTitleBarIcons,
        PreferKey.showMenuIcon,
        PreferKey.moreActionsConfig,
        PreferKey.chineseConverterType,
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
        PreferKey.usePagerTopBar,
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
        LocalPreferencesKeys.SHOW_THEME_REFACTOR_TIP.name,
    )

    private val bookshelfPrefKeys = arrayOf(
        PreferKey.bookGroupStyle,
        PreferKey.hideEmptyGroups,
        PreferKey.showUnread,
        PreferKey.showUnreadNew,
        PreferKey.showTip,
        PreferKey.showBookCount,
        PreferKey.showLastUpdateTime,
        PreferKey.showBookIntro,
        PreferKey.showWaitUpCount,
        PreferKey.showBookshelfFastScroller,
        PreferKey.shouldShowExpandButton,
        PreferKey.autoRefresh,
        PreferKey.bookshelfSelectedGroupId,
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
        PreferKey.mangaAutoBackground,
        PreferKey.mangaDoublePageCoverSingle,
        PreferKey.mangaDoublePageInvert,
        PreferKey.mangaDoublePageMode,
        PreferKey.mangaDoublePageShift,
        PreferKey.mangaMenuBottomBarBlur,
        PreferKey.mangaMenuBottomBarFloating,
        PreferKey.mangaMenuBottomBarLiquidGlass,
        PreferKey.mangaMenuColorSource,
        PreferKey.mangaMenuPaletteStyle,
        PreferKey.mangaMenuSeedColor,
        PreferKey.mangaMenuTopBarCompact,
        PreferKey.mangaMenuTopBarLiquidGlass,
        PreferKey.mangaPageScaleType,
        PreferKey.mangaWidePageMode,
        PreferKey.mangaZoomStartPosition,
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
        PreferKey.coverInfoOrientation,
        PreferKey.coverRestrictRatio,
        PreferKey.exploreFilterState
    )

    /** 配置偏好逻辑类别的稳定标识；专项类别在新版备份中使用独立物理载荷。 */
    const val configCategorySettings = "settings"
    const val configCategoryTheme = "themeConfig"
    const val configCategoryCover = "coverConfig"
    const val configCategoryMainNavigation = "mainNavigation"
    const val configCategoryHomepage = "homepageSettings"
    const val configCategoryBookshelf = "bookshelfSettings"
    const val configCategoryManga = "mangaSettings"

    /** config.xml 中需要参与清单、预览、恢复和清空的逻辑类别。 */
    val configCategoryIds: Set<String> = linkedSetOf(
        configCategorySettings,
        configCategoryTheme,
        configCategoryCover,
        configCategoryMainNavigation,
        configCategoryHomepage,
        configCategoryBookshelf,
        configCategoryManga,
    )

    private val themeConfigPreferenceKeys: Set<String> =
        (themePrefKeys.toSet() + PreferKey.themeMode + PreferKey.fontScale)

    internal val configCategoryPreferenceKeys: Map<String, Set<String>> = linkedMapOf(
        configCategoryTheme to themeConfigPreferenceKeys,
        configCategoryCover to coverPrefKeys.toSet(),
        configCategoryMainNavigation to mainNavigationPrefKeys.toSet(),
        configCategoryHomepage to homepagePrefKeys.toSet(),
        configCategoryBookshelf to bookshelfPrefKeys.toSet(),
        configCategoryManga to mangaPrefKeys.toSet(),
    )

    /** 旧备份的阅读键仍在 XML；新版以独立阅读载荷为准。 */
    fun configCategoryForKey(key: String, hasReadSettings: Boolean = true): String? = when {
        key in alwaysIgnoredPreferenceKeys || key == PreferKey.saveTabPosition -> null
        key in readPrefKeys || key == PreferKey.showBrightnessView || key == PreferKey.brightnessVwPos ->
            if (hasReadSettings) null else "readSettings"
        else -> configCategoryPreferenceKeys.entries.firstOrNull { key in it.value }?.key
            ?: configCategorySettings
    }

    /** 判断配置键是否属于阅读界面与操作设置，避免与应用设置重复写入。 */
    fun isReadSettingsKey(key: String): Boolean = key in readPrefKeys

    fun configCategoryIsNotIgnored(category: String, isBackup: Boolean = false): Boolean =
        when (category) {
            configCategoryTheme -> if (isBackup) !backupIgnoreThemeConfig else !ignoreThemeConfig
            configCategoryCover -> if (isBackup) !backupIgnoreCoverConfig else !ignoreCoverConfig
            configCategoryMainNavigation ->
                if (isBackup) !backupIgnoreMainNavigation else !ignoreMainNavigation
            configCategoryHomepage ->
                if (isBackup) !backupIgnoreHomepageSettings else !ignoreHomepageSettings
            configCategoryBookshelf ->
                if (isBackup) !backupIgnoreBookshelfLayout else !ignoreBookshelfLayout
            configCategoryManga -> if (isBackup) !backupIgnoreManga else !ignoreManga
            else -> true
        }
    fun keyIsNotIgnore(key: String, isBackup: Boolean = false): Boolean = synchronized(ignoreLock) {
        if (key in alwaysIgnoredPreferenceKeys) return false
        if (isBackup) {
            return when {
                backupIgnoreReadConfig && readPrefKeys.contains(key) -> false
                backupIgnoreThemeConfig && themeConfigPreferenceKeys.contains(key) -> false
                backupIgnoreCoverConfig && coverPrefKeys.contains(key) -> false
                backupIgnoreBookshelfLayout && bookshelfPrefKeys.contains(key) -> false
                backupIgnoreManga && mangaPrefKeys.contains(key) -> false
                backupIgnoreMainNavigation && mainNavigationPrefKeys.contains(key) -> false
                backupIgnoreHomepageSettings && homepagePrefKeys.contains(key) -> false
                PreferKey.themeMode == key && backupIgnoreThemeMode -> false
                PreferKey.showRss == key && backupIgnoreShowRss -> false
                PreferKey.threadCount == key && backupIgnoreThreadCount -> false
                else -> true
            }
        }
        return when {
            ignoreReadConfig && readPrefKeys.contains(key) -> false
            ignoreThemeConfig && themeConfigPreferenceKeys.contains(key) -> false
            ignoreCoverConfig && coverPrefKeys.contains(key) -> false
            ignoreBookshelfLayout && bookshelfPrefKeys.contains(key) -> false
            ignoreManga && mangaPrefKeys.contains(key) -> false
            ignoreMainNavigation && mainNavigationPrefKeys.contains(key) -> false
            ignoreHomepageSettings && homepagePrefKeys.contains(key) -> false
            PreferKey.themeMode == key && ignoreThemeMode -> false
            PreferKey.showRss == key && ignoreShowRss -> false
            PreferKey.threadCount == key && ignoreThreadCount -> false
            else -> true
        }
    }

    val ignoreReadConfig: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[readConfigKey] == true }
    val ignoreThemeMode: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[PreferKey.themeMode] == true }
    val ignoreThemeConfig: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[themeConfigKey] == true }
    val ignoreCoverConfig: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[coverConfigKey] == true }
    val ignoreBookshelfLayout: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[PreferKey.bookshelfLayout] == true }
    val ignoreShowRss: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[PreferKey.showRss] == true }
    val ignoreThreadCount: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[PreferKey.threadCount] == true }
    val ignoreLocalBook: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[localBookKey] == true }
    val ignoreManga: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[mangaKey] == true }
    val ignoreMainNavigation: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[mainNavigationKey] == true }
    val ignoreHomepageSettings: Boolean
        get() = synchronized(ignoreLock) { ignoreConfig[homepageSettingsKey] == true }

    val backupIgnoreReadConfig: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[readConfigKey] == true }
    val backupIgnoreThemeMode: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[PreferKey.themeMode] == true }
    val backupIgnoreThemeConfig: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[themeConfigKey] == true }
    val backupIgnoreCoverConfig: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[coverConfigKey] == true }
    val backupIgnoreBookshelfLayout: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[PreferKey.bookshelfLayout] == true }
    val backupIgnoreShowRss: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[PreferKey.showRss] == true }
    val backupIgnoreThreadCount: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[PreferKey.threadCount] == true }
    val backupIgnoreLocalBook: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[localBookKey] == true }
    val backupIgnoreManga: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[mangaKey] == true }
    val backupIgnoreMainNavigation: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[mainNavigationKey] == true }
    val backupIgnoreHomepageSettings: Boolean
        get() = synchronized(ignoreLock) { backupIgnoreConfig[homepageSettingsKey] == true }

    private val ignoreLock = Any()

    fun snapshotIgnoreConfig(): BackupIgnoreConfigSnapshot = synchronized(ignoreLock) {
        BackupIgnoreConfigSnapshot(
            restoreConfigItems = ignoreKeys.mapIndexed { index, key ->
                BackupIgnoreEntry(
                    key = key,
                    title = ignoreTitle[index],
                    checked = ignoreConfig[key] ?: false,
                )
            }.toImmutableList(),
            backupConfigItems = backupIgnoreKeys.mapIndexed { index, key ->
                BackupIgnoreEntry(
                    key = key,
                    title = backupIgnoreTitle[index],
                    checked = backupIgnoreConfig[key] ?: false,
                )
            }.toImmutableList(),
            restoreDbItems = dbIgnoreKeys.mapIndexed { index, key ->
                BackupIgnoreEntry(
                    key = key,
                    title = dbIgnoreTitle[index],
                    checked = dbIgnoreConfig[key] ?: false,
                )
            }.toImmutableList(),
            backupDbItems = backupDbIgnoreKeys.mapIndexed { index, key ->
                BackupIgnoreEntry(
                    key = key,
                    title = backupDbIgnoreTitle[index],
                    checked = backupDbIgnoreConfig[key] ?: false,
                )
            }.toImmutableList(),
        )
    }

    fun updateRestoreIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    ) = synchronized(ignoreLock) {
        configIgnored.forEach { (key, checked) -> ignoreConfig[key] = checked }
        dbIgnored.forEach { (key, checked) -> dbIgnoreConfig[key] = checked }
        saveIgnoreConfig()
        saveDbIgnoreConfig()
    }

    fun updateBackupIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    ) = synchronized(ignoreLock) {
        configIgnored.forEach { (key, checked) -> backupIgnoreConfig[key] = checked }
        dbIgnored.forEach { (key, checked) -> backupDbIgnoreConfig[key] = checked }
        saveBackupIgnoreConfig()
        saveBackupDbIgnoreConfig()
    }

    fun saveIgnoreConfig() {
        val json = GSON.toJson(ignoreConfig)
        FileUtils.createFileIfNotExist(ignoreConfigPath).writeText(json)
    }

    fun saveBackupIgnoreConfig() {
        val json = GSON.toJson(backupIgnoreConfig)
        FileUtils.createFileIfNotExist(backupIgnoreConfigPath).writeText(json)
    }

}
