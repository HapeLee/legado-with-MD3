package io.legado.app.ui.book.changesource

import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.SearchRepository
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.settings.ChangeSourceSettings
import io.legado.app.domain.usecase.BookSearchControl
import io.legado.app.domain.usecase.ChangeSourceCatalog
import io.legado.app.domain.usecase.ChangeSourceSearchEvent
import io.legado.app.domain.usecase.ChangeSourceSearchUseCase
import io.legado.app.domain.usecase.ChangeSourceSessionMigration
import io.legado.app.domain.usecase.SourceSearchOutcome
import io.legado.app.model.webBook.ChangeSourceChapterRequests
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** 书架主键区分同名副本。忽略临时阅读、更新失败等会改变的状态位。 */
internal fun changeSourceBookSessionKey(book: Book): String =
    "book:${book.type and BookType.allBookTypeLocal}:${book.origin.length}:${book.origin}${book.bookUrl}"

internal fun changeSourceChapterSessionKey(
    book: Book,
    chapterIndex: Int,
    chapterTitle: String,
): String {
    val owner = changeSourceBookSessionKey(book)
    return "chapter:$chapterIndex:${owner.length}:$owner:${chapterTitle.trim()}"
}

internal fun SearchBook.needsEnrichment(settings: ChangeSourceSettings): Boolean {
    val wantToc = settings.loadToc
    val wantWordCount = settings.loadWordCount
    if (!settings.loadInfo && !wantToc && !wantWordCount) return false
    val needsInfo = settings.loadInfo &&
        (tocUrl.isBlank() || latestChapterTitle.isNullOrBlank())
    val hasMatchText = chapterWordCountText?.trimStart()?.startsWith("[") == true
    val needsToc = (wantToc && !hasMatchText) ||
        (wantWordCount && needsChapterWordCountRefresh())
    return needsInfo || needsToc
}

private fun SearchBook.withoutChapter() = copy(chapterWordCountText = null, chapterWordCount = -1)

internal data class MatchTarget(
    val index: Int,
    val title: String?,
    val count: Int,
    val useProgress: Boolean,
    val mode: ChapterMatchMode,
)

internal class SourceView(var key: String, var target: MatchTarget) {
    val state = MutableStateFlow(ChangeSourceSearchSessionState(sessionKey = key))
    var rows = ChangeSourceResults()

    fun resetFrom(other: SourceView) {
        val current = other.rows.snapshot()
        val share = other !== this && target == other.target
        rows = ChangeSourceResults()
        current.forEach { rows.put(if (share) it.book else it.book.withoutChapter()) }
    }
}

data class ChangeSourceSearchSessionState(
    val sessionKey: String = "",
    val bookUrl: String = "",
    val isSearching: Boolean = false,
    val isPaused: Boolean = false,
    val isCancelled: Boolean = false,
    val processedSources: Int = 0,
    val totalSources: Int = 0,
    val prioritySourceCount: Int = 0,
    val currentSourceName: String = "",
    val results: ImmutableList<ChangeSourceRow> = persistentListOf(),
    val emptyScopeName: String? = null,
    val errorMessage: String? = null,
    val errorVersion: Long = 0,
)

/**
 * 应用级换源搜索会话管理器。
 *
 * 换源/单章换源的搜索任务不再挂在页面 ViewModel 的 viewModelScope 上，而是由这里持有：
 * 关闭换源 Sheet、跳到别的页面后仍继续跑；重新打开同一本书的换源页时直接接回进度和结果。
 * 支持手动暂停 / 继续 / 取消，并维护当前书籍最近扫描出的有效书源名单用于优先扫描。
 */
class ChangeSourceSearchSessionManager(
    private val changeSourceSearchUseCase: ChangeSourceSearchUseCase,
    private val searchRepository: SearchRepository,
    private val changeSourceSettingsGateway: ChangeSourceSettingsGateway,
    private val validSourceCache: ChangeSourceValidSourceCache,
) : ChangeSourceSessionMigration {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = ConcurrentHashMap<String, SessionRuntime>()
    private val sessionLock = Any()
    private val errorVersion = AtomicLong(0)
    private val writes = Mutex()

    override suspend fun reassign(oldBook: Book, newBook: Book) {
        val oldKey = changeSourceBookSessionKey(oldBook)
        val newKey = changeSourceBookSessionKey(newBook)
        if (oldKey == newKey) return
        withContext(Dispatchers.IO) {
            writes.withLock {
                synchronized(sessionLock) {
                    sessions.remove(oldKey)?.let { runtime ->
                        clearSession(newKey)
                        synchronized(runtime) {
                            runtime.key = newKey
                            runtime.main.key = newKey
                            runtime.chapter = null
                            runtime.active = runtime.main
                            runtime.oldBook = newBook
                            runtime.activeOrigin = newBook.origin
                            sessions[newKey] = runtime
                            runtime.publishPending()
                        }
                    }
                }
                validSourceCache.reassign(oldKey, newKey)
            }
        }
    }

    fun stateFlow(key: String): StateFlow<ChangeSourceSearchSessionState> {
        val runtime = session(key)
        return runtime.view(key).state.asStateFlow()
    }

    private fun find(key: String): SessionRuntime? = sessions[key] ?:
        if (key.startsWith(CHAPTER_KEY_PREFIX)) sessions.values.firstOrNull { it.chapter?.key == key } else null

    fun hasSession(key: String): Boolean = find(key) != null

    fun session(key: String): SessionRuntime {
        return find(key) ?: throw IllegalStateException("换源搜索会话不存在: $key")
    }

    fun getOrCreateSession(
        key: String,
        book: Book,
        bookName: String,
        bookAuthor: String,
        fromReadBookActivity: Boolean,
        chapterIndex: Int? = null,
        chapterTitle: String? = null,
        activeOrigin: String = book.origin,
    ): SessionRuntime {
        synchronized(sessionLock) {
            // 一个书籍身份只拥有一个扫描。单章 key 仅标识一个独立的匹配视图。
            val ownerKey = if (key.startsWith(CHAPTER_KEY_PREFIX)) {
                changeSourceBookSessionKey(book)
            } else key
            val existing = sessions[ownerKey]
            val runtime = existing ?: SessionRuntime(
                key = ownerKey,
                oldBook = book,
                bookName = bookName,
                bookAuthor = bookAuthor.replace(AppPattern.authorRegex, "").trim(),
                fromReadBookActivity = fromReadBookActivity,
                chapterIndex = null,
                chapterTitle = null,
            )
            val settings = changeSourceSettingsGateway.currentSettings
            synchronized(runtime) {
                runtime.oldBook = book
                runtime.lastAccessTime = System.currentTimeMillis()
                runtime.activeOrigin = activeOrigin
                val target = MatchTarget(
                    chapterIndex ?: book.durChapterIndex, (chapterTitle ?: book.durChapterTitle)?.trim(),
                    book.totalChapterNum, fromReadBookActivity || !book.durChapterTitle.isNullOrBlank() ||
                        book.durChapterIndex > 0 || chapterIndex != null, settings.chapterMatchMode,
                )
                if (key != ownerKey && runtime.chapter?.key != key) {
                    runtime.chapter = SourceView(key, target).apply { resetFrom(runtime.main) }
                }
                runtime.select(key, target)
                runtime.publishPending()
                if (existing == null) {
                    sessions[ownerKey] = runtime
                    refreshAndSearch(key)
                } else if (!runtime.status.isCancelled && runtime.conditionsChanged(settings)) {
                    refreshAndSearch(key)
                } else if (!runtime.status.isCancelled && runtime.needsEnrichment(settings)) {
                    enrichReturnedResults(key)
                }
            }
            evictOldSessionsLocked(keepKey = ownerKey)
            return runtime
        }
    }

    private fun evictOldSessionsLocked(keepKey: String) {
        if (sessions.size <= MAX_SESSIONS) return
        val candidates = sessions.values
            .filter {
                it.key != keepKey && it.idle
            }
            .sortedBy { it.lastAccessTime }
        candidates.take(sessions.size - MAX_SESSIONS).forEach { runtime ->
            synchronized(runtime) {
                if (runtime.idle) {
                    sessions.remove(runtime.key, runtime)
                }
            }
        }
    }

    fun startSearch(key: String) {
        val runtime = find(key) ?: return
        launchInSession(runtime) {
            ChangeSourceChapterRequests.clear()
            startSearchInternal(runtime, changeSourceSettingsGateway.currentSettings, force = true)
        }
    }

    fun startSearch(key: String, origin: String) {
        val runtime = find(key) ?: return
        // 单源重扫只用于刷新这一条来源的结果，不能把整本书的「书源总数/已搜索」
        // 汇总永久改成 1/1；扫描结束后恢复整轮统计。
        val previousSummary = runtime.state.value.let {
            it.processedSources to it.totalSources
        }
        launchInSession(runtime) {
            val source = searchRepository.getBookSourcePart(origin) ?: return@launchInSession
            try {
                ChangeSourceChapterRequests.clear()
                startSearchInternal(runtime, changeSourceSettingsGateway.currentSettings, listOf(source))
            } finally {
                val (processed, total) = previousSummary
                if (total > 0) {
                    runtime.whileCurrent {
                        runtime.status = runtime.status.copy(
                            processedSources = processed,
                            totalSources = total,
                        )
                    }
                }
            }
        }
    }

    private suspend fun startSearchInternal(
        runtime: SessionRuntime,
        settings: ChangeSourceSettings,
        selectedSources: List<BookSourcePart>? = null,
        force: Boolean = false,
    ) {
        val searchScope = BookSearchScope(settings.searchScope)
        val author = if (settings.checkAuthor) runtime.bookAuthor else ""
        val reset = selectedSources == null && (force || author != runtime.checkedAuthor)
        val dbBooks = if (reset && !force) {
            searchRepository.findChangeSourceBooks(runtime.bookName, author)
        } else emptyList()
        currentCoroutineContext().ensureActive()
        val sources = selectedSources ?: changeSourceSearchUseCase.sources(searchScope)
        val allowed = sources.mapTo(hashSetOf()) { it.bookSourceUrl }
        val parts = runtime.whileCurrent {
            if (selectedSources == null) {
                if (reset) {
                    // 手动刷新保留旧结果，直到对应源明确返回未找到。
                    if (!force || author != runtime.checkedAuthor) {
                        runtime.main.rows = ChangeSourceResults()
                        runtime.chapter?.rows = ChangeSourceResults()
                    }
                    runtime.catalog = ChangeSourceCatalog()
                    runtime.completed.clear()
                    // Room 的旧结果没有章节身份，不能沿用上次的匹配或字数。
                    dbBooks.forEach { runtime.put(it.withoutChapter(), null) }
                } else {
                    // 缩小范围期间开启的选项，也应补齐重新进入范围的旧行。
                    runtime.pendingEnrich = true
                }
                runtime.checkedAuthor = author
                runtime.searchScope = settings.searchScope
                runtime.allowed = allowed.takeUnless { searchScope.isAll }
            }
            runtime.publishPending()
            if (selectedSources != null) sources else sources.filterNot { it.bookSourceUrl in runtime.completed }
        }
        if (sources.isNotEmpty() && parts.isEmpty()) {
            runtime.whileCurrent {
                runtime.status = runtime.status.copy(processedSources = sources.size, totalSources = sources.size)
            }
            return
        }
        val tracker = ScanTracker()
        val history = withContext(Dispatchers.IO) {
            writes.withLock { validSourceCache.getSearchHistory(runtime.key) }
        }
        val target = runtime.whileCurrent {
            runtime.requestedSettings = settings
            runtime.active.target.also { runtime.requestedTarget = it }
        }
        collectSearchEvents(
            runtime = runtime,
            events = changeSourceSearchUseCase.search(
                name = runtime.bookName,
                author = runtime.bookAuthor,
                parts = parts,
                oldBook = runtime.oldBook,
                fromReadBookActivity = target.useProgress,
                chapterIndex = target.index,
                chapterTitle = target.title,
                control = runtime.control,
                prioritizedSourceUrls = history.foundOrigins,
                deprioritizedSourceUrls = history.notFoundOrigins,
                activeOrigin = runtime.activeOrigin,
                settings = settings.copy(chapterMatchMode = target.mode),
                catalog = runtime.catalog,
            ),
            emptyScope = searchScope,
            tracker = tracker,
            target = target,
            alreadyScanned = sources.size - parts.size,
        )
        val owner = currentCoroutineContext()[Job]
        withContext(Dispatchers.IO) {
            writes.withLock {
                ensureActive()
                if (runtime.job !== owner) return@withLock
                validSourceCache.recordScanResult(
                    runtime.key, tracker.successfulOrigins, tracker.notFoundOrigins,
                )
            }
        }
    }

    private fun launchInSession(runtime: SessionRuntime, block: suspend () -> Unit) {
        synchronized(runtime) {
            if (sessions[runtime.key] !== runtime || runtime.job != null) return
            runtime.enrichJob?.cancel()
            runtime.enrichJob = null
            runtime.pendingEnrich = false
            runtime.control.resume()
            runtime.lastAccessTime = System.currentTimeMillis()
            runtime.pendingProgress = null
            runtime.status = ChangeSourceSearchSessionState(
                sessionKey = runtime.key,
                bookUrl = runtime.oldBook.bookUrl,
                isSearching = true,
            )
            // 先登记再启动，初始化查库、补字数和网络扫描都属于同一个可取消任务。
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    block()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    AppLog.put("换源搜索出错\n${error.localizedMessage}", error)
                    runtime.whileCurrent {
                        runtime.status = runtime.status.copy(
                            errorMessage = error.localizedMessage ?: error.toString(),
                            errorVersion = errorVersion.incrementAndGet(),
                        )
                    }
                } finally {
                    val currentJob = currentCoroutineContext()[Job]
                    synchronized(runtime) {
                        if (runtime.job === currentJob) {
                            runtime.job = null
                            runtime.publishPending()
                            runtime.status = runtime.status.copy(isSearching = false, isPaused = false)
                            if (runtime.pendingFilter) {
                                runtime.pendingFilter = false
                                refreshAndSearch(runtime.key)
                            }
                            if (runtime.pendingEnrich && runtime.job == null) {
                                runtime.pendingEnrich = false
                                launchEnrichLocked(runtime)
                            }
                        }
                    }
                    // 并发扫描时新建会话无法淘汰忙碌项；释放 runtime 锁后再按创建时的锁顺序回收。
                    if (sessions.size > MAX_SESSIONS) {
                        synchronized(sessionLock) { evictOldSessionsLocked(keepKey = runtime.key) }
                    }
                }
            }
            runtime.job = job
            job.start()
        }
    }

    /**
     * 选项切换只对已经搜出来的结果补缺失信息，不重新扫描全部书源。
     * 主搜索还在进行时先记下请求，等主搜索结束后再补，避免取消正在跑的搜索。
     */
    fun enrichReturnedResults(key: String) {
        val runtime = find(key) ?: return
        synchronized(runtime) {
            val settings = changeSourceSettingsGateway.currentSettings
            val view = runtime.view(key)
            if (runtime.active !== view || settings.chapterMatchMode != view.target.mode) {
                runtime.select(key, view.target.copy(mode = settings.chapterMatchMode))
                runtime.publishPending()
            }
            if (runtime.job != null || runtime.enrichJob != null) {
                runtime.pendingEnrich = true
                return
            }
            runtime.pendingEnrich = false
            launchEnrichLocked(runtime)
        }
    }

    private fun launchEnrichLocked(runtime: SessionRuntime) {
        if (sessions[runtime.key] !== runtime) return
        val settings = changeSourceSettingsGateway.currentSettings
        val target = runtime.active.target
        runtime.requestedTarget = target
        runtime.requestedSettings = settings
        val rows = runtime.active.state.value.results
        if (rows.isEmpty()) return
        runtime.lastAccessTime = System.currentTimeMillis()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // 锁内只取不可变快照，筛选大量结果时不要阻塞菜单点击和取消。
                val targets = rows.mapNotNull { row ->
                    row.book.takeIf { it.needsEnrichment(settings) }
                }
                ensureActive()
                if (targets.isEmpty()) return@launch
                collectSearchEvents(
                    runtime = runtime,
                    events = changeSourceSearchUseCase.refresh(
                        books = targets,
                        oldBook = runtime.oldBook,
                        fromReadBookActivity = target.useProgress,
                        chapterIndex = target.index,
                        chapterTitle = target.title,
                        control = runtime.control,
                        catalog = runtime.catalog,
                        settings = settings.copy(chapterMatchMode = target.mode),
                    ),
                    trackProgress = false,
                    target = target,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.put("换源信息补齐出错\n${error.localizedMessage}", error)
            } finally {
                val currentJob = currentCoroutineContext()[Job]
                synchronized(runtime) {
                    if (runtime.enrichJob === currentJob) {
                        runtime.enrichJob = null
                        if (runtime.pendingEnrich && runtime.job == null) {
                            runtime.pendingEnrich = false
                            launchEnrichLocked(runtime)
                        }
                    }
                }
            }
        }
        runtime.enrichJob = job
        job.start()
    }

    internal suspend fun collectSearchEvents(
        runtime: SessionRuntime,
        events: Flow<ChangeSourceSearchEvent>,
        emptyScope: BookSearchScope? = null,
        tracker: ScanTracker? = null,
        trackProgress: Boolean = true,
        target: MatchTarget = runtime.active.target,
        alreadyScanned: Int = 0,
    ) = coroutineScope {
        val owner = if (trackProgress) runtime.job else runtime.enrichJob
        fun checkOwner() {
            val current = if (trackProgress) runtime.job else runtime.enrichJob
            if (owner !== current) throw CancellationException("Superseded source scan")
        }
        // 只合并已经就绪的事件，不等慢源凑批。Result 可能携带整份目录，不能用默认大缓冲。
        val queue = events.buffer(4).produceIn(this)
        var publisher: Job? = null
        for (first in queue) {
            if (runtime.state.value.isPaused) runtime.control.awaitResumed()
            val batch = arrayListOf(first)
            while (batch.size < 8) batch.add(queue.tryReceive().getOrNull() ?: break)
            val books = batch.mapNotNull { (it as? ChangeSourceSearchEvent.Result)?.searchBook }
            var removed = emptyList<SearchBook>()
            runtime.whileCurrent {
                checkOwner()
                books.forEach {
                    it.normalizeLegacyChapterText()
                    it.releaseHtmlData()
                }
                for (event in batch) {
                    when (event) {
                        is ChangeSourceSearchEvent.Started -> {
                            if (trackProgress) {
                                runtime.status = runtime.status.copy(
                                    processedSources = alreadyScanned,
                                    totalSources = event.totalSources + alreadyScanned,
                                    prioritySourceCount = event.prioritySourceCount,
                                )
                            }
                        }
                        is ChangeSourceSearchEvent.SourceResolved -> {
                            when (event.outcome) {
                                SourceSearchOutcome.FOUND -> tracker?.successfulOrigins?.add(event.sourceUrl)
                                SourceSearchOutcome.NOT_FOUND -> tracker?.notFoundOrigins?.add(event.sourceUrl)
                                SourceSearchOutcome.UNKNOWN -> Unit
                            }
                        }
                        is ChangeSourceSearchEvent.Progress -> {
                            if (trackProgress && event.sourceUrl.isNotBlank()) {
                                tracker?.scannedOrigins?.add(event.sourceUrl)
                                runtime.completed.add(event.sourceUrl)
                            }
                            if (trackProgress) runtime.pendingProgress = event.copy(
                                processedSources = event.processedSources + alreadyScanned,
                                totalSources = event.totalSources + alreadyScanned,
                            )
                        }
                        is ChangeSourceSearchEvent.Result -> {
                            val book = event.searchBook
                            tracker?.successfulOrigins?.add(book.origin)
                            runtime.put(book, target)
                        }
                        is ChangeSourceSearchEvent.Finished -> {
                            if (trackProgress) {
                                publisher?.cancel()
                                // 只清理明确未找到的旧结果，超时、规则或网络异常不能证明已下架。
                                if (tracker != null) {
                                    removed = removeResults(runtime) {
                                        it.origin in tracker.notFoundOrigins && it.origin !in tracker.successfulOrigins
                                    }
                                }
                                runtime.publishPending()
                                if (event.isEmpty && runtime.state.value.results.isEmpty() && emptyScope?.isAll == false) {
                                    val names = if (emptyScope.isSource) emptyScope.sourceNames else emptyScope.groupNames
                                    runtime.status = runtime.status.copy(emptyScopeName = names.joinToString(","))
                                }
                            } else {
                                publisher?.cancel()
                                runtime.publishPending()
                            }
                        }
                    }
                }
                if (batch.last() !is ChangeSourceSearchEvent.Finished && publisher?.isActive != true) {
                    publisher = launch {
                        delay(PUBLISH_INTERVAL_MS)
                        runtime.whileCurrent {
                            checkOwner()
                            if (!runtime.state.value.isPaused) runtime.publishPending()
                            publisher = null
                        }
                    }
                }
            }
            // 切换任务后，已进入 Room 的同步写必须先结束；排队中的旧任务则在拿锁后取消。
            if (books.isNotEmpty() || removed.isNotEmpty()) writes.withLock {
                currentCoroutineContext().ensureActive()
                checkOwner()
                if (books.isNotEmpty()) searchRepository.saveSearchBooks(books.map { it.withoutChapter() })
                currentCoroutineContext().ensureActive()
                checkOwner()
                if (removed.isNotEmpty()) searchRepository.deleteSearchBooks(removed)
            }
        }
    }

    private fun removeResults(runtime: SessionRuntime, predicate: (SearchBook) -> Boolean): List<SearchBook> {
        val removed = runtime.main.rows.removeIf(predicate)
        runtime.chapter?.rows?.removeIf(predicate)
        removed.forEach { runtime.catalog.remove(it.primaryStr()) }
        if (removed.isNotEmpty()) runtime.publishPending()
        return removed
    }

    fun pause(key: String) {
        val runtime = find(key) ?: return
        synchronized(runtime) {
            if (!runtime.state.value.isSearching) return
            runtime.control.pause()
            runtime.publishPending()
            runtime.status = runtime.status.copy(isPaused = true)
        }
    }

    fun resume(key: String) {
        val runtime = find(key) ?: return
        synchronized(runtime) {
            runtime.status = runtime.status.copy(isPaused = false)
            runtime.control.resume()
        }
    }

    fun cancel(key: String, markCancelled: Boolean = true) {
        val runtime = find(key) ?: return
        synchronized(runtime) {
            runtime.job?.cancel()
            runtime.job = null
            runtime.enrichJob?.cancel()
            runtime.enrichJob = null
            runtime.pendingEnrich = false
            runtime.pendingFilter = false
            runtime.control.resume()
            runtime.publishPending()
            runtime.status = runtime.status.copy(
                isSearching = false,
                isPaused = false,
                isCancelled = markCancelled || runtime.state.value.isCancelled,
            )
        }
    }

    fun clearSession(key: String) {
        val runtime = find(key) ?: return
        sessions.remove(runtime.key, runtime)
        synchronized(runtime) {
            runtime.job?.cancel()
            runtime.job = null
            runtime.enrichJob?.cancel()
            runtime.enrichJob = null
            runtime.pendingEnrich = false
        }
    }

    fun dismissEmptyScope(key: String) {
        val runtime = find(key) ?: return
        synchronized(runtime) {
            runtime.status = runtime.status.copy(emptyScopeName = null)
        }
    }

    fun confirmEmptyScopeSearch(key: String) {
        refreshAndSearch(key)
    }

    /**
     * 已扫描来源可从范围中移出再移入。当前轮未完成时只合并待应用的筛选，
     * 不取消已发出的请求，也不允许两个入口同时启动一轮扫描。
     */
    fun refreshAndSearch(key: String) {
        val runtime = find(key) ?: return
        synchronized(runtime) {
            val settings = changeSourceSettingsGateway.currentSettings
            if (!runtime.conditionsChanged(settings)) return
            if (runtime.job != null) {
                runtime.pendingFilter = true
            } else {
                launchInSession(runtime) { startSearchInternal(runtime, settings) }
            }
        }
    }

    fun removeResult(key: String, book: SearchBook) {
        val runtime = find(key) ?: return
        synchronized(runtime) {
            removeResults(runtime) { it.origin == book.origin && it.bookUrl == book.bookUrl }
        }
    }

    fun getBookFromMap(key: String, primary: String): Book? = find(key)?.catalog?.book(primary)

    suspend fun getToc(key: String, book: Book): Pair<List<BookChapter>, BookSource> =
        changeSourceSearchUseCase.getToc(find(key)?.catalog ?: ChangeSourceCatalog(), book)

    internal class ScanTracker {
        val scannedOrigins: LinkedHashSet<String> = LinkedHashSet()
        val successfulOrigins: LinkedHashSet<String> = LinkedHashSet()
        val notFoundOrigins: LinkedHashSet<String> = LinkedHashSet()
    }

    class SessionRuntime internal constructor(
        @Volatile var key: String,
        @Volatile var oldBook: Book,
        val bookName: String,
        val bookAuthor: String,
        fromReadBookActivity: Boolean,
        chapterIndex: Int?,
        chapterTitle: String?,
    ) {
        internal val main = SourceView(
            key, MatchTarget(chapterIndex ?: oldBook.durChapterIndex, chapterTitle ?: oldBook.durChapterTitle,
                oldBook.totalChapterNum, fromReadBookActivity, ChapterMatchMode.PROGRESS)
        )
        @Volatile internal var chapter: SourceView? = null
        internal var active = main
        @Volatile internal var activeOrigin = oldBook.origin
        internal var requestedTarget: MatchTarget? = null
        internal var requestedSettings = ChangeSourceSettings()
        internal val state get() = main.state
        internal var status = ChangeSourceSearchSessionState(sessionKey = key, bookUrl = oldBook.bookUrl)
            set(value) {
                field = value
                publish(main, value)
                chapter?.let { publish(it, value) }
            }
        internal val control = BookSearchControl()
        @Volatile internal var job: Job? = null
        @Volatile internal var enrichJob: Job? = null
        internal var pendingEnrich: Boolean = false
        internal var pendingFilter = false
        internal var searchScope: String? = null
        internal var checkedAuthor: String? = null
        internal var allowed: Set<String>? = null
        internal val completed = hashSetOf<String>()
        internal var pendingProgress: ChangeSourceSearchEvent.Progress? = null
        @Volatile internal var catalog = ChangeSourceCatalog()
        @Volatile
        internal var lastAccessTime: Long = System.currentTimeMillis()

        internal val idle get() = !state.value.isSearching && enrichJob == null &&
            state.subscriptionCount.value == 0 && (chapter?.state?.subscriptionCount?.value ?: 0) == 0

        internal fun conditionsChanged(settings: ChangeSourceSettings) =
            searchScope != settings.searchScope || checkedAuthor != (if (settings.checkAuthor) bookAuthor else "")

        internal fun needsEnrichment(settings: ChangeSourceSettings) =
            active.target != requestedTarget ||
                (settings.loadInfo && !requestedSettings.loadInfo) ||
                (settings.loadToc && !requestedSettings.loadToc) ||
                (settings.loadWordCount && !requestedSettings.loadWordCount)

        internal fun view(viewKey: String): SourceView =
            if (viewKey == key) main else checkNotNull(chapter?.takeIf { it.key == viewKey })

        internal fun select(viewKey: String, target: MatchTarget) {
            active = view(viewKey)
            if (active.target != target) {
                active.target = target
                val other = if (active === main) chapter else main
                active.resetFrom(other?.takeIf { it.target == target } ?: active)
            }
        }

        internal fun put(book: SearchBook, target: MatchTarget?) {
            // 先到的裸结果供所有入口展示；迟到的章节匹配只更新发起时的目标。
            val common = book.chapterWordCountText == null
            if (common || target == main.target) main.rows.put(book)
            chapter?.let { if (common || target == it.target) it.rows.put(book) }
        }

        private fun publish(view: SourceView, summary: ChangeSourceSearchSessionState) {
            val rows = view.rows.snapshot()
            val origins = allowed
            view.state.value = summary.copy(
                sessionKey = view.key,
                bookUrl = oldBook.bookUrl,
                results = if (origins == null) rows else rows.filter { it.book.origin in origins }.toImmutableList(),
            )
        }

        // 与取消、重开持有同一把锁，避免挂起的旧任务在恢复后写入新一轮扫描。
        internal suspend inline fun <T> whileCurrent(block: () -> T): T {
            val context = currentCoroutineContext()
            while (true) {
                synchronized(this) {
                    context.ensureActive()
                    if (!state.value.isPaused) return block()
                }
                control.awaitResumed()
            }
        }

        internal fun publishPending() {
            val current = status
            val progress = pendingProgress
            pendingProgress = null
            status = current.copy(
                processedSources = progress?.processedSources ?: current.processedSources,
                totalSources = progress?.totalSources ?: current.totalSources,
                currentSourceName = progress?.sourceName ?: current.currentSourceName,
            )
        }
    }

    private companion object {
        const val CHAPTER_KEY_PREFIX = "chapter:"
        const val MAX_SESSIONS = 6
        const val PUBLISH_INTERVAL_MS = 100L
    }
}
