package io.legado.app.domain.usecase

import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.MatchMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class BookSearchSessionState(
    val sessionId: Long = 0L,
    val keyword: String = "",
    val page: Int = 1,
    val results: List<SearchBook> = emptyList(),
    val processedSources: Int = 0,
    val totalSources: Int = 0,
    val isSearching: Boolean = false,
    val isPaused: Boolean = false,
    val isCancelled: Boolean = false,
    val hasMore: Boolean = true,
    val matchMode: MatchMode = MatchMode.DEFAULT,
    val scope: BookSearchScope = BookSearchScope(""),
    val types: Set<Int>? = null,
    val finishedEmpty: Boolean = false,
    val errorMessage: String? = null,
    val errorVersion: Long = 0L,
)

/**
 * 应用级全站搜书会话。
 *
 * 搜索任务在应用级 CoroutineScope 中执行，离开搜索页（打开书籍详情等）后仍会继续搜索，
 * 回到搜索页时可以直接接上进度和结果；支持手动暂停 / 继续 / 取消。
 */
class BookSearchSessionManager(
    private val searchBooksUseCase: SearchBooksUseCase,
    private val appVisible: StateFlow<Boolean>,
    private val scope: CoroutineScope,
) : AutoCloseable {
    private val lock = Any()
    private val _state = MutableStateFlow(BookSearchSessionState())
    val state: StateFlow<BookSearchSessionState> = _state.asStateFlow()

    private val sessionCounter = AtomicLong(0L)
    private val runToken = AtomicLong(0L)
    private val mergedBooks = LinkedHashMap<SearchResultKey, SearchBook>()
    private val bookUrlIndex = HashMap<String, SearchResultKey>()
    private var pendingProgress: SearchRunEvent.Progress? = null
    private var resultsChanged = false
    private var publishJob: Job? = null
    private var control = BookSearchControl()
    private var job: Job? = null
    private var resultCountBeforeCurrentPage = 0
    private var manuallyPaused = false

    init {
        // 导航离开搜索页不代表应用不可见。只在所有 Activity 退出前台时自动暂停。
        scope.launch {
            appVisible.collect { synchronized(lock) { syncPauseState() } }
        }
    }

    override fun close() {
        clear()
        scope.cancel()
    }

    fun start(request: BookSearchRequest) {
        synchronized(lock) {
            invalidateCurrentJob(resumeControl = true)
            mergedBooks.clear()
            bookUrlIndex.clear()
            resultCountBeforeCurrentPage = 0
            val id = sessionCounter.incrementAndGet()
            _state.value = BookSearchSessionState(
                sessionId = id,
                keyword = request.keyword,
                page = request.page,
                results = emptyList(),
                processedSources = 0,
                totalSources = 0,
                isSearching = true,
                isPaused = false,
                isCancelled = false,
                hasMore = true,
                matchMode = request.matchMode,
                scope = request.scope,
                types = request.types,
                finishedEmpty = false,
                errorMessage = null,
            )
            launchSearch(request)
        }
    }

    fun loadMore(concurrency: Int) {
        synchronized(lock) {
            val current = _state.value
            if (current.isSearching || current.keyword.isBlank() || !current.hasMore) return
            invalidateCurrentJob(resumeControl = true)
            // 中途失败或停止时可能已经合并了部分结果，重试应保留原页的计数基线。
            val retry = current.errorMessage != null || current.isCancelled
            if (!retry) resultCountBeforeCurrentPage = mergedBooks.size
            val request = BookSearchRequest(
                keyword = current.keyword,
                page = if (retry) current.page else current.page + 1,
                scope = current.scope,
                matchMode = current.matchMode,
                concurrency = concurrency,
                types = current.types,
            )
            _state.value = current.copy(
                page = request.page,
                processedSources = 0,
                totalSources = 0,
                isSearching = true,
                isPaused = false,
                isCancelled = false,
                finishedEmpty = false,
                errorMessage = null,
            )
            launchSearch(request)
        }
    }

    private fun invalidateCurrentJob(resumeControl: Boolean) {
        runToken.incrementAndGet()
        job?.cancel()
        job = null
        publishJob?.cancel()
        publishJob = null
        pendingProgress = null
        resultsChanged = false
        if (resumeControl) {
            control.resume()
        }
    }

    private fun launchSearch(request: BookSearchRequest) {
        val token = runToken.incrementAndGet()
        val searchControl = BookSearchControl()
        control = searchControl
        manuallyPaused = false
        syncPauseState()
        job = scope.launch {
            try {
                searchBooksUseCase.execute(request, searchControl).collect { event ->
                    // flowOn 已缓冲的事件也要遵守暂停；检查和接收事件共用同一把锁。
                    while (true) {
                        synchronized(lock) {
                            if (runToken.get() != token) return@collect
                            if (!_state.value.isPaused) {
                                handleEvent(token, event)
                                return@collect
                            }
                        }
                        searchControl.awaitResumed()
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Throwable) {
                synchronized(lock) {
                    if (runToken.get() != token) return@launch
                    publishProgress()
                    _state.value = _state.value.copy(
                        isSearching = false,
                        isPaused = false,
                        errorMessage = exception.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: exception.toString(),
                        errorVersion = _state.value.errorVersion + 1,
                    )
                }
            } finally {
                synchronized(lock) {
                    if (runToken.get() == token) {
                        publishProgress()
                        _state.value = _state.value.copy(isSearching = false, isPaused = false)
                    }
                }
            }
        }
    }

    private fun handleEvent(token: Long, event: SearchRunEvent) {
        when (event) {
            SearchRunEvent.Started -> Unit
            is SearchRunEvent.Progress -> {
                for (url in event.removedBookUrls) {
                    val key = bookUrlIndex.remove(url) ?: continue
                    mergedBooks.remove(key)
                    resultsChanged = true
                }
                mergeSearchResults(event.upsertBooks)
                pendingProgress = event
                if (event.processedSources == 1 || event.processedSources == event.totalSources) {
                    publishProgress()
                } else if (publishJob == null) {
                    publishJob = scope.launch {
                        delay(PROGRESS_INTERVAL_MS)
                        synchronized(lock) {
                            if (runToken.get() == token) {
                                publishJob = null
                                publishProgress()
                            }
                        }
                    }
                }
            }

            is SearchRunEvent.Finished -> {
                publishProgress()
                val current = _state.value
                val hasNewPageResults = mergedBooks.size > resultCountBeforeCurrentPage
                val exactSearchShouldStopAfterFirstPage =
                    current.matchMode == MatchMode.EXACT &&
                        current.page == 1 &&
                        mergedBooks.size <= EXACT_SEARCH_SINGLE_PAGE_RESULT_THRESHOLD
                _state.value = current.copy(
                    isSearching = false,
                    isPaused = false,
                    finishedEmpty = event.isEmpty && mergedBooks.isEmpty(),
                    hasMore = event.hasMore &&
                        hasNewPageResults &&
                        !exactSearchShouldStopAfterFirstPage,
                )
            }
        }
    }

    private fun publishProgress() {
        val progress = pendingProgress ?: return
        pendingProgress = null
        val current = _state.value
        _state.value = current.copy(
            results = if (resultsChanged) mergedBooks.values.toList() else current.results,
            processedSources = progress.processedSources,
            totalSources = progress.totalSources,
        )
        resultsChanged = false
    }

    fun pause() {
        synchronized(lock) {
            manuallyPaused = true
            syncPauseState()
        }
    }

    fun resume() {
        synchronized(lock) {
            manuallyPaused = false
            syncPauseState()
        }
    }

    private fun syncPauseState() {
        if (!_state.value.isSearching) return
        val paused = manuallyPaused || !appVisible.value
        if (paused == _state.value.isPaused) return
        if (paused) {
            control.pause()
            publishProgress()
        } else {
            control.resume()
        }
        _state.value = _state.value.copy(isPaused = paused)
    }

    fun cancel(markCancelled: Boolean = true) {
        synchronized(lock) {
            publishProgress()
            invalidateCurrentJob(resumeControl = true)
            _state.value = _state.value.copy(
                isSearching = false,
                isPaused = false,
                isCancelled = markCancelled || _state.value.isCancelled,
            )
        }
    }

    fun clear() {
        synchronized(lock) {
            invalidateCurrentJob(resumeControl = true)
            mergedBooks.clear()
            bookUrlIndex.clear()
            resultCountBeforeCurrentPage = 0
            val id = sessionCounter.incrementAndGet()
            _state.value = BookSearchSessionState(sessionId = id)
        }
    }

    private fun mergeSearchResults(books: List<SearchBook>) {
        books.forEach { book ->
            val key = bookUrlIndex[book.bookUrl] ?: SearchResultKey(book.name, book.author)
            val currentBook = mergedBooks[key]
            val updated = currentBook?.withSearchOrigins(book.origins) ?: book
            if (updated !== currentBook) {
                mergedBooks[key] = updated
                bookUrlIndex[updated.bookUrl] = key
                resultsChanged = true
            }
        }
    }

    private data class SearchResultKey(
        val name: String,
        val author: String,
    )

    private companion object {
        const val PROGRESS_INTERVAL_MS = 100L
        const val EXACT_SEARCH_SINGLE_PAGE_RESULT_THRESHOLD = 3
    }
}
