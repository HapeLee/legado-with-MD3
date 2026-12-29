package io.legado.app.ui.book.changesource

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.SearchRepository
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.settings.ChangeSourceSettings
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.usecase.ChangeSourceSearchEvent
import io.legado.app.domain.usecase.ChangeSourceSearchUseCase
import io.legado.app.domain.usecase.SourceSearchOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

class ChangeSourceSearchSessionManagerTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val settings = object : ChangeSourceSettingsGateway by unused<ChangeSourceSettingsGateway>() {
        override var currentSettings = ChangeSourceSettings()
    }

    private fun manager(repository: SearchRepository) = ChangeSourceSearchSessionManager(
        ChangeSourceSearchUseCase(unused(), settings, unused()),
        repository, settings, ChangeSourceValidSourceCache(temp.root.resolve("test.json")),
    )

    @Test
    fun `enrichment targets only results missing requested information`() {
        val raw = SearchBook(origin = "a", bookUrl = "url", latestChapterTitle = "第一章")
        assertFalse(raw.needsEnrichment(ChangeSourceSettings(loadInfo = false, loadToc = false, loadWordCount = false)))
        assertTrue(raw.needsEnrichment(ChangeSourceSettings(loadInfo = true, loadToc = false, loadWordCount = false)))
        assertTrue(raw.needsEnrichment(ChangeSourceSettings(loadInfo = false, loadToc = true, loadWordCount = false)))
        assertTrue(raw.needsEnrichment(ChangeSourceSettings(loadInfo = false, loadToc = false, loadWordCount = true)))

        val withMatch = raw.copy(
            tocUrl = "https://example.com/toc",
            chapterWordCountText = "[1] 第一章 · 共10章",
        )
        assertFalse(withMatch.needsEnrichment(ChangeSourceSettings(loadInfo = true, loadToc = true, loadWordCount = false)))
        assertTrue(withMatch.needsEnrichment(ChangeSourceSettings(loadInfo = false, loadToc = true, loadWordCount = true)))

        val complete = withMatch.copy(
            chapterWordCountText = "[1] 第一章 · 共10章\n字数：1234",
            chapterWordCount = 1234,
        )
        assertFalse(complete.needsEnrichment(ChangeSourceSettings(loadInfo = true, loadToc = true, loadWordCount = true)))
    }

    @Test
    fun `replacing a URL refreshes word count without changing previous snapshots or order`() {
        val results = ChangeSourceResults()
        val book = SearchBook(origin = "a", bookUrl = "url")
        results.put(book)
        results.put(book.copy(origin = "b"))
        val first = results.snapshot()
        assertSame(first, results.snapshot())
        results.put(book.copy(chapterWordCount = 1234, chapterWordCountText = "[17] title"))
        val next = results.snapshot()
        assertNotEquals(first, next)
        assertEquals(-1, first.first().book.chapterWordCount)
        assertEquals(1234, next.first().book.chapterWordCount)
        assertEquals(17, next.first().chapterNumber)
        assertSame(first.last(), next.last())
        results.removeIf { it.origin == "a" }
        results.put(book.copy(origin = "b", chapterWordCount = 42))
        assertEquals(42, results.snapshot().single().book.chapterWordCount)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `burst batches writes and conflates snapshots without dropping progress or results`() = runTest {
        val writes = mutableListOf<Int>()
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun saveSearchBooks(books: List<SearchBook>) {
                writes.add(books.size)
                assertTrue(books.all { it.infoHtml == null })
            }
        })
        val runtime = ChangeSourceSearchSessionManager.SessionRuntime(
            "chapter:book:1", Book(), "book", "", true, 1, "one",
        )
        val states = mutableListOf<ChangeSourceSearchSessionState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            runtime.state.collect { states.add(it) }
        }
        val count = 1000
        val tracker = ChangeSourceSearchSessionManager.ScanTracker()
        manager.collectSearchEvents(runtime, flow {
            emit(ChangeSourceSearchEvent.Started(count))
            repeat(count) { i ->
                val book = SearchBook(origin = "s$i", bookUrl = "b$i").apply { infoHtml = "raw" }
                val details = book.toBook()
                val toc = runtime.catalog.toc(details) { listOf(BookChapter(index = i)) }
                emit(ChangeSourceSearchEvent.Result(book, details, toc))
                emit(ChangeSourceSearchEvent.Progress(i + 1, count, i + 1, "source", book.origin))
            }
            emit(ChangeSourceSearchEvent.Finished(false))
        }, tracker = tracker)
        assertEquals(count, writes.sum())
        assertTrue(writes.size < count)
        assertEquals(count, tracker.scannedOrigins.size)
        assertEquals(count, tracker.successfulOrigins.size)
        assertEquals(count, runtime.catalog.chapterCount)
        assertEquals(count, states.last().processedSources)
        assertEquals(count, states.last().results.size)
        assertTrue(states.size <= 4)
        println("$count results: ${writes.size} writes, ${states.size} states including initial")
    }

    @Test
    fun `source resolved events classify found and not found origins for future ordering`() = runTest {
        val manager = manager(unused())
        val runtime = ChangeSourceSearchSessionManager.SessionRuntime(
            "book:history", Book(), "book", "", false, null, null,
        )
        val tracker = ChangeSourceSearchSessionManager.ScanTracker()
        manager.collectSearchEvents(runtime, flow {
            emit(ChangeSourceSearchEvent.Started(3))
            emit(ChangeSourceSearchEvent.SourceResolved("a", SourceSearchOutcome.FOUND))
            emit(ChangeSourceSearchEvent.SourceResolved("b", SourceSearchOutcome.NOT_FOUND))
            emit(ChangeSourceSearchEvent.SourceResolved("c", SourceSearchOutcome.UNKNOWN))
            emit(ChangeSourceSearchEvent.Progress(1, 3, 1, "a", "a"))
            emit(ChangeSourceSearchEvent.Progress(2, 3, 1, "b", "b"))
            emit(ChangeSourceSearchEvent.Progress(3, 3, 1, "c", "c"))
            emit(ChangeSourceSearchEvent.Finished(false))
        }, tracker = tracker)
        assertEquals(setOf("a"), tracker.successfulOrigins)
        assertEquals(setOf("b"), tracker.notFoundOrigins)
        assertEquals(setOf("a", "b", "c"), tracker.scannedOrigins)
    }

    @Test
    fun `a sparse progress update reaches UI even while the next source is slow`() = runTest {
        val manager = manager(unused())
        val runtime = ChangeSourceSearchSessionManager.SessionRuntime(
            "book:one", Book(), "book", "", false, null, null,
        )
        manager.collectSearchEvents(runtime, flow {
            emit(ChangeSourceSearchEvent.Progress(1, 2, 0, "one"))
            kotlinx.coroutines.delay(250)
            assertEquals(1, runtime.state.value.processedSources)
            emit(ChangeSourceSearchEvent.Progress(2, 2, 0, "two"))
            emit(ChangeSourceSearchEvent.Finished(true))
        })
        assertEquals(2, runtime.state.value.processedSources)
    }

    @Test
    fun `same title copies own different rows active origins and pause states`() = runBlocking {
        val a = Book(name = "book", author = "writer", bookUrl = "book/A", origin = "first")
        val b = a.copy(bookUrl = "book/a", origin = "second")
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun findChangeSourceBooks(
                name: String, author: String, screenKey: String, group: String,
            ): List<SearchBook> = awaitCancellation()
        })
        val key = changeSourceBookSessionKey(a)
        assertNotEquals(key, changeSourceBookSessionKey(a.copy(bookUrl = b.bookUrl)))
        assertNotEquals(key, changeSourceBookSessionKey(a.copy(type = io.legado.app.constant.BookType.audio)))
        val otherKey = changeSourceChapterSessionKey(b, 9, "chapter")
        val first = manager.getOrCreateSession(key, a, a.name, a.author, true)
        val second = manager.getOrCreateSession(otherKey, b, b.name, b.author, true, 9, "chapter")
        try {
            first.put(SearchBook(origin = "s", bookUrl = "b"), null)
            manager.pause(key)
            assertEquals(1, first.state.value.results.size)
            assertTrue(second.state.value.results.isEmpty())
            assertFalse(second.state.value.isPaused)
            assertEquals(a.origin, first.activeOrigin)
            assertEquals(b.origin, second.activeOrigin)
        } finally {
            manager.clearSession(key)
            manager.clearSession(otherKey)
        }
    }

    @Test
    fun `both entry points share one running scan and its pause resume and cancellation`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun findChangeSourceBooks(
                name: String, author: String, screenKey: String, group: String,
            ): List<SearchBook> {
                calls.incrementAndGet()
                started.complete(Unit)
                awaitCancellation()
            }
        })
        val book = Book(name = "book", author = "writer", origin = "default", bookUrl = "one")
        val bookKey = changeSourceBookSessionKey(book)
        val chapterKey = changeSourceChapterSessionKey(book, 1, "second")
        val scan = manager.getOrCreateSession(bookKey, book, book.name, book.author, true)
        withTimeout(5000) { started.await() }
        val job = checkNotNull(scan.job)
        val chapter = manager.getOrCreateSession(chapterKey, book, book.name, book.author, true, 1, "second")
        try {
            assertSame(job, chapter.job)
            manager.pause(chapterKey)
            assertTrue(manager.stateFlow(bookKey).value.isPaused)
            manager.resume(bookKey)
            assertFalse(manager.stateFlow(chapterKey).value.isPaused)
            val nextKey = changeSourceChapterSessionKey(book, 2, "third")
            manager.getOrCreateSession(nextKey, book, book.name, book.author, true, 2, "third")
            assertSame(job, scan.job)
            assertTrue(job.isActive)
            assertEquals(1, calls.get())
            manager.cancel(nextKey)
            assertTrue(manager.stateFlow(bookKey).value.isCancelled)
            assertTrue(job.isCancelled)
        } finally {
            manager.clearSession(bookKey)
        }
    }

    @Test
    fun `chapter first shares completed scan and scope expansion only scans new origins`() = runBlocking {
        val calls = CopyOnWriteArrayList<String>()
        val gateway = object : BookSearchGateway by unused<BookSearchGateway>() {
            override suspend fun getBookSourceParts(scope: BookSearchScope) =
                scope.sourceUrls.map { BookSourcePart(bookSourceUrl = it) }
            override suspend fun getBookSource(sourceUrl: String): BookSource? {
                calls.add(sourceUrl)
                return null
            }
        }
        val download = object : DownloadCacheSettingsGateway by unused<DownloadCacheSettingsGateway>() {
            override val currentSettings = DownloadCacheSettings(threadCount = 2)
        }
        val repository = object : SearchRepository by unused<SearchRepository>() {
            override suspend fun findChangeSourceBooks(
                name: String, author: String, screenKey: String, group: String,
            ) = emptyList<SearchBook>()
        }
        val manager = ChangeSourceSearchSessionManager(
            ChangeSourceSearchUseCase(gateway, settings, download), repository, settings,
            ChangeSourceValidSourceCache(temp.root.resolve("history.json")),
        )
        val book = Book(name = "novel", origin = "a", author = "writer", bookUrl = "a/book")
        val chapterKey = changeSourceChapterSessionKey(book, 3, "chapter")
        val bookKey = changeSourceBookSessionKey(book)
        settings.currentSettings = ChangeSourceSettings(searchScope = "a::a,b::b")
        val runtime = manager.getOrCreateSession(
            chapterKey, book, book.name, book.author, true, 3, "chapter", activeOrigin = "b",
        )
        withTimeout(5000) {
            runtime.job?.join()
            assertEquals(listOf("b", "a"), calls)
            assertSame(runtime, manager.getOrCreateSession(bookKey, book, book.name, book.author, true))
            assertEquals(2, manager.stateFlow(bookKey).value.processedSources)
            settings.currentSettings = settings.currentSettings.copy(searchScope = "b::b", loadToc = true)
            manager.refreshAndSearch(bookKey)
            runtime.job?.join()
            assertEquals(1, manager.stateFlow(chapterKey).value.processedSources)
            settings.currentSettings = settings.currentSettings.copy(searchScope = "a::a,b::b,c::c")
            manager.refreshAndSearch(bookKey)
            runtime.job?.join()
            assertEquals(3, manager.stateFlow(bookKey).value.processedSources)
            assertEquals(listOf("b", "a", "c"), calls)
            manager.startSearch(bookKey)
            runtime.job?.join()
            assertEquals("a", calls[3])
            assertEquals(6, calls.size)
            manager.clearSession(bookKey)
        }
    }

    @Test
    fun `chapter projections reuse the same match and reject stale chapter counts including Room writes`() = runTest {
        val persisted = mutableListOf<SearchBook>()
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun saveSearchBooks(books: List<SearchBook>) {
                persisted += books
            }
        })
        val runtime = ChangeSourceSearchSessionManager.SessionRuntime(
            "book:test", Book(), "book", "", true, 0, "one",
        )
        val initial = runtime.main.target
        val row = SearchBook(origin = "a", bookUrl = "book")
        val first = row.copy(chapterWordCountText = "[1] one\n字数：100", chapterWordCount = 100)
        runtime.put(row, null)
        runtime.put(first, initial)
        val chapter = SourceView("chapter:test", initial).apply { resetFrom(runtime.main) }
        runtime.chapter = chapter
        assertEquals(100, chapter.rows.snapshot().single().book.chapterWordCount)
        val second = initial.copy(index = 1, title = "two")
        runtime.select(chapter.key, second)
        assertEquals(-1, chapter.rows.snapshot().single().book.chapterWordCount)
        val match = row.copy(chapterWordCountText = "[2] two\n字数：234", chapterWordCount = 234)
        manager.collectSearchEvents(runtime, flow {
            emit(ChangeSourceSearchEvent.Result(match, match.toBook(), null))
            emit(ChangeSourceSearchEvent.Finished(false))
        }, target = second)
        runtime.put(first, initial)
        runtime.publishPending()
        assertEquals(100, runtime.state.value.results.single().book.chapterWordCount)
        assertEquals(234, chapter.state.value.results.single().book.chapterWordCount)
        assertEquals(-1, persisted.single().chapterWordCount)
        assertEquals(null, persisted.single().chapterWordCountText)
        runtime.select(chapter.key, second.copy(mode = ChapterMatchMode.TITLE))
        assertEquals(-1, chapter.rows.snapshot().single().book.chapterWordCount)
    }

    @Test
    fun `active scan survives source switch reopen and other actions without restarting`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun findChangeSourceBooks(
                name: String, author: String, screenKey: String, group: String,
            ): List<SearchBook> {
                started.complete(Unit)
                release.await()
                return emptyList()
            }
        })
        val oldBook = Book(bookUrl = "old-source")
        val newBook = Book(bookUrl = "new-source")
        val key = changeSourceBookSessionKey(newBook)
        val runtime = manager.getOrCreateSession(
            changeSourceBookSessionKey(oldBook), oldBook, "星海归途", "测试作者", false,
        )
        withTimeout(5000) { started.await() }
        val scanningJob = checkNotNull(runtime.job)
        assertTrue(runtime.state.value.isSearching)

        // 切源后同一本书以新 bookUrl 重新打开：应接回原会话并更新当前书籍引用，不取消扫描。
        manager.reassign(oldBook, newBook)
        assertFalse(manager.hasSession(changeSourceBookSessionKey(oldBook)))
        val reopened = manager.getOrCreateSession(
            key, newBook, "星海归途", "作者：测试作者", true,
        )
        assertSame(runtime, reopened)
        assertEquals("new-source", runtime.oldBook.bookUrl)
        assertSame(scanningJob, runtime.job)

        // 换源过程中的刷新、编辑书源返回单源刷新、校验作者/范围刷新都不应该重启。
        manager.startSearch(key)
        manager.startSearch(key, "edited-origin")
        manager.refreshAndSearch(key)
        assertSame(scanningJob, runtime.job)
        assertTrue(runtime.state.value.isSearching)

        // 取消正在进行的扫描后会话被清理；后台任务不会因取消以外的操作被重启。
        assertSame(scanningJob, runtime.job)
        manager.clearSession(key)
        assertFalse(manager.hasSession(key))
    }

    @Test
    fun `finishing overlapping scans releases excess idle sessions without another open`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun findChangeSourceBooks(
                name: String, author: String, screenKey: String, group: String,
            ): List<SearchBook> = awaitCancellation()

            override suspend fun getBookSourcePart(sourceUrl: String): BookSourcePart? {
                release.await()
                return null
            }
        })
        val sessions = (1..8).map { index ->
            val key = "book:$index"
            val runtime = manager.getOrCreateSession(key, Book(bookUrl = "$index"), "book", "", false)
            manager.cancel(key)
            manager.startSearch(key, "removed")
            runtime
        }
        val jobs = sessions.map { checkNotNull(it.job) }
        assertTrue(sessions.all { manager.hasSession(it.key) && it.state.value.isSearching })
        release.complete(Unit)
        withTimeout(5000) { jobs.forEach { it.join() } }
        assertEquals(6, sessions.count { manager.hasSession(it.key) })
    }

    @Test
    fun `only confirmed empty origins are removed from results and storage`() = runTest {
        val deleted = mutableListOf<String>()
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun deleteSearchBooks(books: List<SearchBook>) {
                deleted.addAll(books.map { it.origin })
            }
        })
        val runtime = ChangeSourceSearchSessionManager.SessionRuntime(
            "book:test", Book(), "book", "", false, null, null,
        )
        listOf("unknown", "empty").forEach { runtime.put(SearchBook(origin = it, bookUrl = it), null) }
        manager.collectSearchEvents(runtime, flow {
            emit(ChangeSourceSearchEvent.Progress(1, 2, 0, "unknown", "unknown"))
            emit(ChangeSourceSearchEvent.SourceResolved("empty", SourceSearchOutcome.NOT_FOUND))
            emit(ChangeSourceSearchEvent.Progress(2, 2, 0, "empty", "empty"))
            emit(ChangeSourceSearchEvent.Finished(true))
        }, tracker = ChangeSourceSearchSessionManager.ScanTracker())
        assertEquals(listOf("empty"), deleted)
        assertEquals("unknown", runtime.state.value.results.single().book.origin)
    }

    @Test
    fun `late event from cancelled scan cannot publish or save after immediate restart`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val saved = CopyOnWriteArrayList<String>()
        val manager = manager(object : SearchRepository by unused<SearchRepository>() {
            override suspend fun findChangeSourceBooks(
                name: String, author: String, screenKey: String, group: String,
            ): List<SearchBook> = awaitCancellation()
            override suspend fun getBookSourcePart(sourceUrl: String): BookSourcePart? = awaitCancellation()
            override suspend fun saveSearchBooks(books: List<SearchBook>) {
                saved.addAll(books.map { it.origin })
            }
        })
        val book = Book(bookUrl = "one")
        val key = changeSourceBookSessionKey(book)
        val runtime = manager.getOrCreateSession(key, book, "book", "", false)
        try {
            withTimeout(5_000) {
                // 单独持有回调协程，模拟底层请求忽略取消、在下一轮启动后才交付。
                val delayed = launch {
                    manager.collectSearchEvents(runtime, flow {
                        entered.complete(Unit)
                        release.await()
                        emit(ChangeSourceSearchEvent.Result(SearchBook(origin = "late"), book, null))
                    })
                }
                entered.await()
                manager.cancel(key)
                manager.startSearch(key, "next")
                release.complete(Unit)
                delayed.join()
                assertTrue(delayed.isCancelled)
                assertTrue(saved.isEmpty())
                assertTrue(runtime.main.rows.snapshot().isEmpty())
                assertTrue(runtime.state.value.isSearching)
            }
        } finally {
            manager.clearSession(key)
        }
    }

    @Test
    fun `stop during database warmup cannot restart or overwrite a reopened search`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val sourceLookup = CompletableDeferred<Unit>()
        val gateway = object : BookSearchGateway by unused<BookSearchGateway>() {
            override suspend fun getBookSourceParts(scope: BookSearchScope): List<BookSourcePart> {
                sourceLookup.complete(Unit)
                return emptyList()
            }
        }
        val repository = object : SearchRepository by unused<SearchRepository>() {
            override suspend fun findChangeSourceBooks(
                name: String, author: String, screenKey: String, group: String,
            ): List<SearchBook> {
                started.complete(Unit)
                // 模拟已经进入同步数据库调用的旧请求，取消后仍会返回。
                withContext(NonCancellable) { release.await() }
                return listOf(SearchBook(bookUrl = "old"))
            }

            override suspend fun getBookSourcePart(sourceUrl: String): BookSourcePart? = null
        }
        val manager = ChangeSourceSearchSessionManager(
            ChangeSourceSearchUseCase(gateway, settings, unused()), repository, settings,
            ChangeSourceValidSourceCache(temp.root.resolve("history.json")),
        )
        val key = "book:one"
        val book = Book(bookUrl = "one")
        val runtime = manager.getOrCreateSession(key, book, "name", "", false)
        withTimeout(5000) {
            started.await()
            val old = checkNotNull(runtime.job)
            manager.pause(key)
            assertTrue(runtime.state.value.isPaused)
            manager.cancel(key)
            assertTrue(runtime.state.value.isCancelled)
            assertSame(runtime, manager.getOrCreateSession(key, book, "name", "", false))
            manager.startSearch(key, "removed")
            runtime.job?.join()
            release.complete(Unit)
            old.join()
            assertFalse(sourceLookup.isCompleted)
            assertFalse(runtime.state.value.isCancelled)
            assertFalse(runtime.state.value.isSearching)
            assertTrue(runtime.state.value.results.isEmpty())
        }
    }

    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java),
    ) { _, method, _ -> error("Unexpected call: $method") } as T
}
