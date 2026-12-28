package io.legado.app.domain.usecase

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.settings.ChangeSourceSettings
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterMatchResult
import io.legado.app.help.book.ChapterTitleMatcher
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.MixedContentSegments
import io.legado.app.help.book.releaseHtmlData
import io.legado.app.help.source.SourceHelp
import io.legado.app.model.webBook.ChangeSourceChapterRequests
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.book.changesource.ObservableSourceConfig
import io.legado.app.utils.LogUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

enum class SourceSearchOutcome {
    /** 搜索请求成功且有结果（过滤后仍有本书）。 */
    FOUND,

    /** 搜索请求成功但没有本书的结果，可记为“之前确认未搜到”。 */
    NOT_FOUND,

    /** 超时、网络/规则失败、源不存在等，无法确认是否有本书，保持未知。 */
    UNKNOWN,
}

sealed interface ChangeSourceSearchEvent {
    data class Started(
        val totalSources: Int,
        val prioritySourceCount: Int = 0,
    ) : ChangeSourceSearchEvent

    /** 某个书源已得到确定结论（找到 / 确认未找到），用于记录下次换源的搜索顺序。 */
    data class SourceResolved(
        val sourceUrl: String,
        val outcome: SourceSearchOutcome,
    ) : ChangeSourceSearchEvent

    data class Progress(
        val processedSources: Int,
        val totalSources: Int,
        val resultCount: Int,
        val sourceName: String,
        val sourceUrl: String = "",
    ) : ChangeSourceSearchEvent

    data class Result(
        val searchBook: SearchBook,
        val book: Book,
        val toc: List<BookChapter>?,
    ) : ChangeSourceSearchEvent

    data class Finished(val isEmpty: Boolean) : ChangeSourceSearchEvent
}

class ChangeSourceSearchUseCase(
    private val gateway: BookSearchGateway,
    private val changeSourceSettingsGateway: ChangeSourceSettingsGateway,
    private val downloadCacheSettingsGateway: DownloadCacheSettingsGateway,
) {
    internal suspend fun sources(scope: BookSearchScope) = gateway.getBookSourceParts(scope)

    internal suspend fun getToc(catalog: ChangeSourceCatalog, book: Book): Pair<List<BookChapter>, BookSource> {
        val source = gateway.getBookSource(book.origin)
            ?: throw io.legado.app.exception.NoStackTraceException("书源不存在")
        catalog.info(book) { WebBook.getBookInfoAwait(source, book) }
        val toc = catalog.toc(book) { WebBook.getChapterListAwait(source, book).getOrThrow() }
        return toc.map { it.copy() } to source
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun search(
        name: String,
        author: String,
        parts: List<BookSourcePart>,
        oldBook: Book,
        fromReadBookActivity: Boolean,
        chapterIndex: Int? = null,
        chapterTitle: String? = null,
        control: BookSearchControl = BookSearchControl(),
        prioritizedSourceUrls: List<String> = emptyList(),
        deprioritizedSourceUrls: List<String> = emptyList(),
        activeOrigin: String = oldBook.origin,
        catalog: ChangeSourceCatalog = ChangeSourceCatalog(),
        settings: ChangeSourceSettings = changeSourceSettingsGateway.currentSettings,
    ): Flow<ChangeSourceSearchEvent> = flow {
        val contentProcessor = lazy { ContentProcessor.get(oldBook) }
        val (bookSourceParts, prioritySourceCount) = prioritizeSourceParts(
            parts = parts,
            prioritizedSourceUrls = prioritizedSourceUrls,
            deprioritizedSourceUrls = deprioritizedSourceUrls,
            activeOrigin = activeOrigin,
        )
        if (bookSourceParts.isEmpty()) {
            throw io.legado.app.exception.NoStackTraceException("启用书源为空")
        }
        val currentChapterIndex = chapterIndex ?: oldBook.durChapterIndex
        val currentChapterTitle = chapterTitle ?: oldBook.durChapterTitle

        val totalSources = bookSourceParts.size
        emit(ChangeSourceSearchEvent.Started(totalSources, prioritySourceCount))

        var processedSources = 0
        var resultCount = 0
        val failureLogged = AtomicBoolean()
        val concurrency = downloadCacheSettingsGateway.currentSettings.threadCount
            .coerceIn(1, MAX_CONCURRENCY)
        val deferred = Collections.synchronizedList(mutableListOf<BookSourcePart>())

        suspend fun runPass(passParts: List<BookSourcePart>, retry: Boolean) {
            // flatMapMerge 只保证提交顺序。先放行当前源的搜索请求，不等它补目录或字数；
            // 慢源最多独占 250ms，剩余书源仍按原并发度扫描。
            val first = CompletableDeferred<Unit>()
            flow {
                for ((index, part) in passParts.withIndex()) {
                    if (index == 1 && !retry && passParts.first().bookSourceUrl == activeOrigin) {
                        withTimeoutOrNull(250) { first.await() }
                    }
                    emit(part)
                }
            }
                .flatMapMerge(concurrency) { part ->
                    flow sourceFlow@{
                        control.awaitResumed()
                        val source = runSource(failureLogged) { gateway.getBookSource(part.bookSourceUrl) }
                        if (source == null) {
                            if (part.bookSourceUrl == activeOrigin) first.complete(Unit)
                            emit(
                                ChangeSourceResult(
                                    source = part,
                                    books = emptyList(),
                                    advanceProgress = !retry,
                                    final = true,
                                    outcome = SourceSearchOutcome.UNKNOWN,
                                )
                            )
                            return@sourceFlow
                        }
                        val attemptStartedAt = System.currentTimeMillis()
                        val outcome = searchBookList(
                            source = source,
                            name = name,
                            author = author,
                            checkAuthor = settings.checkAuthor,
                            timeoutMillis = if (retry) SEARCH_RETRY_TIMEOUT_MS else SEARCH_TIMEOUT_MS,
                            failureLogged = failureLogged,
                        )
                        if (part.bookSourceUrl == activeOrigin) first.complete(Unit)
                        when (outcome) {
                            SearchPhaseOutcome.Timeout -> {
                                if (!retry) {
                                    // 首次超时不在这里死等：先跳过推进进度，等所有书源都试过一轮后
                                    // 再排到最后重试，避免单个慢源拖住整批后续结果。
                                    deferred.add(part)
                                    emit(
                                        ChangeSourceResult(
                                            source = part,
                                            books = emptyList(),
                                            advanceProgress = true,
                                            final = true,
                                            outcome = SourceSearchOutcome.UNKNOWN,
                                        )
                                    )
                                } else {
                                    emit(
                                        ChangeSourceResult(
                                            source = part,
                                            books = emptyList(),
                                            advanceProgress = false,
                                            final = true,
                                            outcome = SourceSearchOutcome.UNKNOWN,
                                        )
                                    )
                                }
                            }

                            SearchPhaseOutcome.Failure -> {
                                emit(
                                    ChangeSourceResult(
                                        source = part,
                                        books = emptyList(),
                                        advanceProgress = !retry,
                                        final = true,
                                        outcome = SourceSearchOutcome.UNKNOWN,
                                    )
                                )
                            }

                            is SearchPhaseOutcome.Success -> {
                                // 响应延时按「搜索阶段」本身计时：后续目录/字数补齐耗时因书源
                                // 是否需要额外请求而不同，不能让同一次搜索的结果在补齐前后
                                // 用两套口径参与“延时”排序。
                                val searchElapsed = (System.currentTimeMillis() - attemptStartedAt)
                                    .coerceAtMost(Int.MAX_VALUE.toLong())
                                    .toInt()
                                val searchBooks = outcome.books.onEach {
                                    it.respondTime = searchElapsed
                                }
                                if (searchBooks.isEmpty()) {
                                    emit(
                                        ChangeSourceResult(
                                            source = part,
                                            books = emptyList(),
                                            advanceProgress = !retry,
                                            final = true,
                                            outcome = SourceSearchOutcome.NOT_FOUND,
                                        )
                                    )
                                } else {
                                    val needsEnrichment = settings.loadInfo ||
                                        settings.loadToc || settings.loadWordCount
                                    if (needsEnrichment) {
                                        // 先交付搜索列表本身，详情/目录/字数稍后再增量替换同一条结果；
                                        // 后续补齐超时也不会把已搜到的结果整条丢掉。
                                        val rawBooks = searchBooks.map { searchBook ->
                                            LoadedSearchBook(
                                                searchBook = searchBook.copy(),
                                                book = searchBook.toBook().apply { releaseHtmlData() },
                                            )
                                        }
                                        emit(
                                            ChangeSourceResult(
                                                source = part,
                                                books = rawBooks,
                                                advanceProgress = false,
                                                final = false,
                                                outcome = SourceSearchOutcome.FOUND,
                                            )
                                        )
                                    }
                                    control.awaitResumed()
                                    val enriched = searchBooks.map { searchBook ->
                                        val loaded = enrichSearchBook(
                                            source = source,
                                            searchBook = searchBook,
                                            settings = settings,
                                            oldBook = oldBook,
                                            fromReadBookActivity = fromReadBookActivity,
                                            contentProcessor = contentProcessor,
                                            currentChapterIndex = currentChapterIndex,
                                            currentChapterTitle = currentChapterTitle,
                                            failureLogged = failureLogged,
                                            catalog = catalog,
                                        )
                                        // searchBook.copy(...) 会保留上面的搜索阶段延时，
                                        // 不要用补齐阶段耗时覆盖它导致排序基准漂移。
                                        loaded
                                    }
                                    emit(
                                        ChangeSourceResult(
                                            source = part,
                                            books = enriched,
                                            advanceProgress = !retry,
                                            final = true,
                                            outcome = SourceSearchOutcome.FOUND,
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                // 每个结果都可能携带完整目录；合并和切换调度器时都不额外排队。
                .buffer(0)
                .collect { result ->
                    currentCoroutineContext().ensureActive()
                    if (result.outcome != SourceSearchOutcome.UNKNOWN) {
                        emit(
                            ChangeSourceSearchEvent.SourceResolved(
                                sourceUrl = result.source.bookSourceUrl,
                                outcome = result.outcome,
                            )
                        )
                    }
                    if (result.books.isNotEmpty()) {
                        result.books.forEach { loadedBook ->
                            emit(
                                ChangeSourceSearchEvent.Result(
                                    searchBook = loadedBook.searchBook,
                                    book = loadedBook.book,
                                    toc = loadedBook.toc,
                                )
                            )
                        }
                    }
                    if (result.final) {
                        resultCount += result.books.size
                        if (result.advanceProgress) {
                            processedSources++
                            emit(
                                ChangeSourceSearchEvent.Progress(
                                    processedSources = processedSources,
                                    totalSources = totalSources,
                                    resultCount = resultCount,
                                    sourceName = result.source.bookSourceName,
                                    sourceUrl = result.source.bookSourceUrl,
                                )
                            )
                        }
                    }
                }
        }

        runPass(bookSourceParts, retry = false)
        val retryParts = synchronized(deferred) { deferred.toList() }
        if (retryParts.isNotEmpty()) {
            runPass(retryParts, retry = true)
        }

        emit(ChangeSourceSearchEvent.Finished(isEmpty = resultCount == 0))
    }.buffer(0).flowOn(Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun refresh(
        books: List<SearchBook>,
        oldBook: Book,
        fromReadBookActivity: Boolean,
        chapterIndex: Int? = null,
        chapterTitle: String? = null,
        control: BookSearchControl = BookSearchControl(),
        catalog: ChangeSourceCatalog = ChangeSourceCatalog(),
        settings: ChangeSourceSettings = changeSourceSettingsGateway.currentSettings,
    ): Flow<ChangeSourceSearchEvent> = flow {
        val contentProcessor = lazy { ContentProcessor.get(oldBook) }
        val currentChapterIndex = chapterIndex ?: oldBook.durChapterIndex
        val currentChapterTitle = chapterTitle ?: oldBook.durChapterTitle
        val totalBooks = books.size
        val concurrency = downloadCacheSettingsGateway.currentSettings.threadCount
            .coerceIn(1, MAX_CONCURRENCY)
        var processedBooks = 0
        var resultCount = 0
        val failureLogged = AtomicBoolean()

        emit(ChangeSourceSearchEvent.Started(totalBooks))

        books.asFlow()
            .flatMapMerge(concurrency) { searchBook ->
                flow {
                    control.awaitResumed()
                    val loadedBook = runSource(failureLogged) {
                        gateway.getBookSource(searchBook.origin)?.let { source ->
                            enrichSearchBook(
                                source = source,
                                searchBook = searchBook,
                                settings = settings,
                                oldBook = oldBook,
                                fromReadBookActivity = fromReadBookActivity,
                                contentProcessor = contentProcessor,
                                currentChapterIndex = currentChapterIndex,
                                currentChapterTitle = currentChapterTitle,
                                failureLogged = failureLogged,
                                catalog = catalog,
                            )
                        }
                    }
                    control.awaitResumed()
                    emit(ChangeSourceRefreshResult(searchBook.origin, searchBook.originName, loadedBook))
                }
            }
            .buffer(0)
            .collect { result ->
                currentCoroutineContext().ensureActive()
                result.loadedBook?.let { loadedBook ->
                    resultCount++
                    emit(
                        ChangeSourceSearchEvent.Result(
                            searchBook = loadedBook.searchBook,
                            book = loadedBook.book,
                            toc = loadedBook.toc,
                        )
                    )
                }
                processedBooks++
                emit(
                    ChangeSourceSearchEvent.Progress(
                        processedSources = processedBooks,
                        totalSources = totalBooks,
                        resultCount = resultCount,
                        sourceName = result.sourceName,
                        sourceUrl = result.sourceUrl,
                    )
                )
            }

        emit(ChangeSourceSearchEvent.Finished(isEmpty = resultCount == 0))
    }.buffer(0).flowOn(Dispatchers.IO)

    // 网络和书源规则各自失败不影响其他源。每次扫描只记录首个错误类型。
    private suspend inline fun <T> runSource(failureLogged: AtomicBoolean, block: () -> T): T? {
        return try {
            block()
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (failureLogged.compareAndSet(false, true)) {
                LogUtils.e("ChangeSource", "First source failure: ${error.javaClass.simpleName}")
            }
            null
        }
    }

    /** 单阶段超时/失败只返回 null，不影响同源其它阶段与其它书源。 */
    private suspend fun <T> runStage(
        timeoutMillis: Long,
        failureLogged: AtomicBoolean,
        block: suspend () -> T,
    ): T? {
        return try {
            withTimeout(timeoutMillis) { block() }
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (failureLogged.compareAndSet(false, true)) {
                LogUtils.e("ChangeSource", "First source stage timeout after ${timeoutMillis}ms")
            }
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (failureLogged.compareAndSet(false, true)) {
                LogUtils.e("ChangeSource", "First source stage failure: ${error.javaClass.simpleName}")
            }
            null
        }
    }

    private suspend fun searchBookList(
        source: BookSource,
        name: String,
        author: String,
        checkAuthor: Boolean,
        timeoutMillis: Long,
        failureLogged: AtomicBoolean,
    ): SearchPhaseOutcome {
        return try {
            val books = withTimeout(timeoutMillis) {
                WebBook.searchBookAwait(
                    source,
                    name,
                    filter = { fName, fAuthor, _ ->
                        fName == name && (!checkAuthor || fAuthor.contains(author))
                    },
                )
            }
            SearchPhaseOutcome.Success(books)
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            SearchPhaseOutcome.Timeout
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (failureLogged.compareAndSet(false, true)) {
                LogUtils.e("ChangeSource", "First source failure: ${error.javaClass.simpleName}")
            }
            SearchPhaseOutcome.Failure
        }
    }

    private data class ChangeSourceResult(
        val source: BookSourcePart,
        val books: List<LoadedSearchBook>,
        val advanceProgress: Boolean,
        val final: Boolean,
        val outcome: SourceSearchOutcome = SourceSearchOutcome.UNKNOWN,
    )

    private data class ChangeSourceRefreshResult(
        val sourceUrl: String,
        val sourceName: String,
        val loadedBook: LoadedSearchBook?,
    )

    private data class LoadedSearchBook(
        val searchBook: SearchBook,
        val book: Book,
        val toc: List<BookChapter>? = null,
    )

    private sealed interface SearchPhaseOutcome {
        data class Success(val books: List<SearchBook>) : SearchPhaseOutcome
        data object Timeout : SearchPhaseOutcome
        data object Failure : SearchPhaseOutcome
    }

    /**
     * 对一条已搜到的结果做信息补齐。每个阶段单独限时，失败时保留已有字段并返回部分结果：
     * - 搜索阶段失败不会走到这里；
     * - 详情超时保留搜索列表字段；
     * - 目录超时保留已有匹配/字数文本，后续勾选“加载目录”可再补；
     * - 字数超时显示“字数获取失败”，不影响目录匹配行。
     */
    private suspend fun enrichSearchBook(
        source: BookSource,
        searchBook: SearchBook,
        settings: ChangeSourceSettings,
        oldBook: Book,
        fromReadBookActivity: Boolean,
        contentProcessor: Lazy<ContentProcessor>,
        currentChapterIndex: Int,
        currentChapterTitle: String?,
        failureLogged: AtomicBoolean,
        catalog: ChangeSourceCatalog,
    ): LoadedSearchBook {
        val loadInfo = settings.loadInfo
        val loadToc = settings.loadToc
        val loadWordCount = settings.loadWordCount
        if (!loadInfo && !loadToc && !loadWordCount) {
            return LoadedSearchBook(
                searchBook = searchBook,
                book = searchBook.toBook(),
            )
        }

        val originalBook = searchBook.toBook()
        originalBook.releaseHtmlData()
        val book = searchBook.toBook()
        val infoOk = runStage(INFO_TIMEOUT_MS, failureLogged) {
            catalog.info(book) { WebBook.getBookInfoAwait(source, book) }
        } != null
        if (!infoOk) {
            // getBookInfoAwait 可能已部分赋值，失败时回到原始列表字段。
            return LoadedSearchBook(searchBook = searchBook, book = originalBook)
        }
        if (book.tocUrl.isNotEmpty()) book.infoHtml = null

        val baseSearchBook = searchBook.copy(
            name = book.name,
            author = book.author,
            kind = book.kind,
            coverUrl = book.coverUrl,
            intro = book.intro,
            wordCount = book.wordCount,
            latestChapterTitle = book.latestChapterTitle,
            tocUrl = book.tocUrl,
            variable = book.variable,
            type = book.type,
        )
        if (!loadToc && !loadWordCount) {
            return LoadedSearchBook(searchBook = baseSearchBook, book = book)
        }
        if (book.tocUrl.isEmpty()) {
            return LoadedSearchBook(searchBook = baseSearchBook, book = book)
        }

        val chapters = runStage(TOC_TIMEOUT_MS, failureLogged) {
            catalog.toc(book) { WebBook.getChapterListAwait(source, book).getOrThrow() }
        } ?: return LoadedSearchBook(searchBook = baseSearchBook, book = book)
        baseSearchBook.variable = book.variable
        book.releaseHtmlData()
        currentCoroutineContext().ensureActive()

        val useCurrentProgress = fromReadBookActivity ||
            currentChapterTitle?.isNotBlank() == true ||
            oldBook.durChapterIndex > 0
        val match = if (chapters.isEmpty()) {
            ChapterMatchResult(0, 0.0, false, null, null)
        } else if (useCurrentProgress) {
            BookHelp.getDurChapterMatch(
                currentChapterIndex,
                currentChapterTitle,
                chapters,
                oldBook.totalChapterNum,
                settings.chapterMatchMode,
            )
        } else {
            val lastIndex = chapters.lastIndex
            ChapterMatchResult(
                index = lastIndex,
                score = 0.0,
                matchedByTitle = false,
                chapterNumber = ChapterTitleMatcher.parseChapterNumber(chapters[lastIndex].title),
                matchedTitle = chapters[lastIndex].title,
            )
        }
        val titleMatchedFallback = useCurrentProgress &&
            chapters.isNotEmpty() &&
            settings.chapterMatchMode == ChapterMatchMode.TITLE &&
            !match.matchedByTitle
        val preservedWordCount = searchBook.chapterWordCount.takeIf {
            it >= 0 && searchBook.matchedChapterIndex == match.index &&
                searchBook.matchedChapterTitle == match.matchedTitle?.trim()
        }
        var fetchedWordCount: Int? = null
        var wordCountFailed = false
        if (loadWordCount && preservedWordCount == null && chapters.isNotEmpty()) {
            val chapterIndex = match.index.coerceIn(chapters.indices)
            val bookChapter = chapters[chapterIndex]
            val nextChapterUrl = chapters.getOrNull(chapterIndex + 1)?.url
            val content = runStage(WORD_COUNT_TIMEOUT_MS, failureLogged) {
                ChangeSourceChapterRequests.get(source, book, bookChapter, nextChapterUrl).content
            }
            if (content == null) {
                wordCountFailed = true
            } else {
                try {
                    val plain = if (content.contains("<usehtml>")) {
                        MixedContentSegments.toPlainText(content)
                    } else content
                    val lines = contentProcessor.value
                        .getContent(oldBook, bookChapter, plain, false)
                        .textList
                    // 与 BookContent.toString() 的换行拼接长度一致，不为计数复制整章。
                    fetchedWordCount = lines.sumOf { it.length } + (lines.size - 1).coerceAtLeast(0)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    wordCountFailed = true
                }
            }
        }
        val finalWordCount = fetchedWordCount ?: preservedWordCount
        val updated = baseSearchBook.apply {
            applyChapterMatch(
                match = match,
                chapters = chapters,
                wordCount = finalWordCount,
                wordCountFailed = wordCountFailed && finalWordCount == null,
                titleMatchedFallback = titleMatchedFallback,
            )
            chapterWordCount = finalWordCount ?: -1
        }
        return LoadedSearchBook(
            searchBook = updated,
            book = book,
            toc = chapters,
        )
    }

    private fun SearchBook.applyChapterMatch(
        match: ChapterMatchResult,
        chapters: List<BookChapter>,
        wordCount: Int? = null,
        wordCountFailed: Boolean = false,
        titleMatchedFallback: Boolean = false,
    ) {
        if (chapters.isEmpty()) return
        val index = match.index.coerceIn(chapters.indices)
        val matchedTitle = chapters[index].title.trim()
        tocChapterCount = chapters.size
        matchedChapterIndex = index
        matchedChapterTitle = matchedTitle
        chapterMatchByTitle = match.matchedByTitle
        chapterWordCountText = buildString {
            append("[")
            append(index + 1)
            append("] ")
            // 不再按固定 20 字硬截断：交给结果卡片按实际宽度显示 2 行并在行尾省略，
            // 避免长标题只占一行半就被提前截断。
            append(matchedTitle)
            append(" · 共")
            append(chapters.size)
            append("章")
            if (titleMatchedFallback) {
                append(" · 回退目录进度")
            }
            when {
                wordCount != null -> {
                    append("\n字数：")
                    append(wordCount)
                }

                wordCountFailed -> {
                    append("\n字数获取失败")
                }
            }
        }
    }

    // Source management
    fun topSource(searchBook: SearchBook) {
        ObservableSourceConfig.setBookScore(searchBook, 1)
    }

    fun bottomSource(searchBook: SearchBook) {
        ObservableSourceConfig.setBookScore(searchBook, 0)
    }

    fun disableSource(searchBook: SearchBook) {
        io.legado.app.data.appDb.bookSourceDao.getBookSource(searchBook.origin)?.let { source ->
            source.enabled = false
            io.legado.app.data.appDb.bookSourceDao.update(source)
        }
    }

    fun deleteSource(searchBook: SearchBook) {
        SourceHelp.deleteBookSource(searchBook.origin)
        io.legado.app.data.appDb.searchBookDao.delete(searchBook)
    }

    companion object {
        private const val MAX_CONCURRENCY = 24

        internal const val SEARCH_TIMEOUT_MS = 15_000L
        internal const val SEARCH_RETRY_TIMEOUT_MS = 25_000L
        internal const val INFO_TIMEOUT_MS = 10_000L
        internal const val TOC_TIMEOUT_MS = 12_000L
        internal const val WORD_COUNT_TIMEOUT_MS = 8_000L

        internal fun prioritizeSourceParts(
            parts: List<BookSourcePart>,
            prioritizedSourceUrls: List<String>,
            deprioritizedSourceUrls: List<String> = emptyList(),
            activeOrigin: String = "",
        ): Pair<List<BookSourcePart>, Int> {
            if (activeOrigin.isBlank() && prioritizedSourceUrls.isEmpty() && deprioritizedSourceUrls.isEmpty()) return parts to 0
            // SearchScope 已按 URL 去重、按自定义顺序排列。优先项按历史名单顺序排在最前；
            // 确认未找到的源排在未知源之后，且保持原有书源顺序。
            val preferred = LinkedHashMap<String, BookSourcePart?>()
            if (activeOrigin.isNotBlank()) preferred[activeOrigin] = null
            for (url in prioritizedSourceUrls) preferred[url] = null
            for (part in parts) {
                if (part.bookSourceUrl in preferred) preferred[part.bookSourceUrl] = part
            }
            val matched = preferred.values.filterNotNull()
            val preferredUrls = matched.mapTo(hashSetOf()) { it.bookSourceUrl }
            val deprioritizedUrls = deprioritizedSourceUrls
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it !in preferredUrls }
                .toHashSet()
            val hasDeprioritized = parts.any { it.bookSourceUrl in deprioritizedUrls }
            if (matched.isEmpty() && !hasDeprioritized) return parts to 0
            return buildList(parts.size) {
                addAll(matched)
                for (part in parts) {
                    val url = part.bookSourceUrl
                    if (url !in preferredUrls && url !in deprioritizedUrls) add(part)
                }
                for (part in parts) {
                    val url = part.bookSourceUrl
                    if (url !in preferredUrls && url in deprioritizedUrls) add(part)
                }
            } to matched.size
        }
    }
}
