package io.legado.app.domain.usecase

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.primaryStr
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** One scan's bounded catalog. Background enrichment and user selection share each source's lock. */
internal class ChangeSourceCatalog {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val books = ConcurrentHashMap<String, Book>()
    private val chapters = ConcurrentHashMap<String, List<BookChapter>>()
    var chapterCount = 0
        private set

    fun book(primary: String) = books[primary]?.copy()

    suspend fun info(book: Book, fetch: suspend () -> Unit) {
        val key = book.primaryStr()
        locks.getOrPut(key) { Mutex() }.withLock {
            val cached = books[key]
            if (cached != null) {
                book.useDetails(cached)
            } else {
                if (book.tocUrl.isEmpty()) fetch()
                currentCoroutineContext().ensureActive()
                if (book.tocUrl.isNotEmpty()) books[key] = book.copy()
            }
        }
    }

    suspend fun toc(book: Book, fetch: suspend () -> List<BookChapter>): List<BookChapter> {
        val key = book.primaryStr()
        return locks.getOrPut(key) { Mutex() }.withLock {
            chapters[key]?.let {
                books[key]?.let { cached -> book.useDetails(cached) }
                return@withLock it
            }
            val loaded = fetch()
            currentCoroutineContext().ensureActive()
            books[key] = book.copy()
            synchronized(this) {
                if (loaded.size in 1..12_000 && chapterCount + loaded.size <= 30_000) {
                    chapters[key] = loaded
                    chapterCount += loaded.size
                }
            }
            loaded
        }
    }

    @Synchronized
    fun remove(primary: String) {
        books.remove(primary)
        chapterCount -= chapters.remove(primary)?.size ?: 0
        locks.remove(primary)
    }

    // The caller keeps its own reading config/progress. Both detail and TOC rules may set variables.
    private fun Book.useDetails(cached: Book) {
        tocUrl = cached.tocUrl
        name = cached.name
        author = cached.author
        kind = cached.kind
        coverUrl = cached.coverUrl
        intro = cached.intro
        wordCount = cached.wordCount
        latestChapterTitle = cached.latestChapterTitle
        totalChapterNum = cached.totalChapterNum
        type = cached.type
        if (variable != cached.variable) {
            variable = cached.variable
            variableMap.clear()
            variableMap.putAll(cached.variableMap)
        }
    }
}
