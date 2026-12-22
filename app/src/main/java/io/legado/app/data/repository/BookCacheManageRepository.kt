package io.legado.app.data.repository

import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.model.BookChapterCacheInfo
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterCacheTheme
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

class BookCacheManageRepository(
    private val bookDao: BookDao,
    private val bookChapterDao: BookChapterDao,
    private val bookGroupDao: BookGroupDao,
    private val bookSourceDao: BookSourceDao,
) {

    fun flowBooks(): Flow<List<Book>> = bookDao.flowAll().flowOn(Dispatchers.IO)

    fun flowSelectableGroups(): Flow<List<BookGroup>> =
        bookGroupDao.flowSelect().flowOn(Dispatchers.IO)

    suspend fun getAllBooks(): List<Book> = withContext(Dispatchers.IO) {
        bookDao.all
    }

    suspend fun getBook(bookUrl: String): Book? = withContext(Dispatchers.IO) {
        bookDao.getBook(bookUrl)
    }

    internal suspend fun chapterCacheInventory(book: Book): ChapterCacheInventory = withContext(Dispatchers.IO) {
        val theme = if (book.isLocal) null else ChapterCacheTheme.current(bookSourceDao.getBookSource(book.origin))
        ChapterCacheInventory(
            book, bookChapterDao.getChapterCacheInfoList(book.bookUrl), BookHelp.getChapterFiles(book), theme?.fingerprint,
        )
    }
}

/** 每次管理页扫描或批量入队独立取样；目录中缺失的章节无需逐个访问文件系统。 */
internal class ChapterCacheInventory(
    private val book: Book,
    val chapters: List<BookChapterCacheInfo>,
    private val fileNames: Set<String>,
    private val fingerprint: String?,
) {
    val cachedFileCount = fileNames.count { it.endsWith(".nb") }
    val hasFiles get() = fileNames.isNotEmpty()
    private val indices = fileNames.asSequence().filter { it.endsWith(".nb") }
        .mapNotNull { it.substringBefore('-').toIntOrNull() }.toHashSet()

    fun cachedChapters() = chapters.asSequence().filter { isCached(it, includeImages = false) }

    fun isCached(chapter: BookChapterCacheInfo, includeImages: Boolean): Boolean {
        if (chapter.isVolume || book.isLocalTxt) return true
        if (chapter.index !in indices) return false
        val entity = BookChapter(bookUrl = book.bookUrl, url = chapter.url, title = chapter.title, index = chapter.index)
        if (entity.getFileName() !in fileNames) return false
        return if (includeImages) {
            BookHelp.isChapterCacheComplete(book, entity, fingerprint)
        } else {
            BookHelp.hasContent(book, entity, fingerprint)
        }
    }
}
