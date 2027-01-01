package io.legado.app.ui.book.search

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.MatchMode
import io.legado.app.domain.usecase.BookSearchRequest
import io.legado.app.domain.usecase.BookSearchSessionManager
import io.legado.app.domain.usecase.SearchBooksUseCase
import io.legado.app.domain.usecase.withSearchOrigins
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class BookSearchSessionManagerTest {
    private val request = BookSearchRequest("book", 2, BookSearchScope(""), MatchMode.DEFAULT, 3)
    private val visible = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var session: BookSearchSessionManager? = null

    private fun manager(gateway: BookSearchGateway) =
        BookSearchSessionManager(SearchBooksUseCase(gateway), visible, scope).also { session = it }

    @After
    fun tearDown() {
        session?.close()
    }

    @Test
    fun `origin updates leave published book untouched and change UI count`() {
        val first = SearchBook(bookUrl = "url", origin = "a")
        val second = first.withSearchOrigins(setOf("a", "b"))
        assertEquals(setOf("a"), first.origins)
        assertEquals(setOf("a", "b"), second.origins)
        assertSame(second, second.withSearchOrigins(setOf("b")))
        assertNotEquals(SearchResultItemUi(first), SearchResultItemUi(second))
    }

    @Test
    fun `bounded preparation can pause and resume and deliver every source`() = runBlocking {
        val gateway = StaticSources()
        val manager = manager(gateway)
        manager.start(request)
        withTimeout(5000) {
            gateway.firstBatch.await()
            manager.pause()
            gateway.release.complete(Unit)
            assertTrue(manager.state.value.isPaused)
            assertEquals(0, manager.state.value.processedSources)
            manager.resume()
            val finished = manager.state.first { !it.isSearching }
            assertEquals(100, finished.processedSources)
            assertEquals(100, finished.totalSources)
            assertTrue(finished.finishedEmpty)
            assertFalse(finished.isPaused)
            assertEquals(request.concurrency, gateway.peak.get())
        }
    }

    @Test
    fun `cancelling a paused search does not finish its replacement`() = runBlocking {
        val gateway = StaticSources()
        val manager = manager(gateway)
        manager.start(request)
        withTimeout(5000) {
            gateway.firstBatch.await()
            manager.pause()
            manager.cancel()
            assertTrue(manager.state.value.isCancelled)
            assertFalse(manager.state.value.isPaused)
            manager.start(request.copy(keyword = "replacement"))
            gateway.release.complete(Unit)
            val finished = manager.state.first { !it.isSearching }
            assertEquals("replacement", finished.keyword)
            assertFalse(finished.isCancelled)
            assertEquals(100, finished.processedSources)
        }
    }

    @Test
    fun `retry after source preparation fails does not skip the failed page`() = runBlocking {
        val gateway = StaticSources()
        var fail = true
        val manager = manager(object : BookSearchGateway by gateway {
            override suspend fun getBookSourceParts(scope: BookSearchScope): List<BookSourcePart> {
                if (fail) error("source list unavailable")
                return gateway.getBookSourceParts(scope)
            }
        })
        withTimeout(5000) {
            manager.start(request)
            val failed = manager.state.first { !it.isSearching }
            assertEquals("source list unavailable", failed.errorMessage)
            fail = false
            gateway.release.complete(Unit)
            manager.loadMore(request.concurrency)
            val finished = manager.state.first { !it.isSearching }
            assertEquals(request.page, finished.page)
            assertEquals(100, finished.processedSources)
        }
    }

    @Test
    fun `background pauses without stealing manual pause and close cancels active work`() = runBlocking {
        val gateway = StaticSources()
        val manager = manager(gateway)
        manager.start(request)
        withTimeout(5000) {
            gateway.firstBatch.await()
            visible.value = false
            manager.state.first { it.isPaused }
            visible.value = true
            manager.state.first { !it.isPaused }
            manager.pause()
            visible.value = false
            manager.resume()
            assertTrue(manager.state.value.isPaused)
            manager.pause()
            visible.value = true
            gateway.release.complete(Unit)
            assertTrue(manager.state.value.isPaused)
            manager.close()
            assertFalse(manager.state.value.isSearching)
            assertTrue(manager.state.value.keyword.isBlank())
        }
    }

    @Test
    fun `one slow source does not block the next preparation slot`() = runBlocking {
        val gateway = StaticSources()
        val fourth = CompletableDeferred<Unit>()
        val manager = manager(object : BookSearchGateway by gateway {
            override suspend fun getBookSource(sourceUrl: String): BookSource? {
                if (sourceUrl == "source-0") gateway.release.await()
                if (sourceUrl == "source-3") fourth.complete(Unit)
                return null
            }
        })
        manager.start(request)
        withTimeout(5000) { fourth.await() }
        assertTrue(manager.state.value.isSearching)
        gateway.release.complete(Unit)
        val finished = withTimeout(5000) { manager.state.first { !it.isSearching } }
        assertTrue(finished.errorMessage != null)
    }

    // 静态地址不支持第二页，经过完整的调度与进度流程但不触发网络请求。
    private class StaticSources : BookSearchGateway {
        val firstBatch = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val peak = AtomicInteger()
        private val active = AtomicInteger()

        override suspend fun getBookSourceParts(scope: BookSearchScope) =
            List(100) { BookSourcePart(bookSourceUrl = "source-$it") }

        override suspend fun getBookSource(sourceUrl: String): BookSource {
            val count = active.incrementAndGet()
            peak.accumulateAndGet(count, ::maxOf)
            if (count == 3) firstBatch.complete(Unit)
            try {
                release.await()
                return BookSource(bookSourceUrl = sourceUrl, searchUrl = "https://example.org/static")
            } finally {
                active.decrementAndGet()
            }
        }

        override suspend fun saveSearchBooks(books: List<SearchBook>) = error("Unexpected write")
    }
}
