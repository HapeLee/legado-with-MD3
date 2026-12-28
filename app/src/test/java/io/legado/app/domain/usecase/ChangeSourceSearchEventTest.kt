package io.legado.app.domain.usecase

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.gateway.ChangeSourceSettingsGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.settings.ChangeSourceSettings
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.model.webBook.ChangeSourceChapterRequests
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ChangeSourceSearchEventTest {
    @Test
    fun `chapter request identity includes variables from both book and chapter`() {
        val source = BookSource(bookSourceUrl = "origin")
        val book = Book(bookUrl = "book")
        val chapter = BookChapter(url = "chapter")
        fun key() = ChangeSourceChapterRequests.key(source, book, chapter, null, null)
        val plain = key()
        book.variable = "one"
        val customized = key()
        assertNotEquals(plain, customized)
        chapter.variable = "two"
        assertNotEquals(customized, key())
    }

    @Test
    fun `active origin precedes all historical groups but never expands source scope`() {
        val parts = listOf("a", "b", "c", "d", "e").map { BookSourcePart(bookSourceUrl = it) }
        val ordered = ChangeSourceSearchUseCase.prioritizeSourceParts(
            parts, listOf("b", "a"), listOf("d", "e"), activeOrigin = "e",
        ).first
        assertEquals(listOf("e", "b", "a", "c", "d"), ordered.map { it.bookSourceUrl })
        val outside = ChangeSourceSearchUseCase.prioritizeSourceParts(
            parts, listOf("b", "a"), listOf("e"), activeOrigin = "outside",
        ).first
        assertEquals(listOf("b", "a", "c", "d", "e"), outside.map { it.bookSourceUrl })
    }

    @Test
    fun `overlapping selection and enrichment share detail and catalog work and variables`() = runTest {
        val cache = ChangeSourceCatalog()
        val detailStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var infoRequests = 0
        var tocRequests = 0
        suspend fun load(book: Book): List<BookChapter> {
            cache.info(book) {
                infoRequests++
                detailStarted.complete(Unit)
                release.await()
                book.tocUrl = "toc"
            }
            return cache.toc(book) {
                tocRequests++
                book.variable = """{"rule":"from toc"}"""
                listOf(BookChapter(url = "chapter"))
            }
        }
        val first = Book(origin = "a", bookUrl = "novel")
        val second = first.copy()
        val preview = async { load(first) }
        detailStarted.await()
        val selected = async { load(second) }
        release.complete(Unit)
        assertSame(preview.await(), selected.await())
        assertEquals(1, infoRequests)
        assertEquals(1, tocRequests)
        assertEquals(first.variable, second.variable)
        assertEquals("toc", second.tocUrl)
        cache.remove("anovel")
        load(Book(origin = "a", bookUrl = "novel"))
        assertEquals(2, infoRequests)
        assertEquals(2, tocRequests)
    }

    @Test
    fun `only matching priority sources move ahead in first success order`() {
        val parts = listOf("a", "b", "c", "d").map { BookSourcePart(bookSourceUrl = it) }
        val (ordered, count) = ChangeSourceSearchUseCase.prioritizeSourceParts(
            parts, listOf("d", "missing", "b", "d")
        )
        assertEquals(2, count)
        assertEquals(listOf("d", "b", "a", "c"), ordered.map { it.bookSourceUrl })
        val (unchanged, noMatches) = ChangeSourceSearchUseCase.prioritizeSourceParts(
            parts, listOf("missing")
        )
        assertSame(parts, unchanged)
        assertEquals(0, noMatches)
    }

    @Test
    fun `sources are ordered as previously found, unknown, then confirmed not found`() {
        val parts = listOf("a", "b", "c", "d", "e").map { BookSourcePart(bookSourceUrl = it) }
        val (ordered, count) = ChangeSourceSearchUseCase.prioritizeSourceParts(
            parts = parts,
            prioritizedSourceUrls = listOf("d", "missing", "b", "d"),
            deprioritizedSourceUrls = listOf("e", "a", "b", "unknown-history"),
        )
        assertEquals(2, count)
        // d、b 为之前找到过；c 为未知；a、e 为确认未找到，未知源始终排在未找到之前。
        // 同一档内沿用书源原顺序；b 同时在两个名单时以“找到过”为准。
        assertEquals(listOf("d", "b", "c", "a", "e"), ordered.map { it.bookSourceUrl })
    }

    @Test
    fun `only not found history still moves those sources to the end`() {
        val parts = listOf("a", "b", "c").map { BookSourcePart(bookSourceUrl = it) }
        val (ordered, count) = ChangeSourceSearchUseCase.prioritizeSourceParts(
            parts = parts,
            prioritizedSourceUrls = emptyList(),
            deprioritizedSourceUrls = listOf("c"),
        )
        assertEquals(0, count)
        assertEquals(listOf("a", "b", "c"), ordered.map { it.bookSourceUrl })
        val (ordered2, count2) = ChangeSourceSearchUseCase.prioritizeSourceParts(
            parts = parts,
            prioritizedSourceUrls = emptyList(),
            deprioritizedSourceUrls = listOf("a"),
        )
        assertEquals(0, count2)
        assertEquals(listOf("b", "c", "a"), ordered2.map { it.bookSourceUrl })
    }

    @Test
    fun `refresh limits queued work and cancellation releases blocked workers`() = runBlocking {
        val calls = AtomicInteger()
        val workersBusy = CompletableDeferred<Unit>()
        val useCase = refreshUseCase {
            if (calls.incrementAndGet() == 3) workersBusy.complete(Unit)
            null
        }
        val books = List(100) { SearchBook(origin = "source-$it") }
        withTimeout(5_000) {
            useCase.refresh(books, Book(), false).first { event ->
                assertEquals(ChangeSourceSearchEvent.Started(books.size), event)
                // 消费者尚未接收进度：一项正在交付，两名并发 worker 各持有一项。
                workersBusy.await()
                true
            }
        }
        assertEquals(3, calls.get())
    }

    @Test
    fun `sources removed during a scan still advance progress to the total`() = runBlocking {
        val parts = listOf("first", "second").map { BookSourcePart(bookSourceUrl = it) }
        val events = refreshUseCase {
            if (it == "first") throw java.io.IOException("source lookup")
            null
        }.search("book", "", parts, Book(), false).toList()
        assertEquals(emptyList<ChangeSourceSearchEvent.SourceResolved>(),
            events.filterIsInstance<ChangeSourceSearchEvent.SourceResolved>())
        val progress = events.filterIsInstance<ChangeSourceSearchEvent.Progress>()
        assertEquals(listOf(1, 2), progress.map { it.processedSources })
        assertEquals(setOf("first", "second"), progress.map { it.sourceUrl }.toSet())
        assertEquals(ChangeSourceSearchEvent.Finished(true), events.last())
    }

    @Test
    fun `refresh reports progress for failures and missing sources before finishing empty`() = runBlocking {
        val books = listOf(SearchBook(origin = "missing"), SearchBook(origin = "failure"))
        val events = refreshUseCase { origin ->
            if (origin == "failure") throw java.io.IOException("test")
            null
        }.refresh(books, Book(), false).toList()
        val progress = events.filterIsInstance<ChangeSourceSearchEvent.Progress>()
        assertEquals(listOf(1, 2), progress.map { it.processedSources })
        assertEquals(setOf("missing", "failure"), progress.map { it.sourceUrl }.toSet())
        assertEquals(ChangeSourceSearchEvent.Finished(isEmpty = true), events.last())
    }

    private fun refreshUseCase(lookup: suspend (String) -> BookSource?) = ChangeSourceSearchUseCase(
        gateway = object : BookSearchGateway {
            override suspend fun getBookSource(sourceUrl: String) = lookup(sourceUrl)
            override suspend fun getBookSourceParts(scope: BookSearchScope): List<BookSourcePart> =
                error("unexpected")
            override suspend fun saveSearchBooks(books: List<SearchBook>): Unit = error("unexpected")
        },
        changeSourceSettingsGateway = object : ChangeSourceSettingsGateway {
            override val currentSettings = ChangeSourceSettings()
            override val settings = flowOf(currentSettings)
            override suspend fun update(transform: (ChangeSourceSettings) -> ChangeSourceSettings): Unit =
                error("unexpected")
            override suspend fun setMigrationOptions(options: ChangeSourceMigrationOptions): Unit =
                error("unexpected")
        },
        downloadCacheSettingsGateway = object : DownloadCacheSettingsGateway {
            override val currentSettings = DownloadCacheSettings(threadCount = 2)
            override val settings = flowOf(currentSettings)
            override suspend fun update(transform: (DownloadCacheSettings) -> DownloadCacheSettings): Unit =
                error("unexpected")
        },
    )

    @Test
    fun `result keeps parsed book and toc for source replacement`() {
        val book = Book(
            bookUrl = "https://example.com/book",
            name = "Book",
            author = "Author",
            origin = "https://example.com",
        )
        val toc = listOf(
            BookChapter(
                bookUrl = book.bookUrl,
                url = "https://example.com/chapter/1",
                title = "Chapter 1",
            )
        )

        val event = ChangeSourceSearchEvent.Result(
            searchBook = book.toSearchBook(),
            book = book,
            toc = toc,
        )

        assertSame(book, event.book)
        assertSame(toc, event.toc)
    }
}
