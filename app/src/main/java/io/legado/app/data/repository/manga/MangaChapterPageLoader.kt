package io.legado.app.data.repository.manga

import android.app.Application
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.ChapterCacheTheme
import io.legado.app.domain.model.manga.MangaChapterContent
import io.legado.app.domain.model.manga.MangaPageContent
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.model.webBook.ChapterContentResult
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.toList

/** Selects where chapter page metadata comes from without leaking that choice into presentation. */
internal class MangaChapterPageLoader(
    private val application: Application,
    private val database: AppDatabase,
) : AutoCloseable {

    private val retainedChapters =
        java.util.concurrent.ConcurrentHashMap<ChapterKey, LoadedChapter>()

    suspend fun load(
        book: Book,
        chapter: BookChapter,
        retain: Boolean = true,
    ): MangaChapterContent {
        val key = ChapterKey(book.bookUrl, chapter.index)
        val source = database.bookSourceDao.getBookSource(book.origin)
        val fingerprint = ChapterCacheTheme.current(source)?.fingerprint
        retainedChapters[key]?.takeIf { it.fingerprint == fingerprint }?.let { return it.content }
        val result = BookHelp.getContent(book, chapter, fingerprint)?.let { ChapterContentResult(it, fingerprint) }
            ?: fetchContent(book, chapter, source)
        val pages = chapterPages(chapter, result.content)
        result.requireCurrentTheme(source)
        if (retain) retainedChapters[key] = LoadedChapter(pages, result.themeFingerprint)
        return pages
    }

    private suspend fun chapterPages(chapter: BookChapter, content: String): MangaChapterContent {
        val imageUrls = BookHelp.flowImages(chapter, content)
            .distinctUntilChanged()
            .toList()
        if (imageUrls.isEmpty() && !chapter.isVolume) {
            throw NoStackTraceException(application.getString(io.legado.app.R.string.content_empty))
        }
        return MangaChapterContent(
            chapterIndex = chapter.index,
            chapterTitle = chapter.title,
            chapterUrl = chapter.url,
            pages = imageUrls.mapIndexed { index, url ->
                MangaPageContent(url, index, imageUrls.size)
            },
            isVolume = chapter.isVolume,
            chapterSubject = chapter.getFileName().substringBeforeLast('.'),
        )
    }

    private suspend fun fetchContent(book: Book, chapter: BookChapter, source: BookSource?): ChapterContentResult {
        if (source == null) throw NoStackTraceException(application.getString(io.legado.app.R.string.manga_reader_details_failed))
        val nextUrl = database.bookChapterDao.getChapter(book.bookUrl, chapter.index + 1)?.url
        return WebBook.getChapterContentResult(source, book, chapter, nextUrl)
    }

    fun retain(bookUrl: String, chapterIndexes: Set<Int>) {
        retainedChapters.entries.removeAll { (key, loaded) ->
            val release = key.bookUrl != bookUrl || key.chapterIndex !in chapterIndexes
            if (release) loaded.close()
            release
        }
    }

    override fun close() {
        retainedChapters.values.forEach(LoadedChapter::close)
        retainedChapters.clear()
    }

    private data class ChapterKey(val bookUrl: String, val chapterIndex: Int)

    /** Boundary for future archive/directory handles; current URL-backed chapters own no open stream. */
    private class LoadedChapter(val content: MangaChapterContent, val fingerprint: String?) : AutoCloseable {
        override fun close() = Unit
    }
}
