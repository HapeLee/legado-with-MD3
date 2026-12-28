package io.legado.app.model.webBook

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.ChapterCacheTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.TimeUnit

/** 字数预览、选章、恢复共用只读请求。取消一个等待者不能中断仍有人需要的正文。 */
internal object ChangeSourceChapterRequests {
    private const val MAX_ENTRIES = 16
    private const val MAX_LENGTH = 50_000
    private val lifetime = TimeUnit.MINUTES.toNanos(5)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + PreviewChapterContent)
    internal data class Key(
        val origin: String, val revision: Long, val rule: Int, val bookUrl: String,
        val chapterUrl: String, val index: Int, val next: String?, val theme: String?,
        val bookVariable: String?, val chapterVariable: String?, val chapterTitle: String,
        val resourceUrl: String?, val baseUrl: String,
    )
    internal fun key(source: BookSource, book: Book, chapter: BookChapter, next: String?, theme: String?) =
        Key(
            source.bookSourceUrl, source.lastUpdateTime, source.ruleContent.hashCode(), book.bookUrl,
            chapter.url, chapter.index, next, theme,
            book.variable, chapter.variable, chapter.title, chapter.resourceUrl, chapter.baseUrl,
        )
    private class Flight(val task: Deferred<ChapterContentResult>) {
        var waiters = 0
        var cacheable = true
    }
    private data class Entry(val result: ChapterContentResult, val time: Long)
    private val pending = mutableMapOf<Key, Flight>()
    private val recent = LinkedHashMap<Key, Entry>(MAX_ENTRIES, 0.75f, true)

    fun clear() = synchronized(pending) {
        recent.clear()
        pending.values.forEach { it.cacheable = false }
    }

    suspend fun get(
        source: BookSource,
        book: Book,
        chapter: BookChapter,
        next: String?,
        reuse: Boolean = true,
    ): ChapterContentResult {
        currentCoroutineContext().ensureActive()
        val key = key(source, book, chapter, next, ChapterCacheTheme.current(source)?.fingerprint)
        val flight = synchronized(pending) {
            // 恢复缺少原稿时必须取新正文，但可加入尚未完成的同章请求。
            val existing = pending[key]
            if (existing != null) {
                existing.waiters++
                existing
            } else {
                val cached = recent[key]
                if (reuse && cached != null && System.nanoTime() - cached.time < lifetime) return cached.result
                recent.remove(key)
                val input = book.copy().also { it.tocHtml = book.tocHtml }
                val request = Flight(scope.async(start = CoroutineStart.LAZY) {
                    WebBook.getChapterContentResult(source, input, chapter.copy(), next, needSave = false)
                })
                request.waiters++
                pending[key] = request
                request
            }
        }
        try {
            val result = flight.task.await()
            synchronized(pending) {
                if (pending.remove(key, flight) && flight.cacheable && result.content.length in 1..MAX_LENGTH &&
                    result.themeFingerprint == key.theme
                ) {
                    recent[key] = Entry(result, System.nanoTime())
                    if (recent.size > MAX_ENTRIES) recent.remove(recent.keys.first())
                }
            }
            return result
        } finally {
            synchronized(pending) {
                if (--flight.waiters == 0 && pending.remove(key, flight)) flight.task.cancel()
            }
        }
    }
}
