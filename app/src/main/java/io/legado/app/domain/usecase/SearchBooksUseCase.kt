package io.legado.app.domain.usecase

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.MatchMode
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext

data class BookSearchRequest(
    val keyword: String,
    val page: Int,
    val scope: BookSearchScope,
    val matchMode: MatchMode,
    val concurrency: Int,
    val types: Set<Int>? = null,
)

sealed interface SearchRunEvent {
    data object Started : SearchRunEvent

    data class Progress(
        val upsertBooks: List<SearchBook>,
        val removedBookUrls: List<String>,
        val resultCount: Int,
        val processedSources: Int,
        val totalSources: Int,
    ) : SearchRunEvent

    data class Finished(
        val isEmpty: Boolean,
        val hasMore: Boolean,
    ) : SearchRunEvent
}

class BookSearchControl {
    private val isResumed = MutableStateFlow(true)

    fun pause() {
        isResumed.value = false
    }

    fun resume() {
        isResumed.value = true
    }

    suspend fun awaitResumed() {
        isResumed.first { it }
    }
}

class SearchBooksUseCase(
    private val gateway: BookSearchGateway,
) {

    @OptIn(ExperimentalCoroutinesApi::class)
    fun execute(
        request: BookSearchRequest,
        control: BookSearchControl,
    ): Flow<SearchRunEvent> = flow {
        val keyword = request.keyword.trim()
        if (keyword.isBlank()) return@flow

        control.awaitResumed()
        val sourceParts = gateway.getBookSourceParts(request.scope)
        if (sourceParts.isEmpty()) {
            throw NoStackTraceException("启用书源为空")
        }

        val concurrency = request.concurrency.coerceAtLeast(1)
        // 每完成一次准备即补入下一项，避免慢源阻塞整批；发起搜索仍按原书源顺序。
        val searchableSources = sourceParts.withIndex().asFlow()
            .flatMapMerge(concurrency) { (index, part) ->
                flow {
                    control.awaitResumed()
                    val source = gateway.getBookSource(part.bookSourceUrl)
                    if (source != null && !source.searchUrl.isNullOrBlank() &&
                        (request.types == null || source.bookSourceType in request.types)
                    ) {
                        emit(IndexedValue(index, source))
                    }
                }
            }.toList().sortedBy { it.index }.map { it.value }
        control.awaitResumed()
        if (searchableSources.isEmpty()) {
            throw NoStackTraceException("可搜索书源为空")
        }

        val merger = SearchResultMerger(keyword, request.matchMode)
        var hasMore = false
        var processedSources = 0
        var failedSources = 0
        var firstFailureMessage: String? = null

        emit(SearchRunEvent.Started)

        searchableSources.asFlow()
            .flatMapMerge(concurrency) { searchableSource ->
                flow {
                    control.awaitResumed()
                    val result = searchSource(searchableSource, keyword, request.page, request.matchMode)
                    if (result is SourceSearchResult.Found) {
                        result.books.forEach { it.releaseHtmlData() }
                    }
                    // 已发出的请求返回时如果用户正处于暂停状态，结果也先挂起，
                    // 保证暂停期间进度/列表冻结，点继续后再继续交付结果。
                    control.awaitResumed()
                    emit(result)
                }
            }
            .buffer(0)
            .collect { result ->
                currentCoroutineContext().ensureActive()
                control.awaitResumed()
                processedSources++
                when (result) {
                    is SourceSearchResult.Found -> {
                        hasMore = hasMore || (result.supportsNextPage && result.books.isNotEmpty())
                        if (result.books.isNotEmpty()) {
                            gateway.saveSearchBooks(result.books)
                        }
                        val change = merger.merge(result.books)
                        emit(
                            SearchRunEvent.Progress(
                                upsertBooks = change.upsertBooks,
                                removedBookUrls = change.removedBookUrls,
                                resultCount = merger.count,
                                processedSources = processedSources,
                                totalSources = searchableSources.size,
                            )
                        )
                    }

                    is SourceSearchResult.Failed -> {
                        failedSources++
                        if (firstFailureMessage.isNullOrBlank()) {
                            firstFailureMessage = result.throwable.localizedMessage
                        }
                        AppLog.put("书源搜索出错\n${result.throwable.localizedMessage}", result.throwable)
                        emit(
                            SearchRunEvent.Progress(
                                upsertBooks = emptyList(),
                                removedBookUrls = emptyList(),
                                resultCount = merger.count,
                                processedSources = processedSources,
                                totalSources = searchableSources.size,
                            )
                        )
                    }
                }
            }

        if (merger.count == 0 && failedSources == searchableSources.size) {
            val error = firstFailureMessage?.takeIf { it.isNotBlank() } ?: "全部书源搜索失败"
            throw NoStackTraceException(error)
        }

        emit(
            SearchRunEvent.Finished(
                isEmpty = merger.count == 0,
                hasMore = hasMore && !merger.resultLimitReached,
            )
        )
    }.flowOn(Dispatchers.IO)

    private suspend fun searchSource(
        source: BookSource,
        keyword: String,
        page: Int,
        matchMode: MatchMode,
    ): SourceSearchResult {
        return try {
            val supportsSearchPage = source.supportsSearchPage()
            if (page > 1 && !supportsSearchPage) {
                return SourceSearchResult.Found(emptyList())
            }
            val books = withTimeout(60000L) {
                WebBook.searchBookAwait(
                    source,
                    keyword,
                    page,
                    filter = { name, author, kind ->
                        matchMode == MatchMode.DEFAULT ||
                            name.contains(keyword, ignoreCase = true) ||
                            author.contains(keyword, ignoreCase = true) ||
                            kind?.contains(keyword, ignoreCase = true) == true
                    }
                )
            }
            SourceSearchResult.Found(books, supportsSearchPage)
        } catch (exception: Throwable) {
            coroutineContext.ensureActive()
            SourceSearchResult.Failed(exception)
        }
    }



    private sealed interface SourceSearchResult {
        data class Found(
            val books: List<SearchBook>,
            val supportsNextPage: Boolean = false,
        ) : SourceSearchResult

        data class Failed(val throwable: Throwable) : SourceSearchResult
    }

    private class SearchResultMerger(
        private val keyword: String,
        private val matchMode: MatchMode,
    ) {
        private companion object {
            const val MAX_RETAINED_SEARCH_RESULTS = 1000
        }

        private val equalBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val tagsBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val containsBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val otherBooks = LinkedHashMap<SearchBookKey, SearchBook>()
        private val bookUrlIndex = HashMap<String, SearchBookKey>()
        var resultLimitReached = false
            private set

        val count: Int
            get() = equalBooks.size + tagsBooks.size + containsBooks.size + otherBooks.size

        suspend fun merge(newBooks: List<SearchBook>): SearchBookChange {
            if (newBooks.isEmpty()) return SearchBookChange()

            val upsertBooks = arrayListOf<SearchBook>()
            val removedBookUrls = linkedSetOf<String>()
            // 不对可变 Map 求 hashCode；只有来源数增加才可能改变桶内的稳定顺序。
            val touchedBuckets = mutableListOf<LinkedHashMap<SearchBookKey, SearchBook>>()
            newBooks.forEach { newBook ->
                coroutineContext.ensureActive()
                val existingKey = bookUrlIndex[newBook.bookUrl]
                val bucket = existingKey?.let(::findBucket) ?: classifyBucket(newBook) ?: return@forEach
                val key = existingKey ?: SearchBookKey(newBook.name, newBook.author)
                val currentBook = bucket[key]
                if (currentBook == null) {
                    bucket[key] = newBook
                    bookUrlIndex[newBook.bookUrl] = key
                    upsertBooks.add(newBook)
                } else {
                    val updated = currentBook.withSearchOrigins(setOf(newBook.origin))
                    if (updated !== currentBook) {
                        bucket[key] = updated
                        if (touchedBuckets.none { it === bucket }) touchedBuckets.add(bucket)
                    }
                    upsertBooks.add(updated)
                }
                trimSearchBooks()?.let { removed ->
                    removedBookUrls.add(removed.bookUrl)
                    bookUrlIndex.remove(removed.bookUrl)
                    upsertBooks.removeAll { it.bookUrl == removed.bookUrl }
                }
            }
            // Re-sort touched buckets by origins.size descending
            touchedBuckets.forEach { bucket ->
                sortBucket(bucket)
            }
            return SearchBookChange(upsertBooks, removedBookUrls.toList())
        }

        /**
         * 将书籍分类到对应的优先级桶中：
         * - equalBooks: 书名或作者完全等于搜索词
         * - tagsBooks:   分类标签包含搜索词
         * - containsBooks: 书名或作者包含搜索词（非精确匹配）
         * - otherBooks:  其他结果（仅 DEFAULT 模式保留）
         */
        private fun classifyBucket(book: SearchBook): LinkedHashMap<SearchBookKey, SearchBook>? {
            return when {
                book.name.equals(keyword, ignoreCase = true) ||
                    book.author.equals(keyword, ignoreCase = true) -> equalBooks
                book.kind?.contains(keyword, ignoreCase = true) == true -> {
                    if (matchMode != MatchMode.DEFAULT) null else tagsBooks
                }
                book.name.contains(keyword, ignoreCase = true) ||
                    book.author.contains(keyword, ignoreCase = true) -> {
                    if (matchMode == MatchMode.EXACT) null else containsBooks
                }
                matchMode != MatchMode.DEFAULT -> null
                else -> otherBooks
            }
        }

        private fun findBucket(key: SearchBookKey): LinkedHashMap<SearchBookKey, SearchBook>? {
            return when {
                key in equalBooks -> equalBooks
                key in tagsBooks -> tagsBooks
                key in containsBooks -> containsBooks
                key in otherBooks -> otherBooks
                else -> null
            }
        }

        /**
         * 按 origins.size 降序重新排列桶内元素。
         * 使用 sortedEntries 重建 LinkedHashMap 以保持排序后的迭代顺序。
         */
        private fun sortBucket(bucket: LinkedHashMap<SearchBookKey, SearchBook>) {
            if (bucket.size <= 1) return
            val sorted = bucket.entries.sortedByDescending { it.value.origins.size }
            bucket.clear()
            sorted.forEach { (k, v) -> bucket[k] = v }
        }

        /**
         * 获取排序后的最终结果列表。
         * 每个桶内按来源数量降序排列（多源 = 更可靠），桶间按优先级拼接。
         */
        fun getSortedList(): List<SearchBook> {
            val sorted = ArrayList<SearchBook>(count)
            sorted.addAll(equalBooks.values.sortedByDescending { it.origins.size })
            sorted.addAll(tagsBooks.values.sortedByDescending { it.origins.size })
            sorted.addAll(containsBooks.values.sortedByDescending { it.origins.size })
            sorted.addAll(otherBooks.values)
            return sorted
        }

        private fun trimSearchBooks(): SearchBook? {
            if (count <= MAX_RETAINED_SEARCH_RESULTS) return null
            resultLimitReached = true
            return removeLast(otherBooks)
                ?: removeLast(tagsBooks)
                ?: removeLowestOrigin(containsBooks)
                ?: removeLowestOrigin(equalBooks)
        }

        private fun removeLast(bucket: LinkedHashMap<SearchBookKey, SearchBook>): SearchBook? {
            val key = bucket.keys.lastOrNull() ?: return null
            return bucket.remove(key)
        }

        private fun removeLowestOrigin(bucket: LinkedHashMap<SearchBookKey, SearchBook>): SearchBook? {
            val key = bucket.entries.minByOrNull { it.value.origins.size }?.key ?: return null
            return bucket.remove(key)
        }
    }

    private data class SearchBookKey(
        val name: String,
        val author: String,
    )

    private data class SearchBookChange(
        val upsertBooks: List<SearchBook> = emptyList(),
        val removedBookUrls: List<String> = emptyList(),
    )
}

// IO 合并器与会话、UI 异步消费同一本书，不能原地修改已发布的 origins。
internal fun SearchBook.withSearchOrigins(additional: Set<String>): SearchBook {
    if (origins.containsAll(additional)) return this
    return copy().also { updated ->
        updated.origins.addAll(origins)
        updated.origins.addAll(additional)
    }
}

internal fun BookSource.supportsSearchPage(): Boolean {
    val url = searchUrl.orEmpty()
    if (url.isBlank()) return false

    if (searchPageScriptPattern.findAll(url).any { searchPageTokenPattern.containsMatchIn(it.value) }) {
        return true
    }

    val staticUrl = searchPageScriptPattern.replace(url, "")
    return searchPageGroupPattern.containsMatchIn(staticUrl)
}

private val searchPageScriptPattern = Regex(
    pattern = """\{\{[\s\S]*?\}\}|<js>[\s\S]*?</js>|@js:[\s\S]*""",
    option = RegexOption.IGNORE_CASE,
)
private val searchPageTokenPattern = Regex("""(?<![A-Za-z0-9_])page(?![A-Za-z0-9_])""")
private val searchPageGroupPattern = Regex("""<[^<>]+>""")
