package io.legado.app.help.book

import android.app.Application
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ChapterSourceCacheTest {
    private lateinit var fixture: InMemoryAppDatabaseFixture
    private val book = Book(bookUrl = "https://chapter-source.test/book", origin = "https://source-a.test", name = "Chapter source")
    private val chapter = BookChapter(bookUrl = book.bookUrl, url = "https://source-a.test/1", title = "One")
    private val sourceB = "https://source-b.test"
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
        startKoin { modules(module { single<ReadSettingsGateway> { settings } }) }
        fixture = InMemoryAppDatabaseFixture(context)
        fixture.database.bookDao.insert(book)
        fixture.database.bookChapterDao.insert(chapter)
        BookHelp.clearCache(book)
    }

    @After
    fun tearDown() {
        BookHelp.clearCache(book)
        fixture.close()
        stopKoin()
    }

    @Test
    fun `source identity and name survive fresh book and chapter instances`() {
        BookHelp.saveChapterSourceText(book, chapter, "Source B body", sourceB, "Source B")
        val reopenedBook = fixture.database.bookDao.getBook(book.bookUrl)!!
        val reopenedChapter = fixture.database.bookChapterDao.getChapter(book.bookUrl, 0)!!
        assertEquals(sourceB, BookHelp.chapterSource(reopenedBook, reopenedChapter)?.origin)
        assertEquals("Source B", BookHelp.chapterSource(reopenedBook, reopenedChapter)?.originName)
        assertFalse(BookHelp.chapterSourceSnapshot(reopenedBook, reopenedChapter)!!.hasManualChanges)
        assertEquals("Source B body", BookHelp.getContent(reopenedBook, reopenedChapter))
    }

    @Test
    fun `blank name falls back to origin and direct default writes cannot bypass restoration`() {
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "")
        assertEquals(sourceB, BookHelp.chapterSource(book, chapter)?.originName)
        for (origin in listOf(book.origin, "")) {
            assertThrows(IllegalArgumentException::class.java) {
                BookHelp.saveChapterSourceText(book, chapter, "A", origin, "A")
            }
        }
        assertEquals("B", BookHelp.getContent(book, chapter))
    }

    @Test
    fun `switching again never discards edited replacement or original snapshot`() {
        BookHelp.saveText(book, chapter, "A")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        BookHelp.saveEditedText(book, chapter, "Edited B")
        assertThrows(ChapterSourceEditedException::class.java) {
            BookHelp.saveChapterSourceText(book, chapter, "C", "source-c", "C")
        }
        val saved = BookHelp.chapterSourceSnapshot(book, chapter)!!
        assertEquals("Edited B", saved.content)
        assertEquals("A", saved.metadata.defaultText!!.content)
    }

    @Test
    fun `malformed sidecar does not discard original content on next switch`() {
        BookHelp.saveText(book, chapter, "A")
        ChapterSourceCache.file(BookHelp.getChapterContentFile(book, chapter)).writeText("{}")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        assertEquals("A", BookHelp.chapterSourceSnapshot(book, chapter)!!.metadata.defaultText!!.content)
    }

    @Test
    fun `local books and metadata belonging to another default or chapter are hidden`() {
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val source = ChapterSourceCache.read(BookHelp.getChapterContentFile(book, chapter))!!
        assertNull(source.visibleSource(book.bookUrl, chapter.url, book.origin, local = true))
        assertNull(source.visibleSource(book.bookUrl, chapter.url, sourceB, local = false))
        assertNull(source.visibleSource(book.bookUrl, "other-chapter", book.origin, local = false))
        assertNull(source.visibleSource("other-book", chapter.url, book.origin, local = false))
        assertNull(BookHelp.chapterSource(book.copy(origin = BookType.localTag), chapter))
        assertNull(BookHelp.chapterSource(book.copy(origin = ""), chapter))
    }

    @Test
    fun `chapter without metadata stays ordinary and manual changes are detected`() {
        BookHelp.saveText(book, chapter, "Ordinary")
        assertNull(BookHelp.chapterSource(book, chapter))
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        BookHelp.saveEditedText(book, chapter, "B with manual edit")
        assertEquals(sourceB, BookHelp.chapterSource(book, chapter)?.origin)
        assertTrue(BookHelp.chapterSourceSnapshot(book, chapter)!!.hasManualChanges)
    }

    @Test
    fun `manual title edit carries source and original default title to new cache`() {
        BookHelp.saveText(book, chapter, "Original A")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val old = BookHelp.getChapterContentFile(book, chapter)
        BookHelp.saveEditedText(book, chapter, "Edited B", title = "My title")
        val reopened = fixture.database.bookChapterDao.getChapter(book.bookUrl, 0)!!
        val snapshot = BookHelp.chapterSourceSnapshot(book, reopened)!!
        assertEquals("My title", reopened.title)
        assertEquals("One", snapshot.metadata.defaultChapterTitle)
        assertEquals("Original A", snapshot.metadata.defaultText!!.content)
        assertEquals("Edited B", snapshot.content)
        assertTrue(snapshot.hasManualChanges)
        assertFalse(ChapterSourceCache.file(old).exists())
        assertEquals(sourceB, BookHelp.chapterSource(book, reopened)?.origin)
    }

    @Test
    fun `deleting chapter and clearing book removes source alongside content`() {
        BookHelp.saveText(book, chapter, "Original A")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val file = BookHelp.getChapterContentFile(book, chapter)
        BookHelp.delContent(book, chapter)
        assertFalse(file.exists())
        assertFalse(ChapterSourceCache.file(file).exists())
        assertNull(BookHelp.chapterSource(book, chapter))
        BookHelp.saveText(book, chapter, "Fresh A")
        BookHelp.saveChapterSourceText(book, chapter, "B again", sourceB, "B")
        assertEquals("Fresh A", ChapterSourceCache.read(file)!!.defaultText!!.content)
        BookHelp.clearCache(book)
        assertFalse(file.exists())
        assertFalse(ChapterSourceCache.file(file).exists())
    }

    @Test
    fun `orphan deletion removes both the replacement and the embedded original`() {
        BookHelp.saveText(book, chapter, "Original A")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val file = BookHelp.getChapterContentFile(book, chapter)
        assertNotNull(ChapterSourceCache.read(file)!!.defaultText)
        assertTrue(BookHelp.deleteChapterCacheEntryIfIdle(file.parentFile!!))
        assertFalse(ChapterSourceCache.file(file).exists())
        assertFalse(file.exists())
    }

    @Test
    fun `only bounded originals are cached and oversized edited originals cannot be discarded`() {
        val limit = "字".repeat(ChapterSourceCache.MAX_DEFAULT_CHARS)
        val file = BookHelp.getChapterContentFile(book, chapter)
        BookHelp.saveText(book, chapter, limit)
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        assertEquals(limit, ChapterSourceCache.read(file)!!.defaultText!!.content)
        BookHelp.saveText(book, chapter, limit + "z")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        assertNull(ChapterSourceCache.read(file)!!.defaultText)
        BookHelp.delContent(book, chapter)
        BookHelp.saveEditedText(book, chapter, limit + "z")
        assertThrows(IOException::class.java) {
            BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        }
        assertEquals(limit + "z", file.readText())
        assertTrue(File(file.path + ".user-edit-v1").exists())
        assertFalse(ChapterSourceCache.file(file).exists())
    }

    @Test
    fun `ordinary cache overwrite clears source and source migration drops overridden cache`() {
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        BookHelp.saveText(book, chapter, "New ordinary content")
        assertNull(BookHelp.chapterSource(book, chapter))
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val file = BookHelp.getChapterContentFile(book, chapter)
        BookHelp.clearChapterSources(book)
        assertFalse(file.exists())
        assertFalse(ChapterSourceCache.file(file).exists())
        assertFalse(File(file.path + ".user-edit-v1").exists())
    }

    @Test
    fun `catalog replacement preserves matching chapter and removes changed URL source`() {
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        BookHelp.pruneChapterSources(book, listOf(chapter.copy()))
        assertNotNull(BookHelp.chapterSource(book, chapter))
        BookHelp.pruneChapterSources(book, listOf(chapter.copy(url = "https://source-a.test/new")))
        assertNull(BookHelp.chapterSource(book, chapter))
        assertFalse(BookHelp.getChapterContentFile(book, chapter).exists())
    }

    @Test
    fun `legacy flat source is unreadable for a replaced URL and removed on prune`() {
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val file = BookHelp.getChapterContentFile(book, chapter)
        val flat = File(file.parentFile!!.parentFile, file.name)
        assertTrue(file.renameTo(flat))
        assertTrue(ChapterSourceCache.file(file).renameTo(ChapterSourceCache.file(flat)))
        val changed = chapter.copy(url = "changed")
        assertEquals("B", BookHelp.getContent(book, chapter))
        assertNull(BookHelp.getContent(book, changed))
        BookHelp.pruneChapterSources(book, listOf(changed))
        assertFalse(flat.exists())
        assertFalse(ChapterSourceCache.file(flat).exists())
    }

    @Test
    fun `failed cleanup of one marker does not abort catalog replacement`() {
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val file = BookHelp.getChapterContentFile(book, chapter)
        val marker = File(file.path + ".theme-fp")
        assertTrue(marker.mkdir())
        marker.resolve("busy").writeText("test")
        BookHelp.pruneChapterSources(book, emptyList())
        assertFalse(file.exists())
        assertTrue(marker.resolve("busy").delete())
        BookHelp.pruneChapterSources(book, emptyList())
        assertFalse(ChapterSourceCache.file(file).exists())
    }

    @Test
    fun `catalog changes keep edited text recoverable outside new chapter cache`() {
        BookHelp.saveEditedText(book, chapter, "My edited A")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        BookHelp.saveEditedText(book, chapter, "My edited B")
        val file = BookHelp.getChapterContentFile(book, chapter)
        BookHelp.pruneChapterSources(book, listOf(chapter.copy(url = "new")))
        assertFalse(file.exists())
        assertFalse(ChapterSourceCache.file(file).exists())
        val saved = file.parentFile!!.parentFile!!.walkTopDown().filter { it.name == file.name }
        assertEquals(setOf("My edited A", "My edited B"), saved.map { it.readText() }.toSet())
        assertFalse(file.name in BookHelp.getChapterFiles(book))
    }

    @Test
    fun `damaged source record does not break reading or imply an override`() {
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        ChapterSourceCache.file(BookHelp.getChapterContentFile(book, chapter)).writeText("{}")
        assertNull(BookHelp.chapterSource(book, chapter))
        assertEquals("B", BookHelp.getContent(book, chapter))
    }

    @Test
    fun `failed theme stamp write rolls back restore markers and leaves body intact`() {
        BookHelp.saveText(book, chapter, "Original A")
        BookHelp.saveChapterSourceText(book, chapter, "B", sourceB, "B")
        val original = BookHelp.chapterSourceSnapshot(book, chapter)!!
        val file = BookHelp.getChapterContentFile(book, chapter)
        assertTrue(File(file.path + ".theme-fp.tmp").mkdir())
        assertThrows(IOException::class.java) {
            BookHelp.restoreChapterSourceText(book, chapter, original, "A", "test-theme")
        }
        assertEquals(original, BookHelp.chapterSourceSnapshot(book, chapter))
        assertEquals("Original A", ChapterSourceCache.read(file)!!.defaultText!!.content)
        assertTrue(File(file.path + ".user-edit-v1").isFile)
    }
}
