package io.legado.app.model

import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PageAnim.scrollPageAnim
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.repository.HighlightRuleRepository
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.feature.reader.core.navigation.ReaderChapterPaginationSnapshot
import io.legado.app.feature.reader.core.source.ReaderChapterSourceParser
import io.legado.app.feature.reader.core.semantic.ReaderSemanticLocation
import io.legado.app.feature.reader.legacy.LegacyReaderChapterPaginationResult
import io.legado.app.feature.reader.legacy.LegacyReaderChapterPaginator
import io.legado.app.feature.reader.legacy.LegacyReaderPageDecorationFactory
import io.legado.app.feature.reader.platform.AndroidReaderHtmlSemanticTextResolver
import io.legado.app.feature.reader.platform.ReaderAndroidPaginationStyle
import io.legado.app.feature.reader.platform.ReaderPerfTrace
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterCacheTheme
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isEpub
import io.legado.app.help.readaloud.cast.CastAssignmentStore
import io.legado.app.help.readaloud.cast.BgmSceneStore
import io.legado.app.help.readaloud.cast.CastRenderOptions
import io.legado.app.ui.config.readConfig.ReadConfig
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalManga
import io.legado.app.help.book.isLocalModified
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.isMarkdown
import io.legado.app.help.book.isPdf
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.globalExecutor
import io.legado.app.model.ReadBook.callBack
import io.legado.app.model.ReadBook.publishSnapshot
import io.legado.app.model.ReadBook.renderCallBack
import io.legado.app.model.ReadBook.snapshot
import io.legado.app.model.cache.CACHE_DOWNLOAD_RETRY_LIMIT
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.MarkdownFile
import io.legado.app.model.localBook.TextFile
import io.legado.app.model.reader.ReaderChapterInput
import io.legado.app.model.reader.ReaderChapterInputWindow
import io.legado.app.model.translation.TranslationChapterState
import io.legado.app.model.translation.TranslationChapterStatus
import io.legado.app.model.translation.TranslationManager
import io.legado.app.model.webBook.ChapterContentResult
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.CacheBookService
import io.legado.app.ui.book.read.ConfigUpdateAction
import io.legado.app.ui.book.read.ReadConfigUpdateBus
import io.legado.app.ui.book.read.pageestimate.ChapterContentHasher
import io.legado.app.ui.book.read.pageestimate.ChapterLengthInfo
import io.legado.app.ui.book.read.pageestimate.LocalPageEstimateCalibrationStore
import io.legado.app.ui.book.read.pageestimate.LocalPageEstimateMetrics
import io.legado.app.ui.book.read.pageestimate.PageEstimateConfig
import io.legado.app.ui.book.read.pageestimate.PageEstimateMetrics
import io.legado.app.ui.book.read.pageestimate.RoomExactChapterPageCountStore
import io.legado.app.ui.book.read.pageestimate.WholeBookPageCoordinator
import io.legado.app.ui.book.read.pageestimate.WholeBookPageState
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.StringUtils
import io.legado.app.utils.buildMainHandler
import io.legado.app.utils.dpToPx
import io.legado.app.utils.postEvent
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import splitties.init.appCtx
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min


/**
 * ReadBook 会话的权威只读快照。
 *
 * 只承载 ReadBook **自己拥有、并在受控 mutator 中重新发布**的会话字段，全部为廉价标量，
 * 不含可变 Book / TextChapter / List / Map，滚动高频路径也不会深拷贝章节。
 *
 * 刻意不含 `isReadingAloud` / `isLoading`：前者真实来源是 `BaseReadAloudService.isRun`
 * （独立服务，ReadBook 变更不会触发其重发），后者只有 `msg`/`loadingChapters` 间接信号；
 * 塞进来会得到静默陈旧字段。需要时应让其来源方参与发布，另行引入。
 */
data class LegacyReaderSnapshot(
    val bookUrl: String? = null,
    val bookName: String? = null,
    val chapterIndex: Int = 0,
    val chapterPos: Int = 0,
    val chapterCount: Int = 0,
    val simulatedChapterCount: Int = 0,
    val isLocalBook: Boolean = true,
)

data class ReaderPaginationEnvironment(
    val widthPx: Int,
    val heightPx: Int,
    val style: ReaderAndroidPaginationStyle,
    val contentPaddingLeftPx: Int = 0,
    val contentPaddingTopPx: Int = 0,
    val contentPaddingRightPx: Int = 0,
    val contentPaddingBottomPx: Int = 0,
)

@Suppress("MemberVisibilityCanBePrivate")
object ReadBook : CoroutineScope by MainScope(), KoinComponent {
    // 主线程写（打开/关闭书籍），IO 线程读——缓存维护在 Dispatchers.IO 上用它判断
    // "这本书正在被读"，从而不把它的缓存判成孤儿。没有 @Volatile 时 IO 侧可能读到
    // 陈旧值，表现为正在阅读的书的缓存被删掉（删除不可逆）。
    @Volatile
    var book: Book? = null
        private set
    @Volatile
    var callBack: CallBack? = null

    /**
     * 渲染回调槽位：由 UI 层渲染控制器实现，承接指令式渲染协议。
     * 与状态槽位 [callBack] 分离，指令式渲染不穿过 ViewModel。
     */
    var renderCallBack: ReaderRenderCallback? = null
    var inBookshelf = false
    var chapterSize = 0
    var simulatedChapterSize = 0
    // 主线程写（翻页/换章/进度跳转），IO 线程读——layoutLoadedChapter 在
    // Dispatchers.IO 上用它们判断当前页是否已排版（见 when(chapter.index - durChapterIndex)
    // 与 page.containPos(durChapterPos)）。没有 @Volatile 时 IO 侧可能读到陈旧值，
    // 表现为「排版完了但没刷新到当前页」。
    @Volatile
    var durChapterIndex = 0
        private set

    @Volatile
    var durChapterPos = 0
        private set
    var isLocalBook = true
    var chapterChanged = false
    @Volatile
    var readerChapterInputWindow = ReaderChapterInputWindow()
        private set
    @Volatile
    private var readerPaginationSnapshots = emptyMap<Int, ReaderChapterPaginationSnapshot>()
    @Volatile
    private var readerPaginationEnvironment: ReaderPaginationEnvironment? = null
    val paginationEnvironment: ReaderPaginationEnvironment? get() = readerPaginationEnvironment

    /** Only the playing book may drive/highlight this reader. */
    val isCurrentBookReadAloud: Boolean
        get() = BaseReadAloudService.isRun && ReadAloud.bookSession.owns(book?.bookUrl)
    var bookSource: BookSource? = null
    @Volatile
    internal var chapterThemeFingerprint: String? = null
        private set
    var msg: String? = null
    private val readRecordRepository: ReadRecordRepository by inject()
    private val readAloudSessionStore: ReadAloudSessionStore by inject()
    private val readSettingsGateway: ReadSettingsGateway by inject()
    private val appShellSettingsGateway: AppShellSettingsGateway by inject()
    private val otherSettingsGateway: OtherSettingsGateway by inject()
    private val backupSettingsGateway: BackupSettingsGateway by inject()
    private var lastReadLength: Long = 0
    private val loadingChapters = arrayListOf<Int>()
    private val loadingChapterThemeGenerations = hashMapOf<Int, Long>()
    @Volatile
    internal var chapterThemeLoadGeneration = 0L
        private set
    private val readRecord = ReadRecord()
    private val chapterLayoutScheduler = LatestChapterTaskScheduler<ChapterLayoutTaskKey>(this) {
            _, error ->
        AppLog.put("Reader chapter load ERROR", error)
        appCtx.toastOnUi("Reader chapter load ERROR:\n${error.stackTraceStr}")
    }
    private val translationObserverJobs = ConcurrentHashMap<Int, Job>()
    var readStartTime: Long = System.currentTimeMillis()
    var isUiActive = false
    val isAutoSaveSessionRunning: Boolean
        get() = autoSaveJob != null


    /* 跳转进度前进度记录 */
    var lastBookProgress: BookProgress? = null
    private var readingAnchorJumpCount = 0
    private var internalLinkReturnProgress: BookProgress? = null

    /* web端阅读进度记录 */
    var webBookProgress: BookProgress? = null

    var preDownloadTask: Job? = null
    val downloadedChapters = hashSetOf<Int>()
    val downloadFailChapters = hashMapOf<Int, Int>()
    var contentProcessor: ContentProcessor? = null
    val downloadScope = CoroutineScope(SupervisorJob() + IO)
    val preDownloadSemaphore = Semaphore(2)

    val executor = globalExecutor

    private val ioScope = CoroutineScope(SupervisorJob() + IO)

    private var autoSaveJob: Job? = null

    private var currentActiveSession: ReadRecordSession? = null

    private val wholeBookPageCoordinator = WholeBookPageCoordinator(
        scope = this,
        calibrationStore = LocalPageEstimateCalibrationStore,
        exactPageCountStore = RoomExactChapterPageCountStore,
        metrics = PageEstimateMetrics { metric ->
            LocalPageEstimateMetrics.record(metric)
            AppLog.putDebug("PageEstimate $metric")
        },
    )
    //占位
    private var currentReadLength: Long = 10L
    private const val AUTO_SAVE_INTERVAL = 120 * 1000L

    private const val MIN_READ_DURATION = 10 * 1000L

    /**
     * 翻页后等待这么久再真正入队相邻章预下载。连续翻页会取消并重排 [preDownloadTask]，
     * 所以这段等待天然起到防抖作用；它只在预下载任务开头出现一次，不能逐章等待。
     */
    private const val PRE_DOWNLOAD_SETTLE_DELAY_MS = 1_000L

    // region 会话所有权：外部只能通过下列语义化命令改写会话字段（book/durChapterIndex/durChapterPos
    // 已 private set）。判定用意图化谓词替代裸实体比较，避免调用方直接持有可变 Book。

    private val _snapshot = MutableStateFlow(LegacyReaderSnapshot())

    /** 权威会话快照。每个受控 mutator 在一次原子状态转移完成后 [publishSnapshot]。 */
    val snapshot: StateFlow<LegacyReaderSnapshot> = _snapshot.asStateFlow()

    private fun buildSnapshot() = LegacyReaderSnapshot(
        bookUrl = book?.bookUrl,
        bookName = book?.name,
        chapterIndex = durChapterIndex,
        chapterPos = durChapterPos,
        chapterCount = chapterSize,
        simulatedChapterCount = simulatedChapterSize,
        isLocalBook = isLocalBook,
    )

    /**
     * 在一次原子状态转移**完成后**调用（而非每次单字段赋值后），只发一次、不暴露中间态。
     * 过发无害（StateFlow 对相等值去重），漏发才会导致快照陈旧。
     */
    private fun publishSnapshot() {
        _snapshot.value = buildSnapshot()
        restoreReadAloudFollowIfBackOnPosition()
    }

    /**
     * 页面回到朗读所在位置时自动恢复跟随：手动翻页脱离后，翻回朗读位置（同章同页）即视为重新跟随，
     * 悬浮条随之消失；同时重绘朗读高亮（翻页时旧页高亮已被移除）。朗读服务自身驱动的页面移动不参与。
     */
    private fun restoreReadAloudFollowIfBackOnPosition() {
        if (!isCurrentBookReadAloud || BaseReadAloudService.speechDrivingNavigation) return
        val speakingChapterIndex = BaseReadAloudService.currentChapterIndex
        if (speakingChapterIndex < 0 || speakingChapterIndex != durChapterIndex) return
        val speakingPage = readerPagination()?.pageIndex(
            BaseReadAloudService.currentProgress.coerceAtLeast(0)
        ) ?: return
        if (speakingPage == durPageIndex) {
            if (!readAloudSessionStore.state.value.followReadAloudPosition) {
                readAloudSessionStore.restoreReadAloudFollow()
            }
            upTextChapterAloudSpan(BaseReadAloudService.currentProgress.coerceAtLeast(0))
        }
    }

    /** 当前会话是否正指向该 URL 的书。 */
    fun isCurrentBook(bookUrl: String): Boolean = book?.bookUrl == bookUrl

    fun isCurrentBook(other: Book): Boolean = isCurrentBook(other.bookUrl)

    /** 用同一本书的新实例替换当前会话持有的 Book（仅替换引用，不重置章节/进度）。 */
    fun replaceCurrentBook(book: Book) {
        if (!isCurrentBook(book)) internalLinkReturnProgress = null
        this.book = book
        publishSnapshot()
    }

    /** 记录开关属于书籍副本；同步字段时不能替换阅读器正在持有的进度/源实例。 */
    fun setReadRecordDisabled(bookUrl: String, disabled: Boolean) {
        book?.takeIf { it.bookUrl == bookUrl }?.let {
            it.disableReadRecord = disabled
            publishSnapshot()
        }
    }

    /** 清空当前会话持有的 Book（仅置空引用，不动章节/进度状态）。 */
    fun clearCurrentBook() {
        book = null
        internalLinkReturnProgress = null
        publishSnapshot()
    }

    /**
     * 更新当前章节内的阅读位置。
     *
     * @param publish 滚动/点按翻页热路径传 false：只写字段不发布快照。快照里的
     * chapterPos 没有 UI 消费方（进度显示走 composePagePosition，持久化读字段），
     * 每次跨页发布的唯一效果是一次全量 UiState 重建落在翻页动画帧上；快照位置随
     * 下一次结构性发布（切章/换书，重建时读字段）自然刷新。
     */
    fun updateReadingPosition(position: Int, publish: Boolean = true) {
        durChapterPos = position
        if (publish) publishSnapshot()
    }

    // endregion

    fun resetData(book: Book) {
        wholeBookPageCoordinator.clear()
        ReadBook.book = book
        readRecord.bookName = book.name
        readRecord.bookAuthor = book.author
        readRecord.readTime = appDb.readRecordDao.getReadTime("", book.name, book.author) ?: 0
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        contentProcessor = ContentProcessor.get(book)
        durChapterIndex = book.durChapterIndex
        durChapterPos = book.durChapterPos
        isLocalBook = book.isLocal
        clearTextChapter()
        renderCallBack?.upContent()
        callBack?.upMenuView()
        renderCallBack?.upPageAnim()
        upWebBook(book)
        chapterThemeFingerprint = ChapterCacheTheme.current(bookSource)?.fingerprint
        lastBookProgress = null
        readingAnchorJumpCount = 0
        internalLinkReturnProgress = null
        webBookProgress = null
        TextFile.clear()
        MarkdownFile.clear()
        requestWholeBookPageEstimate()
        synchronized(this) {
            loadingChapters.clear()
            loadingChapterThemeGenerations.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
        publishSnapshot()
    }

    fun upData(book: Book) {
        ReadBook.book = book
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        if (durChapterIndex != book.durChapterIndex) {
            durChapterIndex = book.durChapterIndex
            durChapterPos = book.durChapterPos
            clearTextChapter()
        }
        callBack?.upMenuView()
        upWebBook(book)
        invalidateChapterThemeIfChanged()
        synchronized(this) {
            loadingChapters.clear()
            loadingChapterThemeGenerations.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
        requestWholeBookPageEstimate()
        publishSnapshot()
    }

    fun requestWholeBookPageEstimate() {
        val book = book ?: return
        if (!FullBookPaginator.isNeeded()) {
            FullBookPaginator.stop()
            wholeBookPageCoordinator.clear()
            return
        }
        if (book.isImage || book.isPdf) {
            FullBookPaginator.stop()
            wholeBookPageCoordinator.clear()
            return
        }
        val environment = readerPaginationEnvironment ?: return
        val style = environment.style
        val columns = style.columnCount(environment.widthPx, environment.heightPx)
        val contentWidth = environment.widthPx / columns - style.paddingLeftPx - style.paddingRightPx -
            environment.contentPaddingLeftPx - environment.contentPaddingRightPx
        val contentHeight = (environment.heightPx - style.paddingTopPx - style.paddingBottomPx -
            environment.contentPaddingTopPx - environment.contentPaddingBottomPx -
            LegacyReaderPageDecorationFactory.headerExtentPx() -
            LegacyReaderPageDecorationFactory.footerExtentPx()).toInt()
        if (contentWidth <= 0 || contentHeight <= 0) return
        val processor = contentProcessor ?: ContentProcessor.get(book)

        val config = PageEstimateConfig(
            titleLayoutKey = "${style.titleSegmentation}|${style.titleLineSpacingSub}",
            readerType = pageAnim(),
            textSizePx = style.bodyPaint.textSize,
            textHeightPx = style.bodyTextHeightPx,
            lineSpacingPx = style.bodyTextHeightPx * style.lineSpacingExtra,
            paragraphSpacingPx = style.bodyTextHeightPx * style.paragraphSpacing / 10f,
            titleTextSizePx = style.titlePaint.textSize,
            titleTextHeightPx = style.titleTextHeightPx,
            titleLineSpacingPx = style.titleTextHeightPx * style.titleLineSpacingExtra,
            titleTopSpacingPx = style.titleTopSpacingPx,
            titleBottomSpacingPx = style.titleBottomSpacingPx,
            endPaddingPx = 20.dpToPx().toFloat(),
            contentWidthPx = contentWidth,
            // The estimator counts screen turns, not columns: both columns contribute capacity.
            contentHeightPx = contentHeight * columns,
            fontKey = "${style.bodyStyle.fontPath}|${style.bodyStyle.fontWeight}|${style.bodyStyle.fontFamily}|${style.bodyStyle.italic}",
            titleFontKey = "${style.titleStyle.fontPath}|${style.titleStyle.fontWeight}|${style.titleStyle.fontFamily}|${style.titleStyle.italic}",
            letterSpacing = ReadBookConfig.letterSpacing,
            paragraphIndent = ReadBookConfig.paragraphIndent,
            titleMode = ReadBookConfig.titleMode,
            doublePage = columns == 2,
            useZhLayout = ReadBookConfig.useZhLayout,
            textFullJustify = ReadBookConfig.textFullJustify,
            adaptSpecialStyle = readSettingsGateway.currentSettings.adaptSpecialStyle,
            imageLayoutKey = "${book.getImageStyle().orEmpty()}|${style.density}",
            contentKey = buildString {
                append(book.config.useReplaceRule)
                append('|').append(book.config.delTag)
                append('|').append(book.config.translationMode)
                append('|').append(readSettingsGateway.currentSettings.chineseConverterType)
                append('|').append(otherSettingsGateway.currentSettings.replaceEnableDefault)
                append('|').append(processor.getTitleReplaceRules())
                append('|').append(processor.getContentReplaceRules())
            },
        )
        val bookUrl = book.bookUrl
        val showChapterTitle = ReadBookConfig.titleMode != 2
        val wholeBookAverageChapterLength = book.wordCount.toContentLength()
            ?.div(chapterSize.coerceAtLeast(1))
        val layoutGeneration = wholeBookPageCoordinator.requestEstimate(
            config = config,
            bookId = bookUrl,
            fallbackContentLength = wholeBookAverageChapterLength,
        ) {
            val chapters = appDb.bookChapterDao.getChapterList(bookUrl)
            val bytesPerChar = chapters.bytesPerChar()
            chapters.map { chapter ->
                val cachedContent = if (book.isLocalTxt) {
                    null
                } else {
                    BookHelp.getCachedContentInfo(book, chapter)
                }
                ChapterLengthInfo(
                    chapterIndex = chapter.index,
                    chapterId = chapter.url,
                    titleLength = chapter.title.length,
                    includeTitle = showChapterTitle || chapter.isVolume,
                    contentLength = if (chapter.isVolume) {
                        0
                    } else {
                        chapter.wordCount.toContentLength()
                            ?: cachedContent?.contentLength
                            ?: chapter.charCountFromOffset(bytesPerChar)
                    },
                    contentHash = if (book.isLocalTxt) {
                        ChapterContentHasher.fromLocalOffsets(chapter.start, chapter.end)
                    } else {
                        cachedContent?.let {
                            ChapterContentHasher.fromLengthAndPrefix(it.contentLength, it.prefix)
                        }
                    },
                )
            }
        }
        FullBookPaginator.startIfNeeded(layoutGeneration)
    }

    fun updateWholeBookPageDemand() {
        if (!FullBookPaginator.isNeeded()) {
            FullBookPaginator.stop()
            wholeBookPageCoordinator.clear()
            return
        }
        if (wholeBookPageCoordinator.hasEstimate()) {
            FullBookPaginator.startIfNeeded(wholeBookPageCoordinator.generation)
        } else {
            requestWholeBookPageEstimate()
        }
    }

    fun getWholeBookPageState(chapterIndex: Int, localPageIndex: Int): WholeBookPageState? =
        wholeBookPageCoordinator.getState(chapterIndex, localPageIndex)

    /** Silently paginates uncached local-book chapters and feeds the whole-book coordinator. */
    suspend fun paginateLocalBookPages(layoutGeneration: Long) {
        val book = book?.takeIf { it.isLocal && !it.isImage && !it.isPdf } ?: return
        if (!wholeBookPageCoordinator.awaitInitialized(layoutGeneration)) return
        val chapters = withContext(IO) { appDb.bookChapterDao.getChapterList(book.bookUrl) }
        val processor = ContentProcessor.get(book)
        val useReplaceRule = book.getUseReplaceRule(otherSettingsGateway.currentSettings.replaceEnableDefault)
        val highlightRules = HighlightRuleRepository().loadEnabled(ReadBookConfig.durConfig.name)
        for (chapter in chapters) {
            ensureActive()
            if (wholeBookPageCoordinator.isChapterExact(chapter.index, layoutGeneration)) continue
            val content = withContext(IO) { BookHelp.getContent(book, chapter) } ?: continue
            val displayTitle = chapter.getDisplayTitle(
                processor.getTitleReplaceRules(),
                useReplaceRule,
                chineseConverterType = readSettingsGateway.currentSettings.chineseConverterType,
            )
            val processed = processor.getContent(book, chapter, content, includeTitle = false, paragraphIndent = null, includePresentation = true)
            // 仅补缺失字数，保留 TXT/Markdown 导入时的计数口径。
            if (readSettingsGateway.currentSettings.tocCountWords
                && !chapter.isVolume
                && chapter.wordCount.isNullOrEmpty()
            ) {
                val readableLength = HtmlFormatter.countReadableTextLength(content)
                if (readableLength > 0) {
                    val wordCount = StringUtils.wordCountFormat(readableLength)
                    withContext(IO) {
                        appDb.bookChapterDao.upWordCount(book.bookUrl, chapter.url, wordCount)
                    }
                }
            }
            wholeBookPageCoordinator.updateChapterContent(
                chapterIndex = chapter.index,
                actualLength = processed.textList
                    .sumOf { it.length.toLong() }
                    .coerceAtMost(Int.MAX_VALUE.toLong())
                    .toInt(),
                contentHash = if (book.isLocalTxt) {
                    ChapterContentHasher.fromLocalOffsets(chapter.start, chapter.end)
                } else {
                    ChapterContentHasher.fromContent(content)
                },
                layoutGeneration = layoutGeneration,
            )
            val source = ReaderChapterSourceParser.parse(
                chapterIndex = chapter.index,
                title = displayTitle,
                paragraphs = processed.textList,
                localPresentation = processed.presentation,
                includeTitle = ReadBookConfig.titleMode != 2 || chapter.isVolume || processed.textList.isEmpty(),
                adaptSpecialStyle = readSettingsGateway.currentSettings.adaptSpecialStyle,
                htmlSemanticTextResolver = AndroidReaderHtmlSemanticTextResolver,
                castLabels = if (ReadConfig.multiRoleCast) CastAssignmentStore.labelsForChapter(book.bookUrl, chapter.index) else emptyMap(),
                bgmScenes = if (ReadConfig.bgmAssign) BgmSceneStore.labelsForChapter(book.bookUrl, chapter.index) else emptyMap(),
            )
            val environment = readerPaginationEnvironment ?: return
            when (val result = LegacyReaderChapterPaginator.paginate(
                book = book,
                bookSource = bookSource,
                chapter = chapter,
                displayTitle = displayTitle,
                content = processed,
                source = source,
                revision = layoutGeneration + chapter.index,
                viewportWidthPx = environment.widthPx,
                viewportHeightPx = environment.heightPx,
                contentPaddingLeftPx = environment.contentPaddingLeftPx,
                contentPaddingTopPx = environment.contentPaddingTopPx,
                contentPaddingRightPx = environment.contentPaddingRightPx,
                contentPaddingBottomPx = environment.contentPaddingBottomPx,
                paginationStyle = environment.style,
                highlightRules = highlightRules,
                castOptions = CastRenderOptions.load(book.bookUrl, chapter.index),
            )) {
                is LegacyReaderChapterPaginationResult.Success -> {
                wholeBookPageCoordinator.correctChapter(
                    chapterIndex = chapter.index,
                    realPageCount = result.pages.size.coerceAtLeast(1),
                    layoutGeneration = layoutGeneration,
                )
                }
                is LegacyReaderChapterPaginationResult.Unsupported -> Unit
            }
        }
    }

    private fun String?.toContentLength(): Int? {
        val value = this?.replace(",", "")?.trim() ?: return null
        val match = Regex("""(\d+(?:\.\d+)?)\s*([万千百]?)""").find(value) ?: return null
        val multiplier = when (match.groupValues[2]) {
            "万" -> 10_000f
            "千" -> 1_000f
            "百" -> 100f
            else -> 1f
        }
        return (match.groupValues[1].toFloatOrNull()?.times(multiplier))
            ?.toInt()
            ?.takeIf { it > 0 }
    }

    private fun BookChapter.offsetContentLength(): Long? {
        val startOffset = start ?: return null
        val endOffset = end ?: return null
        return (endOffset - startOffset).takeIf { it > 0 }
    }

    /**
     * 本地 TXT 的 start/end 是**字节**偏移（TextFile 全程按 ByteArray 切分），
     * 而 wordCount 和缓存正文长度都是**字符**数，混用会让中文章节虚高 2~3 倍。
     * 用两者都已知的章节现算字节/字符比，比猜字符集靠谱。
     */
    private fun List<BookChapter>.bytesPerChar(): Float? {
        var bytes = 0L
        var chars = 0L
        forEach { chapter ->
            val byteLength = chapter.offsetContentLength() ?: return@forEach
            val charLength = chapter.wordCount.toContentLength() ?: return@forEach
            bytes += byteLength
            chars += charLength
        }
        if (chars <= 0L) return null
        return (bytes.toFloat() / chars).takeIf { it.isFinite() && it >= 1f }
    }

    /**
     * 比值测不出来时返回 null —— 交给协调器的「已知章节长度中位数」兜底，
     * 好过按字符集拍一个常数进去。
     */
    private fun BookChapter.charCountFromOffset(bytesPerChar: Float?): Int? {
        val byteLength = offsetContentLength() ?: return null
        val ratio = bytesPerChar ?: return null
        return (byteLength / ratio)
            .toLong()
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
            .takeIf { it > 0 }
    }

    fun publishReaderPagination(snapshots: List<ReaderChapterPaginationSnapshot>) {
        // 合并而非整表替换：批次只发布当前窗口 {dur-1, dur, dur+1} 的章，
        // 整表替换会丢掉窗口外章节的快照；若该章内容仍被缓存（identity 守卫
        // 不会重排），朗读服务按章号取快照就永远为 null（表现为「启动朗读失败：章节分页未完成」）。
        // 快照体积很小，保留最近发布值。
        readerPaginationSnapshots = readerPaginationSnapshots + snapshots.associateBy { it.chapterIndex }
        snapshots.forEach { snapshot ->
            wholeBookPageCoordinator.correctChapter(
                chapterIndex = snapshot.chapterIndex,
                realPageCount = snapshot.pageCount,
                layoutGeneration = snapshot.generation,
            )
        }
        publishSnapshot()
        resumeReadAloudWaitingForChapter(snapshots)
    }

    /**
     * 朗读换章恢复：curPageChanged 在正文加载完成时机触发朗读重启，但 Compose 渲染
     * 的章节分页快照要等渲染层排版批次落地才可用（换章时还会先 clearReaderPagination），
     * newReadAloud 会在"章节分页未完成"处静默放弃且无重试，表现为换章后朗读停止。
     * 分页快照落地是目标章节就绪的可靠信号：服务仍停在旧章节时在此补一次重启。
     * 服务章节与当前章节一致的同章重排不受影响。
     */
    private fun resumeReadAloudWaitingForChapter(snapshots: List<ReaderChapterPaginationSnapshot>) {
        if (!isCurrentBookReadAloud) return
        // 脱离后朗读位置归用户：分页批次落地不代表朗读要跟到页面所在章节
        if (!readAloudSessionStore.state.value.followReadAloudPosition) return
        if (snapshots.none { it.chapterIndex == durChapterIndex }) return
        if (BaseReadAloudService.currentChapterIndex == durChapterIndex) return
        readAloud(play = !BaseReadAloudService.pause)
    }

    fun publishReaderPaginationEnvironment(
        widthPx: Int,
        heightPx: Int,
        style: ReaderAndroidPaginationStyle,
        contentPaddingLeftPx: Int = 0,
        contentPaddingTopPx: Int = 0,
        contentPaddingRightPx: Int = 0,
        contentPaddingBottomPx: Int = 0,
    ) {
        readerPaginationEnvironment = ReaderPaginationEnvironment(
            widthPx = widthPx,
            heightPx = heightPx,
            style = style,
            contentPaddingLeftPx = contentPaddingLeftPx,
            contentPaddingTopPx = contentPaddingTopPx,
            contentPaddingRightPx = contentPaddingRightPx,
            contentPaddingBottomPx = contentPaddingBottomPx,
        )
    }

    fun readerPagination(chapterIndex: Int = durChapterIndex): ReaderChapterPaginationSnapshot? =
        readerPaginationSnapshots[chapterIndex]

    /** 诊断：当前持有分页快照的章号集合。 */
    fun readerPaginationKeys(): Set<Int> = readerPaginationSnapshots.keys

    /** 按章号在输入窗中定位正文输入。 */
    fun readerChapterInputFor(chapterIndex: Int): ReaderChapterInput? =
        readerChapterInputWindow.let { w ->
            sequenceOf(w.current, w.previous, w.next, w.nextPlus)
                .firstOrNull { it?.chapter?.index == chapterIndex }
        }

    val readerPaginationGeneration: Long get() = wholeBookPageCoordinator.generation

    fun clearReaderPagination() {
        readerPaginationSnapshots = emptyMap()
    }

    fun upWebBook(book: Book) {
        if (book.isLocal) {
            bookSource = null
            if (book.getImageStyle().isNullOrBlank() && (book.isImage || book.isPdf)) {
                book.setImageStyle(Book.imgStyleFull)
            }
        } else {
            appDb.bookSourceDao.getBookSource(book.origin)?.let {
                bookSource = it
                if (book.getImageStyle().isNullOrBlank()) {
                    var imageStyle = it.getContentRule().imageStyle
                    if (imageStyle.isNullOrBlank() && (book.isImage || book.isPdf)) {
                        imageStyle = Book.imgStyleFull
                    }
                    book.setImageStyle(imageStyle)
                    if (imageStyle.equals(Book.imgStyleSingle, true)) {
                        book.setPageAnim(0)
                    }
                }
            } ?: let {
                bookSource = null
            }
        }
    }

    fun upReadBookConfig(book: Book) {
        val oldIndex = ReadBookConfig.styleSelect
        ReadSessionState.isComic = book.isImage
        if (oldIndex != ReadBookConfig.styleSelect) {
            ReadConfigUpdateBus.post(
                setOf(
                    ConfigUpdateAction.UpdateBackground,
                    ConfigUpdateAction.UpdateStyle,
                    ConfigUpdateAction.ReloadContent,
                    ConfigUpdateAction.RebuildWholeBookPageIndex,
                )
            )
            if (readSettingsGateway.currentSettings.readBarStyleFollowPage) {
                postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
            }
        }
    }

    fun setProgress(progress: BookProgress) {
        prepareManualNavigation()
        if (progress.durChapterIndex < chapterSize &&
            (durChapterIndex != progress.durChapterIndex
                    || durChapterPos != progress.durChapterPos)
        ) {
            durChapterIndex = progress.durChapterIndex
            durChapterPos = progress.durChapterPos
            publishSnapshot()
            saveRead()
            clearTextChapter()
            renderCallBack?.upContent()
            loadContent(resetPageOffset = true)
        }
    }

    //暂时保存跳转前进度
    fun saveCurrentBookProgress() {
        if (lastBookProgress != null) return //避免进度条连续跳转不能覆盖最初的进度记录
        lastBookProgress = book?.let { BookProgress(it) }
    }

    fun saveReadingAnchorBeforeChapterJump(targetChapterIndex: Int, targetChapterPos: Int = 0) {
        if (targetChapterIndex == durChapterIndex && targetChapterPos == durChapterPos) return
        internalLinkReturnProgress = null
        if (!ReadBookConfig.readingAnchorEnabled) return
        saveCurrentBookProgress()
        if (lastBookProgress != null) readingAnchorJumpCount++
    }

    fun hasReadingAnchor(): Boolean =
        ReadBookConfig.readingAnchorEnabled && (internalLinkReturnProgress != null ||
                (lastBookProgress != null && readingAnchorJumpCount >= 2))

    fun discardReadingAnchor(fromCapsule: Boolean = false) {
        if (fromCapsule && internalLinkReturnProgress != null) {
            internalLinkReturnProgress = null
            return
        }
        lastBookProgress = null
        readingAnchorJumpCount = 0
    }

    //恢复跳转前进度
    fun restoreLastBookProgress(fromCapsule: Boolean = false) {
        if (fromCapsule) {
            internalLinkReturnProgress?.let { progress ->
                internalLinkReturnProgress = null
                setProgress(progress)
                return
            }
        }
        lastBookProgress?.let {
            setProgress(it)
            discardReadingAnchor()
        }
    }

    // The callback is attached for the ViewModel lifetime, including reader child pages.
    // Attachment is a UI presence signal. Requests can outlive detachment.
    internal fun hasAttachedReader(bookUrl: String): Boolean =
        callBack != null && book?.bookUrl == bookUrl

    @Synchronized
    internal fun onRecoveredChapterPublished(bookUrl: String) {
        if (book?.bookUrl == bookUrl) clearTextChapter()
    }

    @Synchronized
    internal fun onChapterSourceContentChanged(bookUrl: String, chapterIndex: Int) {
        if (book?.bookUrl != bookUrl) return
        val window = readerChapterInputWindow
        readerChapterInputWindow = window.copy(
            previous = window.previous?.takeUnless { it.chapter.index == chapterIndex },
            next = window.next?.takeUnless { it.chapter.index == chapterIndex },
            nextPlus = window.nextPlus?.takeUnless { it.chapter.index == chapterIndex },
            current = window.current?.let {
                if (it.chapter.index == chapterIndex) it.copy(chapterSource = BookHelp.chapterSource(it.book, it.chapter)) else it
            },
        )
        publishSnapshot()
    }

    @Synchronized
    fun clearTextChapter() {
        clearExpiredChapterLoadingJob(true)
        clearTranslationObserverJobs()
        readerChapterInputWindow = ReaderChapterInputWindow()
        clearReaderPagination()
    }

    @Synchronized
    internal fun invalidateChapterThemeIfChanged(): Boolean {
        val fingerprint = ChapterCacheTheme.current(bookSource)?.fingerprint
        if (fingerprint == chapterThemeFingerprint) return false
        chapterThemeFingerprint = fingerprint
        chapterThemeLoadGeneration++
        clearTextChapter()
        loadingChapters.clear()
        loadingChapterThemeGenerations.clear()
        downloadedChapters.clear()
        downloadFailChapters.clear()
        return true
    }

    @Synchronized
    internal fun publishReaderChapterInput(input: ReaderChapterInput, themeGeneration: Long): Boolean {
        if (themeGeneration != chapterThemeLoadGeneration) return false
        if (book?.bookUrl != input.book.bookUrl) return false
        readerChapterInputWindow = when (input.chapter.index - durChapterIndex) {
            -1 -> readerChapterInputWindow.copy(previous = input)
            0 -> {
                durChapterPos = ReaderSemanticLocation.clampOffset(input.source.semanticContent, durChapterPos)
                readerChapterInputWindow.copy(current = input)
            }
            1 -> readerChapterInputWindow.copy(next = input)
            2 -> if (readerForwardChapterCount == 2) {
                readerChapterInputWindow.copy(nextPlus = input)
            } else return false
            else -> return false
        }
        return true
    }

    @Synchronized
    private fun moveReaderChapterInputNext() {
        durChapterPos = 0
        durChapterIndex++
        readerChapterInputWindow = readerChapterInputWindow.let {
            ReaderChapterInputWindow(previous = it.current, current = it.next, next = it.nextPlus)
        }
    }

    @Synchronized
    private fun moveReaderChapterInputPrevious(position: Int) {
        durChapterPos = position
        durChapterIndex--
        readerChapterInputWindow = readerChapterInputWindow.let {
            ReaderChapterInputWindow(
                current = it.previous,
                next = it.current,
                nextPlus = it.next.takeIf { readerForwardChapterCount == 2 },
            )
        }
    }

    private fun clearTranslationObserverJobs() {
        translationObserverJobs.entries.filter { it.key !in durChapterIndex - 1..durChapterIndex + 1 }
            .forEach { (index, job) ->
                job.cancel()
                translationObserverJobs.remove(index)
            }
    }

    fun uploadProgress(toast: Boolean = false, successAction: (() -> Unit)? = null) {
        book?.let { uploadingBook ->
            launch(IO) {
                AppWebDav.uploadBookProgress(uploadingBook, toast) {
                    ensureActive()
                    onProgressUploaded(uploadingBook)
                    successAction?.invoke()
                }
            }
        }
    }

    /** 上传期间可能重入阅读器并替换 Book 实例，完成时只能保存上传实际修改的同步时间。 */
    internal fun onProgressUploaded(uploadedBook: Book) {
        onProgressUploaded(uploadedBook.bookUrl, uploadedBook.syncTime)
    }

    internal fun onProgressUploaded(bookUrl: String, syncTime: Long) {
        appDb.bookDao.upSyncTime(bookUrl, syncTime)
        synchronized(this) {
            book?.takeIf { it.bookUrl == bookUrl }?.let { currentBook ->
                currentBook.syncTime = maxOf(currentBook.syncTime, syncTime)
            }
        }
    }

    /**
     * 同步阅读进度
     * 如果当前进度快于服务器进度或者没有进度进行上传，如果慢与服务器进度则执行传入动作
     */
    fun syncProgress(
        newProgressAction: ((progress: BookProgress) -> Unit)? = null,
        uploadSuccessAction: (() -> Unit)? = null,
        syncSuccessAction: (() -> Unit)? = null
    ) {
        if (!backupSettingsGateway.currentSettings.syncBookProgress) return
        val book = book ?: return
        Coroutine.async {
            AppWebDav.getBookProgress(book)
        }.onError {
            AppLog.put("拉取阅读进度失败", it)
        }.onSuccess { progress ->
            if (progress == null || progress.durChapterIndex < book.durChapterIndex ||
                (progress.durChapterIndex == book.durChapterIndex
                        && progress.durChapterPos < book.durChapterPos)
            ) {
                // 服务器没有进度或者进度比服务器快，上传现有进度
                Coroutine.async {
                    AppWebDav.uploadBookProgress(book) {
                        onProgressUploaded(book)
                        uploadSuccessAction?.invoke()
                    }
                }
            } else if (progress.durChapterIndex > book.durChapterIndex ||
                progress.durChapterPos > book.durChapterPos
            ) {
                // 进度比服务器慢，执行传入动作
                newProgressAction?.invoke(progress)
            } else {
                syncSuccessAction?.invoke()
            }
        }
    }

    fun startReadSession() {
        synchronized(this) {
            readStartTime = System.currentTimeMillis()
            initReadTime()
            startAutoSaveSession()
        }
    }

    fun initReadTime() {
        synchronized(this) {
            val currentBook = book ?: return
            val currentBookUrl = currentBook.bookUrl
            val currentBookName = currentBook.name
            val currentBookAuthor = currentBook.author
            if (currentActiveSession != null &&
                currentActiveSession!!.matchesBook(
                    currentBookUrl,
                    currentBookName,
                    currentBookAuthor
                ).not()
            ) {
                commitReadSession()
            }

            if (currentActiveSession == null) {
                lastReadLength = currentReadLength
                currentActiveSession = ReadRecordSession(
                    deviceId = "",
                    bookName = currentBookName,
                    bookAuthor = currentBookAuthor,
                    bookUrl = currentBookUrl,
                    startTime = readStartTime,
                    endTime = readStartTime,
                    words = durChapterIndex.toLong()
                )
            }
        }
    }

    fun upReadTime() {
        synchronized(this) {
            val currentBook = book ?: return
            val currentLength = currentReadLength
            val currentBookUrl = currentBook.bookUrl
            val currentBookName = currentBook.name
            val currentBookAuthor = currentBook.author
            val endTime = System.currentTimeMillis()

            if (currentActiveSession == null ||
                currentActiveSession!!.matchesBook(
                    currentBookUrl,
                    currentBookName,
                    currentBookAuthor
                ).not()
            ) {
                initReadTime()
                return
            }

            currentActiveSession = currentActiveSession!!.copy(
                endTime = endTime,
                words = durChapterIndex.toLong()
            )

            readStartTime = endTime
            lastReadLength = currentLength
        }
    }

    fun startAutoSaveSession() {
        synchronized(this) {
            autoSaveJob?.cancel()
            autoSaveJob = ioScope.launch {
                while (isActive) {
                    delay(AUTO_SAVE_INTERVAL)
                    commitSessionInternal()
                }
            }
        }
    }

    fun stopAutoSaveSession() {
        synchronized(this) {
            autoSaveJob?.cancel()
            autoSaveJob = null
        }
    }

    fun commitReadSession() {
        val sessionToCommit = synchronized(this) {
            val session = currentActiveSession
            currentActiveSession = null
            session
        } ?: return
        ioScope.launch {
            saveSessionToDb(sessionToCommit)
        }
    }

    /**
     * 内部提交逻辑（auto-save 专用）：保存后立即创建新 session 保证连续记录
     */
    private suspend fun commitSessionInternal() {
        val sessionToSave = synchronized(this) { currentActiveSession } ?: return
        val sessionDuration = sessionToSave.endTime - sessionToSave.startTime
        if (sessionDuration < MIN_READ_DURATION) {
            return
        }
        try {
            readRecordRepository.saveReadSession(sessionToSave)
        } catch (e: Exception) {
            AppLog.put("保存阅读会话出错: ${sessionToSave.bookName}", e)
            return
        }
        // 保存成功后立即创建新 session，避免 auto-save 空窗期
        synchronized(this) {
            val current = currentActiveSession
            if (current != null &&
                current.matchesBook(
                    sessionToSave.bookUrl,
                    sessionToSave.bookName,
                    sessionToSave.bookAuthor
                )
            ) {
                currentActiveSession = current.copy(
                    startTime = sessionToSave.endTime,
                    endTime = sessionToSave.endTime,
                    words = durChapterIndex.toLong()
                )
            }
        }
    }

    /**
     * 将 session 写入数据库（pause 专用，不重建 session）
     */
    private suspend fun saveSessionToDb(session: ReadRecordSession) {
        val sessionDuration = session.endTime - session.startTime
        if (sessionDuration < MIN_READ_DURATION) return
        try {
            readRecordRepository.saveReadSession(session)
        } catch (e: Exception) {
            AppLog.put("保存阅读会话出错: ${session.bookName}", e)
        }
    }

    fun upMsg(msg: String?) {
        if (ReadBook.msg != msg) {
            ReadBook.msg = msg
            renderCallBack?.upContent()
            // msg 参与 syncFromReadBook；渲染已下沉后靠快照驱动 VM 状态刷新
            publishSnapshot()
        }
    }

    /**
     * 用户手动导航（翻页/跳章/拖动进度/滚动）前的朗读处理：
     * - 脱离提示开启：页面脱离朗读位置（显示"回到朗读位置"悬浮条）；
     * - 脱离提示关闭：朗读跟随页面，保持跟随状态（翻页后从新页面重新朗读）。
     * 朗读服务自身驱动的页面移动（[BaseReadAloudService.speechDrivingNavigation]）不参与。
     */
    private fun prepareManualNavigation() {
        if (!isCurrentBookReadAloud || BaseReadAloudService.speechDrivingNavigation) return
        if (ReadBookConfig.readAloudDetachReminderEnabled) {
            readAloudSessionStore.detachReadAloudFollow()
        } else {
            readAloudSessionStore.restoreReadAloudFollow()
        }
    }

    /**
     * 手动导航后：脱离提示关闭时，朗读从新页面重新开始（跟随页面）并返回 true；
     * 开启时保持脱离状态，不重启朗读，返回 false。
     */
    private fun followReadAloudAfterManualNavigation(): Boolean {
        if (!isCurrentBookReadAloud || BaseReadAloudService.speechDrivingNavigation) return false
        if (ReadBookConfig.readAloudDetachReminderEnabled) return false
        readAloud(play = !BaseReadAloudService.pause)
        return true
    }

    /**
     * Compose 手动翻页提交后的朗读联动（对照 moveToNextPage 的 prepare/follow 对）。
     * commitManualReaderPage 曾无条件重启朗读并复位跟随，脱离提示永不出现；
     * 这里统一走脱离状态机：脱离/翻回朗读位置/跟随重启都在同一处判定。
     * 返回是否跟随页面重启了朗读，调用方据此锚定朗读高亮。
     */
    fun onComposeManualPageTurn(): Boolean {
        prepareManualNavigation()
        restoreReadAloudFollowIfBackOnPosition()
        return followReadAloudAfterManualNavigation()
    }

    /**
     * Compose 画布手动翻页提交后的旧 `curPageChanged` 副作用：阅读时长、预下载、进度落库。
     *
     * 旧 View 的 `moveToNextPage/moveToPrevPage/setPageIndex` 每次翻页都做这三件事
     * （`saveRead(true)` 内部自带 300ms 合并窗口与尾随写入，正为快速翻页准备）。Compose 画布
     * 把"发布快照"从热路径摘掉后连带丢了它们，表现为：翻页中崩溃/被杀回到上次切章位置、
     * 纯静读的阅读时长不计、N+2 章预取推迟。`publishSnapshot()` 仍不发——那是热路径性能决定。
     */
    fun onComposeManualPageCommitted() {
        upReadTime()
        preDownload()
        saveRead(pageChanged = true)
    }

    fun moveToNextPage(): Boolean {
        prepareManualNavigation()
        val nextPagePos = readerPagination()?.nextPageStart(durChapterPos) ?: return false
        durChapterPos = nextPagePos
        renderCallBack?.cancelSelect()
        renderCallBack?.upContent()
        saveRead(true)
        publishSnapshot()
        followReadAloudAfterManualNavigation()
        return true
    }

    fun moveToPrevPage(): Boolean {
        prepareManualNavigation()
        val prevPagePos = readerPagination()?.previousPageStart(durChapterPos) ?: return false
        durChapterPos = prevPagePos
        renderCallBack?.upContent()
        saveRead(true)
        publishSnapshot()
        followReadAloudAfterManualNavigation()
        return true
    }

    fun moveToNextChapter(upContent: Boolean, upContentInPlace: Boolean = true): Boolean {
        prepareManualNavigation()
        if (durChapterIndex < simulatedChapterSize - 1) {
            moveReaderChapterInputNext()
            clearExpiredChapterLoadingJob()
            if (readerChapterInputWindow.current == null) {
                AppLog.putDebug("moveToNextChapter-章节未加载,开始加载")
                if (upContentInPlace) renderCallBack?.upContent()
                loadContent(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                AppLog.putDebug("moveToNextChapter-章节已加载,刷新视图")
                renderCallBack?.upContent()
            }
            prefetchAfterMovingChapter(upContent)
            saveRead()
            callBack?.upMenuView()
            AppLog.putDebug("moveToNextChapter-curPageChanged()")
            curPageChanged()
            publishSnapshot()
            return true
        } else {
            AppLog.putDebug("跳转下一章失败,没有下一章")
            return false
        }
    }

    suspend fun moveToNextChapterAwait(
        upContent: Boolean,
        upContentInPlace: Boolean = true
    ): Boolean {
        if (durChapterIndex < simulatedChapterSize - 1) {
            moveReaderChapterInputNext()
            clearExpiredChapterLoadingJob()
            if (readerChapterInputWindow.current == null) {
                AppLog.putDebug("moveToNextChapter-章节未加载,开始加载")
                if (upContentInPlace) renderCallBack?.upContentAwait()
                loadContentAwait(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                AppLog.putDebug("moveToNextChapter-章节已加载,刷新视图")
                renderCallBack?.upContentAwait()
            }
            prefetchAfterMovingChapter(upContent)
            saveRead()
            callBack?.upMenuView()
            AppLog.putDebug("moveToNextChapter-curPageChanged()")
            curPageChanged()
            publishSnapshot()
            return true
        } else {
            AppLog.putDebug("跳转下一章失败,没有下一章")
            return false
        }
    }

    fun moveToPrevChapter(
        upContent: Boolean,
        toLast: Boolean = true,
        upContentInPlace: Boolean = true
    ): Boolean {
        prepareManualNavigation()
        if (durChapterIndex > 0) {
            val position = if (toLast) {
                readerPagination(durChapterIndex - 1)?.lastPageStart
                    ?: previousChapterEndPosition(durChapterIndex - 1)
                    ?: Int.MAX_VALUE
            } else 0
            moveReaderChapterInputPrevious(position)
            clearExpiredChapterLoadingJob()
            if (readerChapterInputWindow.current == null) {
                if (upContentInPlace) renderCallBack?.upContent()
                loadContent(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                renderCallBack?.upContent()
            }
            if (prefetchPrevChapterEnabled) loadContent(durChapterIndex.minus(1), upContent, false)
            prefetchEpubScrollLookahead()
            saveRead()
            callBack?.upMenuView()
            curPageChanged()
            publishSnapshot()
            return true
        } else {
            return false
        }
    }

    /**
     * 上一章末页位置的兜底：分页快照被清空（换样式/字号/高亮后重排未完成）时旧实现是现算
     * `TextChapter.lastReadLength`；这里退用已缓存正文的末尾位置，避免把 `Int.MAX_VALUE`
     * 落库成脏进度（视觉上都会被钳到末页，但进度同步/书签会带上失真值）。
     */
    private fun previousChapterEndPosition(chapterIndex: Int): Int? {
        val input = readerChapterInputWindow.previous?.takeIf { it.chapter.index == chapterIndex }
            ?: readerChapterInputWindow.current?.takeIf { it.chapter.index == chapterIndex }
            ?: return null
        val length = input.source.semanticContent.length
        return (length - 1).coerceAtLeast(0)
    }

    fun skipToPage(index: Int, success: (() -> Unit)? = null) {
        prepareManualNavigation()
        durChapterPos = readerPagination()?.pageStart(index) ?: return
        renderCallBack?.upContent {
            success?.invoke()
        }
        curPageChanged()
        saveRead(true)
        publishSnapshot()
    }

    fun setPageIndex(index: Int) {
        prepareManualNavigation()
        durChapterPos = readerPagination()?.pageStart(index) ?: return
        saveRead(true)
        curPageChanged(true)
        publishSnapshot()
    }

    fun openChapter(
        index: Int,
        durChapterPos: Int = 0,
        upContent: Boolean = true,
        preserveReadAloudPosition: Boolean = false,
        fromInternalLink: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        if (fromInternalLink && index == durChapterIndex && durChapterPos == ReadBook.durChapterPos) return
        prepareManualNavigation()
        // 实时读取章节数而不是依赖缓存 chapterSize：更新目录后 chapterSize 若未同步，
        // 新增章节的 index 会超出旧值而被下方守卫静默吞掉，表现为「点击新章节无法跳转」。
        val chapterCount = book?.bookUrl?.let { appDb.bookChapterDao.getChapterCount(it) }
            ?: chapterSize
        if (index in 0 until chapterCount) {
            if (fromInternalLink && ReadBookConfig.readingAnchorEnabled) {
                // Book 的进度异步写入，以点击链接时阅读器的实时位置为准。
                internalLinkReturnProgress = book?.let {
                    BookProgress(it).copy(durChapterIndex = durChapterIndex, durChapterPos = ReadBook.durChapterPos)
                }
            }
            clearTextChapter()
            if (upContent) renderCallBack?.upContent()
            durChapterIndex = index
            ReadBook.durChapterPos = durChapterPos
            publishSnapshot()
            saveRead()
            loadContent(resetPageOffset = true, preserveReadAloudPosition = preserveReadAloudPosition) {
                success?.invoke()
            }
        }
    }

    /**
     * 当前页面变化
     */
    private fun curPageChanged(
        pageChanged: Boolean = false,
        preserveReadAloudPosition: Boolean = false,
    ) {
        renderCallBack?.pageChanged()
        readerChapterInputWindow.current?.let { input ->
            if (isCurrentBookReadAloud) {
                // 页面已脱离朗读位置（用户手动导航）：既不重启朗读到当前页，也不把页面拉回朗读位置
                if (readAloudSessionStore.state.value.followReadAloudPosition) {
                    if (shouldRestartReadAloudAfterContentLoad(
                            preserveReadAloudPosition = preserveReadAloudPosition,
                            serviceChapterIndex = BaseReadAloudService.currentChapterIndex,
                            loadedChapterIndex = input.chapter.index,
                        )
                    ) {
                        if (isScroll && pageChanged) {
                            ReadAloud.pause(appCtx)
                        } else {
                            readAloud(!BaseReadAloudService.pause)
                        }
                    } else {
                        ReadAloud.syncLayout()
                    }
                }
            }
        }
        upReadTime()
        preDownload()
    }

    /**
     * 朗读
     */
    fun readAloud(play: Boolean = true, chapterPosition: Int? = null) {
        book ?: return
        readerChapterInputWindow.current ?: return
        ReadAloud.play(appCtx, play, chapterPosition = chapterPosition)
    }

    fun syncReadAloudPage(chapterIndex: Int, chapterPos: Int) {
        if (durChapterIndex != chapterIndex || durChapterPos == chapterPos) return
        durChapterPos = chapterPos
        renderCallBack?.upContent(resetPageOffset = false)
        saveRead(pageChanged = true)
        publishSnapshot()
    }

    /**
     * 朗读位置变化后的内容重绘（"回到朗读位置"跳转后调用）。
     * 旧 View 渲染通过页内 aloudSpan 绘制朗读高亮；新渲染核心由快照驱动，
     * 这里只负责触发一次内容重绘。
     */
    fun upTextChapterAloudSpan(chapterStart: Int) {
        if (chapterStart < 0) return
        renderCallBack?.upContent(resetPageOffset = false)
    }

    /**
     * 当前页数
     */
    val durPageIndex: Int
        get() {
            return readerPagination()?.pageIndex(durChapterPos)
                ?: 0
        }

    /**
     * 是否排版到了当前阅读位置
     */
    val isLayoutAvailable inline get() =
        readerPagination()?.pageCount?.let { it > 0 } ?: false

    val isScroll inline get() = pageAnim() == scrollPageAnim

    val contentLoadFinish get() = readerChapterInputWindow.current != null || msg != null

    /**
     * 导航到阅读页时提前加载, 让加载与导航动画/组合并行.
     * 阅读页真正初始化时若章节已排版完成, 首帧直接显示正文, 不再闪占位页.
     * 任何一个前提不满足就直接返回, 由阅读页按原有流程加载.
     */
    fun prefetchForOpen(bookUrl: String) {
        if (callBack != null) return
        if (BaseReadAloudService.isRun) return
        if (book?.bookUrl == bookUrl && readerChapterInputWindow.current != null) return
        ioScope.launch {
            val book = ReaderPerfTrace.suspendSection("prefetch.book-lookup") {
                appDb.bookDao.getBook(bookUrl)
            } ?: return@launch
            if (book.isLocalManga) return@launch
            // 需要联网补目录、本地文件缺失或已改动的, 都交给阅读页的完整初始化流程
            if (!book.isLocal && book.tocUrl.isEmpty()) return@launch
            if (book.isLocal) {
                if (book.isLocalModified()) return@launch
                val readable = runCatching {
                    LocalBook.getBookInputStream(book).close()
                }.isSuccess
                if (!readable) return@launch
            }
            val chapterCount = ReaderPerfTrace.suspendSection("prefetch.chapter-check") {
                appDb.bookChapterDao.getChapterCount(bookUrl)
            }
            if (chapterCount == 0) return@launch
            if (callBack != null) return@launch
            ReaderPerfTrace.section("prefetch.reset") { resetData(book) }
            // 不能走 loadContent: Coroutine.async 会先派发到主线程,
            // 而导航动画和阅读页组合正把主线程占满, 预加载会排到几百毫秒之后.
            ReaderPerfTrace.suspendSection("prefetch.content") {
                loadContentAwait(durChapterIndex, resetPageOffset = true)
            }
        }
    }

    /**
     * 加载当前章节和前后一章内容
     * @param resetPageOffset 滚动阅读是否重置滚动位置
     * @param success 当前章节加载完成回调
     */
    fun loadContent(
        resetPageOffset: Boolean,
        preserveReadAloudPosition: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        loadContent(
            durChapterIndex,
            resetPageOffset = resetPageOffset,
            preserveReadAloudPosition = preserveReadAloudPosition,
        ) {
            success?.invoke()
        }
        if (prefetchNextChapterEnabled) loadContent(durChapterIndex + 1, resetPageOffset = resetPageOffset)
        if (prefetchPrevChapterEnabled) loadContent(durChapterIndex - 1, resetPageOffset = resetPageOffset)
    }

    /**
     * Reader cold-start path: foreground the chapter needed for the first rendered page.
     *
     * Adjacent chapters preserve their normal warm-cache behavior, but beginning their content
     * parsing only after the current chapter is available keeps them from competing with the
     * first page's database, rule, and image work on a cold device.
     */
    fun loadInitialContent(
        resetPageOffset: Boolean,
        preserveReadAloudPosition: Boolean = false,
        onMissingContent: (() -> Unit)? = null,
        success: (() -> Unit)? = null,
    ) {
        val currentIndex = durChapterIndex
        loadContent(currentIndex, resetPageOffset = resetPageOffset,
            preserveReadAloudPosition = preserveReadAloudPosition,
            onMissingContent = onMissingContent) {
            success?.invoke()
            if (prefetchNextChapterEnabled) loadContent(currentIndex + 1, resetPageOffset = resetPageOffset)
            if (prefetchPrevChapterEnabled) loadContent(currentIndex - 1, resetPageOffset = resetPageOffset)
        }
    }

    fun relayoutContent() {
        loadContent(
            resetPageOffset = false,
            preserveReadAloudPosition = true,
        )
    }

    fun loadOrUpContent(success: (() -> Unit)? = null) {
        if (readerChapterInputWindow.current == null) {
            val preserveReadAloudPosition = isCurrentBookReadAloud &&
                    BaseReadAloudService.currentChapterIndex == durChapterIndex
            loadContent(
                durChapterIndex,
                preserveReadAloudPosition = preserveReadAloudPosition,
            ) {
                success?.invoke()
            }
        } else {
            renderCallBack?.upContent()
            publishSnapshot()
        }
        if (readerChapterInputWindow.next == null && prefetchNextChapterEnabled) {
            loadContent(durChapterIndex + 1)
        }
        if (readerChapterInputWindow.previous == null && prefetchPrevChapterEnabled) {
            loadContent(durChapterIndex - 1)
        }
    }

    /**
     * 加载章节内容
     * @param index 章节序号
     * @param upContent 是否更新视图
     * @param resetPageOffset 滚动阅读是否重置滚动位置
     * @param success 加载完成回调
     */
    fun loadContent(
        index: Int,
        upContent: Boolean = true,
        resetPageOffset: Boolean = false,
        preserveReadAloudPosition: Boolean = false,
        onMissingContent: (() -> Unit)? = null,
        success: (() -> Unit)? = null
    ) {
        val loadGeneration = chapterThemeLoadGeneration
        Coroutine.async {
            val book = book!!
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index) ?: run {
                if (index == durChapterIndex) {
                    upMsg("章节不存在")
                }
                return@async
            }
            if (addLoading(index, loadGeneration)) {
                val fingerprint = ChapterCacheTheme.current(bookSource)?.fingerprint
                val isTranslated = book.getTranslationMode()
                var contentFingerprint = fingerprint
                val content = if (isTranslated) {
                    TranslationManager.getCachedTranslation(book, chapter)?.also { contentFingerprint = null }
                        ?: run {
                            TranslationManager.startTranslation(book, chapter)?.let { taskFlow ->
                                startTranslationObserver(taskFlow, book, chapter, loadGeneration)
                            }
                            BookHelp.getContent(book, chapter, fingerprint)
                        }
                } else {
                    BookHelp.getContent(book, chapter, fingerprint)
                }
                content?.let {
                    contentLoadFinish(
                        book,
                        chapter,
                        it,
                        upContent,
                        resetPageOffset,
                        preserveReadAloudPosition,
                        themeLoadGeneration = loadGeneration,
                        themeFingerprint = contentFingerprint,
                        success = success
                    )
                } ?: if (onMissingContent != null) {
                    removeLoading(index, loadGeneration)
                    withContext(Main) { onMissingContent() }
                } else {
                    download(
                        downloadScope,
                        chapter,
                        resetPageOffset,
                        preserveReadAloudPosition = preserveReadAloudPosition,
                        themeLoadGeneration = loadGeneration,
                    )
                }
            }
        }.onError {
            removeLoading(index, loadGeneration)
            if (index == durChapterIndex) {
                upMsg("加载正文出错\n${it.localizedMessage}")
            }
            AppLog.put("加载正文出错\n${it.localizedMessage}", it)
        }
    }

    suspend fun loadContentAwait(
        index: Int,
        upContent: Boolean = true,
        resetPageOffset: Boolean = false,
        success: (() -> Unit)? = null
    ) = withContext(IO) {
        val loadGeneration = chapterThemeLoadGeneration
        if (addLoading(index, loadGeneration)) {
            try {
                val book = book!!
                val chapter = ReaderPerfTrace.suspendSection("content.chapter-lookup") {
                    appDb.bookChapterDao.getChapter(book.bookUrl, index)
                }!!
                val fingerprint = ChapterCacheTheme.current(bookSource)?.fingerprint
                val isTranslated = book.getTranslationMode()
                val content = ReaderPerfTrace.suspendSection("content.resolve") {
                    if (isTranslated) {
                        TranslationManager.getCachedTranslation(book, chapter)?.let {
                            return@suspendSection ChapterContentResult(it, null)
                        }
                        TranslationManager.startTranslation(book, chapter)?.let {
                            startTranslationObserver(it, book, chapter, loadGeneration)
                        }
                    }
                    BookHelp.getContent(book, chapter, fingerprint)?.let { ChapterContentResult(it, fingerprint) }
                        ?: downloadAwait(chapter).getOrElse { ChapterContentResult("获取正文失败\n${it.localizedMessage}", null) }
                }
                ReaderPerfTrace.suspendSection("content.layout-and-publish") {
                    contentLoadFinishAwait(
                        book,
                        chapter,
                        content.content,
                        upContent,
                        resetPageOffset,
                        loadGeneration,
                        content.themeFingerprint,
                    )
                }
                success?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("加载正文出错\n${e.localizedMessage}")
            } finally {
                removeLoading(index, loadGeneration)
            }
        }
    }

    /**
     * 下载正文
     */
    private suspend fun downloadIndex(index: Int) {
        if (index < 0) return
        if (index > chapterSize - 1) {
            upToc()
            return
        }
        val book = book ?: return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index) ?: return
        if (BookHelp.hasContent(book, chapter, ChapterCacheTheme.current(bookSource)?.fingerprint)) {
            downloadedChapters.add(chapter.index)
        } else {
            val loadGeneration = chapterThemeLoadGeneration
            if (addLoading(index, loadGeneration)) {
                download(
                    scope = downloadScope,
                    chapter = chapter,
                    resetPageOffset = false,
                    semaphore = preDownloadSemaphore,
                    themeLoadGeneration = loadGeneration,
                )
            }
        }
    }

    /**
     * 下载正文
     */
    private fun download(
        scope: CoroutineScope,
        chapter: BookChapter,
        resetPageOffset: Boolean,
        preserveReadAloudPosition: Boolean = false,
        semaphore: Semaphore? = null,
        themeLoadGeneration: Long = chapterThemeLoadGeneration,
        success: (() -> Unit)? = null
    ) {
        val book = book ?: return removeLoading(chapter.index, themeLoadGeneration)
        val bookSource = bookSource
        if (bookSource != null) {
            val started =
                CacheBook.getOrCreate(bookSource, book).download(
                    scope = scope,
                    chapter = chapter,
                    semaphore = semaphore,
                    themeGeneration = themeLoadGeneration,
                    resetPageOffset = resetPageOffset,
                    preserveReadAloudPosition = preserveReadAloudPosition,
                )
            if (!started) {
                removeLoading(chapter.index, themeLoadGeneration)
            }
        } else {
            val msg = if (book.isLocal) "无内容" else "没有书源"
            contentLoadFinish(
                book,
                chapter,
                "加载正文失败\n$msg",
                resetPageOffset = resetPageOffset,
                preserveReadAloudPosition = preserveReadAloudPosition,
                themeLoadGeneration = themeLoadGeneration,
                themeFingerprint = null,
                success = success
            )
        }
    }

    private suspend fun downloadAwait(chapter: BookChapter): Result<ChapterContentResult> {
        val book = book!!
        val bookSource = bookSource
        if (bookSource != null) {
            return CacheBook.getOrCreate(bookSource, book).downloadAwait(chapter)
        } else {
            val msg = if (book.isLocal) "无内容" else "没有书源"
            return Result.failure(IllegalStateException(msg))
        }
    }

    /**
     * Start observing a translation task for real-time UI updates.
     * Collects mixedContent updates and calls contentLoadFinish to refresh the page.
     * The observer stops automatically when translation completes or fails.
     */
    internal fun startTranslationObserver(
        taskFlow: MutableStateFlow<TranslationChapterState>,
        book: Book,
        chapter: BookChapter,
        themeGeneration: Long,
    ) {
        val chapterIndex = chapter.index
        translationObserverJobs[chapterIndex]?.cancel()

        val job = launch {
            try {
                taskFlow.takeWhile { state ->
                    when (state.status) {
                        TranslationChapterStatus.Translating,
                        TranslationChapterStatus.Thinking -> {
                            state.mixedContent?.let { mixed ->
                                contentLoadFinish(
                                    book,
                                    chapter,
                                    mixed,
                                    themeLoadGeneration = themeGeneration,
                                    themeFingerprint = null,
                                    upContent = true,
                                    resetPageOffset = false,
                                )
                            }
                        }
                        else -> Unit
                    }
                    state.status == TranslationChapterStatus.Translating ||
                        state.status == TranslationChapterStatus.Thinking
                }.collect {}
            } finally {
                coroutineContext[Job]?.let { job ->
                    translationObserverJobs.remove(chapterIndex, job)
                }
            }
        }
        translationObserverJobs[chapterIndex] = job
    }

    @Synchronized
    private fun addLoading(index: Int, themeGeneration: Long = chapterThemeLoadGeneration): Boolean {
        if (themeGeneration != chapterThemeLoadGeneration) return false
        if (loadingChapters.contains(index)) return false
        loadingChapters.add(index)
        loadingChapterThemeGenerations[index] = themeGeneration
        return true
    }

    @Synchronized
    fun removeLoading(index: Int, themeGeneration: Long? = null) {
        if (themeGeneration != null && loadingChapterThemeGenerations[index] != themeGeneration) return
        loadingChapters.remove(index)
        loadingChapterThemeGenerations.remove(index)
    }

    @Synchronized
    internal fun reloadCurrentThemeChapter(
        themeGeneration: Long,
        chapter: BookChapter,
        upContent: Boolean,
        resetPageOffset: Boolean,
        preserveReadAloudPosition: Boolean,
    ) {
        if (themeGeneration != chapterThemeLoadGeneration || chapter.index !in readerChapterWindowRange) return
        removeLoading(chapter.index, themeGeneration)
        loadContent(
            chapter.index,
            upContent,
            resetPageOffset,
            preserveReadAloudPosition,
        )
    }

    /**
     * 内容加载完成
     */
    @Synchronized
    fun contentLoadFinish(
        book: Book,
        chapter: BookChapter,
        content: String,
        upContent: Boolean = true,
        resetPageOffset: Boolean,
        preserveReadAloudPosition: Boolean = false,
        themeLoadGeneration: Long,
        themeFingerprint: String?,
        canceled: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        if (themeLoadGeneration != chapterThemeLoadGeneration) return
        removeLoading(chapter.index, themeLoadGeneration)
        if (canceled || chapter.index !in readerChapterWindowRange) {
            return
        }
        chapterLayoutScheduler.submit(chapter.taskKey()) {
            layoutLoadedChapter(
                book = book,
                chapter = chapter,
                content = content,
                upContent = upContent,
                resetPageOffset = resetPageOffset,
                preserveReadAloudPosition = preserveReadAloudPosition,
                themeLoadGeneration = themeLoadGeneration,
                themeFingerprint = themeFingerprint,
            )
            withContext(Main) {
                success?.invoke()
            }
        }
    }

    private suspend fun CoroutineScope.layoutLoadedChapter(
        book: Book,
        chapter: BookChapter,
        content: String,
        upContent: Boolean,
        resetPageOffset: Boolean,
        preserveReadAloudPosition: Boolean,
        themeLoadGeneration: Long,
        themeFingerprint: String?,
    ) {
        if (themeLoadGeneration != chapterThemeLoadGeneration) return
        if (!isCurrentLocalChapter(chapter)) return
        val activeFingerprint = themeFingerprint?.let { ChapterCacheTheme.current(bookSource)?.fingerprint }
        val resolvedContent = if (themeFingerprint != activeFingerprint) {
            val cached = activeFingerprint?.let { BookHelp.getContent(book, chapter, it) }
            if (cached == null) {
                reloadCurrentThemeChapter(themeLoadGeneration, chapter, upContent, resetPageOffset, preserveReadAloudPosition)
                return
            }
            cached
        } else {
            BookHelp.resolveCurrentThemeContent(book, chapter, content, themeFingerprint) ?: content
        }
        val pageEstimateGeneration = wholeBookPageCoordinator.generation
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        val displayTitle = chapter.getDisplayTitle(
            contentProcessor.getTitleReplaceRules(),
            book.getUseReplaceRule(otherSettingsGateway.currentSettings.replaceEnableDefault),
            chineseConverterType = readSettingsGateway.currentSettings.chineseConverterType,
        )
        val chapterSource = BookHelp.chapterSource(book, chapter)
        val contents = ReaderPerfTrace.section("content.process") {
            contentProcessor.getContent(
                book, chapter, resolvedContent, includeTitle = false, paragraphIndent = null,
                includePresentation = true, chapterOverridden = chapterSource != null,
                localPresentationProvider = null,
            )
        }
        ensureActive()
        if (themeLoadGeneration != chapterThemeLoadGeneration) return
        wholeBookPageCoordinator.updateChapterContent(
            chapterIndex = chapter.index,
            actualLength = contents.textList
                .sumOf { it.length.toLong() }
                .coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt(),
            contentHash = if (book.isLocalTxt) {
                ChapterContentHasher.fromLocalOffsets(chapter.start, chapter.end)
            } else {
                ChapterContentHasher.fromContent(resolvedContent)
            },
            layoutGeneration = pageEstimateGeneration,
        )
        val castLabels =
            if (ReadConfig.multiRoleCast) CastAssignmentStore.labelsForChapter(book.bookUrl, chapter.index) else emptyMap()
        val bgmScenes = if (ReadConfig.bgmAssign) {
            BgmSceneStore.labelsForChapter(book.bookUrl, chapter.index)
        } else {
            emptyMap()
        }
        val castRenderHash = CastRenderOptions.signatureFor(book.bookUrl, chapter.index)
        val readerSource = ReaderPerfTrace.section("content.source-parse") {
            ReaderChapterSourceParser.parse(
                chapterIndex = chapter.index,
                title = displayTitle,
                paragraphs = contents.textList,
                localPresentation = contents.presentation,
                includeTitle = ReadBookConfig.titleMode != 2 || chapter.isVolume || contents.textList.isEmpty(),
                adaptSpecialStyle = readSettingsGateway.currentSettings.adaptSpecialStyle,
                htmlSemanticTextResolver = AndroidReaderHtmlSemanticTextResolver,
                castLabels = castLabels,
                bgmScenes = bgmScenes,
            )
        }
        val readerChapterInput = ReaderChapterInput(
            book = book,
            bookSource = bookSource,
            chapter = chapter,
            displayTitle = displayTitle,
            content = contents,
            source = readerSource,
            contentHash = contents.hashCode(),
            contentProcessesHash = contents.effectiveContentProcesses.hashCode(),
            sourceHash = readerSource.hashCode(),
            bookSourceHash = bookSource.hashCode(),
            pageEstimateGeneration = pageEstimateGeneration,
            castRenderHash = castRenderHash,
            chapterSource = chapterSource,
        )
        ensureActive()
        if (themeLoadGeneration != chapterThemeLoadGeneration) return
        if (activeFingerprint != null &&
            ChapterCacheTheme.current(bookSource)?.fingerprint != activeFingerprint
        ) {
            reloadCurrentThemeChapter(themeLoadGeneration, chapter, upContent, resetPageOffset, preserveReadAloudPosition)
            return
        }
        if (!isCurrentLocalChapter(chapter) || !publishReaderChapterInput(readerChapterInput, themeLoadGeneration)) return
        renderCallBack?.readerChapterInputChanged()
        when (val offset = chapter.index - durChapterIndex) {
            0 -> {
                callBack?.upMenuView()
                if (upContent) renderCallBack?.upContent(offset, resetPageOffset)
                curPageChanged(
                    preserveReadAloudPosition = preserveReadAloudPosition,
                )
                renderCallBack?.contentLoadFinish()
                publishSnapshot()
            }

            -1 -> {
                if (upContent) renderCallBack?.upContent(offset, resetPageOffset)
            }

            1 -> {
                if (upContent) renderCallBack?.upContent(offset, resetPageOffset)
                prefetchEpubScrollLookahead(refresh = true)
            }
            else -> Unit
        }
    }

    suspend fun contentLoadFinishAwait(
        book: Book,
        chapter: BookChapter,
        content: String,
        upContent: Boolean = true,
        resetPageOffset: Boolean,
        themeLoadGeneration: Long,
        themeFingerprint: String?,
    ) {
        if (themeLoadGeneration != chapterThemeLoadGeneration) return
        removeLoading(chapter.index, themeLoadGeneration)
        if (chapter.index !in readerChapterWindowRange) {
            return
        }
        chapterLayoutScheduler.submit(chapter.taskKey()) {
            layoutLoadedChapter(
                book = book,
                chapter = chapter,
                content = content,
                upContent = upContent,
                resetPageOffset = resetPageOffset,
                preserveReadAloudPosition = false,
                themeLoadGeneration = themeLoadGeneration,
                themeFingerprint = themeFingerprint,
            )
        }.await()
    }

    @Synchronized
    fun upToc() {
        val bookSource = bookSource ?: return
        val book = book ?: return
        if (!book.canUpdate) return
        if (System.currentTimeMillis() - book.lastCheckTime < 600000) return
        book.lastCheckTime = System.currentTimeMillis()
        WebBook.getChapterList(this, bookSource, book).onSuccess(IO) { cList ->
            if (book.bookUrl == ReadBook.book?.bookUrl
                && cList.size > chapterSize
            ) {
                appDb.bookChapterDao.delByBook(book.bookUrl)
                appDb.bookChapterDao.insert(*cList.toTypedArray())
                BookHelp.pruneChapterSources(book, cList)
                saveRead()
                chapterSize = cList.size
                simulatedChapterSize = book.simulatedTotalChapterNum()
                publishSnapshot()
                if (readerChapterInputWindow.next == null && prefetchNextChapterEnabled) loadContent(durChapterIndex + 1)
            }
        }
    }

    fun pageAnim(): Int {
        val configured = book?.getPageAnim() ?: ReadBookConfig.pageAnim
        val eInkGlobalMode = runCatching {
            appShellSettingsGateway.currentSettings.eInkGlobalMode
        }.getOrDefault(false)
        return io.legado.app.constant.PageAnim.resolveEffectivePageAnim(
            configuredPageAnim = configured,
            eInkGlobalMode = eInkGlobalMode,
        )
    }

    fun setCharset(charset: String) {
        book?.let {
            it.charset = charset
            if (it.isLocalTxt) {
                TextFile.clear()
                clearTextChapter()
            } else if (it.isMarkdown) {
                BookHelp.clearCache(it)
                clearTextChapter()
            }
            callBack?.loadChapterList(it)
        }
        saveRead()
    }

    // 页内翻页进度窄更新的防抖窗口：窗口内的写入合并，尾随任务保证最终位置落库
    private const val PROGRESS_SAVE_DEBOUNCE_MS = 300L

    private var lastProgressSaveAt = 0L
    private var lastProgressSaveBookUrl: String? = null
    private var pendingProgressSave: PendingProgressSave? = null
    private val progressSaveHandler by lazy { buildMainHandler() }

    private data class PageProgress(
        val bookUrl: String,
        val chapterIndex: Int,
        val chapterPos: Int,
        val time: Long,
    )

    // 只在保存线程合并快照。回调到达时阅读器可能已打开另一本书。
    private class PendingProgressSave(var progress: PageProgress) : Runnable {
        override fun run() {
            executor.execute {
                if (pendingProgressSave !== this) return@execute
                pendingProgressSave = null
                persistPageProgress(progress)
            }
        }
    }

    private fun clearPendingProgressSave() {
        pendingProgressSave?.let(progressSaveHandler::removeCallbacks)
        pendingProgressSave = null
    }

    private fun persistPageProgress(progress: PageProgress) {
        appDb.bookDao.upReadProgress(
            bookUrl = progress.bookUrl,
            durChapterIndex = progress.chapterIndex,
            durChapterPos = progress.chapterPos,
            durChapterTime = progress.time,
        )
        lastProgressSaveAt = progress.time
        lastProgressSaveBookUrl = progress.bookUrl
    }

    fun saveRead(pageChanged: Boolean = false) {
        // 与本次请求的书一起捕获位置，避免队列里旧书的任务读到新书的会话状态。
        val book = book ?: return
        val chapterIndex = durChapterIndex
        val chapterPos = durChapterPos
        val source = bookSource?.takeIf { it.bookSourceUrl == book.origin }
        executor.execute {
            kotlin.runCatching {
                pendingProgressSave?.progress?.takeIf { it.bookUrl != book.bookUrl }?.let {
                    clearPendingProgressSave()
                    persistPageProgress(it)
                }
                book.lastCheckCount = 0
                book.durChapterTime = System.currentTimeMillis()
                val chapterChanged = book.durChapterIndex != chapterIndex
                book.durChapterIndex = chapterIndex
                book.durChapterPos = chapterPos
                if (!pageChanged || chapterChanged) {
                    clearPendingProgressSave()
                    appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)?.let {
                        book.durChapterTitle = it.getDisplayTitle(
                            ContentProcessor.get(book.name, book.origin).getTitleReplaceRules(),
                            book.getUseReplaceRule(otherSettingsGateway.currentSettings.replaceEnableDefault),
                            chineseConverterType = readSettingsGateway.currentSettings.chineseConverterType,
                        )
                        SourceCallBack.callBackBook(SourceCallBack.SAVE_READ, source, book, it)
                    }
                    book.update()
                    lastProgressSaveAt = book.durChapterTime
                    lastProgressSaveBookUrl = book.bookUrl
                } else {
                    val progress = PageProgress(book.bookUrl, chapterIndex, chapterPos, book.durChapterTime)
                    if (lastProgressSaveBookUrl == book.bookUrl &&
                        book.durChapterTime - lastProgressSaveAt < PROGRESS_SAVE_DEBOUNCE_MS
                    ) {
                        val pending = pendingProgressSave
                        if (pending == null) {
                            val save = PendingProgressSave(progress)
                            pendingProgressSave = save
                            progressSaveHandler.postDelayed(save, PROGRESS_SAVE_DEBOUNCE_MS)
                        } else {
                            pending.progress = progress
                        }
                    } else {
                        clearPendingProgressSave()
                        persistPageProgress(progress)
                    }
                }
            }.onFailure {
                AppLog.put("保存书籍阅读进度信息出错\n$it", it)
            }
        }
    }

    /** 相邻章预取跟随「向后 / 向前预下载」设置：该方向为 0 就不预取相邻章。 */
    private val prefetchNextChapterEnabled
        get() = readSettingsGateway.currentSettings.preDownloadNum > 0
    private val prefetchPrevChapterEnabled
        get() = readSettingsGateway.currentSettings.preDownloadNumPrev > 0

    // 滚动窗口可以同时露出后面两章，例如下一章只有一张短页。
    internal val readerForwardChapterCount: Int
        get() = if (book?.let { it.isEpub && !it.getTranslationMode() } == true &&
            isScroll && prefetchNextChapterEnabled
        ) 2 else 1

    internal val readerChapterWindowRange: IntRange
        get() = durChapterIndex.let { it - 1..it + readerForwardChapterCount }

    private fun prefetchAfterMovingChapter(upContent: Boolean) {
        if (!prefetchNextChapterEnabled) return
        if (readerChapterInputWindow.next == null) {
            loadContent(durChapterIndex + 1, upContent)
        } else {
            prefetchEpubScrollLookahead()
        }
    }

    internal fun prefetchEpubScrollLookahead(refresh: Boolean = false) {
        if (readerForwardChapterCount != 2) return
        val next = readerChapterInputWindow.next ?: return
        val target = next.chapter.index + 1
        if (target == durChapterIndex + 2 && target < simulatedChapterSize &&
            (refresh || readerChapterInputWindow.nextPlus == null)
        ) {
            loadContent(target, upContent = false)
        }
    }

    /**
     * 预下载：按设置分别向前/向后预取；0 视为关闭，N≥1 预取 N 章。
     */
    private fun preDownload() {
        if (book?.isLocal == true) return
        executor.execute {
            val settings = readSettingsGateway.currentSettings
            val forward = settings.preDownloadNumPrev
            val backward = settings.preDownloadNum
            if (forward <= 0 && backward <= 0) {
                return@execute
            }
            preDownloadTask?.cancel()
            preDownloadTask = launch(IO) {
                // 翻页安定期：只在本任务开头等一次，逐章再等会让 N 章预下载拖成 N 秒。
                delay(PRE_DOWNLOAD_SETTLE_DELAY_MS)
                //向后预下载（当前章之后的章节）
                if (backward > 0) launch {
                    val maxChapterIndex = min(durChapterIndex + backward, chapterSize)
                    for (i in durChapterIndex + 1..maxChapterIndex) {
                        if (downloadedChapters.contains(i)) continue
                        if ((downloadFailChapters[i] ?: 0) >= CACHE_DOWNLOAD_RETRY_LIMIT) continue
                        downloadIndex(i)
                    }
                }
                //向前预下载（当前章之前的章节）
                if (forward > 0) launch {
                    val minChapterIndex = maxOf(durChapterIndex - forward, 0)
                    for (i in durChapterIndex - 1 downTo minChapterIndex) {
                        if (downloadedChapters.contains(i)) continue
                        if ((downloadFailChapters[i] ?: 0) >= CACHE_DOWNLOAD_RETRY_LIMIT) continue
                        downloadIndex(i)
                    }
                }
            }
        }
    }

    fun cancelPreDownloadTask() {
        if (contentLoadFinish) {
            preDownloadTask?.cancel()
            downloadScope.coroutineContext.cancelChildren()
        }
    }

    /** [previousBookUrl] 是换源或目录规则改写 URL 前的副本标识。 */
    fun onChapterListUpdated(newBook: Book, previousBookUrl: String = newBook.bookUrl) {
        // 目录规则也可能直接修改阅读器已持有的 Book 实例。
        if (isCurrentBook(previousBookUrl) || book === newBook) {
            // 本地 TXT 改目录规则后，旧目录中的章节序号已经不再能表示同一段正文。
            // 在替换目录前保留当前章节的文件偏移，随后在新目录中重新定位，避免目录
            // 已更新而阅读页仍显示旧章节标题和序号。
            val currentChapterStart = readerChapterInputWindow.current?.chapter?.start
            book = newBook
            internalLinkReturnProgress = null
            chapterSize = newBook.totalChapterNum
            simulatedChapterSize = newBook.simulatedTotalChapterNum()
            if (newBook.isLocalTxt && currentChapterStart != null) {
                val chapters = appDb.bookChapterDao.getChapterList(newBook.bookUrl)
                val matchedIndex = chapters.indexOfFirst { chapter ->
                    val start = chapter.start
                    val end = chapter.end
                    start != null && end != null && currentChapterStart in start until end
                }
                durChapterIndex = if (matchedIndex >= 0) {
                    matchedIndex
                } else {
                    durChapterIndex.coerceIn(0, (simulatedChapterSize - 1).coerceAtLeast(0))
                }
                durChapterPos = 0
                newBook.durChapterIndex = durChapterIndex
                newBook.durChapterPos = durChapterPos
            } else if (simulatedChapterSize > 0 && durChapterIndex > simulatedChapterSize - 1) {
                durChapterIndex = simulatedChapterSize - 1
            }
            clearTextChapter()
            synchronized(this) {
                loadingChapters.clear()
                loadingChapterThemeGenerations.clear()
                downloadedChapters.clear()
                downloadFailChapters.clear()
            }
            requestWholeBookPageEstimate()
            publishSnapshot()
            if (callBack == null) {
                return
            } else {
                loadContent(true)
            }
        }
    }

    /**
     * TXT 目录重建不会取消尚在读文件的旧内容任务。旧任务回调时章节索引可能仍然
     * 合法，但标题和偏移已经属于上一版目录，不能再进入排版或覆盖当前正文。
     */
    private fun isCurrentLocalChapter(chapter: BookChapter): Boolean {
        if (book?.isLocalTxt != true) return true
        val current =
            appDb.bookChapterDao.getChapter(chapter.bookUrl, chapter.index) ?: return false
        return current.url == chapter.url &&
                current.title == chapter.title &&
                current.start == chapter.start &&
                current.end == chapter.end
    }

    private fun clearExpiredChapterLoadingJob(clearAll: Boolean = false) {
        if (clearAll) {
            chapterLayoutScheduler.cancelAll()
        } else {
            chapterLayoutScheduler.cancelIf { key ->
                key.chapterIndex !in readerChapterWindowRange
            }
        }
    }

    private fun BookChapter.taskKey() = ChapterLayoutTaskKey(
        bookUrl = bookUrl,
        chapterId = url,
        chapterIndex = index,
    )

    private data class ChapterLayoutTaskKey(
        val bookUrl: String,
        val chapterId: String,
        val chapterIndex: Int,
    )

    /**
     * 注册回调
     */
    fun register(cb: CallBack) {
        callBack?.notifyBookChanged()
        callBack = cb
    }


    /**
     * 注册渲染回调（UI 层渲染控制器）。视图就绪后立即同步一次当前内容，
     * 避免在注册前已完成的内容加载导致首帧漏渲染。
     */
    fun registerRender(cb: ReaderRenderCallback) {
        renderCallBack = cb
        if (readerChapterInputWindow.current != null) cb.readerChapterInputChanged()
    }

    /**
     * 取消注册渲染回调
     */
    fun unregisterRender(cb: ReaderRenderCallback) {
        if (renderCallBack === cb) {
            renderCallBack = null
        }
    }

    /**
     * 取消注册回调
     */
    fun unregister(cb: CallBack) {
        if (callBack === cb) {
            callBack = null
        }
        msg = null
        preDownloadTask?.cancel()
        downloadScope.coroutineContext.cancelChildren()
        coroutineContext.cancelChildren()
        clearExpiredChapterLoadingJob(true)
        // Move expensive cleanup off the main thread
        CoroutineScope(SupervisorJob() + IO).launch {
            ImageProvider.clear()
            if (!CacheBookService.isRun) {
                CacheBook.close()
            }
        }
    }

    /**
     * 渲染子集回调：指令式渲染协议——重绘、分页、动画、选择取消、
     * 排版进度。**只应由 UI 层的渲染控制器实现**，不得穿过 ViewModel/业务层。
     */
    interface ReaderRenderCallback {
        fun readerChapterInputChanged() = Unit

        fun upContent(
            relativePosition: Int = 0,
            resetPageOffset: Boolean = true,
            success: (() -> Unit)? = null
        )

        suspend fun upContentAwait(
            relativePosition: Int = 0,
            resetPageOffset: Boolean = true,
            success: (() -> Unit)? = null
        )

        fun pageChanged()

        fun contentLoadFinish()

        fun upPageAnim(upRecorder: Boolean = false)

        fun cancelSelect()
    }

    /**
     * 业务/UI 状态回调子集：菜单刷新、目录加载、换书通知、进度确认。
     *
     * 本接口与渲染子集解耦，不穿过任何指令式渲染方法。
     * 渲染走独立的 [renderCallBack]（由 UI 层渲染控制器实现），业务状态刷新
     * 走 [snapshot] → ViewModel 的反应式收集。由 ReadBookViewModel 实现。
     */
    interface CallBack {
        fun upMenuView()

        fun loadChapterList(book: Book)

        fun notifyBookChanged()

        fun sureNewProgress(progress: BookProgress)
    }

}
