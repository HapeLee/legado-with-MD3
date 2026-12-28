package io.legado.app.domain.usecase

import androidx.room.withTransaction
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.model.ReadBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.mapAsync
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import java.util.concurrent.atomic.AtomicInteger

data class ChangeSourceMigrationOptions(
    val migrateChapters: Boolean = true,
    val migrateReadingProgress: Boolean = true,
    val migrateGroup: Boolean = true,
    val migrateCover: Boolean = true,
    val migrateCategory: Boolean = true,
    val migrateRemark: Boolean = true,
    val migrateAuthor: Boolean = true,
    val migrateReadConfig: Boolean = true,
    val deleteDownloadedChapters: Boolean = false,
)

data class ChangeBookSourceResult(
    val oldBookUrl: String,
    val book: Book,
)

data class BatchChangeBookSourceResult(
    val changedCount: Int,
    val failedCount: Int,
    val skippedCount: Int,
)

data class BatchChangeSourceCandidate(
    val source: BookSource,
    val book: Book,
    val chapterCount: Int,
)

data class BatchChangeSourcePreviewItem(
    val oldBook: Book,
    val candidates: List<BatchChangeSourceCandidate> = emptyList(),
    val selectedCandidateIndex: Int = 0,
    val status: BatchChangeSourcePreviewStatus = BatchChangeSourcePreviewStatus.NotFound,
) {
    val selectedCandidate: BatchChangeSourceCandidate?
        get() = candidates.getOrNull(selectedCandidateIndex)

    val canMigrate: Boolean
        get() = status == BatchChangeSourcePreviewStatus.Matched && selectedCandidate != null
}

enum class BatchChangeSourcePreviewStatus {
    Matched,
    NotFound,
    Skipped,
}

fun interface ChangeSourceSessionMigration {
    suspend fun reassign(oldBook: Book, newBook: Book)
}

class ChangeBookSourceUseCase(
    private val database: AppDatabase,
    private val bookDao: BookDao,
    private val bookChapterDao: BookChapterDao,
    private val otherSettingsGateway: OtherSettingsGateway,
    private val readSettingsGateway: ReadSettingsGateway,
    private val readRecordRepository: ReadRecordRepository,
    private val changeSourceSettingsGateway: ChangeSourceSettingsGateway,
    private val sessionMigration: ChangeSourceSessionMigration,
) {

    fun applyMigration(
        oldBook: Book,
        newBook: Book,
        chapters: List<BookChapter>,
        options: ChangeSourceMigrationOptions,
    ): Book {
        oldBook.migrateInto(
            target = newBook,
            chapters = chapters,
            options = options,
            defaultReplaceEnabled = otherSettingsGateway.currentSettings.replaceEnableDefault,
            chineseConverterType = readSettingsGateway.currentSettings.chineseConverterType,
            chapterMatchMode = changeSourceSettingsGateway.currentSettings.chapterMatchMode,
        )
        return newBook
    }

    suspend fun changeTo(
        oldBook: Book,
        newBook: Book,
        chapters: List<BookChapter>,
        options: ChangeSourceMigrationOptions,
    ): ChangeBookSourceResult {
        val oldBookUrl = oldBook.bookUrl
        applyMigration(oldBook, newBook, chapters, options)
        if (options.deleteDownloadedChapters) {
            BookHelp.clearCache(oldBook)
        } else if (oldBook.bookUrl != newBook.bookUrl || oldBook.origin != newBook.origin) {
            BookHelp.updateCacheFolder(oldBook, newBook)
        }
        database.withTransaction {
            bookChapterDao.delByBook(oldBook.bookUrl)
            bookDao.delete(oldBook)
            bookDao.insert(newBook)
            if (options.migrateChapters) {
                bookChapterDao.insert(*chapters.toTypedArray())
            }
            // 旧书已从书架删除，它的阅读会话必须跟着改挂到新副本，否则新副本的时长会从零开始。
            readRecordRepository.reassignBookReadSessions(oldBook, newBook)
        }
        // 只有书架事务成功才迁移搜索；预览、添加为新书或换源失败均不能复用另一册的会话。
        sessionMigration.reassign(oldBook, newBook)
        if (options.migrateChapters) {
            ReadBook.onChapterListUpdated(newBook, oldBookUrl)
        }
        return ChangeBookSourceResult(oldBookUrl, newBook)
    }

    suspend fun batchChangeTo(
        books: List<Book>,
        source: BookSource,
        options: ChangeSourceMigrationOptions,
        onProgress: (current: Int, total: Int, bookName: String) -> Unit,
    ): BatchChangeBookSourceResult {
        var changedCount = 0
        var failedCount = 0
        var skippedCount = 0
        books.forEachIndexed { index, book ->
            onProgress(index + 1, books.size, book.name)
            if (book.isLocal || book.origin == source.bookSourceUrl) {
                skippedCount++
                return@forEachIndexed
            }
            val newBook = WebBook.preciseSearchAwait(source, book.name, book.author)
                .onFailure {
                    AppLog.put("搜索书籍出错\n${it.localizedMessage}", it, true)
                }.getOrNull()
            if (newBook == null) {
                failedCount++
                return@forEachIndexed
            }
            val infoLoaded = kotlin.runCatching {
                if (newBook.tocUrl.isEmpty()) {
                    WebBook.getBookInfoAwait(source, newBook)
                }
            }.onFailure {
                AppLog.put("获取书籍详情出错\n${it.localizedMessage}", it, true)
            }.isSuccess
            if (!infoLoaded) {
                failedCount++
                return@forEachIndexed
            }
            val chapters = WebBook.getChapterListAwait(source, newBook)
                .onFailure {
                    AppLog.put("获取目录出错\n${it.localizedMessage}", it, true)
                }.getOrNull()
            if (chapters == null) {
                failedCount++
            } else {
                changeTo(book, newBook, chapters, options)
                changedCount++
            }
        }
        return BatchChangeBookSourceResult(changedCount, failedCount, skippedCount)
    }

    suspend fun prepareBatchChange(
        books: List<Book>,
        sources: List<BookSource>,
        concurrency: Int,
        onProgress: (current: Int, total: Int, bookName: String) -> Unit,
    ): List<BatchChangeSourcePreviewItem> {
        val progress = AtomicInteger(0)
        return books.withIndex().asFlow()
            .mapAsync(concurrency.coerceAtLeast(1)) { indexedBook ->
                val book = indexedBook.value
                onProgress(progress.incrementAndGet(), books.size, book.name)
                val previewItem = if (book.isLocal) {
                    BatchChangeSourcePreviewItem(
                        oldBook = book,
                        status = BatchChangeSourcePreviewStatus.Skipped
                    )
                } else {
                    val candidates = arrayListOf<BatchChangeSourceCandidate>()
                    sources.filterNot { it.bookSourceUrl == book.origin }.forEach { source ->
                        findBookInSource(book, source)?.let { candidate ->
                            candidates.add(candidate)
                        }
                    }
                    if (candidates.isEmpty()) {
                        BatchChangeSourcePreviewItem(oldBook = book)
                    } else {
                        BatchChangeSourcePreviewItem(
                            oldBook = book,
                            candidates = candidates,
                            status = BatchChangeSourcePreviewStatus.Matched
                        )
                    }
                }
                indexedBook.index to previewItem
            }
            .toList()
            .sortedBy { it.first }
            .map { it.second }
    }

    private suspend fun findBookInSource(
        oldBook: Book,
        source: BookSource,
    ): BatchChangeSourceCandidate? {
        val newBook = WebBook.preciseSearchAwait(source, oldBook.name, oldBook.author)
            .onFailure {
                AppLog.put("搜索书籍出错\n${it.localizedMessage}", it, true)
            }.getOrNull() ?: return null
        val chapters = loadCandidateChapters(source, newBook) ?: return null
        return BatchChangeSourceCandidate(
            source = source,
            book = newBook,
            chapterCount = chapters.size,
        )
    }

    suspend fun loadCandidateChapters(
        source: BookSource,
        book: Book,
    ): List<BookChapter>? {
        val infoLoaded = kotlin.runCatching {
            if (book.tocUrl.isEmpty()) {
                WebBook.getBookInfoAwait(source, book)
            }
        }.onFailure {
            AppLog.put("获取书籍详情出错\n${it.localizedMessage}", it, true)
        }.isSuccess
        if (!infoLoaded) return null
        val chapters = WebBook.getChapterListAwait(source, book)
            .onFailure {
                AppLog.put("获取目录出错\n${it.localizedMessage}", it, true)
            }.getOrNull() ?: return null
        book.totalChapterNum = chapters.size
        return chapters
    }

}
