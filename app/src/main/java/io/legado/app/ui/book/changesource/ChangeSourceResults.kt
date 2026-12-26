package io.legado.app.ui.book.changesource

import androidx.compose.runtime.Stable
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.ChangeSourceSortMode
import io.legado.app.help.config.SourceConfig
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.Locale

// SearchBook.equals 只看 URL。每次补全都换一个只读行，未变的行和列表节点继续共享。
@Stable
class ChangeSourceRow(val book: SearchBook) {
    internal val key = book.primaryStr()
    internal val chapterNumber = book.chapterWordCountText
        ?.takeIf { it.startsWith('[') }
        ?.substringBefore(']', "")
        ?.drop(1)?.toIntOrNull()
}

internal class ChangeSourceResults {
    private val rows = persistentListOf<ChangeSourceRow>().builder()
    private val positions = HashMap<String, Int>()

    fun put(book: SearchBook) {
        val row = ChangeSourceRow(book)
        val index = positions.getOrPut(row.key) { rows.size }
        if (index == rows.size) rows.add(row) else rows[index] = row
    }

    fun removeIf(predicate: (SearchBook) -> Boolean): List<SearchBook> {
        val removed = mutableListOf<SearchBook>()
        rows.removeAll { row -> predicate(row.book).also { if (it) removed.add(row.book) } }
        if (removed.isNotEmpty()) {
            positions.clear()
            rows.forEachIndexed { index, row -> positions[row.key] = index }
        }
        return removed
    }

    fun snapshot(): ImmutableList<ChangeSourceRow> = rows.build()
}

private class RankedSource(
    val row: ChangeSourceRow,
    val bookScore: Int,
    val sourceScore: Int,
)

private fun defaultSourceOrder(
    loadWordCount: Boolean,
    chapter: Boolean,
): Comparator<RankedSource> {
    var order = compareByDescending<RankedSource> { it.bookScore }
        .thenByDescending { it.sourceScore }
    if (loadWordCount) {
        order = order.thenByDescending { it.row.book.chapterWordCount > 1000 }
            .thenByDescending { it.row.chapterNumber ?: if (chapter) 0 else -1 }
            .thenByDescending { it.row.book.chapterWordCount }
    }
    return order.thenBy { it.row.book.originOrder }
}

/**
 * 对已经搜索到的结果按用户选择的规则排序。只做纯内存重排，不触发任何网络请求。
 */
internal fun sortChangeSourceRows(
    rows: ImmutableList<ChangeSourceRow>,
    loadWordCount: Boolean,
    sortMode: ChangeSourceSortMode,
    chapter: Boolean,
    bookScore: (SearchBook) -> Int = { ObservableSourceConfig.getBookScore(it) },
    sourceScore: (String) -> Int = { SourceConfig.getSourceScore(it) },
): ImmutableList<ChangeSourceRow> {
    if (rows.isEmpty()) return rows
    val ranked = rows.mapTo(ArrayList(rows.size)) { row ->
        RankedSource(row, bookScore(row.book), sourceScore(row.book.origin))
    }
    val defaultOrder = defaultSourceOrder(loadWordCount, chapter)
    val order = when (sortMode) {
        ChangeSourceSortMode.DEFAULT -> defaultOrder
        ChangeSourceSortMode.WORD_COUNT_DESC -> compareByDescending<RankedSource> {
            it.row.book.chapterWordCount.takeIf { count -> count >= 0 } ?: Int.MIN_VALUE
        }.then(defaultOrder)
        ChangeSourceSortMode.RESPOND_TIME_ASC -> compareBy<RankedSource> {
            it.row.book.respondTime.takeIf { time -> time >= 0 } ?: Int.MAX_VALUE
        }.then(defaultOrder)
        ChangeSourceSortMode.NAME_AZ -> compareBy<RankedSource> {
            it.row.book.originName.isBlank()
        }.thenBy {
            it.row.book.originName.trim().lowercase(Locale.ROOT)
        }.then(defaultOrder)
    }
    ranked.sortWith(order)
    return ranked.mapTo(persistentListOf<ChangeSourceRow>().builder()) { it.row }.build()
}

internal fun Flow<ChangeSourceSearchSessionState>.visibleResults(
    query: Flow<String>,
    loadWordCount: Flow<Boolean>,
    sortMode: Flow<ChangeSourceSortMode>,
    scoreVersion: Flow<Int>,
    chapter: Boolean,
): Flow<ImmutableList<ChangeSourceRow>> = map { it.results }
    .distinctUntilChanged { old, new -> old === new }
    .combine(loadWordCount.distinctUntilChanged()) { rows, wordCount -> rows to wordCount }
    .combine(sortMode.distinctUntilChanged()) { (rows, wordCount), mode ->
        Triple(rows, wordCount, mode)
    }
    .combine(scoreVersion) { (rows, wordCount, mode), _ ->
        sortChangeSourceRows(
            rows = rows,
            loadWordCount = wordCount,
            sortMode = mode,
            chapter = chapter,
        )
    }
    .combine(query) { rows, key ->
        if (key.isEmpty()) rows else rows.filterTo(persistentListOf<ChangeSourceRow>().builder()) { row ->
            val book = row.book
            book.originName.contains(key) || if (chapter) {
                book.name.contains(key)
            } else {
                book.latestChapterTitle?.contains(key) == true
            }
        }.build()
    }
    .flowOn(Dispatchers.Default)
    .conflate()