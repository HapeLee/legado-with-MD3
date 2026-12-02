package io.legado.app.model.cache

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Semaphore
import kotlin.coroutines.CoroutineContext

class CacheDownloadRepository {

    fun getChapter(bookUrl: String, index: Int): BookChapter? {
        return appDb.bookChapterDao.getChapter(bookUrl, index)
    }

    fun hasImageContent(
        book: Book,
        chapter: BookChapter,
        explicitDownload: Boolean = false,
        themeFingerprint: String? = null,
    ): Boolean {
        return if (explicitDownload) {
            BookHelp.hasExplicitImageContent(book, chapter, themeFingerprint)
        } else {
            BookHelp.hasImageContent(book, chapter, themeFingerprint)
        }
    }

    fun hasContent(book: Book, chapter: BookChapter, themeFingerprint: String?): Boolean {
        return BookHelp.hasContent(book, chapter, themeFingerprint)
    }

    fun saveCachedImagesTask(
        scope: CoroutineScope,
        context: CoroutineContext,
        bookSource: BookSource,
        book: Book,
        chapter: BookChapter,
        start: CoroutineStart = CoroutineStart.LAZY,
        onProgress: (suspend (completed: Int, total: Int) -> Unit)? = null,
        explicitDownload: Boolean = false,
        themeFingerprint: String? = null,
    ): Coroutine<Unit> {
        return Coroutine.async(scope, context, start = start, executeContext = context) {
            saveCachedImagesAwait(bookSource, book, chapter, onProgress, explicitDownload, themeFingerprint)
        }
    }

    suspend fun saveCachedImagesAwait(
        bookSource: BookSource,
        book: Book,
        chapter: BookChapter,
        onProgress: (suspend (completed: Int, total: Int) -> Unit)? = null,
        explicitDownload: Boolean = false,
        themeFingerprint: String? = null,
    ) {
        val content = BookHelp.getContent(book, chapter, themeFingerprint)
            ?: throw NoStackTraceException("${book.name} ${chapter.title} 图片缓存未完成：缺少正文")
        val failures = BookHelp.saveImages(bookSource, book, chapter, content, 1, onProgress, explicitDownload)
        if (!BookHelp.isChapterImageCacheComplete(book, chapter, failures)) {
            throw NoStackTraceException("${book.name} ${chapter.title} 图片缓存未完成")
        }
    }

    fun downloadContentTask(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        chapter: BookChapter,
        context: CoroutineContext,
        start: CoroutineStart = CoroutineStart.LAZY,
        executeContext: CoroutineContext = context,
        semaphore: Semaphore? = null,
    ): Coroutine<String> {
        return WebBook.getContent(
            scope = scope,
            bookSource = bookSource,
            book = book,
            bookChapter = chapter,
            context = context,
            start = start,
            executeContext = executeContext,
            semaphore = semaphore,
        )
    }

    fun cacheContentTask(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        chapter: BookChapter,
        context: CoroutineContext,
        start: CoroutineStart = CoroutineStart.LAZY,
        executeContext: CoroutineContext = context,
    ): Coroutine<String> {
        return Coroutine.async(
            scope = scope,
            context = context,
            start = start,
            executeContext = executeContext,
        ) {
            WebBook.getContentAwait(bookSource, book, chapter)
        }
    }

    suspend fun downloadContentAwait(
        bookSource: BookSource,
        book: Book,
        chapter: BookChapter,
    ): String {
        return WebBook.getContentAwait(bookSource, book, chapter)
    }
}
