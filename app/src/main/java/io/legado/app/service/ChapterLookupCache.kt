package io.legado.app.service

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 按 (bookUrl, chapterIndex) 缓存一次异步查询结果，供逐句回放复用。
 *
 * 听书下载区探测原本每句都要查一次下载记录、拉一次音色表并逐个算哈希，
 * 同一章内这些输入在章节切换前不变；换章自然重查，下载落记录后由调用方显式 [invalidate]。
 * 同一章并发进入时由 [loadMutex] 合并成一次加载。
 */
internal class ChapterLookupCache<T>(
    private val loader: suspend (bookUrl: String, chapterIndex: Int) -> T,
) {
    private data class Entry<T>(
        val bookUrl: String,
        val chapterIndex: Int,
        val value: T,
    )

    private val entry = AtomicReference<Entry<T>?>(null)
    private val loadMutex = Mutex()

    suspend fun get(bookUrl: String, chapterIndex: Int): T {
        entry.get()?.takeIf { it.bookUrl == bookUrl && it.chapterIndex == chapterIndex }
            ?.let { return it.value }
        return loadMutex.withLock {
            entry.get()?.takeIf { it.bookUrl == bookUrl && it.chapterIndex == chapterIndex }
                ?.let { return@withLock it.value }
            val loaded = loader(bookUrl, chapterIndex)
            entry.set(Entry(bookUrl, chapterIndex, loaded))
            loaded
        }
    }

    fun invalidate() {
        entry.set(null)
    }
}