package io.legado.app.ui.book.read

import android.app.Activity
import android.app.SearchManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.util.DisplayMetrics
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.script.rhino.runScriptWithContext
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.repository.HighlightRuleRepository
import io.legado.app.feature.reader.core.gesture.ReaderTapAction
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderImageCachePolicy
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.model.ReaderRect
import io.legado.app.feature.reader.core.model.ReaderThemeColorChange
import io.legado.app.feature.reader.core.model.remapThemeColors
import io.legado.app.feature.reader.core.navigation.ReaderChapterPaginationSnapshot
import io.legado.app.feature.reader.core.navigation.ReaderPageContext
import io.legado.app.feature.reader.core.navigation.ReaderPageNavigator
import io.legado.app.feature.reader.core.navigation.ReaderPartialPagePolicy
import io.legado.app.feature.reader.core.readaloud.ReaderVisibleTextPosition
import io.legado.app.domain.model.readaloud.ReadAloudProgress
import io.legado.app.feature.reader.core.selection.ReaderSearchMatcher
import io.legado.app.feature.reader.core.selection.ReaderSearchRequest
import io.legado.app.feature.reader.core.selection.ReaderSelection
import io.legado.app.feature.reader.core.selection.ReaderSelectionMenuAnchor
import io.legado.app.feature.reader.core.transition.ReaderTurnDirection
import io.legado.app.feature.reader.legacy.LegacyReaderChapterLayoutIdentity
import io.legado.app.feature.reader.legacy.LegacyReaderChapterPaginationResult
import io.legado.app.feature.reader.legacy.LegacyReaderChapterPaginator
import io.legado.app.feature.reader.legacy.LegacyReaderImageOptionsResolver
import io.legado.app.feature.reader.legacy.LegacyReaderPageDecorationFactory
import io.legado.app.feature.reader.legacy.LegacyReaderPaginationBatch
import io.legado.app.feature.reader.legacy.LegacyReaderPaginationStyleFactory
import io.legado.app.feature.reader.legacy.collectLegacyReaderPaginationBatch
import io.legado.app.feature.reader.legacy.failureReasonFor
import io.legado.app.feature.reader.legacy.paginateLegacyReaderChapterSafely
import io.legado.app.feature.reader.platform.ReaderAndroidPaginationStyle
import io.legado.app.feature.reader.platform.ReaderPerfTrace
import io.legado.app.help.TTS
import io.legado.app.help.book.ChapterCacheTheme
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.help.readaloud.cast.BgmSceneStore
import io.legado.app.help.storage.Backup
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.CacheBook
import io.legado.app.model.ImageProvider
import io.legado.app.model.ParagraphBubbleRenderer
import io.legado.app.model.ParagraphBubbleSource
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadSessionState
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.model.localBook.LocalBookSemanticHtml
import io.legado.app.help.book.isLocal
import io.legado.app.model.reader.ReaderChapterInput
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.receiver.TimeBatteryReceiver
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.dict.ColorDictApp
import io.legado.app.ui.dict.ColorDictGeometry
import io.legado.app.ui.dict.ColorDictProtocol
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.ui.widget.PopupAction
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.Debounce
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.buildMainHandler
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.sendToClip
import io.legado.app.utils.share
import io.legado.app.utils.sysScreenOffTime
import io.legado.app.utils.throttle
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap


/**
 * 阅读路由控制器：聚合原先分散在 ReadBookActivity 里的阅读页逻辑，
 * 使 ReadBookRouteScreen 可以托管在任意 Activity（ReadBookActivity 或 MainActivity）。
 */
class ReadBookController(
    val activity: AppCompatActivity,
    val viewModel: ReadBookViewModel,
    private val readerSessionViewModel: ReaderSessionViewModel,
    /**
     * 本路由初次要打开的书，在首次组合时随构造传入（见 MainNavGraph 阅读页入口）。
     * 空表示「最后读过的那本」（朗读通知的进入方式），此时不设闸门。
     */
    private val routeBookUrl: String? = null,
    private val canControlSystemBars: (ReadBookRouteHost) -> Boolean = { true },
) : ReadBookRouteHost,
    ReadBookInputHandler,
    ReadBook.ReaderRenderCallback {

    private var routeInitialized = false

    private val readSettingsGateway get() = org.koin.core.context.GlobalContext.get().get<io.legado.app.domain.gateway.ReadSettingsGateway>()
    private val aloudSettingsGateway get() = org.koin.core.context.GlobalContext.get().get<io.legado.app.domain.gateway.ReadAloudSettingsGateway>()

    internal val layoutController = ReaderLayoutCoordinator(
        updateLayoutSize = { _, _ -> },
        relayoutContent = ReadBook::relayoutContent,
    )

    // 本类未处理的 Effect 交给这个宿主注册的兜底回调
    var onUnhandledEffect: (ReadBookEffect) -> Unit = {}
    var onClose: (() -> Unit)? = null

    // 页面状态
    var pageChanged: Boolean = false
        private set

    fun resetPageChanged() {
        pageChanged = false
    }

    private val readerImageCache = object : LruCache<String, android.graphics.Bitmap>(READER_IMAGE_CACHE_BASE_BYTES) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.allocationByteCount
    }
    private val readerImageLoads = ConcurrentHashMap<String, Deferred<android.graphics.Bitmap?>>()
    private val readerImageGenerations = ConcurrentHashMap<String, Long>()
    private var lastImageRefreshGeneration = 0L
    private var readerImageLoadJob = SupervisorJob()
    private val readerImageRefreshMutex = Mutex()
    private var readerChapterInputPublishJob: Job? = null
    private val themeRefresh = ReaderThemeRefresh(activity.lifecycleScope)
    private var inlineImageRefreshJob: Job? = null

    /**
     * 图片缓存容量上限，取堆上限的四分之一（并夹在固定上限内）。
     *
     * 大图 epub 一张 2048×1516 的图解码后约 12MB，滚动模式窗口内的四页必须同时留在缓存里，
     * 32MB 的固定容量会被反复穿透。上限只是"允许的上界"，不预分配内存。
     */
    private val readerImageCacheLimitBytes: Int by lazy {
        val heapBudget = (Runtime.getRuntime().maxMemory() / 4)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        minOf(READER_IMAGE_CACHE_MAX_BYTES, heapBudget).coerceAtLeast(READER_IMAGE_CACHE_BASE_BYTES)
    }

    /**
     * 按窗口内图片调整缓存容量：一次绘制记录会画完窗口四页，任何一张被淘汰就只能画回
     * 灰占位（#2547）。只增不减——`LruCache.maxSize` 变大不会立即占内存，缩回反而让
     * 下一次换窗再抖一遍。
     */
    private fun ensureReaderImageCacheCapacity(window: ReaderPageWindow) {
        val windowImageBounds = listOfNotNull(
            window.previous,
            window.current,
            window.next,
            window.nextPlus,
        ).asSequence()
            .flatMap { page -> page.elements.asSequence().filterIsInstance<ReaderElement.Image>() }
            // 同一 source 在 ImageProvider 里只解码一份，按 source 去重才不会重复计账
            .distinctBy(ReaderElement.Image::source)
            .map(ReaderElement.Image::bounds)
            .toList()
        val target = ReaderImageCachePolicy.targetCapacityBytes(
            windowImageBounds = windowImageBounds,
            baseBytes = READER_IMAGE_CACHE_BASE_BYTES,
            limitBytes = readerImageCacheLimitBytes,
        )
        if (target > readerImageCache.maxSize()) {
            readerImageCache.resize(target)
        }
    }

    private companion object {
        /** 基础容量：纯文字章节不该因为"阅读器缓存"就占住大内存。 */
        const val READER_IMAGE_CACHE_BASE_BYTES = 32 * 1024 * 1024

        /** 自适应扩容的硬上限；`LruCache.maxSize` 只是上界，不预分配。 */
        const val READER_IMAGE_CACHE_MAX_BYTES = 128 * 1024 * 1024
    }

    private fun readerImageCacheKey(
        element: ReaderElement.Image,
        generation: Long = readerImageGenerations[element.source] ?: 0L,
        fingerprint: String? = ReadBook.chapterThemeFingerprint,
    ): String {
        val key = ReaderImageCachePolicy.withGeneration(ReaderImageCachePolicy.key(element), generation)
        return if (fingerprint != null && ChapterCacheTheme.isHttpImage(element.source)) "$key|theme=$fingerprint" else key
    }

    fun cachedReaderImage(element: ReaderElement.Image): android.graphics.Bitmap? =
        readerImageCache.get(readerImageCacheKey(element))?.takeUnless(android.graphics.Bitmap::isRecycled)

    private fun activeReaderImageKeys(window: ReaderPageWindow): Set<String> =
        listOfNotNull(window.previous, window.current, window.next, window.nextPlus)
            .asSequence()
            .flatMap { page -> page.elements.asSequence().filterIsInstance<ReaderElement.Image>() }
            .map(::readerImageCacheKey)
            .toSet()

    private fun cancelReaderImageLoadsExcept(allowedKeys: Set<String>) {
        readerImageLoads.entries
            .filter { (key, _) -> key !in allowedKeys }
            .forEach { (key, load) ->
                if (readerImageLoads.remove(key, load)) load.cancel()
            }
    }

    /**
     * Mirrors the old View reader's order: load the replacement first, then invalidate the
     * affected pages. Publishing a new generation before its bitmaps exist showed a placeholder
     * frame; cancelling the previous request could also leave that placeholder stuck.
     */
    private suspend fun replaceReaderImages(sources: Set<String>) =
        readerImageRefreshMutex.withLock {
            if (sources.isEmpty()) return@withLock
            // A superseded refresh may have decoded a bitmap without publishing its generation.
            val generation = ++lastImageRefreshGeneration
            val elementsBySource = directReaderPages
                .asSequence()
                .flatMap { page ->
                    page.elements.asSequence().filterIsInstance<ReaderElement.Image>()
                }
                .filter { it.source in sources }
                .distinctBy { element ->
                    "${element.source}|${element.bounds.width.toInt()}|${element.bounds.height.toInt()}"
                }
                .groupBy(ReaderElement.Image::source)
            val readySources = buildSet {
                elementsBySource.forEach { (source, elements) ->
                    val allLoaded = elements.all { element ->
                        loadReaderImage(element, generation)
                            ?.takeUnless(ImageProvider::isErrorBitmap) != null
                    }
                    if (allLoaded) {
                        add(source)
                    }
                }
            }
            if (readySources.isEmpty()) return@withLock
            readySources.forEach { source ->
                readerImageGenerations[source] = generation
            }
        val revisionSalt = System.nanoTime()
        var changed = false
        directReaderPages = directReaderPages.map { page ->
            if (page.elements.any { it is ReaderElement.Image && it.source in readySources }) {
                changed = true
                page.copy(revision = page.revision xor revisionSalt)
            } else {
                page
            }
        }
        if (changed) directReaderPageIndex?.let(::publishDirectReaderWindow)
    }

    /**
     * 当前阅读配色为夜间时，高亮规则使用夜间色。
     *
     * 排版身份与分页任务各取一次都走这里，避免两处各写一遍 `isNightTheme` 推断而算出
     * 不同的结果（旧页按一套颜色、新页按另一套）。
     */
    private fun highlightColorMode(): Boolean =
        ReadStyleResolver.currentMode() == ReadStyleResolver.ReadStyleMode.Night

    /** Capture image URLs before invalidating the window, including URLs shared by several pages. */
    private suspend fun refreshVisibleInlineImages(isCurrent: () -> Boolean = { true }) {
        val sources = _readerPageWindow.value
            .let { window ->
                listOfNotNull(
                    window.previous,
                    window.current,
                    window.next,
                    window.nextPlus
                )
            }
            .asSequence()
            .flatMap { page -> page.elements.asSequence() }
            .filterIsInstance<ReaderElement.Image>()
            .map(ReaderElement.Image::source)
            .toSet()
        if (sources.isNotEmpty()) {
            val refreshed = viewModel.refreshImageFiles(sources)
            if (isCurrent()) replaceReaderImages(refreshed)
        }
    }

    private fun refreshInlineImagesThenReload() {
        inlineImageRefreshJob?.cancel()
        inlineImageRefreshJob = activity.lifecycleScope.launch {
            refreshVisibleInlineImages()
            if (viewModel.isInitFinish) ReadBook.relayoutContent()
        }
    }

    private fun scheduleThemeRefresh(forceImages: Boolean = false): Boolean {
        val book = ReadBook.book ?: return false
        val source = ReadBook.bookSource
        val fingerprint = ChapterCacheTheme.current(source)?.fingerprint
        if (fingerprint == null) {
            themeRefresh.cancel()
            return false
        }
        fun isCurrent() = ReadBook.book?.bookUrl == book.bookUrl &&
            ReadBook.bookSource?.bookSourceUrl == source?.bookSourceUrl &&
            ChapterCacheTheme.current(ReadBook.bookSource)?.fingerprint == fingerprint

        return themeRefresh.schedule(book.bookUrl, fingerprint, ReadBook.chapterThemeFingerprint, forceImages) {
            if (!isCurrent()) return@schedule
            refreshVisibleInlineImages(::isCurrent)
            if (!isCurrent()) return@schedule
            if (ReadBook.invalidateChapterThemeIfChanged()) rebuildDirectReaderPages()
            if (viewModel.isInitFinish) {
                ReadBook.loadContent(resetPageOffset = false, preserveReadAloudPosition = true)
            }
        }
    }

    /** Android image capability used by the Compose Canvas renderer. */
    suspend fun loadReaderImage(element: ReaderElement.Image): android.graphics.Bitmap? {
        return loadReaderImage(element, readerImageGenerations[element.source] ?: 0L)
    }

    private suspend fun loadReaderImage(
        element: ReaderElement.Image,
        generation: Long,
    ): android.graphics.Bitmap? {
        val book = ReadBook.book ?: return null
        val source = ReadBook.bookSource
        val theme = ChapterCacheTheme.forImage(source, element.source)
        val key = readerImageCacheKey(element, generation, theme?.fingerprint)
        readerImageCache.get(key)?.takeUnless(android.graphics.Bitmap::isRecycled)
            ?.let { return it }
        val candidate = CoroutineScope(readerImageLoadJob + IO).async(start = CoroutineStart.LAZY) {
            readerImageCache.get(key)?.takeUnless(android.graphics.Bitmap::isRecycled) ?: ImageProvider.loadReaderBitmap(
                book = book,
                bookSource = source,
                src = element.source,
                width = element.bounds.width.toInt().coerceAtLeast(1),
                height = element.bounds.height.toInt().coerceAtLeast(1),
                theme = theme,
            ).takeUnless(android.graphics.Bitmap::isRecycled)?.also { bitmap ->
                if (theme == null || !ImageProvider.isErrorBitmap(bitmap)) readerImageCache.put(key, bitmap)
            }
        }
        val shared = readerImageLoads.putIfAbsent(key, candidate) ?: candidate.also { created ->
            created.invokeOnCompletion { readerImageLoads.remove(key, created) }
            created.start()
        }
        if (shared !== candidate) candidate.cancel()
        return shared.await()
    }

    override fun previewBrightness(value: Int) {
        val targetBrightness = value.coerceIn(0, 100) / 100f
        val attributes = activity.window.attributes
        if (attributes.screenBrightness != targetBrightness) {
            attributes.screenBrightness = targetBrightness
            activity.window.attributes = attributes
        }
    }

    // Callbacks to Activity for operations that require Activity-level state
    var onScreenOffTimerStart: (() -> Unit)? = null
    var onStartContentLoadFinish: (() -> Unit)? = null

    // Phase 4: callbacks for Activity-dependent effects
    var onToggleReadAloud: (() -> Unit)? = null
    var onToggleAutoPage: (() -> Unit)? = null
    var onStopAutoPage: (() -> Unit)? = null

    private var tts: TTS? = null
    private val timeBatteryReceiver = TimeBatteryReceiver()
    private var timeBatteryReceiverRegistered = false
    private val networkChangedListener by lazy { NetworkChangedListener(activity) }
    private val handler by lazy { buildMainHandler() }
    private val screenOffRunnable by lazy { Runnable { keepScreenOn(false) } }
    private val _textMenuState = MutableStateFlow<TextMenuState?>(null)
    val textMenuState = _textMenuState.asStateFlow()
    private val _readerPageWindow = MutableStateFlow(ReaderPageWindow())
    val readerPageWindow = _readerPageWindow.asStateFlow()
    private val readerEntranceSettled = MutableStateFlow(false)
    private val _readerPaginationError = MutableStateFlow<String?>(null)
    val readerPaginationError = _readerPaginationError.asStateFlow()
    private val _readerBackground = MutableStateFlow(
        ReaderBackgroundState(
            drawable = ReadSessionState.background,
            meanColorArgb = ReadSessionState.backgroundMeanColor,
        )
    )
    val readerBackground = _readerBackground.asStateFlow()
    private var readerBackgroundLoadJob: Job? = null
    private var readerBackgroundLoadGeneration = 0L
    private val _composePageTurns = MutableSharedFlow<ReaderTurnDirection>(extraBufferCapacity = 16)
    val composePageTurns = _composePageTurns.asSharedFlow()
    private val _composeSelectionCancels = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val composeSelectionCancels = _composeSelectionCancels.asSharedFlow()
    private val _composeSelectionExtensions = MutableSharedFlow<ReaderSelection>(extraBufferCapacity = 1)
    val composeSelectionExtensions = _composeSelectionExtensions.asSharedFlow()

    /** 宿主要求画布建立选区（全文搜索命中），对照旧 View 的"搜索结果即真选区"。 */
    private val _composeSelections = MutableSharedFlow<ReaderSelection>(extraBufferCapacity = 4)
    val composeSelections = _composeSelections.asSharedFlow()

    /** 触边界提示文案（由阅读页 SnackbarHost 呈现）。 */
    private val _composeBoundaryMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val composeBoundaryMessages = _composeBoundaryMessages.asSharedFlow()
    private var lastBoundaryMessageAt = 0L

    /** 旧 `PageDelegate` 的 `if (!snackBar.isShown)` 等价抑制窗口。 */
    private val boundaryMessageIntervalMillis = 1_500L
    private var textMenuRequestVersion = 0L
    private var composeSelectedText: String? = null
    private var composeSelection: ReaderSelection? = null
    private var searchSelection: ReaderSelection? = null
    private var pendingSearchNavigation: ReadBookEffect.NavigateToSearchResult? = null
    private var readAloudPosition: ReaderVisibleTextPosition? = null
    private var composeVisibleBodyTextPositionProvider: (() -> ReaderVisibleTextPosition?)? = null
    private var composeImageClickAt = 0L
    private var composeImageDoubleClick = false
    private var directReaderLayoutKey: String? = null

    /** 排版环境不含当前章身份；用它区分普通换章和主题/规则引起的整窗重排。 */
    private var directReaderPaginationEnvironmentKey: String? = null

    /**
     * 章 → 正在跑的分页任务（连同它依据的章节身份）。
     *
     * 旧 View 的 `TextChapterLayout` 与章节一一对应，且排版任务跨章存活：`ReadBook.loadContent`
     * 只对 `else`（窗口外的章）调 `cancelLayout()`，当前章与相邻章的排版从不因为"当前章换成了
     * 别人"而重启，页一旦成型就留在 `TextChapter.textPages` 里。这里用同样的粒度登记，
     * 使切到邻章时它已经排好的页直接接上，而不是整批作废、再从第一个字符重排一次。
     *
     * 身份用于识别"同一章换了一份内容"（重新加载、源站更新）：此时旧任务排出的页已经作废，
     * 必须按旧 View `publishTextChapter`（替换章节前先 `cancelLayout()`）的做法重排。
     *
     * 注意分页是顺序累积的（要得到第 N 页必须从第 0 个字符排起），所以"从断点续排"省不下计算，
     * 不打断任务才是唯一有效的对齐方式。
     */
    private val readerChapterPaginationJobs =
        mutableMapOf<Int, ReaderChapterPaginationTask>()

    /** Identity of the chapter input used by pages already committed to the window. */
    private val paginatedChapterIdentities = mutableMapOf<Int, LegacyReaderChapterLayoutIdentity>()

    /** 一章的分页任务：结果只在 [identity] 与当前内容一致、且排版环境未变时才有意义。 */
    private class ReaderChapterPaginationTask(
        val identity: LegacyReaderChapterLayoutIdentity,
        val job: Job,
    )
    private var directReaderPages = emptyList<io.legado.app.feature.reader.core.model.ReaderPage>()

    /**
     * 页上下文缓存：跨页热路径（书签检查×3 + 进度上报 + 进度提交）每次跨页要取
     * 5 次 pageContext，每次 O(元素数) 遍历 + groupBy + anchorText 拼接，落在拖拽
     * 跨页帧上就是掉帧。按页 id 记忆，重排后失效（重排会重算位置与 endPosition）。
     */
    private val directReaderPageContexts = HashMap<ReaderPageId, ReaderPageContext>()

    private fun directReaderPageContext(index: Int): ReaderPageContext? {
        val page = directReaderPages.getOrNull(index) ?: return null
        val input = ReadBook.readerChapterInputFor(page.id.chapterIndex) ?: return null
        val owner = if (page.id.chapterIndex in directReaderStreamingChapters) {
            readerChapterPaginationJobs[page.id.chapterIndex]?.identity
        } else paginatedChapterIdentities[page.id.chapterIndex]
        if (owner != null && owner.sourceHash != input.sourceHash) return null
        return directReaderPageContexts.getOrPut(page.id) {
            ReaderPageNavigator.pageContext(directReaderPages, index, input.source.semanticContent) ?: return null
        }
    }
    private var directReaderChapterPageCounts = emptyMap<Int, Int>()

    /**
     * 正在逐页流出（部分页已进页表、整章批次还没提交）的章节，对照旧 `TextChapter.isCompleted`：
     * 这些章的尾部要接"加载中"页，且不允许越过还没成型的页翻页。
     */
    private val directReaderStreamingChapters = mutableSetOf<Int>()

    /** 每章已流出但还没提交的页；批次提交时整章替换。 */
    private val directReaderStreamedPages = mutableMapOf<Int, MutableList<ReaderPage>>()

    /** 重新排版自增：过期的流出回调据此丢弃（旧 View 靠取消排版任务做到同一件事）。 */
    private var directReaderStreamGeneration = 0L

    /** 归因用：本次进程内是否已流过第一页，用于只标记一次首页埋点。 */
    private var firstStreamedPageFormed = false

    /** 归因用：本次进程内是否已发生过首次发布，用于只标记一次发布埋点。 */
    private var firstStreamedPublishTraced = false

    /** 归因用：含阅读位置的页是否已成形，用于只标记一次目标页埋点。 */
    private var targetPageFormed = false
    private var directReaderPageIndex: Int? = null
    private val menuMutex = Mutex()
    @Volatile
    private var cachedActionMenuItems: List<ActionMenuItem>? = null

    init {
        readerSessionViewModel.submitBackground(_readerBackground.value)
        // 背景图解码要等首个实测阅读视口：用 display metrics 抢先解一次，通常会被
        // 一帧后的真实内容边界取消，白解码一遍
    }

    fun dismissTextActionMenu() {
        textMenuRequestVersion++
        _textMenuState.value = null
        viewModel.onIntent(ReadBookIntent.DismissQuickMarking)
    }
    private val popupAction by lazy { PopupAction(activity) }
    private var screenTimeOut: Long = 0
    private var appliedDarkTheme: Boolean? = null
    private var appliedReadTheme: ReadStyleResolver.ReadStyleMode? = null
    private val originalRequestedOrientation = activity.requestedOrientation
    private val originalScreenBrightness = activity.window.attributes.screenBrightness
    private val originalKeepScreenOn =
        (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
    // justInitData moved to ViewModel (set on InitData intent)

    val isAutoPage: Boolean get() = viewModel.uiState.value.isAutoPage

    private fun speak(text: String) {
        if (tts == null) {
            tts = TTS()
        }
        tts?.speak(text)
    }

    fun clearTts() {
        ReadBook.unregisterRender(this)
        readerChapterPaginationJobs.values.forEach { it.job.cancel() }
        readerChapterPaginationJobs.clear()
        readerImageLoads.values.forEach { it.cancel() }
        readerImageLoads.clear()
        readerImageCache.evictAll()
        tts?.clearTts()
        tts = null
        dismissTextActionMenu()
        popupAction.dismiss()
        networkChangedListener.unRegister()
        unregisterTimeBatteryReceiver()
        restoreActivityWindowState()
    }

    // Phase 5: Key handling / page turn
    var bottomDialogCount: Int = 0

    private val menuLayoutIsVisible: Boolean
        get() = bottomDialogCount > 0 ||
                viewModel.uiState.value.menuVisible ||
                viewModel.uiState.value.searchMenuVisible

    private val nextPageDebounce by lazy { Debounce { keyPage(PageDirection.NEXT) } }
    private val prevPageDebounce by lazy { Debounce { keyPage(PageDirection.PREV) } }

    private val upSeekBarThrottle = throttle(200) {
        viewModel.refreshSeekState()
    }

    fun onComposeRendererAttached() {
        ReaderPerfTrace.marker("surface.attached")
        ReadBook.registerRender(this)
        publishReaderPageWindow()
    }

    /**
     * Pagination and background preparation continue during navigation, but their observable
     * Compose state is committed only after the reader entrance transition is idle.
     */
    fun onReaderEntranceStateChanged(settled: Boolean) {
        readerEntranceSettled.value = settled
        readerSessionViewModel.onEntranceStateChanged(settled)
    }

    private fun publishReaderRenderState() {
        readerSessionViewModel.submit(ReaderRenderUiState(
            pageWindow = _readerPageWindow.value,
            paginationError = _readerPaginationError.value,
            background = _readerBackground.value,
        ))
    }

    private fun updateReaderPageWindow(value: ReaderPageWindow): ReaderPageWindow {
        val previous = _readerPageWindow.value.current
        val next = value.current
        if (previous?.id != next?.id || previous?.layoutRevision != next?.layoutRevision) {
            cancelReaderImageLoadsExcept(activeReaderImageKeys(value))
        }
        ensureReaderImageCacheCapacity(value)
        _readerPageWindow.value = value
        readerSessionViewModel.submitPageWindow(value)
        return value
    }

    private fun updateReaderPaginationError(value: String?) {
        _readerPaginationError.value = value
        publishReaderRenderState()
    }

    private fun updateReaderBackground(value: ReaderBackgroundState) {
        _readerBackground.value = value
        readerSessionViewModel.submitBackground(value)
    }

    fun onComposeRendererDetached() {
        themeRefresh.cancel()
        inlineImageRefreshJob?.cancel()
        readerBackgroundLoadJob?.cancel()
        readerBackgroundLoadGeneration++
        ReadBook.unregisterRender(this)
        readerChapterInputPublishJob?.cancel()
        readerChapterInputPublishJob = null
        cancelReaderImageLoadsExcept(emptySet())
        readerImageLoadJob.cancel()
        readerImageLoadJob = SupervisorJob()
        readerImageCache.evictAll()
    }

    fun showComposeTextActionMenu(
        selection: ReaderSelection,
        text: String,
        anchor: ReaderSelectionMenuAnchor,
    ) {
        val resolvedText = selection.selectedText(directReaderPages).ifEmpty { text }
        composeSelection = selection
        composeSelectedText = resolvedText
        val requestVersion = ++textMenuRequestVersion
        activity.lifecycleScope.launch {
            val items = getActionMenuItems().forSelection(selection.includesTitle)
            if (textMenuRequestVersion != requestVersion) return@launch
            _textMenuState.value = TextMenuState(
                selectedText = resolvedText,
                startX = anchor.startX.toInt(),
                startTopY = anchor.startTopY.toInt(),
                startBottomY = anchor.startBottomY.toInt(),
                endX = anchor.endX.toInt(),
                endBottomY = anchor.endBottomY.toInt(),
                items = items,
            )
        }
    }

    fun onComposeReaderElementClick(element: ReaderElement): Boolean = when (element) {
        is ReaderElement.Text -> when {
            element.markingId != null -> { onMarkingClick(element.markingId); true }
            element.link != null -> {
                handleComposeLinkClick(element.link)
                true
            }
            else -> false
        }
        is ReaderElement.RoleCast -> {
            // 多角色分配：点击胶囊打开分配弹层（确认/取消后重排当前章）
            viewModel.onIntent(
                ReadBookIntent.ShowSheet(ReadBookSheet.RoleCast(element.quoteOrdinal)),
            )
            true
        }

        is ReaderElement.BgmScene -> {
            viewModel.onIntent(ReadBookIntent.ShowSheet(ReadBookSheet.BgmScene(element.paragraphIndex)))
            true
        }
        is ReaderElement.Image -> handleComposeImageClick(element)
        is ReaderElement.Review -> { activity.toastOnUi("Button Pressed!"); true }
        is ReaderElement.Action -> { activity.toastOnUi("Button Pressed!"); true }
        is ReaderElement.Spacer -> false
        is ReaderElement.ParagraphMarker -> false
        is ReaderElement.Rule -> false
    }

    private fun handleComposeLinkClick(rawLink: String): Boolean {
        val book = ReadBook.book ?: return false
        val link = LocalBookSemanticHtml.resolveReaderLink(rawLink, book.isLocal,
            ReadBook.readerChapterInputWindow.current?.chapter?.url.orEmpty()) ?: return false
        if (LocalBookSemanticHtml.isExternalLink(link)) {
            viewModel.onIntent(
                ReadBookIntent.ShowDialog(ReadBookDialog.ConfirmOpenExternalUrl(link))
            )
        } else {
            viewModel.openInternalBookLink(link)
        }
        return true
    }

    fun onComposeReaderElementLongPress(element: ReaderElement, x: Float, y: Float): Boolean {
        if (element !is ReaderElement.Image) return false
        onImageLongPress(x, y, element.source)
        return true
    }

    fun showComposeActionMenu() {
        val state = viewModel.uiState.value
        when {
            ReadBook.isCurrentBookReadAloud -> viewModel.onIntent(ReadBookIntent.ReadAloudAction)
            isAutoPage -> viewModel.onIntent(ReadBookIntent.OpenReadMenuRoute(ReadBookMenuRoute.AutoRead))
            state.isShowingSearchResult -> viewModel.onIntent(ReadBookIntent.ShowSearchMenu)
            else -> viewModel.onIntent(ReadBookIntent.ShowMenu)
        }
    }

    fun onComposeTapAction(action: ReaderTapAction) {
        when (action) {
            ReaderTapAction.NONE,
            ReaderTapAction.MENU,
            ReaderTapAction.NEXT_PAGE,
            ReaderTapAction.PREVIOUS_PAGE -> Unit
            ReaderTapAction.NEXT_CHAPTER -> viewModel.onIntent(ReadBookIntent.NextChapter)
            ReaderTapAction.PREVIOUS_CHAPTER -> viewModel.onIntent(ReadBookIntent.PrevChapter)
            ReaderTapAction.READ_ALOUD_PREVIOUS_PARAGRAPH ->
                viewModel.onIntent(ReadBookIntent.ReadAloudPrevParagraph)
            ReaderTapAction.READ_ALOUD_NEXT_PARAGRAPH ->
                viewModel.onIntent(ReadBookIntent.ReadAloudNextParagraph)
            ReaderTapAction.ADD_BOOKMARK -> viewModel.onIntent(ReadBookIntent.AddBookmark)
            ReaderTapAction.OPEN_CONTENT_EDIT -> viewModel.onIntent(ReadBookIntent.OpenContentEdit)
            ReaderTapAction.TOGGLE_REPLACE -> viewModel.onIntent(ReadBookIntent.MenuEnableReplace)
            ReaderTapAction.OPEN_CHAPTER_LIST -> viewModel.onIntent(ReadBookIntent.OpenChapterList)
            ReaderTapAction.OPEN_SEARCH -> viewModel.onIntent(ReadBookIntent.OpenSearch(null))
            ReaderTapAction.SYNC_PROGRESS -> ReadBook.syncProgress(
                newProgressAction = { progress ->
                    activity.runOnUiThread {
                        viewModel.onIntent(ReadBookIntent.SureNewProgress(progress))
                    }
                },
                uploadSuccessAction = {
                    activity.longToastOnUi(activity.getString(R.string.upload_book_success))
                },
                syncSuccessAction = {
                    activity.longToastOnUi(activity.getString(R.string.sync_book_progress_success))
                },
            )
            ReaderTapAction.TOGGLE_READ_ALOUD_PAUSE -> if (BaseReadAloudService.isPlay()) {
                ReadAloud.pause(activity)
            } else {
                ReadAloud.resume(activity)
            }
        }
    }

    private fun handleComposeImageClick(image: ReaderElement.Image): Boolean {
        val now = System.currentTimeMillis()
        val debounce = now - composeImageClickAt < 300L
        composeImageClickAt = now
        composeImageDoubleClick = if (debounce) !composeImageDoubleClick else false
        val action = image.action?.takeIf(String::isNotBlank)
        return when (readSettingsGateway.currentSettings.clickImgWay) {
            // 气泡没有磁盘文件，放进大图预览只会是一张错误占位图：有动作就执行动作，否则吞掉点击
            "1" -> if (ParagraphBubbleRenderer.isBubbleSrc(image.source)) {
                action?.let { clickImg(it, image.source) }
                true
            } else {
                viewModel.onIntent(ReadBookIntent.ShowSheet(ReadBookSheet.Photo(image.source)))
                true
            }
            "2" -> when {
                ReadBook.book?.isOnLineTxt != true -> image.link?.let(::handleComposeLinkClick) == true
                debounce -> false
                else -> action?.let { clickImg(it, image.source); true } ?: oldClickImg(image.source)
            }
            "3" -> false
            "4" -> if (composeImageDoubleClick) {
                action?.let { clickImg(it, image.source); true } ?: false
            } else true
            else -> when {
                action == null -> image.link?.let(::handleComposeLinkClick) == true
                debounce -> false
                else -> { clickImg(action, image.source); true }
            }
        }
    }

    fun onComposeReaderViewportChanged(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        contentPadding: ReaderPadding,
    ) {
        ReaderPerfTrace.marker("viewport.received")
        val viewport = ReaderViewport(
            widthPx = widthPx,
            heightPx = heightPx,
            density = density,
            contentPadding = contentPadding,
        )
        val viewportChanged = layoutController.viewport.value != viewport
        layoutController.updateViewport(
            viewport
        )
        var viewportPaginationStyle: ReaderAndroidPaginationStyle? = null
        if (viewportChanged) {
            // Width, height, density, or content insets participate in every page's geometry.
            // 它们都在 layout key 的排版环境部分里，环境变化会在分页调度处作废全部章任务。
            updateComposeReaderBackground(widthPx, heightPx)
            val style = LegacyReaderPaginationStyleFactory.create()
            viewportPaginationStyle = style
            ReadBook.publishReaderPaginationEnvironment(
                widthPx = widthPx,
                heightPx = heightPx,
                style = style,
                contentPaddingLeftPx = contentPadding.left,
                contentPaddingTopPx = contentPadding.top,
                contentPaddingRightPx = contentPadding.right,
                contentPaddingBottomPx = contentPadding.bottom,
            )
            ReadBook.requestWholeBookPageEstimate()
        }
        publishReaderPageWindow(
            paginationStyle = viewportPaginationStyle,
            paginationEnvironmentPublished = viewportChanged,
        )
        ReaderPerfTrace.marker("viewport.published")
    }

    /** 开书初始化前隔离上一会话；初始化后当前会话可以因换源而改变 URL。 */
    private fun isReaderSessionStale(): Boolean = isReaderOpeningSessionStale(
        routeBookUrl = routeBookUrl,
        currentBookUrl = ReadBook.book?.bookUrl,
        isRouteInitialized = routeInitialized,
    )

    private fun publishReaderPageWindow(
        paginationStyle: ReaderAndroidPaginationStyle? = null,
        paginationEnvironmentPublished: Boolean = false,
    ) {
        val viewport = layoutController.viewport.value ?: return
        val width = viewport.widthPx
        val height = viewport.heightPx
        if (width <= 0 || height <= 0) return
        // 开书路由的首帧早于会话切换：`ReadBook` 里可能还是上一本书的章节，照它分页会把
        // 别人的正文画进这本书的面板。装载完成后由正常发布接替这张占位窗。
        if (isReaderSessionStale()) {
            publishLoadingReaderWindow()
            return
        }
        publishDirectReaderPageWindow(
            width = width,
            height = height,
            paginationStyle = paginationStyle,
            paginationEnvironmentPublished = paginationEnvironmentPublished,
        )
        val currentInputIsReady = ReadBook.readerChapterInputWindow.current
            ?.chapter
            ?.index == ReadBook.durChapterIndex
        // The legacy View keeps its completed page visible while an already loaded adjacent
        // chapter is laying out. The Canvas paginator creates a chapter's page list as one
        // background batch, so clearing the window here turned that local/cached hand-off into
        // a misleading “loading” screen — which is why the window is only reset when the target
        // chapter's own content has not arrived. Even then it must not end up empty: the View
        // reader's `TextPageFactory.curPage` always yields a fallback page
        // (`currentChapter.getPage(pageIndex) ?: TextPage(title = it.title).format()`), so rapid
        // chapter turns should show a loading page rather than a blank surface.
        // 判据还要认“文案变了”和“msg 优先”：占位页只按章节号判重时，ReadBook.msg 里的
        // 失败原因（打开本地书籍出错 / LoadTocError）刷不出来；而旧 View 的 msg 是最高优先
        // 级（见 ReaderPartialPagePolicy.shouldPublishLoadingPlaceholder），正文已排好时
        // 也会整页换成消息页，“目录更新中”“换源中”因此不会被正文盖住。
        val visiblePage = _readerPageWindow.value.current
        if (ReaderPartialPagePolicy.shouldPublishLoadingPlaceholder(
                targetChapterIndex = ReadBook.durChapterIndex,
                currentInputReady = currentInputIsReady,
                visibleChapterIndex = visiblePage?.id?.chapterIndex,
                visibleIsPlaceholder = visiblePage?.isPlaceholder == true,
                visibleText = visiblePage?.text,
                messageText = ReadBook.msg,
                placeholderText = activity.getString(R.string.data_loading),
            )
        ) {
            publishLoadingReaderWindow()
        }
    }

    private fun rebuildDirectReaderPages() {
        readerChapterPaginationJobs.values.forEach { it.job.cancel() }
        readerChapterPaginationJobs.clear()
        directReaderLayoutKey = null
        directReaderPaginationEnvironmentKey = null
        directReaderStreamGeneration += 1
        clearStreamedReaderChapters()
        // Clearing only the key leaves complete pages in the window. The next publish then
        // sees hasShapedPages and skips pagination, so every config change appears on re-entry.
        directReaderPages = emptyList()
        directReaderPageIndex = null
        directReaderChapterPageCounts = emptyMap()
        directReaderPageContexts.clear()
        paginatedChapterIdentities.clear()
        ReadBook.clearReaderPagination()
        updateReaderPaginationError(null)
        publishReaderPageWindow()
    }

    fun retryComposeReaderPagination() {
        rebuildDirectReaderPages()
    }

    /**
     * `ReadBook.msg`（加载中/出错）进出时由阅读页重发窗口：旧 View 的消息页是取页器返回的
     * 普通页，消息一变就重新取页（`TextPageFactory.curPage/nextPage/...` 均优先返回消息页）。
     */
    fun onReaderMessageChanged() {
        publishReaderPageWindow()
    }

    private fun directReaderWindow(index: Int): ReaderPageWindow {
        // 旧 View 的取页器在 `pageSource.msg != null` 时把 cur/prev/next/nextPlus 全换成消息页
        // （`TextPageFactory.kt:93-131`）：正文让位，页眉页脚照旧。这里同样整窗替换，消息因此
        // 走普通页面路径（chrome 保留），而不是另起一层浮层。
        ReadBook.msg?.let { message ->
            // 四个槽位同文案的不同实例，对照旧 View 每次取页都新建 `TextPage(text = msg)`。
            val messagePages = List(4) { readerMessagePage(message) }
            if (messagePages.all { it != null }) {
                return ReaderPageWindow(
                    previous = messagePages[0],
                    current = messagePages[1],
                    next = messagePages[2],
                    nextPlus = messagePages[3],
                )
            }
        }
        val window = ReaderPageNavigator.window(directReaderPages, index)
        // 当前章是否还在逐页流出：决定尾部要不要接"加载中"页。
        val currentChapterIndex = window.current?.id?.chapterIndex
        val streamingChapter = currentChapterIndex
            ?.takeIf { it in directReaderStreamingChapters }

        fun preview(page: ReaderPage?): ReaderPage? = page?.takeIf {
            currentChapterIndex == null || ReaderPartialPagePolicy.canPreviewPage(
                currentChapterIndex = currentChapterIndex,
                candidateChapterIndex = it.id.chapterIndex,
                currentChapterStreaming = streamingChapter != null,
            )
        }

        val previousPage = preview(window.previous)
        val nextPage = preview(window.next)
        val nextPlusPage = preview(window.nextPlus)?.takeUnless { following ->
            nextPage != null && nextPage.id.chapterIndex != following.id.chapterIndex &&
                    nextPage.id.chapterIndex in directReaderStreamingChapters
        }
        val selection = searchSelection
        val aloudPosition = readAloudPosition
        val aloudParagraphIndex = aloudPosition?.let { (chapterIndex, chapterPosition) ->
            ReaderPageNavigator.bodyParagraphAt(directReaderPages, chapterIndex, chapterPosition)
        }
        fun highlight(page: io.legado.app.feature.reader.core.model.ReaderPage?, pageIndex: Int) = page?.let { source ->
            val chapterPageCount = directReaderChapterPageCounts[source.id.chapterIndex] ?: 0
            val contentPadding = layoutController.viewport.value?.contentPadding ?: ReaderPadding()
            val decorated = source.copy(
                decoration = LegacyReaderPageDecorationFactory.create(
                    page = source,
                    chapterPageCount = chapterPageCount,
                    time = viewModel.pageTime,
                    batteryPercent = viewModel.pageBatteryPercent,
                    hasBookmark = hasBookmarkOnComposePage(pageIndex),
                    contentPaddingLeftPx = contentPadding.left,
                    contentPaddingTopPx = contentPadding.top,
                    contentPaddingRightPx = contentPadding.right,
                    contentPaddingBottomPx = contentPadding.bottom,
                ),
                revision = source.revision xor viewModel.pageTime.hashCode().toLong()
                    xor viewModel.pageBatteryPercent.toLong(),
            )
            val pageHasSearchSelection = selection?.chapterIndex == source.id.chapterIndex
            val pageHasAloudParagraph = aloudPosition?.chapterIndex == source.id.chapterIndex &&
                aloudParagraphIndex != null
            decorated.copy(
                // Search/read-aloud state must not clone every glyph in the visible window:
                // scroll draw data is keyed by the immutable layout element list.  The Canvas
                // resolves these compact dynamic ranges while drawing.
                searchStart = selection?.anchor?.takeIf { pageHasSearchSelection },
                searchEndInclusive = selection?.focus?.takeIf { pageHasSearchSelection },
                searchIsTitle = selection?.anchorIsTitle == true,
                readAloudParagraphIndex = aloudParagraphIndex.takeIf { pageHasAloudParagraph },
                revision = decorated.revision xor (selection?.hashCode()?.toLong() ?: 0L) xor
                        (aloudPosition?.hashCode()?.toLong() ?: 0L),
            )
        }
        val nextPlus = if (streamingChapter != null && nextPlusPage == null) {
            // 本章还有没成型的页：第三槽按旧 `TextPageFactory.nextPlusPage` 的 `!isCompleted`
            // 分支给"加载中"页，而不是"继续滑动以加载下一章…"（那是下一章内容之后才出现的提示）。
            tailLoadingPage(streamingChapter, if (nextPage == null) 1 else 0)
        } else {
            highlight(nextPlusPage, index + 2)
                ?: if (ReadBook.isScroll &&
                    ReaderPageNavigator.needsSwipeTipNextPlus(window, hasNextComposeChapter())
                ) {
                    // 第三槽只在滚动模式被绘制；邻章还没有第二页时用"继续滑动以加载下一章…"
                    // 兜底，避免章末连续滑动先经过一段没有页面的空档（对照旧 View
                    // `TextPageFactory.nextPlusPage`）。
                    window.next?.let {
                        swipeTipReaderPage(ReaderPageId(it.id.chapterIndex, it.id.pageIndex + 1))
                    }
                } else {
                    null
                }
        }
        return ReaderPageWindow(
            previous = highlight(previousPage, index - 1)
                ?: if (streamingChapter != null && window.previous != null) {
                    centeredReaderMessagePage(
                        ReaderPageId(streamingChapter, -1),
                        activity.getString(R.string.data_loading),
                        readerChapterTitle(streamingChapter),
                    )
                } else null,
            current = highlight(window.current, index),
            // 本章还没排完时，最后一个成型页之后按旧 `nextPage` 给"加载中"页。
            next = highlight(nextPage, index + 1)
                ?: streamingChapter?.let { tailLoadingPage(it) },
            nextPlus = nextPlus,
        )
    }

    /**
     * 部分排版章节的尾部承接页，对照旧 `TextPageFactory.nextPage/nextPlusPage` 在
     * `currentChapter.isCompleted == false` 时返回的 `R.string.data_loading` 页。
     */
    private fun tailLoadingPage(chapterIndex: Int, offset: Int = 0): ReaderPage? =
        centeredReaderMessagePage(
            id = ReaderPageId(
                chapterIndex,
                (directReaderStreamedPages[chapterIndex]?.size ?: 0) + offset
            ),
        text = activity.getString(R.string.data_loading),
        chapterTitle = readerChapterTitle(chapterIndex),
    )

    fun hasBookmarkOnComposePage(): Boolean = directReaderPageIndex?.let(::hasBookmarkOnComposePage) ?: false

    private fun hasBookmarkOnComposePage(index: Int): Boolean {
        val book = ReadBook.book ?: return false
        // 占位/提示页不是正文页：旧 View 在 `TextPage.isMsgPage` 上同样直接返回 false，
        // 否则章首书签会让"加载数据中…"页也亮起角标。
        if (directReaderPages.getOrNull(index)?.isPlaceholder == true) return false
        val page = directReaderPageContext(index) ?: return false
        return io.legado.app.model.ReaderBookmarkState.hasBookmarkInRange(
            bookName = book.name,
            bookAuthor = book.author,
            chapterIndex = page.chapterIndex,
            startPos = page.startPosition,
            endPos = page.endPosition,
        )
    }

    /** 同步平移页窗口并发布；返回发布的窗口，供滚动渲染层当帧折算使用。 */
    private fun publishDirectReaderWindow(index: Int): ReaderPageWindow? {
        if (directReaderPages.isEmpty()) return null
        val boundedIndex = ensureBoundaryPlaceholderPages(index.coerceIn(directReaderPages.indices))
        directReaderPageIndex = boundedIndex
        viewModel.updateComposeReaderPage(
            position = ReaderPageNavigator.chapterPosition(directReaderPages, boundedIndex),
            pageContext = directReaderPageContext(boundedIndex),
        )
        return updateReaderPageWindow(directReaderWindow(boundedIndex))
    }

    /**
     * 主线程：登记某章开始逐页流出。已经有一整章页的章节（重排 / 换样式）保持旧行为——
     * 旧的完整页一直显示到批次提交，避免章页数先塌成"一页 + 加载中"再涨回来。
     */
    private fun beginStreamedReaderChapter(chapterIndex: Int, generation: Long) {
        if (generation != directReaderStreamGeneration) return
        if (directReaderPages.any { it.id.chapterIndex == chapterIndex && !it.isPlaceholder }) return
        directReaderStreamingChapters += chapterIndex
    }

    /** 主线程：接收一页刚成型的页，对照旧 `ReadBook.collectLayoutPages` 的按页消费。 */
    private fun onReaderPageStreamed(
        generation: Long,
        paginationJob: Job,
        chapterIndex: Int,
        page: ReaderPage,
        traceFirstPage: Boolean = false,
    ) {
        activity.lifecycleScope.launch(Main) {
            if (traceFirstPage) ReaderPerfTrace.marker("stream.first-page-main")
            if (generation != directReaderStreamGeneration) return@launch
            if (readerChapterPaginationJobs[chapterIndex]?.job !== paginationJob) return@launch
            if (chapterIndex !in directReaderStreamingChapters) return@launch
            val streamed = directReaderStreamedPages.getOrPut(chapterIndex) { mutableListOf() }
            if (streamed.any { it.id == page.id }) return@launch
            streamed += page
            // Both lists are sorted by (chapterIndex, pageIndex); linear merge
            // produces the same order as filterNot().plus().sortedWith() with one
            // allocation and no sort.
            replaceDirectReaderPages(mergeStreamedReaderPages(directReaderPages, streamed, chapterIndex))
            if (shouldPublishStreamedReaderPage(chapterIndex, page)) {
                // 归因用：标记第一次真正发生的发布（不一定是本章第一页——发布规则要求
                // "含 durChapterPos 的页成型"，见 shouldPublishStreamedReaderPage）。
                val firstPublish = !firstStreamedPublishTraced
                if (firstPublish) {
                    firstStreamedPublishTraced = true
                    ReaderPerfTrace.marker("stream.first-publish.begin")
                }
                publishStreamedReaderWindow(chapterIndex)
                if (firstPublish) ReaderPerfTrace.marker("stream.first-publish.end")
            }
        }
    }

    /**
     * 主线程：按会话目标章重发窗口。目标页就绪后替换保留的旧章页面；邻章提前流出
     * 只能刷新已经定位的窗口，不能在当前页尚未就绪时充当首屏。
     */
    private fun publishStreamedReaderWindow(chapterIndex: Int) {
        val currentIndex = directReaderPageIndex
        val index = if (chapterIndex == ReadBook.durChapterIndex) {
            ReaderPageNavigator.locateReadyPage(
                directReaderPages,
                chapterIndex,
                ReadBook.durChapterPos,
                chapterStreaming = chapterIndex in directReaderStreamingChapters,
            ) ?: return
        } else currentIndex ?: return
        publishDirectReaderWindow(index)
    }

    /**
     * 旧 View 的重绘时机（`ReadBook.loadContent` 的三条 `upContent(offset)`）：当前章按
     * "含 `durChapterPos` 的页成型 + 滚动模式 3 页余量"，下一章只到前两页，上一章不早推。
     */
    /** 该页是否覆盖当前阅读位置（`durChapterPos`）。 */
    private fun pageCoversReadingPosition(chapterIndex: Int, page: ReaderPage): Boolean {
        if (ReadBook.durChapterIndex != chapterIndex) return false
        return ReaderPageNavigator.containsChapterPosition(page, ReadBook.durChapterPos)
    }

    private fun shouldPublishStreamedReaderPage(chapterIndex: Int, page: ReaderPage): Boolean {
        val currentIndex = directReaderPageIndex
        val current = currentIndex?.let { directReaderPages.getOrNull(it) }
        val currentPageIndex = if (current != null && current.id.chapterIndex == chapterIndex) {
            ReaderPageNavigator.chapterPosition(directReaderPages, currentIndex)?.pageIndex ?: 0
        } else {
            // 页表里还没有本章的当前页（刚开书/刚跳章）：目标页下标未知，靠
            // "含 durChapterPos 的页成型"这条兜住，避免先闪首页再跳到目标页。
            0
        }
        return ReaderPartialPagePolicy.shouldPublishPage(
            chapterOffset = chapterIndex - (current?.id?.chapterIndex ?: ReadBook.durChapterIndex),
            pageIndex = page.id.pageIndex,
            currentPageIndex = currentPageIndex,
            containsReadingPosition = pageCoversReadingPosition(chapterIndex, page),
            continuousScroll = ReadBook.isScroll,
        )
    }

    /**
     * 作废逐页流出状态：丢掉还没提交的部分页与"仍在排版"标记。已经整章提交的页保留——
     * 重排期间靠它们避免闪"加载中"。
     */
    private fun clearStreamedReaderChapters(keep: (Int) -> Boolean = { false }) {
        val dropping = directReaderStreamedPages.filterKeys { !keep(it) }
        if (dropping.isNotEmpty()) {
            val partialIds = dropping.values.flatten().mapTo(mutableSetOf()) { it.id }
            replaceDirectReaderPages(directReaderPages.filterNot { it.id in partialIds })
        }
        directReaderStreamedPages.keys.removeAll { !keep(it) }
        directReaderStreamingChapters.removeAll { !keep(it) }
    }

    /**
     * 邻章未分页时预置"加载中"占位页（对照 shutiao 的占位页滚动继续语义）：
     * 预置后手势层的 window.next/previous 不再为空，拖拽、点按、滚动都能自然
     * 越过章节边界，装载完成后分页批次以同 id 真实页替换。返回当前页在插入后
     * 的列表中的新下标（前侧插入会使既有下标整体后移）。
     */
    private fun ensureBoundaryPlaceholderPages(index: Int): Int {
        val pages = directReaderPages
        val page = pages.getOrNull(index) ?: return index
        val missingChapters = ReaderPageNavigator.missingAdjacentChapters(
            pages,
            index,
            chapterCount = ReadBook.simulatedChapterSize,
        )
        if (missingChapters.isEmpty()) return index
        val updated = pages.toMutableList()
        var added = 0
        missingChapters.forEach { chapterIndex ->
            placeholderReaderPage(chapterIndex)?.let {
                updated.add(it)
                added++
            }
        }
        if (added == 0) return index
        updated.sortWith(compareBy({ it.id.chapterIndex }, { it.id.pageIndex }))
        directReaderPages = updated
        return updated.indexOfFirst { it === page }.coerceAtLeast(0)
    }

    private fun commitManualReaderPage(index: Int) {
        val page = directReaderPages.getOrNull(index) ?: return
        // 提交页边界偏移而非首段 chapterPosition：段落跨页时首段起点落在上一页，
        // 会把持久化进度、朗读定位与 locate 全部拖回上一页末段。pageStart 与
        // 分页快照的 pageStarts 同源（对照 moveToNextPage 的 nextPageStart 语义）。
        val chapterPosition = ReaderPageNavigator.pageStart(page)
        // 热路径安静更新：不发布快照（否则每次跨页触发一次全量 UiState 重建落在动画帧上）。
        ReadBook.updateReadingPosition(chapterPosition, publish = false)
        // 旧 View 每次翻页的其余副作用（阅读时长 / 预下载 / 进度落库）必须在，否则崩溃回到
        // 上次切章位置、静读时长不计、邻章预取推迟。
        ReadBook.onComposeManualPageCommitted()
        if (BaseReadAloudService.isRun && ReadBook.onComposeManualPageTurn()) {
            readAloudPosition = ReaderVisibleTextPosition(page.id.chapterIndex, chapterPosition)
        }
    }

    fun seekComposeChapterPage(chapterPageIndex: Int): Boolean {
        val chapterIndex = _readerPageWindow.value.current?.id?.chapterIndex
            ?: ReadBook.durChapterIndex
        val globalIndex = ReaderPageNavigator.locateChapterPage(
            pages = directReaderPages,
            chapterIndex = chapterIndex,
            chapterPageIndex = chapterPageIndex,
        ) ?: return false
        commitManualReaderPage(globalIndex)
        publishDirectReaderWindow(globalIndex)
        pageChanged = true
        viewModel.startBackupJob()
        return true
    }

    override fun readerChapterInputChanged() {
        ReaderPerfTrace.marker("input.changed")
        // 全文搜索定位必须在章节输入发布的这一刻消费：openChapter 的 success 回调会清掉
        // pendingSearchNavigation，而下面的页面测量是 80ms 合并的，等到那时再读就只剩 null，
        // 表现为"跳到目标章首、不高亮搜索词"。
        // 排版任务跑在 IO 上，而定位要碰页面窗口/选区流，所以切回主线程（Main.immediate 在
        // 主线程调用时同步执行，行为与同章命中的 effect 分支一致）。
        activity.lifecycleScope.launch {
            pendingSearchNavigation?.let { navigation ->
                ReadBook.readerChapterInputWindow.current
                    ?.takeIf { it.chapter.index == navigation.result.chapterIndex }
                    ?.let { resolveSearchNavigation(navigation, it) }
            }
        }
        // Current/previous/next chapter inputs are published independently during opening.
        // Coalesce that short burst so an arriving adjacent chapter does not repeatedly cancel
        // the expensive current-chapter measurement before its first page can be committed.
        readerChapterInputPublishJob?.cancel()
        readerChapterInputPublishJob = activity.lifecycleScope.launch {
            delay(80)
            ReaderPerfTrace.marker("input.coalesced")
            publishReaderPageWindow()
        }
    }

    private fun resolveSearchNavigation(
        navigation: ReadBookEffect.NavigateToSearchResult,
        input: ReaderChapterInput,
    ) {
        val result = navigation.result
        val query = result.query.ifBlank { viewModel.uiState.value.searchContentQuery }
        // Full-text search uses the exact document “display title + newline + body” when the
        // title is enabled. Resolve in that document, then map to title/body Canvas coordinates.
        val searchTitle = input.displayTitle.takeIf {
            ReadBookConfig.titleMode != 2 || input.chapter.isVolume || input.content.textList.isEmpty()
        }
        val match = ReaderSearchMatcher.find(
            content = input.source.semanticContent,
            query = query,
            request = ReaderSearchRequest(
                directIndex = result.queryIndexInChapter,
                directLength = result.matchLength,
                occurrence = result.resultCountWithinChapter,
                isRegex = result.isRegex,
            ),
            title = searchTitle,
        ) ?: run {
            pendingSearchNavigation = null
            return
        }
        pendingSearchNavigation = null
        val selection = ReaderSelection(
            chapterIndex = result.chapterIndex,
            anchor = match.start,
            focus = match.start + match.length - 1,
            anchorIsTitle = match.isTitle,
        )
        searchSelection = selection
        val bodyPosition = if (match.isTitle) 0 else match.start
        ReadBook.updateReadingPosition(bodyPosition)
        directReaderPages.takeIf { pages ->
            pages.any { it.id.chapterIndex == result.chapterIndex }
        }?.let { pages ->
            publishDirectReaderWindow(
                ReaderPageNavigator.locate(pages, result.chapterIndex, bodyPosition)
            )
        }
        // 旧 View 的全文搜索命中是一次**真选区**（`isSelectingSearchResult` + selectStart/End +
        // `isTextSelected = true`）：有手柄、可拖动、弹出选区菜单。窗口发布之后再推给画布，
        // 让它能按新窗口算锚点。
        _composeSelections.tryEmit(selection)
    }

    private fun publishDirectReaderPageWindow(
        width: Int,
        height: Int,
        paginationStyle: ReaderAndroidPaginationStyle? = null,
        paginationEnvironmentPublished: Boolean = false,
    ): Boolean {
        val contentPadding = layoutController.viewport.value?.contentPadding ?: ReaderPadding()
        val inputWindow = ReadBook.readerChapterInputWindow
        val chapter = inputWindow.current ?: run {
            // 内容未装载（进入书籍/目录跳转装载中）：发布"加载中"占位页窗口，让
            // 阅读画布保持组合、点击分区与菜单照常可用，装载完成后由分页批次
            // 整窗替换（对照 shutiao 的加载占位页正文渲染）。
            publishLoadingReaderWindow()
            return false
        }
        val chapters = listOf(
            inputWindow.previous,
            chapter,
            inputWindow.next,
            inputWindow.nextPlus?.takeIf { it.chapter.index in ReadBook.readerChapterWindowRange },
        ).filterNotNull()
            .distinctBy { it.chapter.index }
            .sortedBy { it.chapter.index }
        val resolvedPaginationStyle = paginationStyle ?: LegacyReaderPaginationStyleFactory.create()
        if (!paginationEnvironmentPublished) {
            ReadBook.publishReaderPaginationEnvironment(
                widthPx = width,
                heightPx = height,
                style = resolvedPaginationStyle,
                contentPaddingLeftPx = contentPadding.left,
                contentPaddingTopPx = contentPadding.top,
                contentPaddingRightPx = contentPadding.right,
                contentPaddingBottomPx = contentPadding.bottom,
            )
        }
        // 首屏只依赖当前章；相邻章异步到达不应重启当前章测量。环境身份则单独保存：
        // 普通换章可复用相邻页，主题/高亮规则/排版参数变化必须废弃整窗旧页。
        val chapterLayoutIdentity = chapter.layoutIdentity()
        // Reloading replacement rules can change the chapter input without changing its style.
        // The old complete pages must not satisfy ensureReaderChapterPagination in that case.
        chapters.forEach { candidate ->
            val index = candidate.chapter.index
            val previous = paginatedChapterIdentities[index]
            if (previous != null && previous != candidate.layoutIdentity()) {
                replaceDirectReaderPages(directReaderPages.filterNot { it.id.chapterIndex == index })
                directReaderPageContexts.clear()
                paginatedChapterIdentities.remove(index)
                readerChapterPaginationJobs.remove(index)?.job?.cancel()
                clearStreamedReaderChapter(index)
            }
        }
        val paginationEnvironmentKey = buildString {
            append('|').append(width).append('x').append(height)
            append('|').append(resolvedPaginationStyle.density)
            append('|').append(contentPadding.left).append(',').append(contentPadding.top)
            append(',').append(contentPadding.right).append(',').append(contentPadding.bottom)
            append('|').append(resolvedPaginationStyle.columnCount(width, height))
            append('|').append(resolvedPaginationStyle.isScroll)
            append('|').append(resolvedPaginationStyle.excludeActionImages)
            append('|').append(resolvedPaginationStyle.textBottomJustify)
            append('|').append(resolvedPaginationStyle.pageUnderline)
            append('|').append(resolvedPaginationStyle.emphasisUnderlineStyle)
            append('|').append(resolvedPaginationStyle.bodyPaint.textSize)
            append('|').append(resolvedPaginationStyle.titlePaint.textSize)
            append('|').append(resolvedPaginationStyle.bodyStyle)
            append('|').append(resolvedPaginationStyle.titleStyle)
            append('|').append(resolvedPaginationStyle.bodyPaint.letterSpacing)
            append('|').append(ReadBookConfig.textFont)
            append('|').append(ReadBookConfig.titleFont)
            append('|').append(ReadBookConfig.paragraphIndent)
            append('|').append(ReadBookConfig.textFullJustify)
            append('|').append(ReadBookConfig.titleMode)
            append('|').append(ReadBook.book?.getImageStyle())
            append('|').append(resolvedPaginationStyle.paddingLeftPx).append(',').append(resolvedPaginationStyle.paddingTopPx)
            append(',').append(resolvedPaginationStyle.paddingRightPx).append(',').append(resolvedPaginationStyle.paddingBottomPx)
            append('|').append(LegacyReaderPageDecorationFactory.headerExtentPx())
            append(',').append(LegacyReaderPageDecorationFactory.footerExtentPx())
            append('|').append(resolvedPaginationStyle.lineSpacingExtra)
            append('|').append(resolvedPaginationStyle.titleLineSpacingExtra)
            append('|').append(resolvedPaginationStyle.titleLineSpacingSub)
            append('|').append(resolvedPaginationStyle.titleSegmentation)
            append('|').append(resolvedPaginationStyle.titleTopSpacingPx)
            append('|').append(resolvedPaginationStyle.titleBottomSpacingPx)
            append('|').append(resolvedPaginationStyle.paragraphSpacing)
            append('|').append(ReadBookConfig.durConfig.highlightRules.hashCode())
            // 高亮规则的深浅两套颜色也是排版输入：日夜切换后正文色可能一个字都没变
            // （用户把两套文字色调成一样），只差这一位才能让旧页作废、按新那套颜色重排。
            append('|').append(highlightColorMode())
        }
        val key = "$chapterLayoutIdentity,$paginationEnvironmentKey"
        if (directReaderLayoutKey == key && directReaderPages.isNotEmpty()) {
            // upContent 语义是"按 durChapterPos 重新定位"（对照旧 View upContent 重绘）：
            // 朗读跨页走 moveToNextPage → upContent，只有重定位页面才会前进；缓存下标
            // 会让这类发布变成空操作，页面跟随朗读随之失效。
            // locate 在"当前章还没有页"时会折叠成 0（全书首页的合法下标），直接发布会把
            // 阅读位置跳回书首；此时不发布窗口，交给相邻章预排与后续批次补页
            // （排版失败时 updateReaderPaginationError 会给出重试入口）。
            ReaderPageNavigator
                .locateReadyPage(
                    directReaderPages, chapter.chapter.index, ReadBook.durChapterPos,
                    chapterStreaming = chapter.chapter.index in directReaderStreamingChapters,
                )
                ?.let { index ->
                    directReaderPageIndex = index
                    publishDirectReaderWindow(index)
                }
            // clearTextChapter（如朗读定位触发的同章 upContent）可能只清快照而 layout
            // key 未变：快速路径同样要按现存页表补发窗口快照，否则朗读等待的快照永远缺失。
            if (ReadBook.readerPagination(chapter.chapter.index) == null) {
                publishWindowReaderPaginationSnapshots(ReadBook.readerPaginationGeneration)
            }
            scheduleAdjacentReaderChapterPagination(
                chapters, chapter, width, height, contentPadding, resolvedPaginationStyle
            )
            return true
        }
        // 邻章可能已经带着一整套页从上一个窗口过来：立刻发布它，不等本次三章批次成形。
        // 旧 View 在命中的普通换章上保持暖页可见，而不是闪一次加载面；后续批次若发现
        // 章节身份变了，仍会替换这一窗。
        directReaderPages
            .takeIf { pages -> pages.any { it.id.chapterIndex == chapter.chapter.index && !it.isPlaceholder } }
            ?.let { pages ->
                ReaderPageNavigator.locateReadyPage(
                    pages,
                    chapter.chapter.index,
                    ReadBook.durChapterPos,
                    chapterStreaming = chapter.chapter.index in directReaderStreamingChapters,
                )?.let(::publishDirectReaderWindow)
            }
        if (directReaderLayoutKey != key) {
            val environmentChanged = directReaderPaginationEnvironmentKey != null &&
                    directReaderPaginationEnvironmentKey != paginationEnvironmentKey
            val paginationGeneration = ReadBook.readerPaginationGeneration
            directReaderLayoutKey = key
            directReaderPaginationEnvironmentKey = paginationEnvironmentKey
            updateReaderPaginationError(null)
            ReadBook.clearReaderPagination()
            if (environmentChanged) {
                // 排版环境变了：几何全部失效，作废所有章的排版任务与在飞的逐页流出
                // （对照旧 View：`TextChapter.isLayoutSizeMatch()` 失败后整章重建）。
                readerChapterPaginationJobs.values.forEach { it.job.cancel() }
                readerChapterPaginationJobs.clear()
                directReaderStreamGeneration += 1
                // 旧页是按旧几何排的，必须整窗清掉：留着它们会让下面的调度以为"当前章已经有页"
                // 而不再重排，页面会一直停在旧字号/旧主题的几何上。清空后窗口由加载占位页承接，
                // 各章的新页随各自的批次填回（旧 View 重建 TextChapter 后同样是整章重排）。
                directReaderPages = emptyList()
                directReaderPageContexts.clear()
                paginatedChapterIdentities.clear()
            }
            // 换章接力：新当前章若已经排出过部分页（此前作为邻章预排的产物），保留它们。
            // 切章后画布继续显示"已排好的几页 + 尾部加载中"，而不是先把它们摘掉退化成占位页、
            // 再等新批次从头排完才重新出现。旧 View 就是增量语义：`TextChapterLayout
            // .onPageCompleted` 把成型的页 `textPages.add(...)`，`TextChapter.isLayoutRunning`
            // 只区分"还在排"与"排废了"，前者继续用已排出的页。
            val retainedCurrentChapter = ReaderPartialPagePolicy.retainedStreamedChapter(
                chapterIndex = chapter.chapter.index,
                environmentChanged = environmentChanged,
                streamedChapters = directReaderStreamedPages.keys,
            )
            val retainedLookahead = if (!environmentChanged && ReadBook.readerForwardChapterCount == 2) {
                (chapter.chapter.index + 1)..(chapter.chapter.index + 2)
            } else IntRange.EMPTY
            // 保留滚动预排已成型的页，避免邻章升入可见窗口时又退回占位。
            clearStreamedReaderChapters { it == retainedCurrentChapter || it in retainedLookahead }
            // 换章不重启窗口内的章：新当前章往往正是此前作为邻章启动的那个任务，
            // 旧 View 的 `ReadBook.loadContent` 同样不会因为当前章切换而取消它。
            ensureReaderChapterPagination(
                paginationGeneration = paginationGeneration,
                chapters = chapters,
                current = chapter,
                width = width,
                height = height,
                padding = contentPadding,
                style = resolvedPaginationStyle,
            )
        }
        return false
    }

    /**
     * 保证正文输入窗口里的章各自有一个分页任务。
     *
     * 与旧 View 对齐：`ReadBook.loadContent` 只对窗口外的章 `cancelLayout()`，同一章的任务不会
     * 因为"当前章换成了别人"而重启。于是从章 N 翻到 N+1 时，N+1 作为邻章时排好的页直接
     * 接上；往回翻时 N 的任务也还在，不必重排。
     *
     * 当前章优先：当前章还没有页时就先跑它，等它落地再由 [publishReaderPageWindow] 补邻章
     * （两阶段策略，避免三章同时开跑把首屏排版挤慢）。
     */
    private fun ensureReaderChapterPagination(
        paginationGeneration: Long,
        chapters: List<ReaderChapterInput>,
        current: ReaderChapterInput,
        width: Int,
        height: Int,
        padding: ReaderPadding,
        style: ReaderAndroidPaginationStyle,
    ) {
        recycleReaderChapterPaginationJobs()
        val currentIndex = current.chapter.index
        // 换章路径会先 clearReaderPagination() 清空快照表，而渲染层 directReaderPages
        // 多半原样保留（普通翻页复用此前预排的整章页）。窗口内各章都有现成页时调度不再
        // 启动任何分页任务，也就没有批次提交去重新发布快照，朗读服务按章号取快照会是
        // null。所以调度前按现存页表补发一次窗口快照。
        if (ReadBook.readerPagination(currentIndex) == null) {
            publishWindowReaderPaginationSnapshots(paginationGeneration)
        }
        val hasShapedPages = directReaderPages.any {
            it.id.chapterIndex == currentIndex && !it.isPlaceholder
        }
        // 页表里还挂着"排了一半"的残留（任务已被取消、部分页却没清干净）时同样要重排，
        // 否则这一章会停在半成品上、尾部一直挂着"加载中"。
        val stalledPartialPages = currentIndex in directReaderStreamingChapters
        // Current chapter first: defer adjacent prefetch until its batch lands, avoiding
        // 3-chapter concurrent pagination. The batch commit republishes the window,
        // which schedules the missing neighbors.
        if (!isReaderChapterPaginationRunning(current) && (!hasShapedPages || stalledPartialPages)) {
            startReaderChapterPagination(
                paginationGeneration, current, width, height, padding, style,
            )
            return
        }
        scheduleAdjacentReaderChapterPagination(chapters, current, width, height, padding, style)
    }

    /** 回收已经离开窗口的章任务：对照旧 `loadContent` 的 `else -> textChapter.cancelLayout()`。 */
    private fun recycleReaderChapterPaginationJobs() {
        val visible = ReadBook.readerChapterWindowRange
        readerChapterPaginationJobs.keys
            .filter { it !in visible }
            .forEach { index ->
                readerChapterPaginationJobs.remove(index)?.job?.cancel()
                // 任务已经作废，它流出一半、还挂在页表里的页也一并撤掉
                // （旧 View 对被顶出窗口的章同样先 `cancelLayout()`）。
                clearStreamedReaderChapter(index)
            }
        // Bound retained layouts as reading advances.
        // Keep the displayed chapter during a loading handoff even if the session moved ahead.
        val displayedChapter =
            directReaderPageIndex?.let { directReaderPages.getOrNull(it)?.id?.chapterIndex }
        replaceDirectReaderPages(
            ReaderPageNavigator.retainChapterWindow(
                directReaderPages, ReadBook.durChapterIndex, displayedChapter,
                forwardChapterCount = ReadBook.readerForwardChapterCount,
            )
        )
        paginatedChapterIdentities.keys.retainAll(visible.toSet())
        directReaderChapterPageCounts =
            directReaderPages.groupingBy { it.id.chapterIndex }.eachCount()
        directReaderPageContexts.clear()
    }

    /** 撤掉某一章"已流出但整章还没提交"的部分页与流出标记。 */
    private fun clearStreamedReaderChapter(chapterIndex: Int) {
        directReaderStreamingChapters.remove(chapterIndex)
        val dropping = directReaderStreamedPages.remove(chapterIndex) ?: return
        val partialIds = dropping.mapTo(mutableSetOf()) { it.id }
        replaceDirectReaderPages(directReaderPages.filterNot { it.id in partialIds })
    }

    private fun replaceDirectReaderPages(pages: List<ReaderPage>) {
        val currentId = directReaderPageIndex?.let { directReaderPages.getOrNull(it)?.id }
        directReaderPages = pages
        directReaderPageIndex = ReaderPageNavigator.rebasePageIndex(pages, currentId)
    }

    // Linear merge of two (chapterIndex, pageIndex)-sorted lists. Same result as
    // filterNot().plus().sortedWith(), without extra copies or a sort.
    private fun mergeStreamedReaderPages(
        current: List<ReaderPage>,
        streamed: List<ReaderPage>,
        chapterIndex: Int,
    ): List<ReaderPage> {
        val merged = ArrayList<ReaderPage>(current.size + streamed.size)
        var j = 0
        for (page in current) {
            if (page.id.chapterIndex == chapterIndex) continue
            while (j < streamed.size && compareReaderPageId(streamed[j], page) < 0) {
                merged += streamed[j++]
            }
            merged += page
        }
        while (j < streamed.size) merged += streamed[j++]
        return merged
    }

    private fun compareReaderPageId(a: ReaderPage, b: ReaderPage): Int {
        val chapterDiff = a.id.chapterIndex - b.id.chapterIndex
        return if (chapterDiff != 0) chapterDiff else a.id.pageIndex - b.id.pageIndex
    }

    /**
     * 该章是否已经有一个仍然有效的分页任务：任务在跑，且所依据的章节内容没有换过。
     *
     * 内容换了（重新加载 / 源站更新）就必须重排，否则会把按旧正文排出的页当成本章的页。
     */
    private fun isReaderChapterPaginationRunning(candidate: ReaderChapterInput): Boolean {
        val task = readerChapterPaginationJobs[candidate.chapter.index] ?: return false
        return task.job.isActive && task.identity == candidate.layoutIdentity()
    }

    /** 章节身份：正文哈希 + 呈现参数，用来判断"这一章的排版依据是否变了"。 */
    private fun ReaderChapterInput.layoutIdentity() = LegacyReaderChapterLayoutIdentity(
        chapterIndex = chapter.index,
        chapterUrl = chapter.url,
        chapterBaseUrl = chapter.baseUrl,
        displayTitle = displayTitle,
        isVolume = chapter.isVolume,
        contentHash = contentHash,
        contentProcessesHash = contentProcessesHash,
        sourceHash = sourceHash,
        bookUrl = book.bookUrl,
        bookOrigin = book.origin,
        bookSourceHash = bookSourceHash,
        castRenderHash = castRenderHash,
    )

    /**
     * 预热窗口里还没有页的邻章。
     *
     * 只负责把缺失的章补上：已经有页、已经有任务在跑、或已经不在窗口里的章都跳过，
     * 所以它既可以在当前章落地后被调用，也可以在给出暖页后立刻调用，不会重复排版。
     */
    private fun scheduleAdjacentReaderChapterPagination(
        chapters: List<ReaderChapterInput>,
        current: ReaderChapterInput,
        width: Int,
        height: Int,
        padding: ReaderPadding,
        style: ReaderAndroidPaginationStyle,
    ) {
        val visible = ReadBook.readerChapterWindowRange
        val nextChapter = current.chapter.index + 1
        val missing = chapters.filter { candidate ->
            val index = candidate.chapter.index
            index != current.chapter.index &&
                    index in visible &&
                    (index <= nextChapter || (nextChapter !in directReaderStreamingChapters &&
                            directReaderPages.any { it.id.chapterIndex == nextChapter && !it.isPlaceholder })) &&
                    (directReaderPages.none { it.id.chapterIndex == index && !it.isPlaceholder } ||
                            index in directReaderStreamingChapters) &&
                    !isReaderChapterPaginationRunning(candidate)
        }
        if (missing.isEmpty()) return
        val paginationGeneration = ReadBook.readerPaginationGeneration
        missing.forEach { candidate ->
            startReaderChapterPagination(
                paginationGeneration, candidate, width, height, padding, style,
            )
        }
    }

    /**
     * 启动一章的分页任务。收尾交给 [publishReaderPageWindow]：它会在当前章已有页时走
     * "窗口预热"分支补邻章，与旧 View `loadContent` 的递归装载同一形状。
     */
    private fun startReaderChapterPagination(
        paginationGeneration: Long,
        candidate: ReaderChapterInput,
        width: Int,
        height: Int,
        padding: ReaderPadding,
        style: ReaderAndroidPaginationStyle,
    ) {
        val chapterIndex = candidate.chapter.index
        val environmentKey = directReaderPaginationEnvironmentKey
        val streamGeneration = directReaderStreamGeneration
        val identity = candidate.layoutIdentity()
        // 在主线程取一次模式再进 IO：任务跑到一半主题切了也不会半章白天色、半章夜间色。
        val isNightTheme = highlightColorMode()
        readerChapterPaginationJobs.remove(chapterIndex)?.job?.cancel()
        // 旧任务作废：它流出一半的页可能是按旧正文/旧几何排的，必须先撤掉，否则新任务排出的
        // 同 id 页会被"已经存在"挡掉，页表里反而留下旧内容的那几页。
        clearStreamedReaderChapter(chapterIndex)
        // This method is called on Main. Register the stream before launching the IO job so
        // its first page does not wait for a Main dispatcher round trip after rule loading.
        beginStreamedReaderChapter(chapterIndex, streamGeneration)
        // 先登记、后启动：任务收尾要判断"表里的还是不是自己"，若先启动，快速跑完的任务会在
        // 主线程登记之前就把自己摘掉，随后又被登记回去，留下一个永不清理的残留条目。
        val job = activity.lifecycleScope.launch(IO, start = CoroutineStart.LAZY) {
            val paginationJob = coroutineContext[Job]!!
            ReaderPerfTrace.marker("pagination.job-start")
            val highlightRules = ReaderPerfTrace.suspendSection("pagination.highlight-rules") {
                HighlightRuleRepository().loadEnabled(ReadBookConfig.durConfig.name)
            }
            ReaderPerfTrace.marker("pagination.stream-ready")
            val result = ReaderPerfTrace.suspendSection("pagination.chapter") {
                paginateLegacyReaderChapterSafely {
                    LegacyReaderChapterPaginator.paginate(
                        book = candidate.book,
                        bookSource = candidate.bookSource,
                        chapter = candidate.chapter,
                        displayTitle = candidate.displayTitle,
                        content = candidate.content,
                        source = candidate.source,
                        // 几何只由排版环境决定（旧 View 的 `isLayoutSizeMatch` 同样只比尺寸），
                        // 所以修订号取环境身份，而不是含章身份的整串 layout key。
                        revision = 31L * (environmentKey?.hashCode() ?: 0) + chapterIndex,
                        viewportWidthPx = width,
                        viewportHeightPx = height,
                        contentPaddingLeftPx = padding.left,
                        contentPaddingTopPx = padding.top,
                        contentPaddingRightPx = padding.right,
                        contentPaddingBottomPx = padding.bottom,
                        paginationStyle = style,
                        highlightRules = highlightRules,
                        isNightTheme = isNightTheme,
                        castOptions = io.legado.app.help.readaloud.cast.CastRenderOptions.load(
                            candidate.book.bookUrl,
                            chapterIndex,
                        ),
                        onPage = { page ->
                            // 归因用：只标记本章第一页。三个 marker 把"第一页成形 → 主线程接管
                            // → 发布到窗口"切开，用于分析端到端可读页时间的构成。
                            val firstPage = !firstStreamedPageFormed
                            if (firstPage) {
                                firstStreamedPageFormed = true
                                ReaderPerfTrace.marker("pagination.first-page")
                            }
                            // 归因用：含阅读位置的页在排版线程成形的时刻。它与
                            // pagination.first-page 的间隔就是"为了不闪首页而多排的量"。
                            if (!targetPageFormed && pageCoversReadingPosition(
                                    chapterIndex,
                                    page
                                )
                            ) {
                                targetPageFormed = true
                                ReaderPerfTrace.marker("pagination.target-page")
                            }
                            onReaderPageStreamed(
                                streamGeneration, paginationJob, chapterIndex, page, firstPage,
                            )
                        },
                    )
                }
            }
            // Keep streamed current pages responsive; defer only the complete batch's Main work.
            // The timeout also covers direct entries whose entrance callback never settles.
            ReaderPerfTrace.suspendSection("pagination.wait-for-entrance") {
                withTimeoutOrNull(900L) { readerEntranceSettled.first { it } }
            }
            withContext(Main) {
                // Stream callbacks are queued independently on Main. A same-chapter restart
                // must reject both queued pages and the old batch, even with unchanged geometry.
                if (readerChapterPaginationJobs[chapterIndex]?.job !== paginationJob) return@withContext
                applyDirectReaderPaginationBatch(
                    environmentKey = environmentKey,
                    chapter = candidate,
                    batch = collectLegacyReaderPaginationBatch(
                        chapterIndex,
                        listOf(chapterIndex to result),
                    ),
                    paginationGeneration = paginationGeneration,
                )
                if (readerChapterPaginationJobs[chapterIndex]?.job === paginationJob) {
                    readerChapterPaginationJobs.remove(chapterIndex)
                }
                // Only a completed layout can advance the prefetch pipeline. Republishing
                // a failed/empty batch here would immediately schedule the same missing chapter.
                if (result is LegacyReaderChapterPaginationResult.Success && result.pages.isNotEmpty()) {
                    publishReaderPageWindow()
                }
            }
        }
        readerChapterPaginationJobs[chapterIndex] = ReaderChapterPaginationTask(identity, job)
        ReaderPerfTrace.marker("pagination.scheduled")
        job.start()
    }

    /**
     * 按现存页表发布窗口（durChapterIndex±1）的分页快照。
     *
     * 快照表被 clearReaderPagination() 清空后，若窗口内各章都已有整批页，渲染层不会再启动
     * 任何分页任务，也没有批次提交来重新发布快照，朗读服务按章号取快照会是 null。
     * 本方法与批次提交时的发布规则完全一致，可安全重复调用
     * （publishReaderPagination 按章合并覆盖）。
     */
    private fun publishWindowReaderPaginationSnapshots(paginationGeneration: Long) {
        val snapshotRange = ReadBook.durChapterIndex.let { it - 1..it + 1 }
        ReadBook.publishReaderPagination(
            directReaderPages.groupBy { it.id.chapterIndex }.mapNotNull { (index, pages) ->
                // 与旧 `chapters` 窗口等价：只有窗口内的章才值得发快照。
                if (index !in snapshotRange) return@mapNotNull null
                // 排了一半的流出章不能当整章快照发布：pageStarts/contentEnd 是半成品，
                // 朗读会提前截断，等各自的提交批次覆盖。
                if (index in directReaderStreamingChapters) return@mapNotNull null
                // 占位页不是分页结果：把它当成该章的分页快照会以 pageCount=1 污染整书页数
                // 估算（wholeBookPageCoordinator.correctChapter 拿 realPageCount 校正）。
                if (pages.all { it.isPlaceholder }) return@mapNotNull null
                val contentEnd = ReaderPageNavigator.pageContext(
                    pages,
                    pages.lastIndex,
                )?.endPosition ?: return@mapNotNull null
                ReaderChapterPaginationSnapshot(
                    chapterIndex = index,
                    pageStarts = pages.map(ReaderPageNavigator::pageStart),
                    contentEnd = contentEnd,
                    generation = paginationGeneration,
                )
            }
        )
    }

    private fun applyDirectReaderPaginationBatch(
        environmentKey: String?,
        chapter: ReaderChapterInput,
        batch: LegacyReaderPaginationBatch,
        paginationGeneration: Long,
    ) {
        ReaderPerfTrace.section("pagination.commit") {
            // 排版环境已经换掉：这一批的几何不再有效（旧 View 的 `isLayoutSizeMatch` 失败之后
            // 同样会丢弃旧排版结果）。
            if (directReaderPaginationEnvironmentKey != environmentKey) return@section
            val chapterIndex = chapter.chapter.index
            // 该章已经离开窗口（连续翻页越过了它）：与旧 View 窗口外的 `cancelLayout()` 一致地丢弃。
            if (chapterIndex !in ReadBook.readerChapterWindowRange) {
                return@section
            }
            batch.unsupportedChapters.forEach { (index, reason) ->
                AppLog.putDebug("Compose reader pagination unsupported: chapter=$index reason=$reason")
            }
            // 邻章只是后台预排：它的失败不能盖住仍可阅读的当前章。
            // 真正切到该章后会按当前章重新调度，届时再显示重试入口。
            if (chapterIndex == ReadBook.durChapterIndex) {
                updateReaderPaginationError(batch.failureReasonFor(chapterIndex))
            }
            val previousPageId = directReaderPageIndex
                ?.let { directReaderPages.getOrNull(it)?.id }
            val previousPages = directReaderPages.associateBy { it.id }
            // 每个任务只负责自己那一章：其它章的页原样保留。旧 View 各章的 `TextChapter.textPages`
            // 也是各自独立累积的，一章重排不会牵动别章的页，因此这里不需要"整窗重建"分支。
            val replacementChapterIndexes = batch.pages.mapTo(mutableSetOf()) { it.id.chapterIndex }
            val retainedPages =
                directReaderPages.filterNot { it.id.chapterIndex in replacementChapterIndexes }
            val replacementPages = batch.pages.map { page ->
                previousPages[page.id]?.takeIf(page::hasSameGeometryAs)?.let { previous ->
                    page.copy(layoutRevision = previous.layoutRevision)
                } ?: page
            }
            directReaderPages = (retainedPages + replacementPages)
                .sortedWith(compareBy({ it.id.chapterIndex }, { it.id.pageIndex }))
            if (replacementChapterIndexes.isNotEmpty()) {
                paginatedChapterIdentities[chapterIndex] = chapter.layoutIdentity()
            }
            // 批次提交即"这一章排完了"（旧 `TextChapter.isCompleted = true`）：撤掉流出态与尾部承接页。
            directReaderStreamingChapters.removeAll(replacementChapterIndexes)
            directReaderStreamedPages.keys.removeAll(replacementChapterIndexes)
            // 重排可能改变元素位置与页 endPosition，页上下文缓存全部失效。
            directReaderPageContexts.clear()
            directReaderChapterPageCounts =
                directReaderPages.groupingBy { it.id.chapterIndex }.eachCount()
            // 邻章或已经读过的章节可能晚于当前章完成排版，不能用任务的 chapterIndex
            // 回拉可见页。当前章尚未排好时按页 ID 保留旧页，前章页数变化会使旧下标失效。
            directReaderPageIndex = ReaderPageNavigator.locateAfterPagination(
                pages = directReaderPages,
                chapterIndex = ReadBook.durChapterIndex,
                chapterPosition = ReadBook.durChapterPos,
                previousPageId = previousPageId,
            )
            publishWindowReaderPaginationSnapshots(paginationGeneration)
            directReaderPageIndex?.let(::publishDirectReaderWindow)
        }
    }

    fun onAppThemeChanged(isDarkTheme: Boolean) {
        val currentReadTheme = ReadStyleResolver.currentMode(isDarkTheme)
        if (
            appliedDarkTheme == isDarkTheme &&
            ReadSessionState.isDarkThemeOverride == isDarkTheme &&
            appliedReadTheme == currentReadTheme
        ) {
            scheduleThemeRefresh()
            return
        }
        val startedAt = System.nanoTime()
        val previous = ReadSessionState.isDarkThemeOverride
        // ToggleDayNight installs the target override before DataStore publishes the app
        // configuration, so a relayout started in that interval already uses the target
        // colors. Restore the last applied mode briefly to obtain the source colors for
        // any already-rendered pages, then apply the target mode atomically.
        val sourceMode = appliedDarkTheme ?: previous
        val modeChanged = appliedReadTheme != null && appliedReadTheme != currentReadTheme
        if (sourceMode != null) ReadSessionState.isDarkThemeOverride = sourceMode
        val oldTextColor = ReadBookConfig.textColor
        val oldTitleColor = ReadBookConfig.resolvedTitleColor.takeIf { it != 0 } ?: oldTextColor
        val oldShadowColor = ReadBookConfig.textShadowColor
        val oldPageUnderlineColor = ReadBookConfig.underlineColor
        appliedDarkTheme = isDarkTheme
        appliedReadTheme = currentReadTheme
        ReadSessionState.isDarkThemeOverride = isDarkTheme
        // 系统换色不会写入排版偏好，需在阅读会话采用新模式后刷新朗读高亮和设置快照。
        viewModel.onReaderThemeApplied()
        val newTextColor = ReadBookConfig.textColor
        val newTitleColor = ReadBookConfig.resolvedTitleColor.takeIf { it != 0 } ?: newTextColor
        val newShadowColor = ReadBookConfig.textShadowColor
        val newPageUnderlineColor = ReadBookConfig.underlineColor
        val colorChange = ReaderThemeColorChange(
            oldBodyArgb = oldTextColor,
            newBodyArgb = newTextColor,
            oldTitleArgb = oldTitleColor,
            newTitleArgb = newTitleColor,
            oldShadowArgb = oldShadowColor,
            newShadowArgb = newShadowColor,
            oldPageUnderlineArgb = oldPageUnderlineColor,
            newPageUnderlineArgb = newPageUnderlineColor,
        )
        if (directReaderPages.isNotEmpty() && colorChange.run {
                oldBodyArgb != newBodyArgb || oldTitleArgb != newTitleArgb ||
                    oldShadowArgb != newShadowArgb ||
                    oldPageUnderlineArgb != newPageUnderlineArgb
            }) {
            val salt = 31L * isDarkTheme.hashCode() + colorChange.hashCode()
            directReaderPages = directReaderPages.map { it.remapThemeColors(colorChange, salt) }
        }
        // 页眉页脚及高亮规则可以独立换色，即使正文同色也要重发页面。
        directReaderPageIndex?.let(::publishDirectReaderWindow)
        if (directReaderPaginationEnvironmentKey != null) {
            // 首次附着时视口也可能先于主题就绪，已启动的分页需按新配色校验。
            publishReaderPageWindow()
        }
        layoutController.viewport.value?.let { viewport ->
            updateComposeReaderBackground(viewport.widthPx, viewport.heightPx)
        }
        // 旧 View 的日夜切换是重建整个阅读 Activity：`onDestroy` → `ReadBook.unregister()` →
        // `ImageProvider.clear()`，重建后 `loadOrUpContent()` 重新加载正文。图片之所以会变，
        // 是因为正文会被重新处理（替换规则 / 图片解码可以用 java.getThemeMode()、
        // java.getThemeConfig() 产出与主题相关的图片），而不是因为清了解码缓存。
        // Compose 不重建 Activity，这里走与样式方案切换相同的路径：
        // 重下当前窗口图片 → 替换位图 → loadContent(false) 重新处理正文并重排。
        if (!scheduleThemeRefresh(forceImages = modeChanged) && modeChanged) {
            refreshInlineImagesThenReload()
        }
        upSystemUiVisibility()
        LogUtils.d(
            "ReadBookTheme",
            "apply dark=$isDarkTheme previous=$previous " +
                "durationMs=${(System.nanoTime() - startedAt) / 1_000_000}"
        )
    }

    fun clearAppThemeOverride() {
        appliedDarkTheme = null
        appliedReadTheme = null
        ReadSessionState.isDarkThemeOverride = null
    }

    fun onRouteInitialized() {
        // 开书完成后由当前会话驱动正文，换源不再受初始路由 URL 限制。
        // 用本路由的完成回调，避免上一会话的 contentLoadFinish 提前解除首帧隔离。
        routeInitialized = true
        publishReaderPageWindow()
        applyReadBrightness()
        upScreenTimeOut()
    }

    /** View/Window lifecycle work; business session work stays in the ViewModel. */
    fun onResume() {
        setOrientation()
        upSystemUiVisibility()
        upScreenTimeOut()
        handleEffect(ReadBookEffect.UpTime)
        registerTimeBatteryReceiver()
        networkChangedListener.onNetworkChanged = viewModel::onNetworkChanged
        networkChangedListener.register()
        readerSessionViewModel.requestRedraw()
    }

    /** Release listeners even if the route's effect collector has already stopped. */
    fun onPause() {
        stopAutoPage()
        unregisterTimeBatteryReceiver()
        networkChangedListener.unRegister()
        if (!BuildConfig.DEBUG) Backup.autoBack(activity)
    }

    override val isInMultiWindowModeCompat: Boolean
        get() = activity.isInMultiWindowMode

    override fun closeReadBook() {
        onClose?.invoke() ?: activity.finish()
    }

    override fun upSystemUiVisibility(isInMultiWindow: Boolean, toolBarHide: Boolean) {
        if (!canControlSystemBars(this)) return
        val lightStatusBar = if (toolBarHide) {
            ReadBookConfig.durConfig.curStatusIconDark()
        } else {
            ColorUtils.isColorLight(ReadBookConfig.resolvedMenuBgColor)
        }
        applyReaderSystemBars(
            activity = activity,
            isInMultiWindow = isInMultiWindow,
            toolBarHide = toolBarHide,
            hideStatusBar = ReadBookConfig.hideStatusBar,
            hideNavigationBar = ReadBookConfig.hideNavigationBar,
            lightStatusBar = lightStatusBar,
        )
    }

    fun screenOffTimerStart() {
        onScreenOffTimerStart?.invoke() ?: screenOffTimerStartInternal()
    }

    override fun upSystemUiVisibility() {
        val state = viewModel.uiState.value
        upSystemUiVisibility(isInMultiWindowModeCompat, !state.menuVisible)
    }

    val pageAnim: Int get() = ReadBook.pageAnim()

    fun onImageLongPress(x: Float, y: Float, src: String) {
        val anchor = activity.window.decorView
        anchor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        popupAction.setItems(
            listOf(
                SelectItem(activity.getString(R.string.show), "show"),
                SelectItem(activity.getString(R.string.refresh), "refresh"),
                SelectItem("保存到相册", "save"),
                SelectItem(activity.getString(R.string.menu), "menu"),
            )
        )
        popupAction.onActionClick = {
            when (it) {
                "show" -> viewModel.onIntent(ReadBookIntent.ShowSheet(ReadBookSheet.Photo(src)))
                "refresh" -> viewModel.refreshImage(src)
                "save" -> viewModel.saveImage(src)
                "menu" -> toggleMenu()
            }
            popupAction.dismiss()
        }
        popupAction.showAtLocation(
            anchor,
            Gravity.BOTTOM or Gravity.LEFT,
            x.toInt(),
            anchor.height - y.toInt()
        )
    }

    fun onMarkingClick(markingId: String) {
        viewModel.onIntent(ReadBookIntent.OpenQuickMarkingEdit(markingId))
    }

    fun oldClickImg(src: String): Boolean {
        val urlMatch = paramPattern.find(src)
        if (urlMatch != null) {
            val click = LegacyReaderImageOptionsResolver.resolve(src, htmlParagraph = false)?.action
            if (click != null) {
                clickImg(click, src)
                return true
            }
            val jsStr = LegacyReaderImageOptionsResolver.legacyScript(src) ?: return false
            activity.lifecycleScope.launch(IO) {
                try {
                    val source = ReadBook.bookSource ?: return@launch
                    val book = ReadBook.book ?: return@launch
                    val chapter = appDb.bookChapterDao.getChapter(
                        book.bookUrl,
                        ReadBook.durChapterIndex
                    ) ?: throw Exception("no find chapter")
                    val urlNoOption = src.take(urlMatch.range.first)
                    AnalyzeRule(book, source).apply {
                        setCoroutineContext(coroutineContext)
                        setBaseUrl(chapter.url)
                        setChapter(chapter)
                        evalJS(jsStr, urlNoOption)
                    }
                } catch (e: Throwable) {
                    AppLog.put("执行图片链接js键值出错\n${e.localizedMessage}", e, true)
                }
            }
            return true
        }
        return false
    }

    fun clickImg(click: String, src: String) {
        if (LegacyReaderImageOptionsResolver.isParagraphRuleAction(click)) {
            activity.toastOnUi(R.string.reader_paragraph_image_action_unsupported)
            return
        }
        activity.lifecycleScope.launch(IO) {
            try {
                val source = ReadBook.bookSource ?: return@launch
                val heightPercent = readSettingsGateway.currentSettings.paragraphCommentHeightPercent
                val java = SourceLoginJsExtensions(
                    activity, source, BookType.text,
                    browserHeightPercent = if (heightPercent != 0 && ParagraphBubbleSource.isParagraphComment(src)) {
                        heightPercent
                    } else {
                        0
                    },
                )
                val book = ReadBook.book ?: return@launch
                val chapter =
                    appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                        ?: throw Exception("no find chapter")
                runScriptWithContext {
                    source.evalJS(click) {
                        put("java", java)
                        put("book", book)
                        put("chapter", chapter)
                        put("result", src)
                    }
                }
            } catch (e: Throwable) {
                AppLog.put("执行图片链接click键值出错\n${e.localizedMessage}", e, true)
            }
        }
    }


    val selectedText: String get() = composeSelectedText.orEmpty()

    private fun composeSelectionBookmark(bodyOnly: Boolean = false) = composeSelection
        ?.takeUnless { bodyOnly && it.includesTitle }?.let { selection ->
            ReadBook.book?.createBookMark()?.apply {
                chapterIndex = selection.chapterIndex
                chapterPos = selection.bodyStart ?: 0
                chapterName = ReadBook.readerChapterInputWindow.current?.displayTitle.orEmpty()
                bookText = selectedText
            }
        }

    fun openQuickMarking(): Boolean {
        val selection = composeSelectionBookmark(bodyOnly = true)
        if (selection == null) {
            activity.toastOnUi(R.string.create_bookmark_error)
            return false
        }
        viewModel.onIntent(ReadBookIntent.OpenQuickMarking(selection))
        return true
    }

    fun onMenuItemSelected(itemId: Int): Boolean {
        when (itemId) {
            R.id.menu_aloud -> {
                viewModel.onIntent(
                    ReadBookIntent.TextActionAloud(
                        selectedText,
                        composeSelection?.bodyStart,
                    )
                )
                return true
            }

            R.id.menu_bookmark -> {
                composeSelectionBookmark()?.let {
                    viewModel.onIntent(ReadBookIntent.TextActionBookmark(it))
                } ?: activity.toastOnUi(R.string.create_bookmark_error)
                return true
            }

            R.id.menu_mark -> {
                composeSelectionBookmark(bodyOnly = true)?.let {
                    viewModel.onIntent(ReadBookIntent.OpenMarking(it))
                } ?: activity.toastOnUi(R.string.create_bookmark_error)
                return true
            }

            R.id.menu_edit -> {
                viewModel.onIntent(ReadBookIntent.OpenContentEdit)
                return true
            }

            R.id.menu_replace -> {
                viewModel.onIntent(ReadBookIntent.TextActionReplace(selectedText))
                return true
            }

            R.id.menu_ai_clean -> {
                composeSelectionBookmark(bodyOnly = true)?.let { selection ->
                    viewModel.onIntent(
                        ReadBookIntent.OpenAiTextClean(
                            text = selection.bookText,
                            chapterIndex = selection.chapterIndex,
                            chapterPosition = selection.chapterPos,
                        )
                    )
                } ?: activity.toastOnUi(R.string.ai_text_clean_selection_error)
                return true
            }

            R.id.menu_ai_rewrite -> {
                composeSelectionBookmark(bodyOnly = true)?.let { selection ->
                    viewModel.onIntent(
                        ReadBookIntent.OpenAiTextRewrite(
                            text = selection.bookText,
                            chapterIndex = selection.chapterIndex,
                            chapterPosition = selection.chapterPos,
                        )
                    )
                } ?: activity.toastOnUi(R.string.ai_text_clean_selection_error)
                return true
            }

            R.id.menu_search_content -> {
                viewModel.onIntent(ReadBookIntent.TextActionSearchContent(selectedText))
                return true
            }

            R.id.menu_dict -> {
                viewModel.onIntent(ReadBookIntent.TextActionDict(selectedText))
                return true
            }

            R.id.menu_external_dict -> {
                val word = selectedText
                val geometry = externalDictGeometry()
                val settings = readSettingsGateway.currentSettings
                if (settings.externalDictDirectLaunch) {
                    val apps = ColorDictProtocol.queryApps(activity, loadIcons = false)
                    val defaultApp = settings.externalDictApp
                    // 仅「自动」时取第一个可用应用；指定了具体组件但已失效时回退到列表重新选择
                    val app = if (defaultApp.isNullOrBlank()) {
                        apps.firstOrNull()
                    } else {
                        apps.firstOrNull { it.componentKey == defaultApp }
                    }
                    if (app != null && launchExternalDict(app, word, geometry)) {
                        return true
                    }
                }
                viewModel.onIntent(
                    ReadBookIntent.TextActionExternalDict(
                        text = word,
                        gravity = geometry?.gravity,
                        height = geometry?.height,
                        width = geometry?.width,
                    )
                )
                return true
            }

            R.id.menu_insert_bgm_before -> return openBgmSceneAtSelection(before = true)

            R.id.menu_insert_bgm_after -> return openBgmSceneAtSelection(before = false)
        }
        return false
    }

    /**
     * 手动分配背景音乐场景：以选区所在的段落为锚，打开与点击 ♪ 胶囊**同一个**场景弹层
     * （[ReadBookSheet.BgmScene]）——挑池、写库、重载本章都由那条路做，这里只负责定位。
     *
     * 「前」= 胶囊插在这一段上面，场景从这一段起生效；「后」= 插到下一段上面，
     * 也就是这一场景到下一段才切换。起点含义与朗读侧一致：
     * 见 [io.legado.app.help.readaloud.playback.ReadAloudBgmPlayer] 的 `ordinalAt` 匹配。
     *
     * 段序号来自 [io.legado.app.help.readaloud.cast.BgmSceneStore.positionsToOrdinals]，
     * 与胶囊渲染、AI 分配同一套计数（空白段不编号、标题不算段）。
     */
    private fun openBgmSceneAtSelection(before: Boolean): Boolean {
        val selection = composeSelection
        // 选区含标题时 bodyStart 会被压成 0，落不到正确的段上，直接判不可用
        val bodyStart = selection?.bodyStart?.takeIf { !selection.includesTitle }
        val positions = ReadBook.readerChapterInputWindow.current?.source
            ?.let { BgmSceneStore.positionsToOrdinals(it) }
            .orEmpty()
        var ordinal = -1
        if (bodyStart != null) {
            positions.forEach { (position, value) ->
                if (position <= bodyStart) ordinal = value
            }
        }
        val target = ordinal + if (before) 0 else 1
        if (target !in 0..(positions.lastOrNull()?.second ?: -1)) {
            activity.toastOnUi(R.string.bgm_scene_insert_error)
            return false
        }
        viewModel.onIntent(ReadBookIntent.ShowSheet(ReadBookSheet.BgmScene(target)))
        return true
    }

    /**
     * 把选中词在屏幕上的位置换算成 ColorDict 协议的弹窗几何：
     * 选区在下半屏时把半屏窗口留在上方，反之留在下方；
     * [ColorDictGeometry.height] 是该侧到可用区域边缘的高度。
     * 可用区域口径与词悦/静读天下一致：屏幕尺寸扣除系统栏。
     */
    private fun externalDictGeometry(): ColorDictGeometry? {
        val menuState = _textMenuState.value ?: return null
        val location = IntArray(2)
        activity.window.decorView.getLocationOnScreen(location)
        val area = displayUsableBounds()
        val screenHeight = area.height()
        val screenWidth = area.width()
        val wordTop = (location[1] + menuState.startTopY - area.top).coerceIn(0, screenHeight)
        val wordBottom = (location[1] + menuState.endBottomY - area.top)
            .coerceIn(wordTop, screenHeight)
        val centerY = (wordTop + wordBottom) / 2
        return if (centerY >= screenHeight / 2) {
            ColorDictGeometry(
                gravity = Gravity.TOP,
                height = wordTop.coerceAtLeast(1),
                width = screenWidth,
            )
        } else {
            ColorDictGeometry(
                gravity = Gravity.BOTTOM,
                height = (screenHeight - wordBottom).coerceAtLeast(1),
                width = screenWidth,
            )
        }
    }

    private fun launchExternalDict(
        app: ColorDictApp,
        word: String,
        geometry: ColorDictGeometry?,
    ): Boolean {
        val intent = ColorDictProtocol.buildSearchIntent(app, word, geometry)
        return runCatching {
            activity.startActivity(intent)
            true
        }.onFailure { error ->
            AppLog.put("启动外部辞典失败\n${error.localizedMessage}", error, true)
            activity.toastOnUi(
                error.localizedMessage ?: activity.getString(R.string.external_dict_empty)
            )
            false
        }.getOrDefault(false)
    }

    private fun displayUsableBounds(): Rect {
        val windowManager = activity.windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.maximumWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars())
            return Rect(
                bounds.left + insets.left,
                bounds.top + insets.top,
                bounds.right - insets.right,
                bounds.bottom - insets.bottom,
            )
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    fun onMenuActionFinally() {
        dismissTextActionMenu()
        composeSelection = null
        composeSelectedText = null
        _composeSelectionCancels.tryEmit(Unit)
    }

    suspend fun getActionMenuItems(): List<ActionMenuItem> = withContext(IO) {
        menuMutex.withLock {
            cachedActionMenuItems?.let { return@withContext it }

            val items = mutableListOf<ActionMenuItem>()
            items.add(ActionMenuItem(R.id.menu_copy, activity.getString(android.R.string.copy)))
            items.add(ActionMenuItem(R.id.menu_share_str, activity.getString(R.string.share)))
            items.add(ActionMenuItem(R.id.menu_browser, activity.getString(R.string.browser)))
            items.add(ActionMenuItem(R.id.menu_aloud, activity.getString(R.string.read_aloud)))
            items.add(ActionMenuItem(R.id.menu_bookmark, activity.getString(R.string.bookmark)))
            items.add(ActionMenuItem(R.id.menu_mark, activity.getString(R.string.menu_mark)))
            items.add(ActionMenuItem(R.id.menu_dict, activity.getString(R.string.dict)))
            if (ColorDictProtocol.queryApps(activity, loadIcons = false).isNotEmpty()) {
                items.add(
                    ActionMenuItem(
                        R.id.menu_external_dict,
                        activity.getString(R.string.external_dict),
                    )
                )
            }
            items.add(ActionMenuItem(R.id.menu_replace, activity.getString(R.string.replace)))
            items.add(ActionMenuItem(R.id.menu_edit, activity.getString(R.string.edit)))
            items.add(ActionMenuItem(R.id.menu_ai_clean, activity.getString(R.string.ai_text_clean)))
            items.add(ActionMenuItem(R.id.menu_ai_rewrite, activity.getString(R.string.ai_text_rewrite)))
            items.add(
                ActionMenuItem(
                    R.id.menu_extend_selection,
                    activity.getString(R.string.extend_selection_to_next_page),
                    showState = 1,
                )
            )
            items.add(ActionMenuItem(R.id.menu_search_content, activity.getString(R.string.search_content)))
            items.add(
                ActionMenuItem(
                    R.id.menu_insert_bgm_before,
                    activity.getString(R.string.insert_bgm_before),
                )
            )
            items.add(
                ActionMenuItem(
                    R.id.menu_insert_bgm_after,
                    activity.getString(R.string.insert_bgm_after),
                )
            )

            val thirdPartyItems = mutableListOf<ActionMenuItem>()
            runCatching {
                val pm = activity.packageManager
                val intent = Intent().setAction(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
                val resolveInfos = pm.queryIntentActivities(intent, 0)
                for (resolveInfo in resolveInfos) {
                    val processIntent = Intent()
                        .setAction(Intent.ACTION_PROCESS_TEXT)
                        .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
                        .setClassName(resolveInfo.activityInfo.packageName, resolveInfo.activityInfo.name)
                    
                    val title = resolveInfo.loadLabel(pm).toString()
                    val icon = if (readSettingsGateway.currentSettings.showSelectMenuIcon) {
                        runCatching { resolveInfo.loadIcon(pm) }.getOrNull()
                    } else null

                    thirdPartyItems.add(ActionMenuItem(id = -1, title = title, iconDrawable = icon, intent = processIntent))
                }
            }

            val allItems = items + thirdPartyItems
            val configStr = readSettingsGateway.currentSettings.textSelectMenuConfig
            val result = if (configStr.isEmpty()) {
                allItems
            } else {
                runCatching {
                    val savedConfigs = GSON.fromJsonObject<List<SelectionMenuConfigItem>>(configStr).getOrNull() ?: emptyList()
                    val savedMap = savedConfigs.associateBy { it.id }

                    val sortedItems = mutableListOf<ActionMenuItem>()
                    for (saved in savedConfigs) {
                        val found = allItems.find { it.uniqueId == saved.id }
                        if (found != null) {
                            val resolvedShowState = saved.showState ?: if (saved.enabled == false) 1 else 0
                            sortedItems.add(found.copy(showState = resolvedShowState))
                        }
                    }
                    for (item in allItems) {
                        val uniqueId = item.uniqueId
                        if (!savedMap.containsKey(uniqueId)) {
                            sortedItems.add(item)
                        }
                    }
                    sortedItems
                }.getOrDefault(allItems)
            }
            cachedActionMenuItems = result
            result
        }
    }

    private fun List<ActionMenuItem>.forSelection(includesTitle: Boolean): List<ActionMenuItem> =
        if (includesTitle) {
            filterNot { it.id in setOf(R.id.menu_mark, R.id.menu_ai_clean, R.id.menu_ai_rewrite) }
        } else {
            this
        }

    fun refreshActionMenuItems() {
        activity.lifecycleScope.launch {
            menuMutex.withLock {
                cachedActionMenuItems = null
            }
            val menuItems = getActionMenuItems()
            _textMenuState.value?.let { currentState ->
                _textMenuState.value = currentState.copy(
                    items = menuItems.forSelection(composeSelection?.includesTitle == true)
                )
            }
        }
    }

    fun saveMenuConfig(items: List<ActionMenuItem>) {
        val configs = items.map { item ->
            SelectionMenuConfigItem(
                id = item.uniqueId,
                enabled = item.showState == 0,
                showState = item.showState
            )
        }
        val saveJob = viewModel.setTextSelectMenuConfig(GSON.toJson(configs))
        activity.lifecycleScope.launch {
            saveJob.join()
            refreshActionMenuItems()
        }
    }

    fun onTextMenuItemClick(item: ActionMenuItem) {
        if (item.id == R.id.menu_extend_selection) {
            if (_textMenuState.value != null) {
                composeSelection?.let(_composeSelectionExtensions::tryEmit)
            }
            return
        }
        if (item.intent != null) {
            runCatching {
                item.intent.putExtra(Intent.EXTRA_PROCESS_TEXT, selectedText)
                activity.startActivity(item.intent)
            }.onFailure { e ->
                AppLog.put("执行文本菜单操作出错\n$e", e, true)
            }
        } else {
            when (item.id) {
                R.id.menu_copy -> activity.sendToClip(selectedText)
                R.id.menu_share_str -> activity.share(selectedText)
                R.id.menu_browser -> {
                    runCatching {
                        val intent = if (selectedText.isAbsUrl()) {
                            Intent(Intent.ACTION_VIEW).apply {
                                data = selectedText.toUri()
                            }
                        } else {
                            Intent(Intent.ACTION_WEB_SEARCH).apply {
                                putExtra(SearchManager.QUERY, selectedText)
                            }
                        }
                        activity.startActivity(intent)
                    }.onFailure { e ->
                        e.printOnDebug()
                        activity.toastOnUi(e.localizedMessage ?: "ERROR")
                    }
                }
                else -> {
                    onMenuItemSelected(item.id)
                }
            }
        }
        onMenuActionFinally()
    }

    // ── ReadBook.ReaderRenderCallback（渲染子集）──
    //
    // ReadBook 可在 IO 协程调用这些回调；统一经主线程 handler 发布 Compose 页面状态。

    private fun postRender(effect: ReadBookEffect) {
        handler.post { handleEffect(effect) }
    }

    override fun upContent(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) {
        postRender(ReadBookEffect.UpContent(relativePosition, resetPageOffset, success))
    }

    override suspend fun upContentAwait(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) {
        if (layoutController.awaitViewport() == null) {
            AppLog.putDebug("upContentAwait 等待 ReaderViewport 超时，继续旧内容更新路径")
        }
        withContext(Main.immediate) {
            handleEffect(ReadBookEffect.UpContent(relativePosition, resetPageOffset, success))
        }
    }

    // pageChanged / contentLoadFinish / onLayoutPageCompleted 的 Effect 只有本类
    // 自产自销（postRender → 本类 handleEffect），从不经过 ViewModel 的 _effects。
    // 它们不属于 VM 的对外协议，所以内联在渲染方法里、不在 ReadBookEffect 中。
    // 仍在 postRender 上的 UpContent/UpPageAnim/CancelSelect 有 VM/delegate 侧的
    // 生产者，必须留在 Effect 里。

    override fun pageChanged() {
        handler.post {
            this.pageChanged = true
            publishReaderPageWindow()
            viewModel.startBackupJob()
        }
    }

    override fun contentLoadFinish() {
        viewModel.markInitFinished()
        handler.post {
            viewModel.readAloudProgress.value?.let(::updateReadAloudProgress)
            onStartContentLoadFinish?.invoke()
        }
    }

    override fun upPageAnim(upRecorder: Boolean) {
        postRender(ReadBookEffect.UpPageAnim(upRecorder))
    }

    override fun cancelSelect() {
        postRender(ReadBookEffect.CancelSelect)
    }

    // ── Effect handling ───────────────────────────────────────────────

    /**
     * Handles reader-renderer and Activity-API effects.
     * Launcher-dependent effects are handled by the route layer.
     */
    fun handleEffect(effect: ReadBookEffect) {
        when (effect) {
            // ── Reader-renderer effects ──
            is ReadBookEffect.Finish -> closeReadBook()
            is ReadBookEffect.UpdateReaderConfig -> {
                val refreshInlineImages =
                    ConfigUpdateAction.RefreshInlineImages in effect.actions
                if (ConfigUpdateAction.UpdateBackground in effect.actions) {
                    layoutController.viewport.value?.let { viewport ->
                        updateComposeReaderBackground(viewport.widthPx, viewport.heightPx)
                    }
                }
                layoutController.viewport.value?.let { viewport ->
                    ReadBook.publishReaderPaginationEnvironment(
                        widthPx = viewport.widthPx,
                        heightPx = viewport.heightPx,
                        style = LegacyReaderPaginationStyleFactory.create(),
                        contentPaddingLeftPx = viewport.contentPadding.left,
                        contentPaddingTopPx = viewport.contentPadding.top,
                        contentPaddingRightPx = viewport.contentPadding.right,
                        contentPaddingBottomPx = viewport.contentPadding.bottom,
                    )
                }
                val themeRefreshScheduled = scheduleThemeRefresh(forceImages = refreshInlineImages)
                effect.actions.forEach { action ->
                    when (action) {
                        ConfigUpdateAction.UpdateSystemUi -> upSystemUiVisibility()
                        ConfigUpdateAction.UpdateBackground,
                        ConfigUpdateAction.UpdateStyle,
                        ConfigUpdateAction.UpdateBackgroundAlpha,
                        ConfigUpdateAction.UpdatePageSlopSquare,
                        ConfigUpdateAction.RefreshInlineImages -> Unit

                        // 图片刷新路径在位图替换后统一重载。
                        ConfigUpdateAction.ReloadContent -> if (
                            !refreshInlineImages && !themeRefreshScheduled && viewModel.isInitFinish
                        ) {
                            ReadBook.loadContent(resetPageOffset = false)
                        }
                        ConfigUpdateAction.RelayoutContent -> if (!themeRefreshScheduled && viewModel.isInitFinish) {
                            layoutController.requestRelayout()
                        }
                        ConfigUpdateAction.UpdateContent -> Unit
                        ConfigUpdateAction.UpdateChapterStyle -> {
                            ReadBook.requestWholeBookPageEstimate()
                        }
                        ConfigUpdateAction.InvalidateTextPage -> Unit
                        ConfigUpdateAction.UpdateLayout -> {
                            ReadBook.requestWholeBookPageEstimate()
                        }
                        ConfigUpdateAction.RebuildWholeBookPageIndex ->
                            ReadBook.requestWholeBookPageEstimate()
                        ConfigUpdateAction.UpdateWholeBookPageDemand ->
                            ReadBook.updateWholeBookPageDemand()
                        ConfigUpdateAction.SubmitRenderTask,
                        ConfigUpdateAction.UpdatePageAnim -> Unit
                    }
                }
                if (refreshInlineImages && !themeRefreshScheduled) refreshInlineImagesThenReload()
                if (!refreshInlineImages && !themeRefreshScheduled &&
                    effect.actions.any(ConfigUpdateAction::invalidatesDirectReaderPages)
                ) {
                    rebuildDirectReaderPages()
                }
            }

            is ReadBookEffect.UpContent -> {
                publishReaderPageWindow()
                effect.success?.invoke()
                if (effect.relativePosition == 0) onUnhandledEffect(ReadBookEffect.UpSeekBar)
                if (effect.relativePosition == 0) viewModel.refreshSeekState()
            }

            is ReadBookEffect.UpPageAnim -> {
                ReadBook.prefetchEpubScrollLookahead()
                publishReaderPageWindow()
            }
            is ReadBookEffect.UpTime, is ReadBookEffect.UpBattery -> {
                // 时间/电量是烘进页眉页脚 decoration 的动态信息（`directReaderWindow` 里现建），
                // 必须重发窗口才会刷新；页表还没落地（装载期整窗占位）时也要强制重建。
                val index = directReaderPageIndex
                if (index != null && directReaderPages.isNotEmpty()) {
                    publishDirectReaderWindow(index)
                } else {
                    publishLoadingReaderWindow(force = true)
                }
            }
            is ReadBookEffect.UpSystemUiVisibility -> upSystemUiVisibility()
            is ReadBookEffect.PageAnimChanged -> {
                ReadBook.loadContent(false)
            }

            is ReadBookEffect.CancelSelect -> {
                dismissTextActionMenu()
                composeSelection = null
                composeSelectedText = null
                _composeSelectionCancels.tryEmit(Unit)
            }
            is ReadBookEffect.MenuImageStyleChanged -> rebuildDirectReaderPages()
            is ReadBookEffect.InvalidateReaderImage -> {
                activity.lifecycleScope.launch { replaceReaderImages(setOf(effect.source)) }
            }

            is ReadBookEffect.InvalidateReaderImages -> {
                activity.lifecycleScope.launch { replaceReaderImages(effect.sources) }
            }

            // ── Simple Activity-API effects ──
            is ReadBookEffect.ShowToast -> activity.toastOnUi(effect.message)
            is ReadBookEffect.LongToast -> activity.longToastOnUi(effect.message)
            is ReadBookEffect.SetBrightness -> {
                val lp = activity.window.attributes
                lp.screenBrightness = effect.value / 100f
                activity.window.attributes = lp
            }

            // ── 依赖 Launcher 的 Effect：由路由层处理，不在本类 ──

            // ── 查库 + 书签的 Effect：由 ViewModel 处理，不在本类 ──

            // ── Phase 2: ViewRefs-only effects ──
            is ReadBookEffect.UpSeekBar -> { /* no-op: Compose menu reads from state */
            }

            is ReadBookEffect.UpMenuView -> { /* no-op: Compose menu reads from state */
            }

            is ReadBookEffect.UpTextSelectAble -> Unit

            is ReadBookEffect.UpAloudState -> {
                readAloudPosition = null
                directReaderPageIndex?.let(::publishDirectReaderWindow)
            }

            is ReadBookEffect.RefreshBookContent -> {
                ReadBook.clearTextChapter()
                ReadBook.book?.let { viewModel.refreshContentDur(it) }
            }

            is ReadBookEffect.UpScreenTimeOut -> {
                upScreenTimeOut()
            }

            is ReadBookEffect.ToggleBrightnessAuto -> {
                val lp = activity.window.attributes
                if (effect.auto) {
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                } else {
                    lp.screenBrightness = effect.value / 100f
                }
                activity.window.attributes = lp
            }

            // ── Phase 4: Activity-dependent effects ──
            is ReadBookEffect.ToggleReadAloud -> onToggleReadAloud?.invoke() ?: toggleReadAloud()
            is ReadBookEffect.ToggleAutoPage -> onToggleAutoPage?.invoke() ?: toggleAutoPage()
            is ReadBookEffect.StopAutoPage -> onStopAutoPage?.invoke() ?: stopAutoPage()
            is ReadBookEffect.TextActionAloudPosition -> {
                ReadBook.updateReadingPosition(effect.chapterPosition)
                ReadBook.readAloud(chapterPosition = effect.chapterPosition)
            }

            is ReadBookEffect.TextActionSpeak -> speak(effect.text)
            is ReadBookEffect.NavigateToSearchResult -> {
                pendingSearchNavigation = effect
                val result = effect.result
                val currentInput = ReadBook.readerChapterInputWindow.current
                    ?.takeIf { it.chapter.index == result.chapterIndex }
                if (currentInput != null) {
                    resolveSearchNavigation(effect, currentInput)
                    publishReaderPageWindow()
                } else {
                    // 定位只对本次跳章有效；openChapter 成功仍未消费时放弃，
                    // 避免挂起导航在用户之后主动进入同一章时劫持阅读位置。
                    // 与老 View 实现一致，章节就绪后在这里兜底定位一次：即便本次章节输入
                    // 早于 pendingSearchNavigation 发布（readerChapterInputChanged 已经错过），
                    // 也能落在搜索词上。
                    ReadBook.openChapter(
                        result.chapterIndex,
                        // Search offsets may include a title prefix. The body offset is resolved
                        // after the cached chapter input has been published.
                        0,
                    ) {
                        pendingSearchNavigation?.let { navigation ->
                            pendingSearchNavigation = null
                            ReadBook.readerChapterInputWindow.current
                                ?.takeIf { it.chapter.index == navigation.result.chapterIndex }
                                ?.let { resolveSearchNavigation(navigation, it) }
                        }
                    }
                }
            }

            is ReadBookEffect.ExitSearch -> {
                pendingSearchNavigation = null
                searchSelection = null
                directReaderPageIndex?.let(::publishDirectReaderWindow)
            }

            is ReadBookEffect.ShowConfirmSkipToChapter -> {
                viewModel.onIntent(ReadBookIntent.ShowDialog(ReadBookDialog.ConfirmSkipToChapter))
            }
            is ReadBookEffect.ToggleDayNight -> {
                // Handled directly by ViewModel — effect not currently emitted
            }
            is ReadBookEffect.DownloadChapters -> {
                ReadBook.book?.let { book ->
                    activity.lifecycleScope.launch {
                        CacheBook.start(activity, book, effect.indices)
                    }
                }
            }

            // ── Other Activity operations ──
            is ReadBookEffect.SetOrientation -> {
                setOrientation()
            }
            is ReadBookEffect.BackupNow -> {
                Backup.autoBack(activity)
            }

            // Launcher-dependent effects — handled by route layer, ignored here
            is ReadBookEffect.OpenSourceEdit,
            is ReadBookEffect.OpenChapterList,
            is ReadBookEffect.OpenBookInfo,
            is ReadBookEffect.OpenSearch,
            is ReadBookEffect.ShowLogin,
            is ReadBookEffect.OpenWebView,
            is ReadBookEffect.RunSourceCustomButton,
            is ReadBookEffect.MenuSettingReplace,
            is ReadBookEffect.TextActionReplace,
            is ReadBookEffect.OpenReplaceEditor,
            is ReadBookEffect.MenuTocRegex,
            is ReadBookEffect.OpenFontFolderPicker,
            is ReadBookEffect.OpenBooksDirPicker,
            is ReadBookEffect.OpenReadStyleImagePicker,
            is ReadBookEffect.OpenReadStyleImagePickerForMode,
            is ReadBookEffect.OpenReadStyleImport,
            is ReadBookEffect.OpenReadStyleImportAsNew,
            is ReadBookEffect.OpenReadStyleExport,
            is ReadBookEffect.OpenReadStyleConfigsExport,
            is ReadBookEffect.OpenMenuCustomIconPicker,
            is ReadBookEffect.OpenTitleBarCustomIconPicker,
            is ReadBookEffect.OpenSystemTtsSettings,
            ReadBookEffect.OpenTtsEnginesAndVoices,
            ReadBookEffect.OpenTtsCache,
            is ReadBookEffect.OpenBookVoiceCasting,
            is ReadBookEffect.OpenAiChat,
            is ReadBookEffect.OpenReadAloudSubPage,
            is ReadBookEffect.OpenHighlightRuleImportPicker,
            is ReadBookEffect.OpenHighlightRuleExportPicker,
            is ReadBookEffect.TtsCacheCleared,
            is ReadBookEffect.ExportJson,
            // DB query + bookmark effects — handled by ViewModel, ignored here
            is ReadBookEffect.MenuChangeSource,
            is ReadBookEffect.MenuBookChangeSource,
            is ReadBookEffect.MenuChapterChangeSource,
            is ReadBookEffect.AddBookmark -> {
                // Handled by route/ViewModel — no-op here
            }

            is ReadBookEffect.UpBookmarkBadge -> directReaderPageIndex?.let(::publishDirectReaderWindow)
        }
    }

    fun updateReadAloudProgress(progress: ReadAloudProgress) {
        val current = ReadAloud.bookSession.state.value
        if (ReadBook.book?.bookUrl != progress.bookUrl || !BaseReadAloudService.isPlay() ||
            !progress.matches(current.book?.bookUrl, current.chapterIndex, current.generation)
        ) return
        val anchor = ReaderVisibleTextPosition(progress.chapterIndex, progress.chapterPosition)
        // 只更新朗读高亮锚点。可见页的移动由朗读服务驱动（moveToReadAloudPage →
        // moveToNextPage → upContent）与用户导航负责；这里若再按朗读位置 locate
        // 回迁可见页，进入阅读器时会把页面先拉回朗读所在的上一段（跨页段落的
        // locate 落在段落起始页），随后 curPageChanged 的跟随重启又跳回当前页。
        if (readAloudPosition == anchor) return
        readAloudPosition = anchor
        // 高亮在窗口发布时才计算绘制（directReaderWindow），锚点变化后必须重发布
        directReaderPageIndex?.let(::publishDirectReaderWindow)
    }

    fun setComposeVisibleBodyTextPositionProvider(
        provider: (() -> ReaderVisibleTextPosition?)?,
    ) {
        composeVisibleBodyTextPositionProvider = provider
    }

    private fun readAloudFromComposeVisibleStart(): Boolean {
        val position = composeVisibleBodyTextPositionProvider?.invoke() ?: return false
        // The Canvas window is normally kept on the logical current page. A crossing may
        // briefly expose a neighbor before its chapter becomes the active ReadBook chapter;
        // let the existing chapter-transition path handle that case rather than speaking
        // with mismatched chapter coordinates.
        if (position.chapterIndex != ReadBook.durChapterIndex) return false
        ReadBook.updateReadingPosition(position.chapterPosition)
        ReadBook.readAloud(chapterPosition = position.chapterPosition)
        return true
    }

    // ── Key handling ──

    private fun toggleReadAloud() {
        viewModel.onIntent(ReadBookIntent.StopAutoPage)
        when {
            !ReadBook.isCurrentBookReadAloud -> {
                if (!readAloudFromComposeVisibleStart()) ReadBook.readAloud()
            }

            BaseReadAloudService.pause -> {
                val restartFromVisibleStart = pageChanged && readAloudFromComposeVisibleStart()
                pageChanged = false
                if (!restartFromVisibleStart) ReadAloud.resume(activity)
            }

            else -> ReadAloud.pause(activity)
        }
    }

    private fun toggleAutoPage() {
        if (ReadBook.isCurrentBookReadAloud) ReadAloud.stop(activity)
        if (isAutoPage) {
            stopAutoPage()
        } else {
            viewModel.setAutoPage(true)
            onScreenOffTimerStart?.invoke()
        }
    }

    fun stopAutoPage() {
        if (isAutoPage) {
            viewModel.setAutoPage(false)
            viewModel.onIntent(ReadBookIntent.DismissSheet)
            onScreenOffTimerStart?.invoke()
        }
    }

    override fun toggleMenu() {
        viewModel.onIntent(ReadBookIntent.ToggleMenu)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuLayoutIsVisible) {
            return false
        }
        val longPress = event.repeatCount > 0
        when {
            isPrevKey(keyCode) -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            isNextKey(keyCode) -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeyPage(PageDirection.PREV, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeyPage(PageDirection.NEXT, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_PAGE_UP -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            KeyEvent.KEYCODE_PAGE_DOWN -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }

            KeyEvent.KEYCODE_SPACE -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }

            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }

            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (ReadBook.book != null) {
                    ReadBook.moveToNextChapter(true)
                }
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (ReadBook.book != null) {
                    ReadBook.moveToPrevChapter(upContent = true, toLast = false)
                }
                return true
            }
        }
        return false
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (volumeKeyPage(PageDirection.NONE, false)) {
                    return true
                }
            }
        }
        return false
    }

    override fun mouseWheelPage(direction: PageDirection) {
        if (menuLayoutIsVisible || !readSettingsGateway.currentSettings.mouseWheelPage) {
            return
        }
        keyPageDebounce(direction, mouseWheel = true, longPress = false)
    }

    private fun volumeKeyPage(direction: PageDirection, longPress: Boolean): Boolean {
        if (!readSettingsGateway.currentSettings.volumeKeyPage) {
            return false
        }
        if (!readSettingsGateway.currentSettings.volumeKeyPageOnPlay && BaseReadAloudService.isPlay()) {
            return false
        }
        handleKeyPage(direction, longPress)
        return true
    }

    override fun handleKeyPage(direction: PageDirection, longPress: Boolean) {
        if (readSettingsGateway.currentSettings.keyPageOnLongPress || direction == PageDirection.NONE) {
            keyPage(direction)
        } else {
            keyPageDebounce(direction, longPress = longPress)
        }
    }

    private fun updateComposeReaderBackground(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val generation = ++readerBackgroundLoadGeneration
        readerBackgroundLoadJob?.cancel()
        readerBackgroundLoadJob = activity.lifecycleScope.launch(IO) {
            val snapshot = ReadSessionState.loadBackground(widthPx, heightPx)
            withContext(Main.immediate) {
                if (generation != readerBackgroundLoadGeneration) return@withContext
                ReadSessionState.applyBackground(snapshot)
                updateReaderBackground(ReaderBackgroundState(
                    drawable = snapshot.drawable,
                    meanColorArgb = snapshot.meanColor,
                    revision = _readerBackground.value.revision + 1L,
                ))
            }
        }
    }

    /**
     * Completes a transition already animated by the Compose renderer.
     * 返回翻页后发布的页窗口（同步）；null 表示翻页被拒绝（边界/无内容）。
     * 滚动模式依赖这个同步返回在跨页帧内完成窗口替换与偏移折算，不走 StateFlow 往返。
     */
    fun completeComposePageTurn(
        direction: PageDirection,
        selectionTarget: ReaderPageId? = null,
    ): ReaderPageWindow? {
        if (directReaderPages.isEmpty()) return null
        val currentIndex = directReaderPageIndex ?: 0
        val delta = when (direction) {
            PageDirection.PREV -> -1
            PageDirection.NEXT -> 1
            PageDirection.NONE -> 0
        }
        val navigation = ReaderPageNavigator.move(directReaderPages, currentIndex, delta)
        if (delta == 0) return null
        val fromChapterIndex = directReaderPages[currentIndex].id.chapterIndex
        if (selectionTarget != null) {
            val target = navigation.window.current
            if (navigation.hitBoundary || target?.id != selectionTarget ||
                target.isPlaceholder || selectionTarget.chapterIndex != fromChapterIndex
            ) return null
        }
        // 部分排版章节的护栏：本章还有没成型的页，窗口里的"下一页"其实已经是下一章，
        // 翻过去会跳过本章剩余内容（旧 `isLastIndexCurrent` 拒绝）；倒退进还没排完的
        // 上一章同理（旧 `moveToPrev` 的 `prevChapter.isCompleted == false`）。
        if (!ReaderPartialPagePolicy.allowsChapterMove(
                fromChapterIndex = fromChapterIndex,
                targetChapterIndex = navigation.window.current?.id?.chapterIndex
                    ?: fromChapterIndex,
                fromChapterStreaming = fromChapterIndex in directReaderStreamingChapters,
                targetChapterStreaming = navigation.window.current?.id?.chapterIndex
                    ?.let { it in directReaderStreamingChapters } == true,
            )
        ) return null
        if (navigation.hitBoundary) {
            return crossComposeChapterBoundary(currentIndex, delta)
        }
        val oldChapterIndex = fromChapterIndex
        val newChapterIndex = navigation.window.current?.id?.chapterIndex ?: oldChapterIndex
        // 页表已经跨进邻章时按页表切章；若书已停在目标章（上次翻页切了章而页表尚未
        // 同步），不再推进一次，否则会整体跳过一章。
        val alreadyAtNewChapter = ReadBook.durChapterIndex == newChapterIndex
        val chapterChanged = when {
            alreadyAtNewChapter -> true
            newChapterIndex > oldChapterIndex -> ReadBook.moveToNextChapter(
                upContent = false,
                upContentInPlace = false,
            )
            newChapterIndex < oldChapterIndex -> ReadBook.moveToPrevChapter(
                upContent = false,
                toLast = true,
                upContentInPlace = false,
            )
            else -> true
        }
        if (!chapterChanged) return null
        // 占位页没有真实章内位置：moveToNextChapter/PrevChapter 已把 durChapterPos
        // 设为目标章落点（首页 0 / 上一章末页 lastPageStart），提交会把它覆盖成 0。
        if (!directReaderPages[navigation.pageIndex].isPlaceholder) {
            commitManualReaderPage(navigation.pageIndex)
        }
        val window = publishDirectReaderWindow(navigation.pageIndex)
        pageChanged = true
        viewModel.startBackupJob()
        return window
    }

    /**
     * 翻页放行业务条件，对照旧 View `ReadView.hasNextChapter()` / `hasPrevChapter()`：
     * 只看书里业务上还有没有邻章，与邻章是否已完成 Canvas 排版无关。邻章未排版时
     * [completeComposePageTurn] 会走 [crossComposeChapterBoundary] 预置加载占位页
     * 或直接启动该章排版。放行条件不能用 window.next != null：未落页的窗口期里它为 null，
     * 会把装载挡掉，只剩"没有下一页"提示。
     */
    fun hasNextComposeChapter(): Boolean =
        ReadBook.durChapterIndex < ReadBook.simulatedChapterSize - 1

    fun hasPreviousComposeChapter(): Boolean = ReadBook.durChapterIndex > 0

    /**
     * 触边界提示，对照旧 `PageDelegate` 的 Snackbar（`LENGTH_SHORT` + `if (!snackBar.isShown)`）：
     * 由阅读页的 SnackbarHost 呈现，1.5s 内只发一次，避免连点连弹。
     */
    fun showComposePageBoundary(direction: ReaderTurnDirection) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastBoundaryMessageAt < boundaryMessageIntervalMillis) return
        lastBoundaryMessageAt = now
        _composeBoundaryMessages.tryEmit(
            activity.getString(
                when (direction) {
                    ReaderTurnDirection.PREVIOUS -> R.string.no_prev_page
                    ReaderTurnDirection.NEXT -> R.string.no_next_page
                },
            ),
        )
    }

    /**
     * 章节边界而邻章未分页：滚入"加载中"占位页并触发装载（对照 shutiao 的占位页
     * 滚动继续语义）。占位页插入 directReaderPages 并正常发布——装载期间页码、
     * 反向跨页、进度保持一致；分页批次落地时同 id 真实页替换，重建后占位页自然
     * 消失，locate 按 durChapterPos 落到目标章（下一章首页/上一章末页）。
     */
    private fun crossComposeChapterBoundary(currentIndex: Int, delta: Int): ReaderPageWindow? {
        val fromChapterIndex = directReaderPages[currentIndex].id.chapterIndex
        val targetChapterIndex = fromChapterIndex + delta
        // 部分排版章节的护栏（旧 `isLastIndexCurrent` / `moveToPrev` 的 `isCompleted` 检查）：
        // 本章还有没成型的页就不能向前越过，上一章还没排完就不能倒退进去——尾部承接页会给出反馈。
        if (!ReaderPartialPagePolicy.allowsChapterMove(
                fromChapterIndex = fromChapterIndex,
                targetChapterIndex = targetChapterIndex,
                fromChapterStreaming = fromChapterIndex in directReaderStreamingChapters,
                targetChapterStreaming = targetChapterIndex in directReaderStreamingChapters,
            )
        ) return null
        // 已处于该章占用状态（书已推进到目标章，页表却还停在上一章）：这不代表翻页应当
        // 被丢弃，而是目标章的排版还没落地。旧 View 里这一类边界由 moveToNextChapter 的
        // 装载/重绘承接；这里补一次发布请求让该章排版推进，翻页结果由分页批次发布。
        if (ReadBook.durChapterIndex == targetChapterIndex) {
            publishReaderPageWindow()
            return null
        }
        // 占位页是死端：邻章装载完成前不允许从占位页继续向更远处串章
        // （正常路径下占位页已由 ensureBoundaryPlaceholderPages 预置，不会走到这里）。
        if (directReaderPages[currentIndex].isPlaceholder) return null
        val moved = if (delta > 0) {
            ReadBook.moveToNextChapter(upContent = false, upContentInPlace = false)
        } else {
            ReadBook.moveToPrevChapter(upContent = false, toLast = true, upContentInPlace = false)
        }
        if (!moved) return null
        // moveToNext/PrevChapter promotes a warm ReaderChapterInput without asking the
        // renderer to redraw. When its Canvas pages are already cached, use them directly.
        // Previously this path always appended a placeholder, causing a visible "loading"
        // flash even though the next/previous chapter could be rendered immediately.
        directReaderPages
            .indexOfFirst { page ->
                page.id.chapterIndex == targetChapterIndex && !page.isPlaceholder
            }
            .takeIf { it >= 0 }
            ?.let {
                val targetIndex = ReaderPageNavigator.locate(
                    directReaderPages,
                    targetChapterIndex,
                    ReadBook.durChapterPos,
                )
                directReaderPageIndex = targetIndex
                val window = publishDirectReaderWindow(targetIndex)
                pageChanged = true
                viewModel.startBackupJob()
                return window
            }
        // ReadBook 已把缓存过的邻章输入提为当前，但它的 Canvas 页可能还在后台成形：启动该章
        // 排版，本次翻页由下面的"加载数据中…"占位页承接（对照旧 View
        // `TextPageFactory.nextPage/prevPage` 在邻章还没有页时给出兜底页）。
        if (ReadBook.readerChapterInputWindow.current?.chapter?.index == targetChapterIndex) {
            publishReaderPageWindow()
        }
        val placeholder = placeholderReaderPage(targetChapterIndex) ?: return null
        val pages = directReaderPages.toMutableList()
        pages.add(placeholder)
        pages.sortWith(compareBy({ it.id.chapterIndex }, { it.id.pageIndex }))
        directReaderPages = pages
        // 不提交进度：moveToNextChapter/PrevChapter 已把 durChapterPos 设为
        // 目标章的落点（首页 0 / 末页 lastPageStart），commit 会覆盖上一章的取值。
        val placeholderIndex = pages.indexOfFirst { it === placeholder }
        directReaderPageIndex = placeholderIndex
        val window = publishDirectReaderWindow(placeholderIndex)
        pageChanged = true
        viewModel.startBackupJob()
        return window
    }

    /**
     * 内容装载前的整窗占位：窗口里只有消息页（`ReadBook.msg` 优先，其次"加载数据中…"），
     * 点击/菜单走画布正常路径。
     */
    private fun publishLoadingReaderWindow(force: Boolean = false) {
        // 文案变化（"加载中…" → "加载正文出错…"）必须重绘，否则错误消息会停在上一帧的加载文案上。
        val text = ReadBook.msg ?: activity.getString(R.string.data_loading)
        val current = _readerPageWindow.value.current
        // force：时间/电量这类"烘进 decoration 的动态信息"变化时必须重建，否则这条幂等判据
        // 会让装载期的页眉页脚一直停在旧时间/旧电量。
        if (!force &&
            current?.isPlaceholder == true &&
            current.id.chapterIndex == ReadBook.durChapterIndex &&
            current.text == text
        ) return
        val page = ReadBook.msg?.let(::readerMessagePage)
            ?: placeholderReaderPage(ReadBook.durChapterIndex)
            ?: return
        updateReaderPageWindow(ReaderPageWindow(current = page))
    }

    /** 未装载章节的占位页：一屏居中的"加载数据中…"，几何与普通页一致以保持滚动连续。 */
    private fun placeholderReaderPage(chapterIndex: Int): ReaderPage? = centeredReaderMessagePage(
        id = ReaderPageId(chapterIndex, 0),
        text = activity.getString(R.string.data_loading),
        chapterTitle = readerChapterTitle(chapterIndex),
    )

    /**
     * 消息页（`ReadBook.msg`：正在加载 / 正文出错 / 目录更新中等），对照旧 View
     * `TextPage(text = msg)`：文案即消息、标题取 `TextPage.title` 的默认值。
     */
    private fun readerMessagePage(message: String): ReaderPage? = centeredReaderMessagePage(
        id = ReaderPageId(ReadBook.durChapterIndex, 0),
        text = message,
        chapterTitle = activity.getString(R.string.data_loading),
    )

    /**
     * 章末第三槽的"继续滑动以加载下一章…"提示页，对照旧 View `TextPageFactory.nextPlusPage`
     * 在下一章还没有第二页（只有一页，或该章还没排完）时给出的 `R.string.keep_swipe_tip` 页。
     */
    private fun swipeTipReaderPage(slotId: ReaderPageId): ReaderPage? = centeredReaderMessagePage(
        id = slotId,
        text = activity.getString(R.string.keep_swipe_tip),
        chapterTitle = readerChapterTitle(slotId.chapterIndex),
    )

    /**
     * 消息页的章节标题，对照旧 View `TextPage(title = it.title)`：归属章正文已缓存时用它的
     * 显示标题，否则退回 `TextPage.title` 的默认值（同样是 `R.string.data_loading`）。
     */
    private fun readerChapterTitle(chapterIndex: Int): String = listOfNotNull(
        ReadBook.readerChapterInputWindow.previous,
        ReadBook.readerChapterInputWindow.current,
        ReadBook.readerChapterInputWindow.next,
    ).firstOrNull { it.chapter.index == chapterIndex }?.displayTitle
        ?: activity.getString(R.string.data_loading)

    /**
     * 整屏居中的消息页（对照旧 View `TextPage.format()` 的 `isMsgPage` 分支）：页高取内容区
     * 高度、`StaticLayout` 折行后逐行居中、整块在内容区垂直居中，因此滚动模式下它的堆叠
     * 高度与普通页一致。
     */
    private fun centeredReaderMessagePage(
        id: ReaderPageId,
        text: String,
        chapterTitle: String,
    ): ReaderPage? {
        val viewport = layoutController.viewport.value ?: return null
        val paginationStyle = LegacyReaderPaginationStyleFactory.create()
        // 旧 TextPage.format 与正文共用 ChapterProvider 的内容区。系统栏、阅读边距、
        // 页眉页脚都要计入，避免当前页切到提示页时滚动视口突然变大。
        val contentLeft = (viewport.contentPadding.left + paginationStyle.paddingLeftPx).toFloat()
        val contentRight = (viewport.widthPx - viewport.contentPadding.right -
                paginationStyle.paddingRightPx).toFloat()
        val contentTop = viewport.contentPadding.top + paginationStyle.paddingTopPx +
                LegacyReaderPageDecorationFactory.headerExtentPx()
        val contentBottom = viewport.heightPx - viewport.contentPadding.bottom -
                paginationStyle.paddingBottomPx - LegacyReaderPageDecorationFactory.footerExtentPx()
        val contentWidth = contentRight - contentLeft
        if (contentBottom <= contentTop || contentWidth < 1f) return null
        val lineHeight = paginationStyle.bodyTextHeightPx
        val layout = StaticLayout.Builder
            .obtain(
                text,
                0,
                text.length,
                paginationStyle.bodyPaint,
                contentWidth.toInt()
            )
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1f)
            .setIncludePad(false)
            .build()
        val blockTop = contentTop +
                ((contentBottom - contentTop - layout.height) / 2f).coerceAtLeast(0f)
        val elements = (0 until layout.lineCount).map { lineIndex ->
            val lineTop = blockTop + layout.getLineTop(lineIndex)
            val lineWidth = layout.getLineMax(lineIndex)
            val x = contentLeft +
                    ((contentWidth - lineWidth) / 2f).coerceAtLeast(0f)
            ReaderElement.Text(
                bounds = ReaderRect(x, lineTop, x + lineWidth, lineTop + lineHeight),
                baselinePx = blockTop + layout.getLineBaseline(lineIndex),
                value = text.substring(
                    layout.getLineStart(lineIndex),
                    layout.getLineEnd(lineIndex)
                ),
                style = paginationStyle.bodyStyle,
                selected = false,
                emphasized = true,
                chapterPosition = 0,
                paragraphIndex = -1,
            )
        }
        val page = ReaderPage(
            id = id,
            chapterTitle = chapterTitle,
            text = text,
            widthPx = viewport.widthPx,
            heightPx = viewport.heightPx,
            contentTopPx = contentTop,
            contentBottomPx = contentBottom,
            contentLeftPx = contentLeft,
            contentRightPx = contentRight,
            elements = elements,
            revision = 1L,
            scrollExtentPx = contentBottom - contentTop,
            isPlaceholder = true,
        )
        // 旧 View 里消息页/占位页就是普通 TextPage（`TextPageFactory` 直接返回），
        // `PageView.setContent` 照常 `setProgress` → 页眉页脚、页码都在。这里同样给它们
        // 生成 decoration，否则画布只画 `page.decoration`（空）→ 这些页的 chrome 整体消失。
        return page.copy(
            decoration = LegacyReaderPageDecorationFactory.create(
                page = page,
                chapterPageCount = directReaderChapterPageCounts[page.id.chapterIndex] ?: 0,
                time = viewModel.pageTime,
                batteryPercent = viewModel.pageBatteryPercent,
                hasBookmark = false,
                contentPaddingLeftPx = viewport.contentPadding.left,
                contentPaddingTopPx = viewport.contentPadding.top,
                contentPaddingRightPx = viewport.contentPadding.right,
                contentPaddingBottomPx = viewport.contentPadding.bottom,
            ),
        )
    }

    private fun keyPageDebounce(
        direction: PageDirection,
        mouseWheel: Boolean = false,
        longPress: Boolean
    ) {
        if (longPress) {
            return
        }
        nextPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        prevPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        when (direction) {
            PageDirection.NEXT -> nextPageDebounce.invoke()
            PageDirection.PREV -> prevPageDebounce.invoke()
            else -> {}
        }
    }

    private fun keyPage(direction: PageDirection) {
        val composeDirection = when (direction) {
            PageDirection.PREV -> ReaderTurnDirection.PREVIOUS
            PageDirection.NEXT -> ReaderTurnDirection.NEXT
            PageDirection.NONE -> null
        }
        if (directReaderPages.isNotEmpty() && composeDirection != null &&
            _composePageTurns.tryEmit(composeDirection)
        ) return
        completeComposePageTurn(direction)
    }

    private fun upScreenTimeOut() {
        val keepLightPrefer = readSettingsGateway.currentSettings.keepLight.toLongOrNull() ?: 0L
        screenTimeOut = keepLightPrefer * 1000L
        screenOffTimerStartInternal()
    }

    private fun applyReadBrightness() {
        val lp = activity.window.attributes
        lp.screenBrightness = if (ReadBookConfig.brightnessAuto) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else {
            ReadBookConfig.readBrightness / 100f
        }
        activity.window.attributes = lp
    }

    private fun restoreActivityWindowState() {
        activity.requestedOrientation = originalRequestedOrientation
        val lp = activity.window.attributes
        lp.screenBrightness = originalScreenBrightness
        activity.window.attributes = lp
        keepScreenOn(originalKeepScreenOn)
        handler.removeCallbacks(screenOffRunnable)
    }

    private fun screenOffTimerStartInternal() {
        handler.post {
            if (screenTimeOut < 0) {
                keepScreenOn(true)
                return@post
            }
            val t = screenTimeOut - activity.sysScreenOffTime
            if (t > 0) {
                keepScreenOn(true)
                handler.removeCallbacks(screenOffRunnable)
                handler.postDelayed(screenOffRunnable, screenTimeOut)
            } else {
                keepScreenOn(false)
            }
        }
    }

    private fun keepScreenOn(on: Boolean) {
        val isScreenOn =
            (activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        if (on == isScreenOn) return
        if (on) {
            activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun registerTimeBatteryReceiver() {
        if (timeBatteryReceiverRegistered) return
        ContextCompat.registerReceiver(
            activity, timeBatteryReceiver, timeBatteryReceiver.filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        timeBatteryReceiverRegistered = true
    }

    private fun unregisterTimeBatteryReceiver() {
        if (!timeBatteryReceiverRegistered) return
        activity.unregisterReceiver(timeBatteryReceiver)
        timeBatteryReceiverRegistered = false
    }

    private fun isPrevKey(keyCode: Int): Boolean {
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) {
            return false
        }
        val prevKeysStr = viewModel.readPreferences.value.prevKeys
        return prevKeysStr.split(",").contains(keyCode.toString())
    }

    private fun isNextKey(keyCode: Int): Boolean {
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) {
            return false
        }
        val nextKeysStr = viewModel.readPreferences.value.nextKeys
        return nextKeysStr.split(",").contains(keyCode.toString())
    }

    fun setOrientation() {
        when (readSettingsGateway.currentSettings.screenOrientation) {
            "0" -> activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            "1" -> activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "2" -> activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            "3" -> activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
            "4" -> activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            "5" -> activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        }
    }

}

internal fun isReaderOpeningSessionStale(
    routeBookUrl: String?,
    currentBookUrl: String?,
    isRouteInitialized: Boolean,
): Boolean {
    if (isRouteInitialized) return false
    val expected = routeBookUrl?.takeIf { it.isNotBlank() } ?: return false
    return currentBookUrl != expected
}

private fun ConfigUpdateAction.invalidatesDirectReaderPages(): Boolean = when (this) {
    ConfigUpdateAction.UpdateStyle,
    ConfigUpdateAction.ReloadContent,
    ConfigUpdateAction.RelayoutContent,
    ConfigUpdateAction.UpdateContent,
    ConfigUpdateAction.UpdateChapterStyle,
    ConfigUpdateAction.InvalidateTextPage,
    ConfigUpdateAction.UpdateLayout -> true
    ConfigUpdateAction.UpdateSystemUi,
    ConfigUpdateAction.UpdateBackground,
    ConfigUpdateAction.UpdateBackgroundAlpha,
    ConfigUpdateAction.UpdatePageSlopSquare,
    ConfigUpdateAction.RefreshInlineImages,
    ConfigUpdateAction.RebuildWholeBookPageIndex,
    ConfigUpdateAction.UpdateWholeBookPageDemand,
    ConfigUpdateAction.SubmitRenderTask,
    ConfigUpdateAction.UpdatePageAnim -> false
}

data class ReaderBackgroundState(
    val drawable: Drawable? = null,
    val meanColorArgb: Int = 0,
    val revision: Long = 0L,
)


data class TextMenuState(
    val selectedText: String,
    val startX: Int,
    val startTopY: Int,
    val startBottomY: Int,
    val endX: Int,
    val endBottomY: Int,
    val items: List<ActionMenuItem>,
)

data class ActionMenuItem(
    val id: Int,
    val title: String,
    val iconDrawable: android.graphics.drawable.Drawable? = null,
    val intent: Intent? = null,
    val showState: Int = 0 // 0: 一级, 1: 折叠, 2: 隐藏
) {
    val enabled: Boolean
        get() = showState == 0

    val uniqueId: String
        get() = if (intent != null) {
            val comp = intent.component
            if (comp != null) "${comp.packageName}/${comp.className}" else title
        } else {
            when (id) {
                R.id.menu_copy -> "menu_copy"
                R.id.menu_share_str -> "menu_share_str"
                R.id.menu_browser -> "menu_browser"
                R.id.menu_aloud -> "menu_aloud"
                R.id.menu_bookmark -> "menu_bookmark"
                R.id.menu_mark -> "menu_mark"
                R.id.menu_dict -> "menu_dict"
                R.id.menu_external_dict -> "menu_external_dict"
                R.id.menu_replace -> "menu_replace"
                R.id.menu_edit -> "menu_edit"
                R.id.menu_ai_clean -> "menu_ai_clean"
                R.id.menu_ai_rewrite -> "menu_ai_rewrite"
                R.id.menu_extend_selection -> "menu_extend_selection"
                R.id.menu_search_content -> "menu_search_content"
                R.id.menu_insert_bgm_before -> "menu_insert_bgm_before"
                R.id.menu_insert_bgm_after -> "menu_insert_bgm_after"
                else -> id.toString()
            }
        }
}

data class SelectionMenuConfigItem(
    val id: String,
    val enabled: Boolean? = null,
    val showState: Int? = null
)

/**
 * 将阅读器系统栏显隐与状态栏/导航栏图标明暗应用到宿主窗口。
 *
 * API 30+ 仅走 [WindowInsetsControllerCompat]，不再回写已废弃的 `decorView.systemUiVisibility`，
 * 避免在 edge-to-edge 窗口上残留 `IMMERSIVE_STICKY` 或覆盖 `APPEARANCE_LIGHT_STATUS_BARS`。
 * 阅读器按当前阅读背景计算同一图标明暗，并同时应用到状态栏与导航栏，避免导航栏残留外壳图标色。
 */
internal fun applyReaderSystemBars(
    activity: Activity,
    isInMultiWindow: Boolean,
    toolBarHide: Boolean,
    hideStatusBar: Boolean,
    hideNavigationBar: Boolean,
    lightStatusBar: Boolean,
) {
    val window = activity.window
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val hideAny = toolBarHide && (hideStatusBar || hideNavigationBar)
        controller.systemBarsBehavior = if (hideAny) {
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
        if (toolBarHide && hideNavigationBar) {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
        if (toolBarHide && hideStatusBar) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        controller.isAppearanceLightStatusBars = lightStatusBar
        controller.isAppearanceLightNavigationBars = lightStatusBar
        return
    }

    @Suppress("DEPRECATION")
    run {
        var flag = (View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_IMMERSIVE
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        if (!isInMultiWindow) {
            flag = flag or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
        if (hideNavigationBar) {
            flag = flag or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (toolBarHide) {
                flag = flag or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            }
        }
        if (hideStatusBar && toolBarHide) {
            flag = flag or View.SYSTEM_UI_FLAG_FULLSCREEN
        }
        window.decorView.systemUiVisibility = flag
    }
    WindowCompat.getInsetsController(window, window.decorView).run {
        isAppearanceLightStatusBars = lightStatusBar
        isAppearanceLightNavigationBars = lightStatusBar
    }
}
