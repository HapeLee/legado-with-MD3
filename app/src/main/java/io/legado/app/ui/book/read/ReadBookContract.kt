package io.legado.app.ui.book.read

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import io.legado.app.domain.model.readaloud.ReadAloudProgress
import io.legado.app.constant.ReadMenuBlurMode
import io.legado.app.constant.ReadMenuBlurStyle
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookMarking
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.HighlightRule
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.repository.ReadAloudSettingsRepository
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.ChapterSourceOverride
import io.legado.app.domain.model.TextProcessStyle
import io.legado.app.domain.model.readaloud.SpeechRoleType
import io.legado.app.domain.model.settings.ReadAloudContentSplitMode
import io.legado.app.domain.model.settings.ReadAloudTimerMode
import io.legado.app.domain.model.settings.ReadStyleItem
import io.legado.app.domain.usecase.BookmarkTargetVerdict
import io.legado.app.model.translation.TranslationChapterStatus
import io.legado.app.ui.book.changesource.ChapterSourceTarget
import io.legado.app.ui.book.read.sheet.ReaderBookSheetTab
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.ui.dict.ColorDictApp
import io.legado.app.ui.dict.ColorDictGeometry
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlin.uuid.Uuid

@Stable
data class ReminderUiState(
    val id: String = Uuid.random().toString(),
    val message: String,
    val actionText: String? = null,
    val actionIntent: ReadBookIntent? = null,
    val type: ReminderType? = null,
)

sealed interface ReminderType {
    data class DayNightReminder(val targetIsNight: Boolean) : ReminderType
}

@Stable
data class ReadBookMenuState(
    val visible: Boolean = false,
    val routeStack: ImmutableList<ReadBookMenuRoute> = persistentListOf(ReadBookMenuRoute.Main),
) {
    val currentRoute: ReadBookMenuRoute
        get() = routeStack.lastOrNull() ?: ReadBookMenuRoute.Main

    val canNavigateBack: Boolean
        get() = routeStack.size > 1
}

@Immutable
sealed interface ReadBookMenuRoute {
    data object Main : ReadBookMenuRoute
    data object ReadStyle : ReadBookMenuRoute
    data object ReadAloud : ReadBookMenuRoute
    data object AutoRead : ReadBookMenuRoute
    data object TypographyConfig : ReadBookMenuRoute
    data object InformationConfig : ReadBookMenuRoute
    data object PaddingConfig : ReadBookMenuRoute
    data object ThemeList : ReadBookMenuRoute
}

@Stable
data class ReadBookStyleConfig(
    val styleSelect: Int = 0,
    val styleName: String = "文字",
    val bgAlpha: Float = 1f,
    // Day mode
    val bgType: Int = 0,
    val bgStr: String = "#EEEEEE",
    val darkStatusIcon: Boolean = true,
    // Night mode
    val bgTypeNight: Int = 0,
    val bgStrNight: String = "#000000",
    val darkStatusIconNight: Boolean = false,
    // E-Ink mode
    val bgTypeEInk: Int = 0,
    val bgStrEInk: String = "#FFFFFF",
    val darkStatusIconEInk: Boolean = true,
    // Text
    val textSize: Int = 20,
    val textColor: String = "#3E3D3B",
    val textColorNight: String = "#CCCCCC",
    val textColorEInk: String = "#000000",
    val textFont: String = "",
    val titleFont: String = "",
    // Page anim
    val pageAnim: Int = 0,
    val pageAnimEInk: Int = 4,
    // 翻页速度挡位 0:极速 1:快速 2:适中(默认) 3:优雅，取值与时长见 ReaderPageTurnSpeed
    val pageAnimSpeed: Int = 2,
    // Layout
    val shareLayout: Boolean = false,
    /** 阅读主题弹窗（背景网格）的列数，来自阅读设置 DataStore（2..6）。 */
    val gridColumns: Int = 4,
    // 排版自带的阅读菜单配色，作为 DataStore 里 readMenu*Color 为 0（未自定义）时的回退
    val menuBgColorDay: Int = 0,
    val menuBgColorNight: Int = 0,
    val menuAccentColorDay: Int = 0,
    val menuAccentColorNight: Int = 0,
    // Config list for style selector
    val configCount: Int = 1,
    val styleItems: ImmutableList<ReadStyleItem> = persistentListOf(),
) {
    // Computed properties for background mode
    val isDayBgImage: Boolean get() = bgType != 0
    val isNightBgImage: Boolean get() = bgTypeNight != 0
}

@Stable
data class ReadSheetConfigUiState(
    /** 正文字号（sp）。正文排版与高亮预览用它。 */
    val textSize: Int = 20,
    val letterSpacing: Float = 0f,
    val lineSpacing: Int = 0,
    val paragraphSpacing: Int = 0,
    val paragraphIndentCount: Int = 2,
    val textItalic: Boolean = false,
    val textBold: Int = 0,
    val chineseConverterType: Int = 0,
    val textColor: Int = 0,
    val textAccentColor: Int = 0,
    val titleMode: Int = 0,
    val titleBold: Int = 0,
    val titleSegType: Int = 0,
    val titleSegDistance: Int = 0,
    val titleSegFlag: String = "",
    val titleSegScaling: Float = 1f,
    val titleLineSpacingExtra: Int = 0,
    val titleLineSpacingSub: Int = 0,
    val titleSize: Int = 0,
    val titleSizeRelative: Boolean = true,
    val titleTopSpacing: Int = 0,
    val titleBottomSpacing: Int = 0,
    val titleColor: Int = 0,
    val titleColorNight: Int = 0,
    val textColorDay: Int = 0,
    val textColorNight: Int = 0,
    /** 预览底色：白天/夜间那两套阅读背景（背景是图时为 0，预览回落到主题表面）。 */
    val bgColorDay: Int = 0,
    val bgColorNight: Int = 0,
    val textShadow: Boolean = false,
    val textShadowColor: Int = 0,
    val shadowRadius: Float = 0f,
    val shadowDx: Float = 0f,
    val shadowDy: Float = 0f,
    val underline: Boolean = false,
    val dottedLine: Boolean = false,
    val underlineExtend: Boolean = false,
    val underlineColor: Int = 0,
    val underlineHeight: Int = 0,
    val underlinePadding: Int = 0,
    val dottedBase: Float = 0f,
    val dottedRatio: Float = 0f,
    val paddingTop: Int = 0,
    val paddingBottom: Int = 0,
    val paddingLeft: Int = 0,
    val paddingRight: Int = 0,
    val headerPaddingTop: Int = 0,
    val headerPaddingBottom: Int = 0,
    val headerPaddingLeft: Int = 0,
    val headerPaddingRight: Int = 0,
    val footerPaddingTop: Int = 0,
    val footerPaddingBottom: Int = 0,
    val footerPaddingLeft: Int = 0,
    val footerPaddingRight: Int = 0,
    // 页眉页脚字体
    val headerFont: String = "",
    val footerFont: String = "",
    val headerFontSize: Int = 12,
    val footerFontSize: Int = 12,
    val applyHeaderStyle: Boolean = true,
    /** -1 表示"跟随主题分割线"，0 表示"跟随正文颜色"。 */
    val tipDividerColor: Int = 0,
    val headerMode: Int = 0,
    val footerMode: Int = 0,
    val showHeaderLine: Boolean = false,
    val showFooterLine: Boolean = false,
    val tipHeaderLeft: Int = 0,
    val tipHeaderMiddle: Int = 0,
    val tipHeaderRight: Int = 0,
    val tipFooterLeft: Int = 0,
    val tipFooterMiddle: Int = 0,
    val tipFooterRight: Int = 0,
    val customTipHeaderLeft: String = "",
    val customTipHeaderMiddle: String = "",
    val customTipHeaderRight: String = "",
    val customTipFooterLeft: String = "",
    val customTipFooterMiddle: String = "",
    val customTipFooterRight: String = "",
    /** 0 表示"跟随正文颜色"，展示时回退到 [textColorDay] / [textColorNight]。 */
    val tipHeaderColor: Int = 0,
    val tipHeaderColorNight: Int = 0,
    val tipFooterColor: Int = 0,
    val tipFooterColorNight: Int = 0,
    val textFullJustify: Boolean = true,
    val textBottomJustify: Boolean = true,
    val configNames: ImmutableList<String> = persistentListOf(),
)

/**
 * 离线缓存弹窗的范围预览。
 *
 * [pendingChapters] 只按「正文是否已存在」统计（与目录的已缓存判定一致），
 * 严格的图片完整性判定留到派发时逐章进行，避免打开弹窗就扫全书的图片索引。
 */
@Stable
data class CacheRangePreview(
    val bookUrl: String,
    val start: Int,
    val end: Int,
    val totalChapters: Int,
    val cachedChapters: Int,
    val pendingChapters: Int,
)

/** 书签/笔记跳转前校验未通过的目标，弹「仍跳转」确认框。 */
@Stable
data class PendingBookmarkTarget(
    val chapterIndex: Int,
    val chapterPos: Int,
    val verdict: BookmarkTargetVerdict,
)

/**
 * 底栏进度条与阅读锚点胶囊要用的定位数据，独立成流（`ReadBookViewModel.seekState`）。
 * 翻页、拖动翻页、`upSeekBarThrottle`（200 ms）都会刷新它；并入 [ReadBookUiState] 会让
 * 每一次刷新重组整个阅读屏（正文画布 + chrome），消费方只有 `MenuBottomBar` 和
 * `ReadBookFloatingActionBar`，它们各自 collect 这条流。
 */
@Stable
data class ReadSeekUiState(
    val seekProgress: Int = 0,
    val seekMax: Int = 0,
    val readingAnchorAvailable: Boolean = false,
)

@Stable
data class ReadBookUiState(
    val book: Book? = null,
    val inBookshelf: Boolean = true,
    val bookSource: BookSource? = null,
    val chapterSource: ChapterSourceOverride? = null,
    val restoringChapterSource: Boolean = false,
    val bookName: String = "",
    val chapterName: String = "",
    val chapterUrl: String = "",
    val chapterSize: Int = 0,
    /**
     * 当前章是否可以走书源付费：书源配了 payAction，且本章是 VIP 未购买章。
     * 顶栏胶囊、顶栏「章名 + 书源」行、书籍抽屉三处共用这一个判定。
     */
    val chapterPayable: Boolean = false,
    val durChapterIndex: Int = 0,
    val durChapterPos: Int = 0,
    val isLocalBook: Boolean = true,
    val msg: String? = null,
    val isInitFinish: Boolean = false,
    val activeReminder: ReminderUiState? = null,
    // Search
    val searchMenuVisible: Boolean = false,
    val isShowingSearchResult: Boolean = false,
    val searchContentQuery: String = "",
    val searchResultList: ImmutableList<SearchResult> = persistentListOf(),
    val searchResultIndex: Int = 0,
    // Read aloud / auto page
    val isReadAloudRunning: Boolean = false,
    val isReadAloudPaused: Boolean = false,
    /** 朗读位置是否跟随当前显示页；手动翻页/跳章后为 false（显示"回到朗读位置"悬浮条）。 */
    val readAloudFollow: Boolean = true,
    /** 朗读位置脱离当前页时的悬浮提示开关；关闭时手动翻页朗读跟随新页面。 */
    val readAloudDetachReminderEnabled: Boolean = false,
    val readAloudEngineName: String = "",
    val readAloudCharacterName: String = "",
    val readAloudRoleType: SpeechRoleType = SpeechRoleType.Narrator,
    val readAloudChapterPosition: Int = 0,
    val readAloudChapterLength: Int = 0,
    val isAutoPage: Boolean = false,
    // Replace rules
    val replaceRuleEnabled: Boolean = false,
    val effectiveReplaceCount: Int = 0,
    val effectiveContentProcessCount: Int = 0,
    val effectiveReplaceRules: ImmutableList<ReplaceRule> = persistentListOf(),
    val allReplaceRules: ImmutableList<ReplaceRuleItemUi> = persistentListOf(),
    val chineseConverterActive: Boolean = false,
    // Translation
    val translationMode: Boolean = false,
    val translationStatus: TranslationChapterStatus = TranslationChapterStatus.Idle,
    val menuState: ReadBookMenuState = ReadBookMenuState(),
    // Ordered modal layers; opening a child retains its parent.
    val sheetStack: ImmutableList<ReadBookSheet> = persistentListOf(),
    /** Saved source waiting for the retained change-source sheet to repeat its search. */
    val pendingEditedSource: String? = null,
    // 主题列表长按进"背景文字配置"时暂时收起菜单面板，浮层全关后凭此恢复（规则见 ReadBookViewModel）
    val menuHiddenBySheet: Boolean = false,
    val activeDialog: ReadBookDialog? = null,
    /** 书签/笔记跳转前校验不通过时的待确认目标（弹确认框）。 */
    val pendingBookmarkTarget: PendingBookmarkTarget? = null,
    /** 离线缓存弹窗的范围预览，由输入防抖后回填。 */
    val cacheRangePreview: CacheRangePreview? = null,
    /** 支持 ColorDict/GoldenDict 协议的已安装辞典应用（ViewModel 查询）。 */
    val externalDictApps: ImmutableList<ColorDictApp> = persistentListOf(),
    val externalDictLoading: Boolean = false,
    // Menu state (for overflow menu)
    val isLocalTxt: Boolean = false,
    val isEpub: Boolean = false,
    val useReplaceRule: Boolean = false,
    val reSegment: Boolean = false,
    val delRubyTag: Boolean = false,
    val delHTag: Boolean = false,
    val sameTitleRemoved: Boolean = false,
    val isReadingProgressSyncConfigured: Boolean = false,
    // Content edit
    // 正文编辑域状态见 ContentEditUiState —— 由 ReadContentEditDelegate 独立持有
    val preDownloadNum: Int = 10,
    val preSynthesisConcurrency: Int = 3,
    val audioCacheCleanTime: Int = 10,
    // Read aloud config
    val readAloudIgnoreAudioFocus: Boolean = false,
    val readAloudPauseOnPhoneCall: Boolean = false,
    val readAloudWakeLock: Boolean = false,
    val readAloudKeepOnExit: Boolean = false,
    val showReadAloudCapsule: Boolean = true,
    val capsuleAutoCollapse: Boolean = true,
    val readAloudCapsuleOffsetX: Float = 0f,
    val readAloudCapsuleOffsetY: Float = 0f,
    val readAloudMediaButtonPerNext: Boolean = false,
    val readAloudByPage: Boolean = false,
    /** 内容划分方式（[ReadAloudContentSplitMode.storageValue]）。 */
    val readAloudContentSplitMode: String = ReadAloudContentSplitMode.Default.storageValue,
    /** 「按符号」划分方式选中的标点，空集合表示使用默认句末标点。 */
    val readAloudContentSplitSymbols: ImmutableSet<String> = persistentSetOf(),
    val readAloudSystemMediaCompat: Boolean = true,
    val readAloudAndroidMediaControl: Boolean = false,
    val readAloudStreamAudio: Boolean = false,
    val readAloudLoudnessBalance: Boolean = false,
    val readAloudTtsFollowSys: Boolean = false,
    val readAloudTtsSpeechRate: Int = 10,
    /** 当前朗读链路的最终播放倍率上限；系统 TTS 8.5×，HTTP/ExoPlayer 8.0×。 */
    val readAloudMaxPlaybackSpeed: Float = 8.5f,
    val readAloudTtsTimer: Int = 0,
    /** 分钟定时到点后读完本章再停；只对分钟模式有意义。 */
    val readAloudFinishCurrentChapterAfterTimer: Boolean = false,
    /** 定时模式：分钟 / 章节（[ReadAloudTimerMode.storageValue]）。 */
    val readAloudTimerMode: String = ReadAloudTimerMode.Minute.storageValue,
    /** 章节定时剩余章数；0 表示未开启。 */
    val readAloudTimerChapters: Int = 0,
    val speechAnalysisMode: String = "rule",
    val speechAnalysisReasoningLevel: String = AiReasoningLevel.OFF.storageValue,
    val useMultiSpeaker: Boolean = true,
    /** 多角色分配开关（胶囊渲染 + 点击分配），与多角色朗读独立。 */
    val multiRoleCast: Boolean = false,
    /** 背景音乐分配开关（正文段首配乐胶囊 + 朗读时的独立配乐轨）。 */
    val bgmAssign: Boolean = false,
    /** 每章开头是否朗读章节标题；与正文标题是否显示（`titleMode`）无关。 */
    val readChapterTitle: Boolean = true,
    /** 背景音乐总音量（0f–1f），与曲目自身音量、段内音量相乘。 */
    val bgmVolume: Float = 1f,
    val defaultReadAloudInterface: String = ReadAloudSettingsRepository.DEFAULT_INTERFACE_CLASSIC,
    val readAloudParagraphInterval: Int = 0,
    /**
     * 朗读设置卡片当前停在哪个 tab（0 常规 / 1 引擎与音色 / 2 角色与配乐）。
     *
     * 存在这里而不是卡片里：卡片是窗口级浮层，压进整屏页（引擎与音色 / 角色与配乐里
     * 那几个跳转项）时它会被拆掉，`rememberPagerState` 的初值回到 0，回来就落在常规 tab。
     */
    val readAloudConfigTab: Int = 0,
    // Style config (reactive state for ReadBookConfig)
    val styleConfig: ReadBookStyleConfig = ReadBookStyleConfig(),
    val sheetConfig: ReadSheetConfigUiState = ReadSheetConfigUiState(),
    // Menu config (from ReadBookConfig via repository)
    val menuConfig: ReadMenuConfig = ReadMenuConfig(),
    // AI 域状态见 ReadAiUiState —— 由 ReadAiDelegate 独立持有
    val eyeProtection: EyeProtectionUiState = EyeProtectionUiState(),
) {
    val activeSheet: ReadBookSheet?
        get() = sheetStack.lastOrNull()

    /** 分段切换替换栈顶；普通跳转保留返回路径，重复打开栈顶不会叠加。 */
    internal fun withMenuRoute(
        route: ReadBookMenuRoute,
        replaceTop: Boolean = false,
        resetStack: Boolean = false,
    ): ReadBookUiState {
        val stack = menuState.routeStack
        val next = when {
            resetStack -> persistentListOf(ReadBookMenuRoute.Main, route)
            replaceTop && stack.size <= 1 -> persistentListOf(ReadBookMenuRoute.Main, route)
            replaceTop -> (stack.dropLast(1) + route).toImmutableList()
            stack.lastOrNull() == route -> stack
            else -> (stack + route).toImmutableList()
        }
        return copy(
            menuState = menuState.copy(visible = true, routeStack = next),
            menuHiddenBySheet = false,
        )
    }

    internal fun withMenuBack(): ReadBookUiState = copy(
        menuState = if (menuState.canNavigateBack) {
            menuState.copy(routeStack = menuState.routeStack.dropLast(1).toImmutableList())
        } else {
            ReadBookMenuState()
        },
    )

    /** 关闭编辑浮层后，恢复长按主题时收起的菜单。 */
    internal fun withDismissedSheet(): ReadBookUiState = withSheet(null).copy(
        menuState = if (menuHiddenBySheet) menuState.copy(visible = true) else menuState,
        menuHiddenBySheet = false,
    )

    /** Reuse an existing layer of the same kind rather than opening duplicate modal windows. */
    fun withSheet(sheet: ReadBookSheet?): ReadBookUiState {
        val next = if (sheet == null) {
            sheetStack.dropLast(1)
        } else {
            val existing = sheetStack.indexOfLast { it::class == sheet::class }
            val parents = if (existing >= 0) sheetStack.take(existing) else sheetStack
            parents + sheet
        }
        return copy(
            sheetStack = next.toImmutableList(),
            pendingEditedSource = pendingEditedSource.takeIf {
                next.any { it is ReadBookSheet.ChangeBookSource }
            },
        )
    }

    fun clearSheets(): ReadBookUiState =
        copy(sheetStack = persistentListOf(), pendingEditedSource = null)

    inline fun <reified T : ReadBookSheet> findSheet(): T? = sheetStack.lastOrNull { it is T } as? T

    val menuVisible: Boolean
        get() = menuState.visible

    /** 朗读设置卡片是否打开；经典控制面板与听书播放界面共用同一份设置内容。 */
    val isReadAloudConfigOpen: Boolean
        get() = findSheet<ReadBookSheet.ReadAloudConfig>() != null
}

/** 护眼模式设置，来源是 ThemeSettings，与外观设置共用同一份值。 */
@Stable
data class EyeProtectionUiState(
    val enabled: Boolean = false,
    val intensity: Int = 50,
    val autoNight: Boolean = false,
    val schedule: Boolean = false,
    val startTime: String = "22:00",
    val endTime: String = "07:00",
) {
    val configured: Boolean
        get() = enabled || autoNight
}

@Stable
data class ContentProcessConfigUiState(
    val isLoading: Boolean = false,
    val items: ImmutableList<ContentProcessItemUi> = persistentListOf(),
    val deleteItem: ContentProcessItemUi? = null,
    val errorMessage: String? = null,
)

@Stable
data class ContentProcessItemUi(
    val id: String,
    val kind: String,
    val actionType: String,
    val enabled: Boolean,
    val chapterIndex: Int,
    val selectedText: String,
    val replacementText: String,
    val createdAt: Long,
)

@Stable
data class ReplaceRuleItemUi(
    val id: Long,
    val name: String,
    val group: String?,
    val pattern: String,
    val replacement: String,
    val enabled: Boolean,
)

@Stable
data class ReadMenuConfig(
    val titleBarIconPosition: Int = 3,
    val showTitleBarIcons: Boolean = false,
    val readMenuFloatingBottomBar: Boolean = true,
    val readMenuBottomCornerRadius: Int = 32,
    val readMenuIconItemsPerRow: Int = 5,
    val readMenuIconRowCount: Int = 1,
    val readMenuBorderWidth: Int = 1,
    val readMenuBorderColor: Int = 0,
    val readMenuBorderColorNight: Int = 0,
    val readMenuTextColor: Int = 0,
    val readMenuTextColorNight: Int = 0,
    val readMenuBlurAlpha: Int = 85,
    val readMenuBlurColor: Int = 0,
    val readMenuBlurColorNight: Int = 0,
    val readMenuPaletteStyle: String = "",
    val readMenuBlurRadius: Int = 24,
    val readMenuLensRadius: Float = 24f,
    val readMenuTopBarBlurMode: Int = ReadMenuBlurMode.None,
    val readMenuBottomBarBlurMode: Int = ReadMenuBlurMode.None,
    val readMenuTopBarLiquidGlassButtons: Boolean = false,
    val readMenuTopBarMergeButtons: Boolean = false,
    val readMenuTopBarTitleCapsule: Boolean = false,
    val readMenuBottomBarLiquidGlassButtons: Boolean = false,
    val readMenuFloatingIconLiquidGlass: Boolean = false,
    val readMenuTopBarBlurStyle: Int = ReadMenuBlurStyle.Solid,
    val readMenuBottomBarBlurStyle: Int = ReadMenuBlurStyle.Solid,
    val readMenuIconStyle: Int = 1,
    val titleBarIconStyle: Int = 1,
    val readMenuIconShowText: Boolean = false,
    val readSliderMode: String = "0",
    val titleBarCustomIcons: ImmutableMap<String, String> = persistentMapOf(),
    val readMenuCustomIcons: ImmutableMap<String, String> = persistentMapOf(),
    val titleBarButtons: ImmutableList<ReadBookButtonConfigItem> = persistentListOf(),
    val bottomBarButtons: ImmutableList<ReadBookButtonConfigItem> = persistentListOf(),
    /**
     * 顶栏按钮配置。可选 id 见 [ReadBookTopBarActionIds]。
     * 与 [titleBarButtons]（浮动图标行，同属一个图标池）分开存。
     */
    val titleBarActions: ImmutableList<ReadBookButtonConfigItem> = persistentListOf(),
    val moreActionItems: ImmutableList<ReadBookButtonConfigItem> = persistentListOf(),
    val showBrightnessView: String = "0",
    val brightnessVwPos: String = "1",
    val readBrightness: Int = 100,
    val brightnessAuto: Boolean = true,
    val showMenuIcon: Boolean = false,
    val titleBarCompact: Boolean = false,
)

@Immutable
data class ReadBookButtonConfigItem(
    val id: String,
    val enabled: Boolean,
)

/** 共享图标池：顶栏、浮动图标、底栏共用的那批通用按钮。完整池见 `ReadMenuActionIds`。 */
internal val ReadBookButtonIds = listOf(
    "ai_chat",
    "ai_summary",
    "ai_rewrite",
    "more_actions",
    "search",
    "auto_page",
    "catalog",
    "read_aloud",
    "eye_protection",
    "setting",
    "addBookmark",
    "theme",
    "prev_chapter",
    "next_chapter",
    "replace",
    "replace_badge",
    "translate",
    "refresh_current",
    "multi_role_read",
    "multi_role_cast",
    "cast_table",
    "ai_cast",
    "bubble_style",
)

internal val MoreActionIds = listOf(
    "source_custom_button", "source_login", "source_pay", "edit_source", "disable_source",
    "change_source", "refresh", "download", "audio_download",
    "ai_chat", "edit_content", "add_bookmark",
    "text_processing", "reverse_content", "re_segment",
    "del_ruby", "del_h", "toc_rule", "charset", "image_style", "page_anim",
    "simulated_reading", "get_progress", "cover_progress", "highlight_rule", "read_style",
    "bubble_style", "bottom_button_config", "log",
)

@Immutable
data class ReadBookInitRequest(
    val bookUrl: String? = null,
    val inBookshelf: Boolean = true,
    val chapterChanged: Boolean = false,
    val chapterIndex: Int = -1,
    val chapterPos: Int = -1,
    val recoveredChapter: io.legado.app.domain.model.RecoveryTarget? = null,
    val recoveredDigest: String? = null,
)

/**
 * 朗读设置卡片里可跳转的整屏子页。
 *
 * 这些都是全局设置、不需要书籍上下文，所以共用一条跳转通道（[ReadBookIntent.OpenReadAloudSubPage]）：
 * 阅读界面走 `ReadBookEffect`，听书播放页走 `ReadAloudPlayerConfigHostAction`，两边映射到同一批路由。
 */
enum class ReadAloudSubPage {
    /** 角色声音池。 */
    VoicePool,

    /** 背景音乐池。 */
    BgmPool,

    /** 朗读胶囊外观。 */
    CapsuleStyle,
}

sealed interface ReadBookIntent {
    // Initialization
    data class InitData(val request: ReadBookInitRequest) : ReadBookIntent
    data class InitReadBookConfig(val request: ReadBookInitRequest) : ReadBookIntent
    data class CheckSwitchDayNight(val lux: Float) : ReadBookIntent
    data object DismissReminder : ReadBookIntent

    // Navigation
    data object NextPage : ReadBookIntent
    data object PrevPage : ReadBookIntent
    data object NextChapter : ReadBookIntent
    data object PrevChapter : ReadBookIntent
    data class OpenChapter(val index: Int, val pos: Int = 0) : ReadBookIntent
    data class SkipToPage(val pageIndex: Int) : ReadBookIntent

    // Menu
    data object ToggleMenu : ReadBookIntent
    data object ShowMenu : ReadBookIntent
    data object HideMenu : ReadBookIntent
    data class OpenReadMenuRoute(val route: ReadBookMenuRoute) : ReadBookIntent
    /**
     * Tab 切换用：**替换栈顶**而不是 push —— 主题弹窗顶部"主题/排版"分段切换走这条，
     * 这样在排版面板按返回是回主菜单，而不是回到上一个 Tab。
     */
    data class SwitchReadMenuRoute(val route: ReadBookMenuRoute) : ReadBookIntent
    data object ReadMenuBack : ReadBookIntent

    // Search
    data class OpenSearch(
        val word: String?,
        val autoFocus: Boolean = true,
    ) : ReadBookIntent
    data object ExitSearch : ReadBookIntent
    data object ShowSearchMenu : ReadBookIntent
    data object HideSearchMenu : ReadBookIntent
    data class SetSearchResults(val results: List<SearchResult>, val index: Int, val query: String? = null) : ReadBookIntent
    data class SetSearchResultIndex(val index: Int) : ReadBookIntent
    data class SetShowingSearchResult(val value: Boolean) : ReadBookIntent
    data class NavigateSearchResultByOffset(val offset: Int) : ReadBookIntent
    data class NavigateToSearchResult(val result: SearchResult, val index: Int) : ReadBookIntent
    data class RestoreLastBookProgress(val fromCapsule: Boolean = false) : ReadBookIntent
    data class KeepCurrentBookProgress(val fromCapsule: Boolean = false) : ReadBookIntent

    // Read aloud
    data object ToggleReadAloud : ReadBookIntent

    // Auto page
    data object ToggleAutoPage : ReadBookIntent
    data object StopAutoPage : ReadBookIntent

    // Content operations
    data object RefreshCurrentChapter : ReadBookIntent
    data object RefreshAllChapters : ReadBookIntent
    data object RefreshContentAfter : ReadBookIntent
    data class ChangeReplaceRule(val enabled: Boolean) : ReadBookIntent
    data class SetReplaceRuleEnabled(val id: Long, val enabled: Boolean) : ReadBookIntent
    data class MoveReplaceRule(val draggedId: Long, val anchorId: Long, val afterAnchor: Boolean) :
        ReadBookIntent
    data object ToggleTranslation : ReadBookIntent
    data object OpenAiChat : ReadBookIntent
    data object OpenChapterSummary : ReadBookIntent
    data object OpenAiCurrentChapterRewrite : ReadBookIntent
    data object RetryChapterSummary : ReadBookIntent
    data class SetChapterSummaryReasoningLevel(val level: AiReasoningLevel) : ReadBookIntent
    data object LoadContentProcesses : ReadBookIntent
    data class ToggleContentProcess(val id: String, val enabled: Boolean) : ReadBookIntent
    data class RequestDeleteContentProcess(val item: ContentProcessItemUi) : ReadBookIntent
    data object ConfirmDeleteContentProcess : ReadBookIntent
    data object DismissDeleteContentProcess : ReadBookIntent

    // Change source
    data class ChangeSourceBook(val book: Book) : ReadBookIntent
    data class ChangeSource(val book: Book, val toc: List<BookChapter>) : ReadBookIntent
    data class AddSourceAsNewBook(val book: Book, val toc: List<BookChapter>) : ReadBookIntent

    // Activity result intents
    data class OpenChapterResult(
        val index: Int,
        val chapterPos: Int,
        val fromInternalLink: Boolean = false,
    ) : ReadBookIntent
    data class SourceEditResult(val sourceUrl: String) : ReadBookIntent
    data class SourceEditHandled(val sourceUrl: String) : ReadBookIntent
    data object ReplaceRuleResult : ReadBookIntent
    data class BookInfoResult(val bookDeleted: Boolean) : ReadBookIntent
    data class FontFolderSelected(val uri: Uri) : ReadBookIntent

    // Progress sync
    data class SureNewProgress(val progress: BookProgress) : ReadBookIntent
    data class SureSyncProgress(val progress: BookProgress) : ReadBookIntent

    // Bookmark
    data object AddBookmark : ReadBookIntent

    /** 下滑手势：本页无书签则直接存，有则取消。 */
    data object ToggleBookmark : ReadBookIntent
    data class SaveBookmark(val bookmark: io.legado.app.data.entities.Bookmark) : ReadBookIntent
    data class DeleteBookmark(val bookmark: io.legado.app.data.entities.Bookmark) : ReadBookIntent

    // Text selection
    data object CancelSelect : ReadBookIntent

    // System UI
    data object UpSystemUiVisibility : ReadBookIntent
    data object UpContent : ReadBookIntent

    // Brightness
    data class SetBrightness(val value: Int) : ReadBookIntent
    data class ToggleBrightnessAuto(val auto: Boolean) : ReadBookIntent

    // Seek bar jump
    data class SeekToChapter(val index: Int) : ReadBookIntent

    // Sheet / Dialog
    data class ShowSheet(val sheet: ReadBookSheet) : ReadBookIntent
    data object DismissSheet : ReadBookIntent
    data class DismissSheetIfTop(val sheet: ReadBookSheet) : ReadBookIntent
    data class SetActiveSheet(val sheet: ReadBookSheet?) : ReadBookIntent
    data class ShowDialog(val dialog: ReadBookDialog) : ReadBookIntent
    data class ResolveReadRecordAlias(val merge: Boolean, val rememberChoice: Boolean = false) : ReadBookIntent
    /** 清除所有持久化的未知作者决定，使冲突可以再次由用户确认。 */
    data object ClearReadRecordAliasDecisions : ReadBookIntent
    data object DismissDialog : ReadBookIntent

    // Source actions
    data object ShowLogin : ReadBookIntent
    data object PayAction : ReadBookIntent
    data object ConfirmPayAction : ReadBookIntent
    data object DisableSource : ReadBookIntent
    data object OpenSourceEdit : ReadBookIntent
    data class OpenSourceEditByUrl(val sourceUrl: String) : ReadBookIntent
    data object OpenBookInfo : ReadBookIntent
    data object OpenBookInfoDirect : ReadBookIntent
    data object OpenChapterList : ReadBookIntent
    data object OpenChapterUrl : ReadBookIntent
    data class SourceCustomButton(val longClick: Boolean) : ReadBookIntent
    data object ToggleReadUrlInBrowser : ReadBookIntent

    // Content edit
    data object OpenContentEdit : ReadBookIntent
    data object LoadContentEdit : ReadBookIntent
    data class SaveContentEdit(
        val content: String,
        val saveToSource: Boolean,
        val chapterTitle: String,
    ) : ReadBookIntent
    data object ResetContentEdit : ReadBookIntent
    data class SetContentEditText(val text: String) : ReadBookIntent
    data class SetContentEditTitle(val title: String) : ReadBookIntent
    data class SetContentEditBodyOnly(val enabled: Boolean) : ReadBookIntent
    data class SetContentEditSaveToSource(val value: Boolean) : ReadBookIntent

    // Tools
    data class RefreshImage(val src: String) : ReadBookIntent
    data class SaveImage(val src: String) : ReadBookIntent
    data object ReverseContent : ReadBookIntent
    data object ReverseRemoveSameTitle : ReadBookIntent
    data object RetranslateCurrentChapter : ReadBookIntent

    // Menu actions (moved from Activity)
    data object MenuUpdateToc : ReadBookIntent
    data object MenuCoverProgress : ReadBookIntent
    data object MenuSameTitleRemoved : ReadBookIntent
    data class MenuImageStyle(val style: String) : ReadBookIntent
    data object MenuGetProgress : ReadBookIntent
    data object MenuChangeSource : ReadBookIntent
    data object MenuBookChangeSource : ReadBookIntent
    data object MenuChapterChangeSource : ReadBookIntent
    data object MenuSettingReplace : ReadBookIntent
    data object MenuTocRegex : ReadBookIntent
    data class TocRegexResult(val tocRegex: String) : ReadBookIntent
    data object MenuRefreshDur : ReadBookIntent
    data object MenuRefreshAfter : ReadBookIntent
    data object MenuRefreshAll : ReadBookIntent
    data object MenuEnableReplace : ReadBookIntent
    data object MenuReSegment : ReadBookIntent
    data object MenuDelRubyTag : ReadBookIntent
    data object MenuDelHTag : ReadBookIntent
    data object MenuReverseContent : ReadBookIntent

    // Page anim config (selector dialog, needs Activity context)
    data object ShowPageAnimConfig : ReadBookIntent

    // Replace editor (needs Activity context for ActivityResult)
    data class OpenReplaceEditor(val id: Long, val pattern: String?) : ReadBookIntent
    data object ReplaceRuleChanged : ReadBookIntent
    data class DisableEffectiveReplace(val rule: ReplaceRule) : ReadBookIntent
    data object DisableChineseConverter : ReadBookIntent
    data object DisableReSegment : ReadBookIntent

    // Font folder picker (needs Activity context for ActivityResult)
    data object OpenFontFolderPicker : ReadBookIntent

    // Read style SAF actions
    data object OpenReadStyleImagePicker : ReadBookIntent
    data class OpenReadStyleImagePickerForMode(val isNight: Boolean) : ReadBookIntent
    data object OpenReadStyleImport : ReadBookIntent
    data object OpenReadStyleImportAsNew : ReadBookIntent
    data object OpenReadStyleExport : ReadBookIntent
    data class ReadStyleImageSelected(val uri: Uri) : ReadBookIntent
    data class ReadStyleImageSelectedForMode(val uri: Uri, val isNight: Boolean) : ReadBookIntent
    data class BookmarkBadgeImageSelected(val uri: Uri) : ReadBookIntent
    data object ClearBookmarkBadgeImage : ReadBookIntent
    data class ReadStyleConfigImportSelected(val uri: Uri) : ReadBookIntent
    data class ReadStyleConfigImportAsNewSelected(val uri: Uri) : ReadBookIntent
    data class ReadStyleConfigExportSelected(val uri: Uri) : ReadBookIntent
    data class ReadStyleConfigsExportSelected(val uri: Uri, val indices: List<Int>) : ReadBookIntent
    data class ExportReadStyleConfigs(val indices: List<Int>) : ReadBookIntent
    /** 打包选中的主题并直接调系统分享面板（与"导出"同一份打包逻辑，只是投放方式不同）。 */
    data class ShareReadStyleConfigs(val indices: List<Int>) : ReadBookIntent
    data object SaveReadStyleConfig : ReadBookIntent
    data object AddReadStyleConfig : ReadBookIntent
    /** 阅读主题弹窗（背景网格）的列数，2..6；持久化到阅读设置 DataStore。 */
    data class SetThemeGridColumns(val columns: Int) : ReadBookIntent
    data object DeleteCurrentReadStyleConfig : ReadBookIntent
    data class MoveReadStyleConfig(val from: Int, val to: Int) : ReadBookIntent
    data class DeleteReadStyleConfigs(val indices: List<Int>) : ReadBookIntent
    data class MoveReadStylesToEdge(val indices: List<Int>, val toTop: Boolean) : ReadBookIntent
    data class ApplyPresetTheme(val presetIndex: Int) : ReadBookIntent

    // Bookshelf
    data object RemoveFromBookshelf : ReadBookIntent

    // Typed config mutation — single entry point for all ReadBookConfig changes
    data class UpdateConfig(val update: ConfigUpdate) : ReadBookIntent

    // Highlight rules
    data object AddHighlightRule : ReadBookIntent
    data class EditHighlightRule(val rule: HighlightRule) : ReadBookIntent
    data class ToggleHighlightRule(val rule: HighlightRule, val enabled: Boolean) : ReadBookIntent
    data class SaveHighlightRule(val rule: HighlightRule) : ReadBookIntent
    data object DismissHighlightRuleEdit : ReadBookIntent
    data class RequestDeleteHighlightRule(val rule: HighlightRule) : ReadBookIntent
    data object ConfirmDeleteHighlightRule : ReadBookIntent
    data object DismissDeleteHighlightRule : ReadBookIntent
    data class MoveHighlightRule(val from: Int, val to: Int) : ReadBookIntent
    data object SaveHighlightRuleOrder : ReadBookIntent
    data class ImportHighlightRuleSource(val text: String) : ReadBookIntent
    data object OpenHighlightRuleImportPicker : ReadBookIntent
    data class HighlightRuleImportFileSelected(val uri: Uri) : ReadBookIntent
    data object CancelHighlightRuleImport : ReadBookIntent
    data class ToggleHighlightRuleImportSelection(val index: Int) : ReadBookIntent
    data class ToggleHighlightRuleImportAll(val isSelected: Boolean) : ReadBookIntent
    data class UpdateHighlightRuleImportItem(
        val index: Int,
        val rule: HighlightRule,
    ) : ReadBookIntent
    data object SaveImportedHighlightRules : ReadBookIntent

    /** 打开内置预设规则清单（多选后按 [SaveImportedHighlightRules] 入库）。 */
    data object ShowHighlightRulePresets : ReadBookIntent
    data object ExportHighlightRules : ReadBookIntent
    data object ExportHighlightRulesAsUrl : ReadBookIntent
    data class ExportHighlightRulesToFile(val uri: Uri) : ReadBookIntent

    // Icon picker — file IO handled by ViewModel
    data class SaveMenuCustomIcon(val id: String, val uri: Uri) : ReadBookIntent
    data class SaveTitleBarCustomIcon(val id: String, val uri: Uri) : ReadBookIntent
    data class OpenMenuCustomIconPicker(val id: String) : ReadBookIntent
    data class OpenTitleBarCustomIconPicker(val id: String) : ReadBookIntent
    data class SaveMenuButtonConfig(val items: List<ReadBookButtonConfigItem>) : ReadBookIntent
    data class SaveTitleBarButtonConfig(val items: List<ReadBookButtonConfigItem>) : ReadBookIntent

    /** 保存顶栏按钮顺序与开关。 */
    data class SaveTitleBarActionConfig(val items: List<ReadBookButtonConfigItem>) : ReadBookIntent
    data class SaveMoreActionsConfig(val items: List<ReadBookButtonConfigItem>) : ReadBookIntent

    // BgTextConfig (needs Activity for DialogFragment)
    data class OpenBgTextConfig(val index: Int) : ReadBookIntent

    // Day/night toggle
    data object ToggleDayNight : ReadBookIntent
    data object ToggleEyeProtection : ReadBookIntent
    data class EyeProtectionEnabledChanged(val value: Boolean) : ReadBookIntent
    data class EyeProtectionIntensityChanged(val value: Int) : ReadBookIntent
    data class EyeProtectionAutoNightChanged(val value: Boolean) : ReadBookIntent
    data class EyeProtectionScheduleChanged(val value: Boolean) : ReadBookIntent
    data class EyeProtectionStartTimeChanged(val value: String) : ReadBookIntent
    data class EyeProtectionEndTimeChanged(val value: String) : ReadBookIntent

    // Default font picker (needs Activity for AlertDialog)
    // Text action menu (moved from Activity)
    data class TextActionAloud(
        val text: String,
        val chapterPosition: Int? = null,
    ) : ReadBookIntent
    data class TextActionBookmark(val bookmark: Bookmark) : ReadBookIntent
    data class OpenMarking(val selection: Bookmark) : ReadBookIntent

    /** Prepare the inline selection-menu marking controls without opening the editor sheet. */
    data class OpenQuickMarking(val selection: Bookmark) : ReadBookIntent
    data class OpenQuickMarkingEdit(val id: String) : ReadBookIntent
    data class ApplyQuickMarking(val style: TextProcessStyle, val note: String? = null) :
        ReadBookIntent

    data object DismissQuickMarking : ReadBookIntent

    /** 从正文处理 Sheet 点标记项进入编辑模式。 */
    data class EditMarking(val id: String) : ReadBookIntent
    data object DismissMarking : ReadBookIntent
    data class SaveMarking(val style: TextProcessStyle, val note: String) : ReadBookIntent
    data object DeleteMarking : ReadBookIntent

    /** 书签/笔记跳转：先校验定位（源/标题），不通过则弹确认框。 */
    data class NavigateToBookmark(val bookmark: Bookmark) : ReadBookIntent
    data class NavigateToMarking(val marking: BookMarking) : ReadBookIntent
    data object ConfirmBookmarkTargetJump : ReadBookIntent
    data object CancelBookmarkTargetJump : ReadBookIntent
    data class TextActionReplace(val text: String) : ReadBookIntent
    data class TextActionSearchContent(val text: String) : ReadBookIntent
    data class TextActionDict(val text: String) : ReadBookIntent
    data class TextActionExternalDict(
        val text: String,
        val gravity: Int? = null,
        val height: Int? = null,
        val width: Int? = null,
    ) : ReadBookIntent
    /** 加载支持 ColorDict/GoldenDict 协议的已安装辞典应用。 */
    data object LoadExternalDictApps : ReadBookIntent
    /** 按设置直达默认辞典，否则弹出应用列表。 */
    data class RequestExternalDict(
        val text: String,
        val gravity: Int? = null,
        val height: Int? = null,
        val width: Int? = null,
    ) : ReadBookIntent
    /** 用户在应用列表中点选了一个辞典应用。 */
    data class SelectExternalDictApp(
        val app: ColorDictApp,
        val text: String,
        val gravity: Int? = null,
        val height: Int? = null,
        val width: Int? = null,
    ) : ReadBookIntent
    data class OpenAiTextClean(
        val text: String,
        val chapterIndex: Int,
        val chapterPosition: Int,
    ) : ReadBookIntent

    data object RetryAiTextClean : ReadBookIntent
    data class SetAiTextCleanReasoningLevel(val level: AiReasoningLevel) : ReadBookIntent
    data object ConfirmAiTextClean : ReadBookIntent
    data class OpenAiTextRewrite(
        val text: String,
        val chapterIndex: Int,
        val chapterPosition: Int,
    ) : ReadBookIntent

    data class SelectAiRewritePreset(val presetId: String) : ReadBookIntent
    data class SetAiRewriteTemporaryInstruction(val instruction: String) : ReadBookIntent
    data class SelectAiRewriteHistory(val artifactId: String) : ReadBookIntent
    data object GenerateAiTextRewrite : ReadBookIntent
    data object RetryAiTextRewrite : ReadBookIntent
    data class SetAiTextRewriteReasoningLevel(val level: AiReasoningLevel) : ReadBookIntent
    data object ConfirmAiTextRewrite : ReadBookIntent
    data object OpenAiRewritePresetConfig : ReadBookIntent
    data object CloseAiRewritePresetConfig : ReadBookIntent
    data object AddAiRewritePreset : ReadBookIntent
    data class EditAiRewritePreset(val preset: AiRewritePresetUi) : ReadBookIntent
    data class SetAiRewritePresetName(val name: String) : ReadBookIntent
    data class SetAiRewritePresetInstruction(val instruction: String) : ReadBookIntent
    data object SaveAiRewritePreset : ReadBookIntent
    data object CancelAiRewritePresetEdit : ReadBookIntent
    data class RequestDeleteAiRewritePreset(val preset: AiRewritePresetUi) : ReadBookIntent
    data object ConfirmDeleteAiRewritePreset : ReadBookIntent
    data object DismissDeleteAiRewritePreset : ReadBookIntent

    // Screen / selection config
    data class KeepLightChanged(val value: String) : ReadBookIntent
    data class SetOrientation(val value: String) : ReadBookIntent
    data class TextSelectAbleChanged(val enabled: Boolean) : ReadBookIntent

    // Media / TTS
    data class MediaButtonPressed(val play: Boolean) : ReadBookIntent
    data class TtsProgress(val progress: ReadAloudProgress) : ReadBookIntent

    // Dialog callback bridge
    data object ReadAloudAction : ReadBookIntent
    data object ConfirmAddCurrentBookToBookshelf : ReadBookIntent
    data object ExitWithoutAddingCurrentBookToBookshelf : ReadBookIntent

    // Read aloud config (needs Activity for DialogFragment)
    data object ShowReadAloudConfig : ReadBookIntent
    data object OpenPreDownloadNumPicker : ReadBookIntent
    data object OpenPreSynthesisConcurrencyPicker : ReadBookIntent
    data object OpenParagraphIntervalPicker : ReadBookIntent
    data object OpenCacheCleanTimePicker : ReadBookIntent
    data class ApplyPreDownloadNum(val value: Int) : ReadBookIntent
    data class ApplyPreSynthesisConcurrency(val value: Int) : ReadBookIntent
    data class ApplyAudioCacheCleanTime(val value: Int) : ReadBookIntent
    data class ApplyParagraphInterval(val value: Int) : ReadBookIntent
    data class SetReadAloudIgnoreAudioFocus(val value: Boolean) : ReadBookIntent
    data class SetReadAloudPauseOnPhoneCall(val value: Boolean) : ReadBookIntent
    data class SetReadAloudWakeLock(val value: Boolean) : ReadBookIntent
    data class SetReadAloudKeepOnExit(val value: Boolean) : ReadBookIntent
    data class SetShowReadAloudCapsule(val value: Boolean) : ReadBookIntent
    data class SetCapsuleAutoCollapse(val value: Boolean) : ReadBookIntent
    data object ResetReadAloudCapsulePosition : ReadBookIntent
    data class SetReadAloudCapsulePosition(val x: Float, val y: Float) : ReadBookIntent
    data class SetReadAloudMediaButtonPerNext(val value: Boolean) : ReadBookIntent

    /**
     * 内容划分方式与配套标点集合，取值是
     * [io.legado.app.domain.model.readaloud.ReadAloudContentSplitSetting.encode] 的编码。
     */
    data class SetReadAloudContentSplitMode(val value: String) : ReadBookIntent
    data class SetReadAloudSystemMediaCompat(val value: Boolean) : ReadBookIntent
    data class SetReadAloudAndroidMediaControl(val value: Boolean) : ReadBookIntent
    data class SetReadAloudStreamAudio(val value: Boolean) : ReadBookIntent
    data class SetReadAloudLoudnessBalance(val value: Boolean) : ReadBookIntent
    data object ReadAloudPrevParagraph : ReadBookIntent
    data object ReadAloudTogglePause : ReadBookIntent
    data object ReadAloudStop : ReadBookIntent
    data object ReadAloudNextParagraph : ReadBookIntent
    data object ReadAloudPrevChapter : ReadBookIntent
    data object ReadAloudNextChapter : ReadBookIntent
    /** 页面脱离朗读位置后，跳回朗读所在位置并恢复跟随。 */
    data object BackToSpeakingPosition : ReadBookIntent
    /** 页面脱离朗读位置后，从当前显示页重新开始朗读。 */
    data object ReadAloudFromHere : ReadBookIntent
    data class SetReadAloudTtsTimer(val value: Int) : ReadBookIntent

    /** [value] 是 [ReadAloudTimerMode.storageValue]。 */
    data class SetReadAloudTimerMode(val value: String) : ReadBookIntent
    data class SetReadAloudTimerChapters(val value: Int) : ReadBookIntent

    /** 分钟定时到点后是否读完本章再停。 */
    data class SetFinishCurrentChapterAfterTimer(val value: Boolean) : ReadBookIntent
    data class SetReadAloudTtsFollowSys(val value: Boolean) : ReadBookIntent
    data class SetReadAloudTtsSpeechRate(val value: Int) : ReadBookIntent
    data class SetSpeechAnalysisMode(val value: String) : ReadBookIntent
    data class SetSpeechAnalysisReasoningLevel(val value: String) : ReadBookIntent
    data class SetUseMultiSpeaker(val value: Boolean) : ReadBookIntent

    data class SetMultiRoleCast(val value: Boolean) : ReadBookIntent

    /** 背景音乐分配开关：正文段首渲染配乐胶囊，朗读时按场景换 BGM。 */
    data class SetBgmAssign(val value: Boolean) : ReadBookIntent

    /** 朗读章节标题开关：只影响朗读队列，不改正文渲染（正文标题仍由 `titleMode` 决定）。 */
    data class SetReadChapterTitle(val value: Boolean) : ReadBookIntent

    /** 背景音乐总音量（0f–1f）：与曲目音量、段内音量相乘，朗读设置里那根滑杆。 */
    data class SetBgmVolume(val value: Float) : ReadBookIntent

    /** 确认 = 分配 + 更新已有角色状态（永不创建；无匹配时 toast 提示改点创建）。selectedCharacterId 为下拉刚选中的角色 id，可空。 */
    data class ConfirmRoleCast(
        val ordinal: Int,
        val selectedCharacterId: String,
        val characterName: String,
        val voicePoolLabel: String,
        val voiceId: String,
        /** 变声器预设名，空 = 不变声（只有手动分配悬浮窗会传，AI 不自动配）。 */
        val voiceEffect: String = "",
    ) : ReadBookIntent

    /** 创建 = 新增配音角色（身份 = 名字+声音池，同名可多版本并存）并分配给这句话。 */
    data class CreateRoleCast(
        val ordinal: Int,
        val characterName: String,
        val voicePoolLabel: String,
        val voiceId: String,
        /** 变声器预设名，空 = 不变声（只有手动分配悬浮窗会传，AI 不自动配）。 */
        val voiceEffect: String = "",
    ) : ReadBookIntent

        /** AI 分配角色（当前章起 N 章批量识别+分配）。 */
    data object OpenAiCastDialog : ReadBookIntent

    /**
     * AI 识别背景音乐场景（同一个悬浮窗，但只跑配乐清那一趟）。
     *
     * 从朗读设置的背景音乐区进来：背景音乐分配就是它的开关，
     * 不需要先开多角色朗读。
     */
    data object OpenAiSceneDialog : ReadBookIntent

    /**
     * 启动 AI 分配。
     *
     * 范围三种给法，优先级从下到上：[onlyChapters]（重试，只跑这些章）>
     * [endChapter]（悬浮窗「指定范围」的显式终点）> [startChapter] + [count]（旧的「当前章 + N」）。
     * 章号一律是**0 基**目录下标（悬浮窗显示时 ±1 换算，见 AiCastDialogSheet）。
     */
    data class StartAiCast(
        val startChapter: Int,
        val count: Int,
        val reassign: Boolean,
        val presetId: String = "",
        val temporaryInstruction: String = "",
        /** 推理强度：AUTO 表示软件完全不干预，跟随模型与服务商的设置。思考过程一律回显（默认收起），不再有显示开关。 */
        val reasoningLevel: AiReasoningLevel = AiReasoningLevel.AUTO,
        /** 同一趟里再跑一遍 AI 分配背景音乐场景（角色分配完成后串行执行）。 */
        val assignScene: Boolean = false,
        /** 跑角色那一趟。纯场景入口给 false：只配乐，不动角色分配。 */
        val rolesPass: Boolean = true,
        /** 范围终点（含，0 基）；-1 = 由 [count] 推出。 */
        val endChapter: Int = -1,
        /** 只重跑这些章（失败/跳过的章）；非空时忽略范围三兄弟。 */
        val onlyChapters: List<Int> = emptyList(),
    ) : ReadBookIntent

    /** 取消进行中的 AI 分配。 */
    data object CancelAiCast : ReadBookIntent

    /**
     * 删除整章分配（AI 分配悬浮窗的「删除分配」）。
     *
     * [alsoScenes] = 连本章的背景音乐场景一起清掉：悬浮窗勾了「同时分配背景音乐场景」
     * 或走的是纯场景入口时，删除必须把这次分配的东西全清，否则场景会残留、
     * 表现为「删除分配对场景分配没作用」。
     */
    data class DeleteChapterCastAssignments(
        val chapterIndex: Int,
        val alsoScenes: Boolean = false,
    ) : ReadBookIntent

    /** 取消一句话的分配（回到未分配占位胶囊）。 */
    data class UnassignRoleCast(
        val ordinal: Int,
    ) : ReadBookIntent

    /** 段首配乐：设定这一段起播的背景音乐池 / 指定单曲（都为空 = 取消这段的分配）/ 本段音量。 */
    data class SetBgmScene(
        val paragraphIndex: Int,
        val poolName: String,
        val trackName: String,
        /** 本段音量（0f–1f），与配乐自身音量相乘。 */
        val volume: Float = 1f,
    ) : ReadBookIntent

    /** 段首配乐：清除这一段的分配。 */
    data class ClearBgmScene(
        val paragraphIndex: Int,
    ) : ReadBookIntent

    /**
     * 本章配乐总览里就地改一段（池/曲目/音量任一项）：写库 + 重排当前章，但**不关窗、不弹 toast**。
     *
     * 与 [SetBgmScene] 只差收尾那两件事：总览要连着改好几段，每改一下就关窗（或弹 toast）
     * 就没法用了。朗读中的配乐轨靠 BgmSceneStore.version 发现改动后即时改音量。
     */
    data class UpdateBgmScene(
        val paragraphIndex: Int,
        val poolName: String,
        val trackName: String,
        val volume: Float,
    ) : ReadBookIntent

    /** 总览里删掉一段的配乐：重排当前章让胶囊消失，但窗口留着继续改其它段。 */
    data class DeleteBgmScene(
        val paragraphIndex: Int,
    ) : ReadBookIntent
    data class SetDefaultReadAloudInterface(val value: String) : ReadBookIntent
    data object OpenSystemTtsSettings : ReadBookIntent
    data object ClearTtsCache : ReadBookIntent
    data object OpenTtsEnginesAndVoices : ReadBookIntent
    data object OpenTtsCache : ReadBookIntent
    data object OpenBookVoiceCasting : ReadBookIntent

    /** 朗读设置里跳到某个整屏子页（角色声音池 / 背景音乐池 / 朗读胶囊外观）。 */
    data class OpenReadAloudSubPage(val page: ReadAloudSubPage) : ReadBookIntent
    /** 朗读设置卡片停在哪个 tab（滑页和点 tab 都走这里）。 */
    data class SetReadAloudConfigTab(val tab: Int) : ReadBookIntent
    data object OpenReadAloudPlayer : ReadBookIntent
    data object OpenClassicReadAloudControls : ReadBookIntent
    data class SelectFont(val path: String) : ReadBookIntent
    data class SelectTitleFont(val path: String) : ReadBookIntent
    data class SelectTitleSystemTypeface(val index: Int) : ReadBookIntent
    data class SelectSystemTypeface(val index: Int) : ReadBookIntent
    data class ColorSelected(val dialogId: Int, val color: Int) : ReadBookIntent

    // Simulated reading apply (clear chapter cache + reinit)
    data object ApplySimulatedReading : ReadBookIntent

    // Page anim changed (reload content + update view)
    data object PageAnimChanged : ReadBookIntent

    // Download chapters
    data class DownloadChapters(val start: Int, val end: Int) : ReadBookIntent

    // 预览离线缓存范围：弹窗输入防抖后触发，只回填计数
    data class ScanCacheRange(val start: Int, val end: Int) : ReadBookIntent

    // Save chapter content (from chapter source change)
    data class SaveChapterContent(
        val target: ChapterSourceTarget,
        val content: String,
        val origin: String,
        val originName: String,
        val themeFingerprint: String?,
    ) : ReadBookIntent
    data class RestoreSelectedChapter(val target: ChapterSourceTarget) : ReadBookIntent
    data object RestoreChapterSource : ReadBookIntent
    data object ConfirmRestoreChapterSource : ReadBookIntent

    // Lifecycle (from route DisposableEffect)
    data object OnResume : ReadBookIntent
    data object OnPause : ReadBookIntent
    data object OnDispose : ReadBookIntent
    data class CloseReadBook(val keepReadAloud: Boolean = false) : ReadBookIntent
    data object OpenBooksDirPicker : ReadBookIntent
    data class BooksDirSelected(val uri: Uri) : ReadBookIntent
}

sealed interface ReadBookEffect {
    // Toast
    data class ShowToast(val message: String) : ReadBookEffect
    data class LongToast(val message: String) : ReadBookEffect
    data class TtsCacheCleared(val message: String) : ReadBookEffect

    // Navigation / lifecycle
    data object Finish : ReadBookEffect

    // Reader renderer operations handled by the route/controller boundary.
    data class UpdateReaderConfig(val actions: Set<ConfigUpdateAction>) : ReadBookEffect
    data class UpContent(
        val relativePosition: Int,
        val resetPageOffset: Boolean,
        val success: (() -> Unit)? = null,
    ) : ReadBookEffect
    data class UpPageAnim(val upRecorder: Boolean) : ReadBookEffect
    data object UpTime : ReadBookEffect
    data class UpBattery(val level: Int) : ReadBookEffect
    data object UpAloudState : ReadBookEffect
    data object UpSeekBar : ReadBookEffect
    data object UpMenuView : ReadBookEffect
    // PageChanged / ContentLoadFinish / LayoutPageCompleted 内联在
    // ReadBookController 的渲染回调——它们只在 controller 内部自产自销，不是 VM 的对外协议。
    data object RefreshBookContent : ReadBookEffect

    // Menu / UI actions
    data object AddBookmark : ReadBookEffect

    /** 书签集合变化后刷新三页的右上角书签角标。 */
    data object UpBookmarkBadge : ReadBookEffect
    data object CancelSelect : ReadBookEffect
    data object UpSystemUiVisibility : ReadBookEffect
    data class SetBrightness(val value: Int) : ReadBookEffect
    data class ToggleBrightnessAuto(val auto: Boolean, val value: Int) : ReadBookEffect

    // Read aloud / auto page
    data object ToggleReadAloud : ReadBookEffect
    data object ToggleAutoPage : ReadBookEffect
    data object StopAutoPage : ReadBookEffect

    // Search
    data class OpenSearch(
        val word: String?,
        val bookUrl: String,
        val autoFocus: Boolean = true,
    ) : ReadBookEffect
    data class NavigateToSearchResult(val result: SearchResult) : ReadBookEffect
    data object ExitSearch : ReadBookEffect

    // Source actions
    data class ShowLogin(val sourceUrl: String) : ReadBookEffect
    data class OpenSourceEdit(val sourceUrl: String) : ReadBookEffect
    data class OpenBookInfo(val name: String, val author: String, val bookUrl: String) : ReadBookEffect
    data class OpenChapterList(val bookUrl: String) : ReadBookEffect
    data class OpenWebView(
        val title: String,
        val url: String,
        val sourceOrigin: String?,
        val sourceName: String?,
        val sourceType: Int?,
        val html: String? = null,
    ) : ReadBookEffect

    data class RunSourceCustomButton(
        val event: String,
        val source: BookSource,
        val book: Book,
        val chapter: BookChapter?,
    ) : ReadBookEffect

    // Menu actions that need Activity
    data object MenuChangeSource : ReadBookEffect
    data object MenuBookChangeSource : ReadBookEffect
    data object MenuChapterChangeSource : ReadBookEffect
    data object MenuSettingReplace : ReadBookEffect
    data class MenuTocRegex(val bookUrl: String, val tocRegex: String?) : ReadBookEffect
    data class MenuImageStyleChanged(val style: String) : ReadBookEffect

    // 应用辞典：由 Route/Activity 构造并启动外部辞典 Intent
    data class LaunchExternalDict(
        val app: ColorDictApp,
        val text: String,
        val geometry: ColorDictGeometry?,
    ) : ReadBookEffect

    // Text action menu (needs Activity for View operations)
    data class TextActionAloudPosition(val chapterPosition: Int) : ReadBookEffect
    data class TextActionSpeak(val text: String) : ReadBookEffect
    data class TextActionReplace(val text: String, val bookName: String?, val bookSourceUrl: String?) : ReadBookEffect

    // Screen / selection
    data object UpScreenTimeOut : ReadBookEffect
    data class UpTextSelectAble(val enabled: Boolean) : ReadBookEffect

    // TTS

    // Dialogs (Activity-driven)
    data object ShowConfirmSkipToChapter : ReadBookEffect
    // Replace editor (needs Activity context for ActivityResult)
    data class OpenReplaceEditor(val id: Long, val pattern: String?) : ReadBookEffect

    // Font folder picker
    data object OpenFontFolderPicker : ReadBookEffect

    // Read style SAF actions
    data object OpenReadStyleImagePicker : ReadBookEffect
    data class OpenReadStyleImagePickerForMode(val isNight: Boolean) : ReadBookEffect
    data object OpenReadStyleImport : ReadBookEffect
    data object OpenReadStyleImportAsNew : ReadBookEffect
    data class OpenReadStyleExport(val fileName: String) : ReadBookEffect
    data class OpenReadStyleConfigsExport(val fileName: String, val indices: List<Int>) : ReadBookEffect
    data class OpenMenuCustomIconPicker(val id: String) : ReadBookEffect
    data class OpenTitleBarCustomIconPicker(val id: String) : ReadBookEffect
    data object OpenSystemTtsSettings : ReadBookEffect
    data object OpenTtsEnginesAndVoices : ReadBookEffect
    data object OpenTtsCache : ReadBookEffect
    data class OpenBookVoiceCasting(val bookUrl: String) : ReadBookEffect
    data class OpenAiChat(
        val bookUrl: String?,
        val bookName: String?,
        val bookAuthor: String?,
        val chapterIndex: Int?,
        val chapterTitle: String?,
    ) : ReadBookEffect
    data class OpenReadAloudSubPage(val page: ReadAloudSubPage) : ReadBookEffect
    data object OpenHighlightRuleImportPicker : ReadBookEffect
    data object OpenHighlightRuleExportPicker : ReadBookEffect

    // Day/night toggle
    data object ToggleDayNight : ReadBookEffect

    // Page anim changed — Activity calls readView.upPageAnim() + ReadBook.loadContent(false)
    data object PageAnimChanged : ReadBookEffect
    data class InvalidateReaderImage(val source: String) : ReadBookEffect
    data class InvalidateReaderImages(val sources: Set<String>) : ReadBookEffect

    // Download chapters — Activity calls CacheBook.start()；只带真正需要下载的章节（已剔除卷与已缓存）
    data class DownloadChapters(val indices: List<Int>) : ReadBookEffect

    // Other route-level Activity operations
    data object SetOrientation : ReadBookEffect
    data object OpenBooksDirPicker : ReadBookEffect
    data object BackupNow : ReadBookEffect

    // Export — Activity handles file writing
    data class ExportJson(val json: String) : ReadBookEffect
}

@Immutable
sealed interface ReadBookSheet {
    data object MoreActions : ReadBookSheet
    data class BookNavigation(val initialTab: ReaderBookSheetTab) : ReadBookSheet
    data object PageAnim : ReadBookSheet
    data object Download : ReadBookSheet

    /** 听书音频下载（朗读音频整章落本地，之后点朗读直接播本地文件）。 */
    data object AudioDownload : ReadBookSheet
    data object Charset : ReadBookSheet
    data object SimulatedReading : ReadBookSheet
    data object ToolButtonConfig : ReadBookSheet
    data object EyeProtection : ReadBookSheet
    data object FloatingBarIconConfig : ReadBookSheet

    /** 顶栏按钮配置（共用浮动图标/底栏的图标池）。 */
    data object TitleBarActionConfig : ReadBookSheet
    data object EffectiveReplaces : ReadBookSheet
    data object ContentProcesses : ReadBookSheet
    data object TextProcessing : ReadBookSheet
    data object ContentEdit : ReadBookSheet
    data object ChapterSummary : ReadBookSheet
    data object AiTextClean : ReadBookSheet
    data object AiTextRewrite : ReadBookSheet
    data object AiRewritePresetConfig : ReadBookSheet
    data object AppLog : ReadBookSheet
    data class ChangeChapterSource(val target: ChapterSourceTarget) : ReadBookSheet
    data object ChangeBookSource : ReadBookSheet
    data object ShadowSet : ReadBookSheet

    /**
     * AI 分配悬浮窗。[sceneOnly] = 从背景音乐区进来的纯场景模式：
     * 角色状态、分配要求、临时要求、角色记忆这些只管角色的分区都不显示。
     */
    data class AiCastDialog(val sceneOnly: Boolean = false) : ReadBookSheet

    data class RoleCast(
        val ordinal: Int,
    ) : ReadBookSheet

    /** 背景音乐场景弹层：点击正文段首配乐胶囊打开，锚点是段序号。 */
    data class BgmScene(
        val paragraphIndex: Int,
    ) : ReadBookSheet

    /** 本章背景音乐总览：一屏看完/改完本章所有配乐区间。 */
    data object BgmSceneTable : ReadBookSheet
    data object UnderlineConfig : ReadBookSheet
    data object FontSelect : ReadBookSheet
    data object TitleFontSelect : ReadBookSheet
    data object HighlightRuleConfig : ReadBookSheet
    data object Marking : ReadBookSheet
    data object MoreConfig : ReadBookSheet

    /** 段评气泡快速切换。 */
    data object BubbleStyle : ReadBookSheet

    data object TextSelectMenuConfig : ReadBookSheet
    data object BgTextConfig : ReadBookSheet
    data object ReadAloudConfig : ReadBookSheet
    data object PreDownloadConfig : ReadBookSheet
    data object PreSynthesisConcurrencyConfig : ReadBookSheet
    data object AudioCacheCleanConfig : ReadBookSheet
    data object ParagraphIntervalConfig : ReadBookSheet
    data object ClickActionConfig : ReadBookSheet
    data object PageKeyConfig : ReadBookSheet
    data object InfoConfig : ReadBookSheet
    data class Dict(val word: String) : ReadBookSheet
    data class ExternalDict(
        val word: String,
        val gravity: Int? = null,
        val height: Int? = null,
        val width: Int? = null,
    ) : ReadBookSheet
    data class Bookmark(
        val bookmark: io.legado.app.data.entities.Bookmark,
        val editPos: Int = -1,
    ) : ReadBookSheet

    data class Photo(
        val src: String,
        val sourceOrigin: String? = null,
    ) : ReadBookSheet
}

@Immutable
sealed interface ReadBookDialog {
    data class ReadRecordAliasConflict(
        val bookName: String,
        val author: String,
        val readTime: Long,
    ) : ReadBookDialog
    data class ConfirmRestoreProgress(val progress: BookProgress) : ReadBookDialog
    data class SureSyncProgress(val progress: BookProgress) : ReadBookDialog
    data object RestoreLastBookProgress : ReadBookDialog
    data object ConfirmSkipToChapter : ReadBookDialog
    data class ConfirmChapterPay(val chapterTitle: String) : ReadBookDialog
    data object ConfirmRestoreChapterSource : ReadBookDialog
    data class ConfirmAddToBookshelf(val bookName: String) : ReadBookDialog
    data class ConfirmOpenExternalUrl(val url: String) : ReadBookDialog
    data object ConfirmRetranslate : ReadBookDialog
}

/**
 * Typed config update actions — replaces magic integer codes.
 * Each action represents a specific UI update operation.
 */
@Immutable
sealed interface ConfigUpdateAction {
    data object UpdateSystemUi : ConfigUpdateAction
    data object UpdateBackground : ConfigUpdateAction
    data object UpdateStyle : ConfigUpdateAction
    data object UpdateBackgroundAlpha : ConfigUpdateAction
    data object UpdatePageSlopSquare : ConfigUpdateAction

    /**
     * 仅样式方案/预设切换使用：重拉当前窗口的书源图片，随后重载正文。
     * 单项颜色修改对齐旧 View，不带本动作——旧 View 只有事件 5（重跑书源规则），没有「删缓存重下」。
     */
    data object RefreshInlineImages : ConfigUpdateAction
    data object ReloadContent : ConfigUpdateAction
    data object RelayoutContent : ConfigUpdateAction
    data object UpdateContent : ConfigUpdateAction
    data object UpdateChapterStyle : ConfigUpdateAction
    data object InvalidateTextPage : ConfigUpdateAction
    data object UpdateLayout : ConfigUpdateAction
    data object RebuildWholeBookPageIndex : ConfigUpdateAction
    data object UpdateWholeBookPageDemand : ConfigUpdateAction
    data object SubmitRenderTask : ConfigUpdateAction
    data object UpdatePageAnim : ConfigUpdateAction
}

private val HEADER_FOOTER_TIP_ACTIONS = setOf(
    ConfigUpdateAction.UpdateStyle,
    ConfigUpdateAction.UpdateContent,
    ConfigUpdateAction.UpdateWholeBookPageDemand,
)

/**
 * Typed config mutations replace direct writes to the legacy ReadBookConfig facade.
 *
 * `actions` 复刻旧 View 的 `EventBus.UP_CONFIG` 事件码（`4c088448c^` 的
 * `ReadBookActivity.observeLiveBus()` 翻译表）：0=UpdateSystemUi、1=UpdateBackground、
 * 2=UpdateStyle、3=UpdateBackgroundAlpha、4=UpdatePageSlopSquare、5=ReloadContent、
 * 6=UpdateContent、8=UpdateChapterStyle、9=InvalidateTextPage、10=UpdateLayout、
 * 11=SubmitRenderTask。
 *
 * 除上述一一对应的动作外，只允许追加 Compose 渲染器必需项：
 * - `RebuildWholeBookPageIndex`：整书页码估算（旧 View 没有这套机制）；
 * - `UpdateWholeBookPageDemand`：页眉页脚 `{FullPageIndex}` 一类占位符的求值需求；
 * - `RefreshInlineImages`：仅样式方案/预设切换使用；
 * - `UpdateSystemUi`：样式方案切换后刷新状态栏图标（Compose 不重建 Activity）。
 *
 * 新增或修改成员前，先到旧 View 对应弹窗里查它发的事件码，不要凭感觉填。
 */
@Immutable
sealed interface ConfigUpdate {
    val actions: Set<ConfigUpdateAction>

    // --- Text style ---
    data class TextSize(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class LetterSpacing(val value: Float) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class LineSpacing(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class ParagraphSpacing(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class ParagraphIndent(val value: String) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class TextItalic(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class TextBold(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.InvalidateTextPage, ConfigUpdateAction.UpdateContent)
    }

    // 正文/强调色对应旧 View 的 [2, 6, 9, 11]（upStyle + upContent + invalidateTextPage +
    // submitRenderTask）。旧 View 对这两项**不发事件 5**（loadContent），即不重新加载/解析正文，
    // 只重绘已排好的页面；重绘由 invalidateTextPage/upContent 触发，故此处不带 ReloadContent。
    data class TextColor(val color: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdateStyle,
            ConfigUpdateAction.UpdateContent,
            ConfigUpdateAction.InvalidateTextPage,
            ConfigUpdateAction.SubmitRenderTask,
        )
    }
    data class TextAccentColor(val color: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdateStyle,
            ConfigUpdateAction.UpdateContent,
            ConfigUpdateAction.InvalidateTextPage,
            ConfigUpdateAction.SubmitRenderTask,
        )
    }

    // --- Title style ---
    data class TitleMode(val value: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.RebuildWholeBookPageIndex,
            ConfigUpdateAction.ReloadContent,
        )
    }
    data class TitleBold(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.InvalidateTextPage, ConfigUpdateAction.UpdateContent)
    }
    data class TitleSegScaling(val value: Float) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class TitleLineSpacingExtra(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class TitleLineSpacingSub(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class TitleSize(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }

    data class TitleSizeRelative(val value: Boolean) : ConfigUpdate {
        override val actions =
            setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class TitleTopSpacing(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class TitleBottomSpacing(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }

    // 标题色对应旧 View 的 [8, 5]（ChapterProvider.upStyle + loadContent(false)）。这里的
    // ReloadContent 就是旧事件 5：会重新加载正文并重排（章节正文缓存命中时是重新解析缓存内容，
    // 缓存缺失时才重跑书源规则），与正文色只重绘的语义不同。
    data class TitleColor(val color: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdateChapterStyle,
            ConfigUpdateAction.ReloadContent,
        )
    }
    data class TitleColorNight(val color: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdateChapterStyle,
            ConfigUpdateAction.ReloadContent,
        )
    }
    data class TitleFont(val path: String) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }

    // 旧 View 标题分段三项只发 [5]（不重建 ChapterProvider 样式快照，因为分段不改变字形/画笔）。
    // Compose 另需 RebuildWholeBookPageIndex：分段会改变整书页码估算。
    data class TitleSegType(val value: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.RebuildWholeBookPageIndex,
            ConfigUpdateAction.ReloadContent,
        )
    }
    data class TitleSegDistance(val value: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.RebuildWholeBookPageIndex,
            ConfigUpdateAction.ReloadContent,
        )
    }
    data class TitleSegFlag(val value: String) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.RebuildWholeBookPageIndex,
            ConfigUpdateAction.ReloadContent,
        )
    }

    // --- Header / footer tips ---
    data class HeaderMode(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class FooterMode(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class TipHeaderLeft(val value: Int) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class TipHeaderMiddle(val value: Int) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class TipHeaderRight(val value: Int) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class TipFooterLeft(val value: Int) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class TipFooterMiddle(val value: Int) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class TipFooterRight(val value: Int) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class CustomTipHeaderLeft(val value: String) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class CustomTipHeaderMiddle(val value: String) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class CustomTipHeaderRight(val value: String) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class CustomTipFooterLeft(val value: String) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class CustomTipFooterMiddle(val value: String) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class CustomTipFooterRight(val value: String) : ConfigUpdate {
        override val actions = HEADER_FOOTER_TIP_ACTIONS
    }
    data class HeaderFont(val path: String) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class HeaderFontSize(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class FooterFont(val path: String) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class FooterFontSize(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class ApplyHeaderStyle(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class TipHeaderColor(val color: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class TipHeaderColorNight(val color: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class TipFooterColor(val color: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class TipFooterColorNight(val color: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class TipDividerColor(val color: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }

    // --- Layout / style ---
    // 旧 View 切样式方案 [1, 2, 5]；Compose 另需 RefreshInlineImages（重拉书源图片）与
    // RebuildWholeBookPageIndex（整书页码）以及 UpdateSystemUi（状态栏图标随样式里的
    // darkStatusIcon 变化，Compose 不重建 Activity）。
    data class StyleSelect(val index: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdateBackground,
            ConfigUpdateAction.UpdateStyle,
            ConfigUpdateAction.RefreshInlineImages,
            ConfigUpdateAction.RebuildWholeBookPageIndex,
            ConfigUpdateAction.ReloadContent,
            ConfigUpdateAction.UpdateSystemUi,
        )
    }

    // 旧 View shareLayout = [1, 2, 5]。
    data class ShareLayout(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdateBackground,
            ConfigUpdateAction.UpdateStyle,
            ConfigUpdateAction.RebuildWholeBookPageIndex,
            ConfigUpdateAction.ReloadContent,
        )
    }

    // 旧 View 换翻页动画：upPageAnim() + loadContent(false)（滚动/翻页模式的页高不同，故 Compose
    // 另需重建整书页码索引）。
    data class PageAnim(val value: Int) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdatePageAnim,
            ConfigUpdateAction.RebuildWholeBookPageIndex,
            ConfigUpdateAction.ReloadContent,
        )
    }

    // 翻页动画速度挡位只改翻页动画的折算基准时长，不改变动画种类、页高或排版，
    // 因此没有任何渲染副作用：下一次翻页现读新挡位即可。
    data class PageAnimSpeed(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    // --- Menu colors ---
    // 菜单外观是 Compose 时代新增的项（旧 View 无对应事件码）。它们只被阅读菜单读取，菜单由
    // menuConfig 状态反应式重组，因此不驱动正文渲染副作用。唯一例外是 MenuBgColor：状态栏图标
    // 在菜单显示时按 resolvedMenuBgColor 取反色（ReadBookController:1303），故需 UpdateSystemUi。
    data class MenuBgColor(val color: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateSystemUi)
    }
    data class MenuAccentColor(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuContainerColor(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBgColorNight(val color: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateSystemUi)
    }
    data class MenuAccentColorNight(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuContainerColorNight(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuTextColor(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuTextColorNight(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuColorMode(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateSystemUi)
    }
    data class ReadBarStyle(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateSystemUi)
    }

    // --- Menu bar border ---
    // 只画在菜单栏上（ReadBookMenuBar/ReadBookMenuBarTitle 直接读 menuConfig），无正文副作用。
    data class BorderWidth(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class BorderColor(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class BorderColorNight(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    // --- Shadow ---
    data class TextShadow(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class ShadowRadius(val value: Float) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class ShadowDx(val value: Float) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class ShadowDy(val value: Float) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.ReloadContent)
    }
    data class ShadowColor(val color: Int) : ConfigUpdate {
        // 旧 View S_COLOR = [2, 6, 9, 11]，与正文色同族（只重绘，不重载正文）。
        override val actions = setOf(
            ConfigUpdateAction.UpdateStyle,
            ConfigUpdateAction.UpdateContent,
            ConfigUpdateAction.InvalidateTextPage,
            ConfigUpdateAction.SubmitRenderTask,
        )
    }

    // --- Underline ---
    data class Underline(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateContent, ConfigUpdateAction.InvalidateTextPage, ConfigUpdateAction.SubmitRenderTask)
    }
    data class DottedLine(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateContent, ConfigUpdateAction.InvalidateTextPage, ConfigUpdateAction.SubmitRenderTask)
    }
    data class UnderlineExtend(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateContent, ConfigUpdateAction.InvalidateTextPage, ConfigUpdateAction.SubmitRenderTask)
    }
    data class UnderlineHeight(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.InvalidateTextPage, ConfigUpdateAction.UpdateContent)
    }
    data class UnderlinePadding(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.InvalidateTextPage, ConfigUpdateAction.UpdateContent)
    }
    data class DottedBase(val value: Float) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateContent, ConfigUpdateAction.UpdateChapterStyle, ConfigUpdateAction.UpdateLayout)
    }
    data class DottedRatio(val value: Float) : ConfigUpdate {
        // 旧 View dottedRatio = [6, 9, 11]（只重绘下划线）。
        override val actions = setOf(
            ConfigUpdateAction.UpdateContent,
            ConfigUpdateAction.InvalidateTextPage,
            ConfigUpdateAction.SubmitRenderTask,
        )
    }
    data class UnderlineColor(val color: Int) : ConfigUpdate {
        // 旧 View U_COLOR 连发 [2] 与 [6, 9, 11]：改颜色既要重建画笔又要重绘已排好的 TextPage。
        override val actions = setOf(
            ConfigUpdateAction.UpdateStyle,
            ConfigUpdateAction.UpdateContent,
            ConfigUpdateAction.InvalidateTextPage,
            ConfigUpdateAction.SubmitRenderTask,
        )
    }

    // --- Body padding ---
    data class PaddingTop(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateLayout, ConfigUpdateAction.ReloadContent)
    }
    data class PaddingBottom(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateLayout, ConfigUpdateAction.ReloadContent)
    }
    data class PaddingLeft(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateLayout, ConfigUpdateAction.ReloadContent)
    }
    data class PaddingRight(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateLayout, ConfigUpdateAction.ReloadContent)
    }

    // --- Header padding ---
    data class HeaderPaddingTop(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class HeaderPaddingBottom(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class HeaderPaddingLeft(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class HeaderPaddingRight(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class ShowHeaderLine(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }

    // --- Footer padding ---
    data class FooterPaddingTop(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class FooterPaddingBottom(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class FooterPaddingLeft(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class FooterPaddingRight(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class ShowFooterLine(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }

    // --- Background / display ---
    // 旧 View 换背景色/背景图只发 [1]（readView.upBg()，内部同时刷新 alpha）。
    data class BgStr(val value: String) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateBackground)
    }
    data class BgStrNight(val value: String) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateBackground)
    }
    data class BgStrEInk(val value: String) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateBackground)
    }
    data class BgType(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateBackground)
    }
    data class BgTypeNight(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateBackground)
    }
    data class BgTypeEInk(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateBackground)
    }
    data class BgAlpha(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateBackgroundAlpha)
    }
    data class StatusIconDark(val value: Boolean) : ConfigUpdate {
        // 唯一生效路径是 UpdateSystemUi → upSystemUiVisibility() →
        // setLightStatusBar(curStatusIconDark())（ReadBookController:318）。
        // 原本的 ReloadContent 只会重新加载正文，与状态栏图标无关。
        override val actions = setOf(ConfigUpdateAction.UpdateSystemUi)
    }
    data class StyleName(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuIconShowText(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuIconStyle(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    data class TitleBarIconStyle(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuIconItemsPerRow(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuIconRowCount(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBottomCornerRadius(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class FloatingBottomBar(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuTopBarBlurMode(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBottomBarBlurMode(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuTopBarLiquidGlassButtons(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    data class MenuTopBarMergeButtons(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuTopBarTitleCapsule(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBottomBarLiquidGlassButtons(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuFloatingIconLiquidGlass(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuTopBarBlurSelection(val mode: Int, val style: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBottomBarBlurStyle(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBlurRadius(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBlurAlpha(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBlurColor(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuBlurColorNight(val color: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuPaletteStyle(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuLensRadius(val value: Float) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MenuCustomIcon(val id: String, val path: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class TitleBarCustomIcon(val id: String, val path: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class TitleBarIconPosition(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ShowTitleBarIcons(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    data class TitleBarCompact(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    // --- System UI (also updates AppConfig) ---
    data class HideStatusBar(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateSystemUi, ConfigUpdateAction.UpdateStyle)
    }
    data class HideNavigationBar(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateSystemUi, ConfigUpdateAction.UpdateStyle)
    }

    // --- Display toggles ---
    data class PaddingDisplayCutouts(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.UpdateStyle)
    }
    data class TitleBarMode(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ShowMenuIcon(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ReadBodyToLh(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.RebuildWholeBookPageIndex, ConfigUpdateAction.ReloadContent)
    }
    data class DefaultSourceChangeAll(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class TextFullJustify(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.RebuildWholeBookPageIndex, ConfigUpdateAction.ReloadContent)
    }
    data class TextBottomJustify(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.RebuildWholeBookPageIndex, ConfigUpdateAction.ReloadContent)
    }
    data class AdaptSpecialStyle(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.RebuildWholeBookPageIndex, ConfigUpdateAction.ReloadContent)
    }
    data class UseZhLayout(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.RebuildWholeBookPageIndex, ConfigUpdateAction.ReloadContent)
    }
    data class ShowBrightnessView(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    data class BrightnessVwPos(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    data class BrightnessAuto(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class UseUnderlineGlobal(val value: Boolean) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.ReloadContent)
    }
    data class ReadSliderMode(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class DoubleHorizontalPage(val value: String) : ConfigUpdate {
        override val actions = setOf(
            ConfigUpdateAction.UpdateLayout,
            ConfigUpdateAction.ReloadContent,
        )
    }
    data class ProgressBarBehavior(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MouseWheelPage(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class VolumeKeyPage(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class VolumeKeyPageOnPlay(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class KeyPageOnLongPress(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class SwipeToAddBookmark(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    data class BookmarkBadgeSize(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class BookmarkBadgePosition(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class BookmarkBadgeOffsetX(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class BookmarkBadgeOffsetY(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ParagraphCommentHeight(val percent: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class SliderVibrator(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class UseNewTocSheet(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class MaxLengthWithNoToc(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class SelectVibrator(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class AutoChangeSource(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class AutoSuggestDayNight(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ReadingAnchorEnabled(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ReadAloudDetachReminderEnabled(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class SelectText(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class NoAnimScrollPage(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class OptimizeRender(val value: Boolean) : ConfigUpdate {
        // 旧 View optimizeRender：ChapterProvider.upStyle() + loadContent(false)。
        override val actions = setOf(
            ConfigUpdateAction.UpdateChapterStyle,
            ConfigUpdateAction.ReloadContent,
        )
    }
    data class ClickImgWay(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class DisableReturnKey(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ExpandTextMenu(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ShowSelectMenuIcon(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ExternalDictDirectLaunch(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ExternalDictApp(val value: String) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }
    data class ShowReadTitleAddition(val value: Boolean) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    // --- Auto read ---
    data class AutoReadSpeed(val value: Int) : ConfigUpdate {
        override val actions = emptySet<ConfigUpdateAction>()
    }

    // --- Chinese converter ---
    data class ChineseConverterType(val value: Int) : ConfigUpdate {
        override val actions = setOf(ConfigUpdateAction.RebuildWholeBookPageIndex, ConfigUpdateAction.ReloadContent)
    }
}
