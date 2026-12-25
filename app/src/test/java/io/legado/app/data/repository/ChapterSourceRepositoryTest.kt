package io.legado.app.data.repository

import android.app.Application
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.exception.ContentEmptyException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterSourceCache
import io.legado.app.model.webBook.ChangeSourceChapterRequests
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ChapterSourceRepositoryTest {
    private lateinit var fixture: InMemoryAppDatabaseFixture
    private lateinit var repository: ChapterSourceRepository
    private val book = Book(bookUrl = "https://restore-source.test/book", tocUrl = "https://restore-source.test/book", origin = "https://restore-source.test", name = "Restore source")
    private val chapter = BookChapter(bookUrl = book.bookUrl, url = book.bookUrl, title = "Original title")
    private val source = BookSource(bookSourceUrl = book.origin, ruleContent = ContentRule(content = "@js:'Default source body'"))
    private val sourceB = "https://restore-b.test"
    private val settings = object : ReadSettingsGateway {
        override val settings = MutableStateFlow(ReadSettings(tocCountWords = false))
        override val currentSettings get() = settings.value
        override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
            settings.value = transform(settings.value)
        }
    }

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        stopKoin()
        startKoin {
            modules(module {
                single<ReadSettingsGateway> { settings }
                single<DownloadCacheSettingsGateway> {
                    object : DownloadCacheSettingsGateway {
                        override val settings = MutableStateFlow(DownloadCacheSettings())
                        override val currentSettings get() = settings.value
                        override suspend fun update(transform: (DownloadCacheSettings) -> DownloadCacheSettings) {
                            settings.value = transform(settings.value)
                        }
                    }
                }
            })
        }
        fixture = InMemoryAppDatabaseFixture(context)
        val db = fixture.database
        db.bookDao.insert(book)
        db.bookChapterDao.insert(chapter)
        db.bookSourceDao.insert(source)
        repository = ChapterSourceRepository(BookRepository(db.bookDao, db.bookChapterDao, db), BookSourceRepository(db.bookSourceDao))
        BookHelp.clearCache(book)
    }

    @After
    fun tearDown() {
        ChangeSourceChapterRequests.clear()
        BookHelp.clearCache(book)
        fixture.close()
        stopKoin()
    }

    private suspend fun prepareOffline() = repository.prepare(book, 0)!!.also {
        it.book.tocHtml = "<html><body>Preview response</body></html>"
    }

    @Test
    fun `one chapter request survives preview cancellation and does not reuse completed results on fallback`() = runBlocking {
        val count = AtomicInteger()
        val requested = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/shared") { exchange ->
            val n = count.incrementAndGet()
            requested.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            val body = "<body>version $n</body>".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            source.ruleContent!!.content = "body@text"
            val entry = chapter.copy(url = "http://127.0.0.1:${server.address.port}/shared")
            suspend fun load(reuse: Boolean) = ChangeSourceChapterRequests.get(source, book, entry, null, reuse)
            val preview = async(start = CoroutineStart.UNDISPATCHED) { load(true) }
            assertTrue(requested.await(10, TimeUnit.SECONDS))
            val restore = async(start = CoroutineStart.UNDISPATCHED) { load(false) }
            val selection = async(start = CoroutineStart.UNDISPATCHED) { load(true) }
            preview.cancel()
            release.countDown()
            val result = restore.await()
            assertTrue(result.content.contains("version 1"))
            assertSame(result, selection.await())
            assertSame(result, load(true))
            assertEquals(1, count.get())
            assertTrue(load(false).content.contains("version 2"))
            ChangeSourceChapterRequests.clear()
            assertTrue(load(true).content.contains("version 3"))
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    @Test
    fun `preview cache is bounded by chapter length and number and separated by source and chapter`() = runBlocking {
        source.ruleContent!!.content = ""
        suspend fun load(index: Int = 0, origin: String = book.origin, url: String = chapter.url) =
            ChangeSourceChapterRequests.get(source.copy(bookSourceUrl = origin), book, chapter.copy(url = url, index = index), null)
        val first = load()
        assertSame(first, load())
        assertNotSame(first, load(origin = sourceB))
        assertNotSame(first, load(index = 1))
        val large = "x".repeat(50_001)
        assertNotSame(load(url = large), load(url = large))
        for (index in 2..17) load(index)
        assertNotSame(first, load())
    }

    @Test
    fun `switching A to B then C still restores the original body when A returns no text`() = runBlocking {
        source.ruleContent!!.content = "@js:''"
        fixture.database.bookSourceDao.update(source)
        val original = "　　Same paragraph\n　　第二段。"
        BookHelp.saveText(book, chapter, original)
        repository.save(book, 0, "B body", sourceB, "B", chapter.url, null)
        repository.save(book, 0, "C body", "https://source-c.test", "C", chapter.url, null)
        val reopened = prepareOffline()
        assertTrue(repository.restore(reopened, confirmed = false))
        assertEquals(original, BookHelp.getContent(book, chapter))
        val file = BookHelp.getChapterContentFile(book, chapter)
        assertFalse(ChapterSourceCache.file(file).exists())
        assertFalse(File(file.path + ".user-edit-v1").exists())
        assertFalse(File(file.path + ".theme-fp").exists())
    }

    @Test
    fun `edited default survives confirmed restoration over an edited replacement`() = runBlocking {
        BookHelp.saveEditedText(book, chapter, "My A draft")
        repository.save(book, 0, "B body", sourceB, "B", chapter.url, null)
        BookHelp.saveEditedText(book, chapter, "My B draft")
        val prepared = prepareOffline()
        assertTrue(prepared.hasManualChanges)
        assertTrue(runCatching { repository.restore(prepared, false) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals("My B draft", BookHelp.getContent(book, chapter))
        assertTrue(repository.restore(prepared, true))
        assertNull(BookHelp.chapterSource(book, chapter))
        assertEquals("My A draft", BookHelp.getContent(book, chapter))
        BookHelp.saveContent(book, chapter, "Late A download", null)
        assertEquals("My A draft", BookHelp.getContent(book, chapter, "new-theme"))
    }

    @Test
    fun `oversized or damaged default snapshot falls back without mistaking a replacement for A`() = runBlocking {
        BookHelp.saveText(book, chapter, "x".repeat(ChapterSourceCache.MAX_DEFAULT_CHARS + 1))
        repository.save(book, 0, "B", sourceB, "B", chapter.url, null)
        repository.save(book, 0, "C", "https://source-c.test", "C", chapter.url, null)
        val prepared = prepareOffline()
        assertNull(prepared.snapshot.metadata.defaultText)
        assertTrue(repository.restore(prepared, false))
        assertTrue(BookHelp.getContent(book, chapter)!!.contains("Default source body"))

        repository.save(book, 0, "B", sourceB, "B", chapter.url, null)
        val file = BookHelp.getChapterContentFile(book, chapter)
        val metadata = ChapterSourceCache.read(file)!!
        ChapterSourceCache.write(file, metadata.copy(defaultText = metadata.defaultText!!.copy(content = "Damaged body")))
        assertTrue(repository.restore(prepareOffline(), false))
        assertTrue(BookHelp.getContent(book, chapter)!!.contains("Default source body"))
    }

    @Test
    fun `save rejects replacement after the catalog changes at the same index`() = runBlocking {
        BookHelp.saveText(book, chapter, "Original")
        fixture.database.bookChapterDao.delByBook(book.bookUrl)
        fixture.database.bookChapterDao.insert(chapter.copy(url = "changed"))
        val result = runCatching {
            repository.save(book, 0, "late result", sourceB, "B", chapter.url, null)
        }
        assertTrue(result.exceptionOrNull() is io.legado.app.exception.NoStackTraceException)
        assertEquals("Original", BookHelp.getContent(book, chapter))
    }

    @Test
    fun `local restore rejects a different catalog entry even if the filename still matches`() = runBlocking {
        BookHelp.saveText(book, chapter, "Original A")
        repository.save(book, 0, "B", sourceB, "B", chapter.url, null)
        val prepared = prepareOffline()
        fixture.database.bookChapterDao.delByBook(book.bookUrl)
        fixture.database.bookChapterDao.insert(chapter.copy(url = "changed"))
        assertFalse(repository.restore(prepared, false))
        assertNull(BookHelp.getContent(book, chapter.copy(url = "changed")))
        assertFalse(BookHelp.hasContent(book, chapter.copy(url = "changed")))
        assertEquals("B", BookHelp.getContent(book, chapter))
    }

    @Test
    fun `successful restore clears source and edit suppression and retains default identity`() = runBlocking {
        repository.save(book, 0, "B body", sourceB, "B", chapter.url, null)
        val prepared = prepareOffline()
        assertFalse(prepared.hasManualChanges)
        assertTrue(repository.restore(prepared, confirmed = false))
        val file = BookHelp.getChapterContentFile(book, chapter)
        assertTrue(BookHelp.getContent(book, chapter)!!.contains("Default source body"))
        assertNull(BookHelp.chapterSource(book, chapter))
        assertFalse(ChapterSourceCache.file(file).exists())
        assertFalse(File(file.path + ".user-edit-v1").exists())
        assertEquals(book.origin, fixture.database.bookDao.getBook(book.bookUrl)!!.origin)
    }

    @Test
    fun `failed fetch keeps body source and edit suppression available for retry`() = runBlocking {
        source.ruleContent!!.content = "@js:''"
        fixture.database.bookSourceDao.update(source)
        repository.save(book, 0, "B body", sourceB, "B", chapter.url, null)
        val prepared = prepareOffline()
        val result = runCatching { repository.restore(prepared, confirmed = false) }
        assertTrue(result.exceptionOrNull() is ContentEmptyException)
        assertEquals("B body", BookHelp.getContent(book, chapter))
        assertEquals(sourceB, BookHelp.chapterSource(book, chapter)?.origin)
        assertTrue(File(BookHelp.getChapterContentFile(book, chapter).path + ".user-edit-v1").exists())
        assertNotNull(repository.prepare(book, 0))
    }

    @Test
    fun `manual edits require confirmation and cancellation leaves everything unchanged`() = runBlocking {
        repository.save(book, 0, "B body", sourceB, "B", chapter.url, null)
        BookHelp.saveEditedText(book, chapter, "Manually edited B")
        val prepared = prepareOffline()
        assertTrue(prepared.hasManualChanges)
        assertTrue(runCatching { repository.restore(prepared, confirmed = false) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals("Manually edited B", BookHelp.getContent(book, chapter))
        assertEquals(sourceB, BookHelp.chapterSource(book, chapter)?.origin)
        // Cancel has no repository mutation. A new request can still be confirmed.
        assertTrue(repository.restore(prepareOffline(), confirmed = true))
        assertNull(BookHelp.chapterSource(book, chapter))
    }

    @Test
    fun `restore preview title rule never changes catalog or chapter cache identity`() = runBlocking {
        source.ruleContent!!.title = "@js:'Unexpected title'"
        fixture.database.bookSourceDao.update(source)
        repository.save(book, 0, "B body", sourceB, "B", chapter.url, null)
        assertTrue(repository.restore(prepareOffline(), confirmed = false))
        val reopened = fixture.database.bookChapterDao.getChapter(book.bookUrl, 0)!!
        assertEquals("Original title", reopened.title)
        assertTrue(BookHelp.getContent(book, reopened)!!.contains("Default source body"))
    }

    @Test
    fun `changed content since confirmation is not overwritten`() = runBlocking {
        repository.save(book, 0, "B body", sourceB, "B", chapter.url, null)
        val prepared = prepareOffline()
        BookHelp.saveEditedText(book, chapter, "Edit after prepare")
        assertFalse(repository.restore(prepared, confirmed = false))
        assertEquals("Edit after prepare", BookHelp.getContent(book, chapter))
        assertEquals(sourceB, BookHelp.chapterSource(book, chapter)?.origin)
    }

    @Test
    fun `edit during actual network fetch rejects stale response`() = runBlocking {
        val requested = CountDownLatch(1)
        val respond = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/chapter") { exchange ->
            requested.countDown()
            if (!respond.await(10, TimeUnit.SECONDS)) {
                exchange.sendResponseHeaders(503, -1)
            } else {
                val bytes = "<html><body>Fresh A body</body></html>".toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            exchange.close()
        }
        server.start()
        try {
            val networkChapter = chapter.copy(url = "http://127.0.0.1:${server.address.port}/chapter")
            fixture.database.bookChapterDao.delByBook(book.bookUrl)
            fixture.database.bookChapterDao.insert(networkChapter)
            source.ruleContent!!.content = "body@text"
            fixture.database.bookSourceDao.update(source)
            repository.save(book, 0, "B body", sourceB, "B", networkChapter.url, null)
            val prepared = repository.prepare(book, 0)!!
            val restore = async(Dispatchers.IO) { repository.restore(prepared, confirmed = false) }
            try {
                assertTrue("Restore did not reach the local server", requested.await(10, TimeUnit.SECONDS))
                BookHelp.saveEditedText(book, networkChapter, "Edit during fetch")
            } finally {
                respond.countDown()
            }
            assertFalse(restore.await())
            assertEquals("Edit during fetch", BookHelp.getContent(book, networkChapter))
            assertEquals(sourceB, BookHelp.chapterSource(book, networkChapter)?.origin)
        } finally {
            respond.countDown()
            server.stop(0)
        }
    }
}
