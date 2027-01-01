package io.legado.app.data.repository

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterCacheTheme
import io.legado.app.help.book.ChapterSourceSnapshot
import io.legado.app.model.webBook.ChangeSourceChapterRequests
import io.legado.app.model.webBook.ChapterContentResult
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class PreparedChapterSourceRestore internal constructor(
    internal val book: Book,
    internal val chapter: BookChapter,
    internal val snapshot: ChapterSourceSnapshot,
) {
    val hasManualChanges: Boolean get() = snapshot.hasManualChanges
    val bookUrl: String get() = book.bookUrl
    val chapterIndex: Int get() = chapter.index
}

class ChapterSourceRepository(
    private val books: BookRepository,
    private val sources: BookSourceRepository,
) {
    suspend fun save(
        book: Book, chapterIndex: Int, content: String, origin: String, originName: String,
        chapterUrl: String, themeFingerprint: String?,
    ) = withContext(IO) {
        if (books.getBook(book.bookUrl)?.origin != book.origin) throw NoStackTraceException("书源已更换，请重新选择")
        val chapter = books.getChapter(book.bookUrl, chapterIndex) ?: throw NoStackTraceException("章节不存在")
        if (chapter.url != chapterUrl) throw NoStackTraceException("目录已更新，请重新选择章节")
        BookHelp.saveChapterSourceText(book, chapter, content, origin, originName, themeFingerprint)
    }

    suspend fun prepare(book: Book, chapterIndex: Int): PreparedChapterSourceRestore? = withContext(IO) {
        val chapter = books.getChapter(book.bookUrl, chapterIndex) ?: return@withContext null
        val snapshot = BookHelp.chapterSourceSnapshot(book, chapter) ?: return@withContext null
        PreparedChapterSourceRestore(book.copy(), chapter, snapshot)
    }

    /** A restore must not publish stale data after a concurrent edit or catalog change. */
    suspend fun restore(prepared: PreparedChapterSourceRestore, confirmed: Boolean): Boolean = withContext(IO) {
        require(confirmed || !prepared.hasManualChanges)
        val book = prepared.book
        val source = sources.getBookSource(book.origin)
        val metadata = prepared.snapshot.metadata
        val original = metadata.defaultText?.takeIf {
            it.isValid() && (it.edited || source == null || it.themeFingerprint == ChapterCacheTheme.current(source)?.fingerprint)
        }
        val result = if (original != null) {
            ChapterContentResult(original.content, original.themeFingerprint)
        } else {
            source ?: throw NoStackTraceException("书源不存在")
            val next = books.getChapter(book.bookUrl, prepared.chapter.index + 1)?.url
            val chapter = prepared.chapter.copy(title = metadata.defaultChapterTitle)
            ChangeSourceChapterRequests.get(source, book, chapter, next, reuse = false).also {
                it.requireCurrentTheme(source)
            }
        }
        ensureActive()
        val latestBook = books.getBook(book.bookUrl) ?: return@withContext false
        val latestChapter = books.getChapter(book.bookUrl, prepared.chapter.index) ?: return@withContext false
        if (latestBook.origin != book.origin || latestChapter.url != prepared.chapter.url) return@withContext false
        BookHelp.restoreChapterSourceText(
            latestBook, latestChapter, prepared.snapshot, result.content, result.themeFingerprint, edited = original?.edited == true,
        )
    }
}
