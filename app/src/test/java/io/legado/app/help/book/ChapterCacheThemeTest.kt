package io.legado.app.help.book

import android.app.Application
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.repository.BookCacheCleanupRepository
import io.legado.app.data.repository.BookCacheManageRepository
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.CacheBookDownloadRepository
import io.legado.app.data.repository.ChapterSourceRepository
import io.legado.app.domain.usecase.CacheBookChaptersUseCase
import io.legado.app.domain.usecase.ClearBookCacheUseCase
import io.legado.app.ui.book.cache.manage.BookCacheManageViewModel
import io.legado.app.data.repository.HighlightRuleRepository
import io.legado.app.data.repository.ReadStyleConfigStore
import io.legado.app.data.repository.ReadStyleRepository
import io.legado.app.data.repository.manga.MangaChapterPageLoader
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.ReadStyleResolver.ReadStyleMode
import io.legado.app.model.ReadSessionState
import io.legado.app.model.CacheBookModel
import io.legado.app.model.CacheBookModelResumeTest.FakeHost
import io.legado.app.model.cache.CACHE_DOWNLOAD_RETRY_LIMIT
import io.legado.app.model.cache.CacheDownloadRequest
import io.legado.app.model.cache.ChapterSelection
import io.legado.app.model.webBook.WebBook
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.ui.book.read.isChapterFullyCachedForTheme
import io.legado.app.utils.GSON
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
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
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ChapterCacheThemeTest {
    private lateinit var database: InMemoryAppDatabaseFixture
    private val readSettings = object : ReadSettingsGateway {
        override val settings = MutableStateFlow(ReadSettings(tocCountWords = false))
        override val currentSettings get() = settings.value
        override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
            settings.value = transform(settings.value)
        }
    }
    private val book = Book(bookUrl = "https://theme.example/book", origin = "https://theme.example", name = "Theme")
    private val chapter = BookChapter(bookUrl = book.bookUrl, url = book.bookUrl, title = "One")
    private val style = ReadBookConfig.Config(bgStr = "#fedcba", bgStrNight = "#123456", textColorNight = "#abcdef")

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        stopKoin()
        startKoin { modules(module { single<ReadSettingsGateway> { readSettings } }) }
        database = InMemoryAppDatabaseFixture(context)
        val repository = ReadStyleRepository(HighlightRuleRepository(database.database.highlightRuleDao, context))
        File(repository.configFilePath).writeText(GSON.toJson(List(6) { style }))
        File(repository.shareConfigFilePath).writeText(GSON.toJson(style))
        ReadBookConfig.initialize(ReadStyleConfigStore(repository), readSettings)
        ReadSessionState.isDarkThemeOverride = false
        book.tocHtml = "<p>Local response body</p>"
    }

    @After
    fun tearDown() {
        BookHelp.clearCache(book)
        ReadSessionState.isDarkThemeOverride = null
        database.close()
        stopKoin()
    }

    @Test
    fun `legacy source JSON is opt out and enabled rules round trip`() {
        val legacy = source("""{"content":"body"}""")
        assertFalse(legacy.getContentRule().themeAware)
        assertNull(ChapterCacheTheme.current(legacy))

        val enabled = source("""{"themeAware":true}""")
        val converters = BookSource.Converters()
        val json = converters.contentRuleToString(enabled.ruleContent)
        assertTrue(checkNotNull(converters.stringToContentRule(json)).themeAware)
    }

    @Test
    fun `web chapter uses active colors and cache misses on a new theme`() = runBlocking {
        val source = source("""{"themeAware":true}""").apply {
            getContentRule().content = """@js:
                var config = JSON.parse(java.getReadBookConfig());
                var svg = '<svg><rect fill="' + config.bgStr + '"/><text fill="' + config.textColor + '">card</text></svg>';
                '<img src="data:image/svg+xml;base64,' + java.base64Encode(svg, 2) + '"/>';
            """.trimIndent()
        }
        val file = BookHelp.getChapterContentFile(book, chapter).apply {
            parentFile!!.mkdirs()
            writeText("unstamped")
        }
        val day = checkNotNull(ChapterCacheTheme.current(source))
        assertNull(BookHelp.getContent(book, chapter, day.fingerprint))
        assertFalse(BookHelp.hasContent(book, chapter, day.fingerprint))
        assertEquals("unstamped", BookHelp.getContent(book, chapter))

        val dayContent = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        val backup = File(file.parentFile!!.parentFile, "before-theme-cache/${file.name}")
        assertEquals("unstamped", backup.readText())
        assertEquals(
            """<svg><rect fill="#fedcba"/><text fill="${style.getTextColor()}">card</text></svg>""",
            embeddedSvg(dayContent),
        )
        assertEquals(dayContent, BookHelp.getContent(book, chapter, day.fingerprint))
        val inFlightDayRead = BookHelp.resolveCurrentThemeContent(book, chapter, dayContent, day.fingerprint)
        assertEquals(dayContent, inFlightDayRead)
        val adjacent = chapter.copy(index = 1, title = "Two")
        val adjacentDayContent = WebBook.getContentAwait(source, book, adjacent, nextChapterUrl = "next")
        assertEquals(adjacentDayContent, BookHelp.getContent(book, adjacent, day.fingerprint))

        ReadSessionState.isDarkThemeOverride = true
        val night = checkNotNull(ChapterCacheTheme.current(source))
        assertFalse(BookHelp.hasContent(book, chapter, night.fingerprint))
        assertFalse(BookHelp.hasContent(book, adjacent, night.fingerprint))
        assertFalse(isChapterFullyCachedForTheme(book, chapter, night.fingerprint))
        assertTrue(file.isFile)
        val nightContent = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertEquals("unstamped", backup.readText())
        assertEquals(
            """<svg><rect fill="#123456"/><text fill="#abcdef">card</text></svg>""",
            embeddedSvg(nightContent),
        )
        assertEquals(nightContent, BookHelp.getContent(book, chapter, night.fingerprint))
        assertEquals(
            nightContent,
            BookHelp.resolveCurrentThemeContent(book, chapter, inFlightDayRead.orEmpty(), night.fingerprint),
        )
        assertNull(BookHelp.resolveCurrentThemeContent(book, chapter, inFlightDayRead.orEmpty(), day.fingerprint))
        assertNull(BookHelp.getContent(book, chapter, day.fingerprint))
        assertEquals(adjacentDayContent, BookHelp.getContent(book, adjacent, day.fingerprint))

        BookHelp.saveContent(book, chapter, "Late day response", day)
        assertEquals(nightContent, BookHelp.getContent(book, chapter, night.fingerprint))

        val legacyStamp = File(file.parentFile!!.parentFile, file.name + ".theme-fp")
        legacyStamp.writeText(day.fingerprint)
        BookHelp.delContent(book, chapter)
        assertFalse(legacyStamp.exists())
        assertFalse(File(file.path + ".theme-fp").exists())
        assertFalse(BookHelp.hasContent(book, chapter, night.fingerprint))
    }

    @Test
    fun `theme aware replacement can be refreshed unless manually edited`() {
        val source = source("""{"themeAware":true}""")
        database.database.bookDao.insert(book)
        database.database.bookChapterDao.insert(chapter)
        val day = ChapterCacheTheme.current(source)!!
        BookHelp.saveChapterSourceText(book, chapter, "Day B", "https://b.example", "B", day.fingerprint)
        assertEquals("Day B", BookHelp.getContent(book, chapter, day.fingerprint))
        ReadSessionState.isDarkThemeOverride = true
        val night = ChapterCacheTheme.current(source)!!
        assertNull(BookHelp.getContent(book, chapter, night.fingerprint))
        assertNull(BookHelp.getContent(book, chapter))
        assertNull(BookHelp.saveContent(book, chapter, "Night A", night))
        assertEquals("Night A", BookHelp.getContent(book, chapter, night.fingerprint))
        BookHelp.saveChapterSourceText(book, chapter, "Night B", "https://b.example", "B", night.fingerprint)
        BookHelp.saveEditedText(book, chapter, "Edited B")
        ReadSessionState.isDarkThemeOverride = false
        assertEquals("Edited B", BookHelp.getContent(book, chapter, day.fingerprint))
    }

    @Test
    fun `chapter restore reuses matching theme only and respects edited default after theme changes`() = runBlocking {
        val db = database.database
        val source = source("""{"themeAware":true,"content":"@js:'Fresh A'"}""")
        db.bookSourceDao.insert(source)
        db.bookDao.insert(book)
        db.bookChapterDao.insert(chapter)
        val repository = ChapterSourceRepository(
            BookRepository(db.bookDao, db.bookChapterDao, db), BookSourceRepository(db.bookSourceDao),
        )
        val day = ChapterCacheTheme.current(source)!!
        val file = BookHelp.getChapterContentFile(book, chapter)
        val themeStamp = File(file.path + ".theme-fp")
        val editStamp = File(file.path + ".user-edit-v1")
        BookHelp.saveContent(book, chapter, "Day A", day)
        repository.save(book, 0, "B", "https://b.example", "B", chapter.url, null)
        assertFalse(themeStamp.exists())
        assertTrue(repository.restore(repository.prepare(book, 0)!!, false))
        assertEquals(day.fingerprint, themeStamp.readText())
        assertEquals("Day A", BookHelp.getContent(book, chapter, day.fingerprint))
        assertFalse(editStamp.exists())

        repository.save(book, 0, "B", "https://b.example", "B", chapter.url, null)
        ReadSessionState.isDarkThemeOverride = true
        val night = ChapterCacheTheme.current(source)!!
        val request = repository.prepare(book, 0)!!
        request.book.tocHtml = book.tocHtml
        assertTrue(repository.restore(request, false))
        assertEquals(night.fingerprint, themeStamp.readText())
        assertTrue(BookHelp.getContent(book, chapter, night.fingerprint)!!.contains("Fresh A"))
        assertFalse(editStamp.exists())

        BookHelp.saveEditedText(book, chapter, "My night A")
        repository.save(book, 0, "B", "https://b.example", "B", chapter.url, null)
        ReadSessionState.isDarkThemeOverride = false
        assertTrue(repository.restore(repository.prepare(book, 0)!!, false))
        assertEquals("My night A", BookHelp.getContent(book, chapter, day.fingerprint))
        assertTrue(editStamp.isFile)
        assertFalse(themeStamp.exists())
    }

    @Test
    fun `manual edits remain authoritative across theme changes and source downloads`() = runBlocking {
        val source = source("""{"themeAware":true}""").apply {
            getContentRule().content = """@js:
                var config = JSON.parse(java.getReadBookConfig());
                config.bgStr + '/' + config.textColor;
            """.trimIndent()
        }
        val day = checkNotNull(ChapterCacheTheme.current(source))
        val original = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertEquals(original, BookHelp.getContent(book, chapter, day.fingerprint))

        val edited = "My manually edited chapter"
        BookHelp.saveEditedText(book, chapter, edited)
        assertEquals(edited, BookHelp.getContent(book, chapter, day.fingerprint))
        assertTrue(isChapterFullyCachedForTheme(book, chapter, day.fingerprint))

        ReadSessionState.isDarkThemeOverride = true
        val night = checkNotNull(ChapterCacheTheme.current(source))
        assertEquals(edited, BookHelp.getContent(book, chapter, night.fingerprint))
        assertTrue(BookHelp.hasContent(book, chapter, night.fingerprint))

        val fetched = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertNotEquals(edited, fetched)
        assertEquals(edited, BookHelp.getContent(book, chapter, night.fingerprint))
        assertTrue(isChapterFullyCachedForTheme(book, chapter, night.fingerprint))

        BookHelp.delContent(book, chapter)
        assertFalse(BookHelp.hasContent(book, chapter, night.fingerprint))
        assertFalse(File(BookHelp.getChapterContentFile(book, chapter).path + ".user-edit-v1").exists())
        WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertEquals(fetched, BookHelp.getContent(book, chapter, night.fingerprint))
    }

    @Test
    fun `failed rename keeps the open chapter and catalog on the original file`() {
        val db = database.database
        db.bookDao.insert(book)
        db.bookChapterDao.insert(chapter)
        BookHelp.saveEditedText(book, chapter, "Original body")
        val originalName = chapter.getFileName()
        val target = BookHelp.getChapterContentFile(book, chapter.copy(title = "New title"))
        target.mkdirs()
        File(target, "occupied").writeText("fixture")
        assertThrows(java.io.IOException::class.java) {
            BookHelp.saveEditedText(book, chapter, "Edited body", title = "New title")
        }
        assertEquals("One", chapter.title)
        assertEquals(originalName, chapter.getFileName())
        assertEquals("One", db.bookChapterDao.getChapter(book.bookUrl, chapter.index)?.title)
        assertEquals("Original body", BookHelp.getContent(book, chapter, "another-theme"))
        assertFalse(File(target.path + ".user-edit-v1").exists())
    }

    @Test
    fun `successful plain title rule clears an old review image`() = runBlocking {
        val db = database.database
        db.bookDao.insert(book)
        chapter.reviewImg = "https://theme.example/old.png"
        db.bookChapterDao.insert(chapter)
        val source = source("""{"content":"@js:'Body'"}""")
        WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertNotNull(db.bookChapterDao.getChapter(book.bookUrl, chapter.index)?.reviewImg)
        source.getContentRule().title = "@js:'Plain title'"
        WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        val reopened = checkNotNull(db.bookChapterDao.getChapter(book.bookUrl, chapter.index))
        assertEquals("Plain title", reopened.title)
        assertNull(reopened.reviewImg)
    }

    @Test
    fun `late title rule cannot detach the edited chapter from the catalog`() = runBlocking {
        val dao = database.database.bookChapterDao
        database.database.bookDao.insert(book)
        dao.insert(chapter)
        val inFlight = checkNotNull(dao.getChapter(book.bookUrl, chapter.index))
        val source = source("""{"themeAware":true,"title":"@js:'Source title'","content":"@js:'Source body'"}""")
        chapter.getFileName() // 编辑器打开时已按旧章名读取过缓存。
        BookHelp.saveEditedText(book, chapter, "My body", title = "My title")
        WebBook.getContentAwait(source, book, inFlight, nextChapterUrl = "next")
        val reopened = checkNotNull(dao.getChapter(book.bookUrl, chapter.index))
        assertEquals("My title", reopened.title)
        for (dark in listOf(false, true)) {
            ReadSessionState.isDarkThemeOverride = dark
            assertEquals("My body", BookHelp.getContent(book, reopened, ChapterCacheTheme.current(source)!!.fingerprint))
        }
    }

    @Test
    fun `late day response leaves the night catalog and cache readable offline`() = runBlocking {
        val db = database.database
        db.bookDao.insert(book)
        db.bookChapterDao.insert(chapter)
        val source = source("""{"themeAware":true,"content":"@js:'body'","title":"@js:'Night titlehttps://theme.example/night.png'"}""")
        val day = checkNotNull(ChapterCacheTheme.current(source))
        val late = chapter.copy()
        ReadSessionState.isDarkThemeOverride = true
        val night = checkNotNull(ChapterCacheTheme.current(source))
        val body = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        source.getContentRule().title = "@js:'Day title'"
        kotlinx.coroutines.withContext(day) {
            io.legado.app.model.webBook.BookContent.analyzeContent(
                source, book, late, book.bookUrl, book.bookUrl, book.tocHtml, "next",
            )
        }
        val reopened = checkNotNull(db.bookChapterDao.getChapter(book.bookUrl, chapter.index))
        assertEquals("Night title", reopened.title)
        assertEquals("https://theme.example/night.png", reopened.reviewImg)
        assertEquals(body, BookHelp.getContent(book, reopened, night.fingerprint))
    }

    @Test
    fun `offline queue shares one retry budget across palette changes`() = runBlocking {
        val source = source("""{"themeAware":true}""")
        source.getContentRule().content = """@js:
            Packages.io.legado.app.help.book.ChapterCacheThemeTest.flipPalette();
            'body';
        """.trimIndent()
        database.database.bookDao.insert(book)
        database.database.bookChapterDao.insert(chapter)
        val host = FakeHost()
        val model = CacheBookModel(source, book, host)
        queueFetches.set(0)
        model.addRequest(CacheDownloadRequest(book.bookUrl, ChapterSelection.Single(chapter.index)))
        repeat(CACHE_DOWNLOAD_RETRY_LIMIT) {
            assertTrue(model.isWaiting(chapter.index))
            coroutineScope { model.download(this, Dispatchers.IO) }
        }
        assertEquals(CACHE_DOWNLOAD_RETRY_LIMIT, queueFetches.get())
        assertFalse(model.isWaiting(chapter.index))
        assertEquals(setOf(chapter.index), host.stateStore.state.books.getValue(book.bookUrl).failedIndices)
    }

    @Test
    fun `themed chapter persistence errors exhaust the download queue retry budget`() = runBlocking {
        val source = source("""{"themeAware":true,"content":"@js:'Source body'"}""")
        val file = BookHelp.getChapterContentFile(book, chapter)
        file.mkdirs() // 目标文件被目录占用，原子替换必定失败。
        File(file, "occupied").writeText("fixture")
        assertTrue(WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next").contains("Source body"))
        val foregroundHost = FakeHost()
        val foreground = CacheBookModel(source, book, foregroundHost).downloadAwait(chapter).getOrThrow()
        assertTrue(foreground.content.contains("Source body"))
        assertTrue(foreground.cacheWriteError is java.io.IOException)
        assertFalse(BookHelp.hasContent(book, chapter, foreground.themeFingerprint))
        assertEquals(0, foregroundHost.stateStore.state.books.getValue(book.bookUrl).successCount)
        database.database.bookDao.insert(book)
        database.database.bookChapterDao.insert(chapter)
        val host = FakeHost()
        val model = CacheBookModel(source, book, host)
        model.addRequest(CacheDownloadRequest(book.bookUrl, ChapterSelection.Single(chapter.index)))
        repeat(CACHE_DOWNLOAD_RETRY_LIMIT) {
            assertTrue(model.isWaiting(chapter.index))
            coroutineScope { model.download(this, Dispatchers.IO) }
        }
        assertFalse(model.isWaiting(chapter.index))
        assertFalse(model.isDownloading(chapter.index))
        val state = host.stateStore.state.books.getValue(book.bookUrl)
        assertEquals(setOf(chapter.index), state.failedIndices)
        assertEquals(0, state.successCount)
    }

    @Test
    fun `offline range repeats only while the current theme is missing and rejects stale reads`() = runBlocking {
        val source = source("""{"themeAware":true}""").apply {
            getContentRule().content = """@js:
                var config = JSON.parse(java.getReadBookConfig());
                'chapter ' + config.bgStr;
            """.trimIndent()
        }
        val day = checkNotNull(ChapterCacheTheme.current(source))
        fun pendingRange(fingerprint: String) = listOf(chapter)
            .filterNot { isChapterFullyCachedForTheme(book, it, fingerprint) }
            .map(BookChapter::index)

        assertEquals(listOf(chapter.index), pendingRange(day.fingerprint))
        val dayContent = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertTrue(BookHelp.hasExplicitImageContent(book, chapter, day.fingerprint))
        assertTrue(pendingRange(day.fingerprint).isEmpty())
        assertTrue(pendingRange(day.fingerprint).isEmpty())

        ReadSessionState.isDarkThemeOverride = true
        val night = checkNotNull(ChapterCacheTheme.current(source))
        assertNull(BookHelp.resolveCurrentThemeContent(book, chapter, dayContent, night.fingerprint))
        assertEquals(listOf(chapter.index), pendingRange(night.fingerprint))
        val inFlightDayContent = dayContent
        val nightContent = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertNotEquals(inFlightDayContent, nightContent)
        assertEquals(nightContent, BookHelp.getContent(book, chapter, night.fingerprint))
        assertTrue(pendingRange(night.fingerprint).isEmpty())
    }

    @Test
    fun `sparse catalog counts current bodies and queues missing images in batches`() = runBlocking {
        val db = database.database
        val source = BookSource(bookSourceUrl = book.origin, ruleContent = ContentRule(themeAware = true))
        db.bookSourceDao.insert(source)
        db.bookDao.insert(book)
        val chapters = List(3000) { i ->
            chapter.copy(index = i, title = "Chapter $i", url = "${book.bookUrl}/$i", isVolume = i == 0)
        }
        db.bookChapterDao.insert(*chapters.toTypedArray())
        val repo = BookCacheManageRepository(db.bookDao, db.bookChapterDao, db.bookGroupDao, db.bookSourceDao)
        val vm = BookCacheManageViewModel(
            RuntimeEnvironment.getApplication(), repo,
            CacheBookChaptersUseCase(CacheBookDownloadRepository(db.bookDao)),
            ClearBookCacheUseCase(BookCacheCleanupRepository(db.bookDao)),
        )
        val day = ChapterCacheTheme.current(source)
        BookHelp.saveContent(book, chapters[1], "day", day)
        BookHelp.saveContent(book, chapters[2], """<img src="missing.png"/>""", day)
        BookHelp.saveEditedText(book, chapters[3], "edited")
        val root = BookHelp.getChapterContentFile(book, chapters[1]).parentFile!!.parentFile!!
        File(root, chapters[4].getFileName()).writeText("legacy")
        File(root, chapters[5].copy(title = "former title").getFileName()).writeText("orphan")
        val inventory = repo.chapterCacheInventory(book)
        assertEquals(3000, inventory.chapters.size)
        assertEquals(5, inventory.cachedFileCount)
        assertEquals(4, inventory.cachedChapters().count())
        val batches = vm.downloadableChapterIndexBatches(book.bookUrl, batchSize = 64).toList()
        assertTrue(batches.all { it.size in 1..64 })
        assertEquals(chapters.indices.filterNot { it in setOf(0, 1, 3) }, batches.flatten())
        ReadSessionState.isDarkThemeOverride = true
        assertEquals(2, repo.chapterCacheInventory(book).cachedChapters().count())
        source.getContentRule().themeAware = false
        db.bookSourceDao.update(source)
        assertEquals(5, repo.chapterCacheInventory(book).cachedChapters().count())
    }

    @Test
    fun `cache manager queues the range again only after a palette change`() = runBlocking {
        val db = database.database
        val source = BookSource(bookSourceUrl = book.origin, ruleContent = ContentRule(themeAware = true))
        db.bookSourceDao.insert(source)
        db.bookDao.insert(book)
        db.bookChapterDao.insert(chapter)
        val vm = BookCacheManageViewModel(
            RuntimeEnvironment.getApplication(),
            BookCacheManageRepository(db.bookDao, db.bookChapterDao, db.bookGroupDao, db.bookSourceDao),
            CacheBookChaptersUseCase(CacheBookDownloadRepository(db.bookDao)),
            ClearBookCacheUseCase(BookCacheCleanupRepository(db.bookDao)),
        )
        suspend fun pending() = vm.downloadableChapterIndexBatches(book.bookUrl).flatten().toList()
        BookHelp.saveContent(book, chapter, "day", ChapterCacheTheme.current(source))
        assertTrue(pending().isEmpty())
        ReadSessionState.isDarkThemeOverride = true
        assertEquals(listOf(chapter.index), pending())
        BookHelp.saveContent(book, chapter, "night", ChapterCacheTheme.current(source))
        assertTrue(pending().isEmpty())
    }

    @Test
    fun `manga pages refresh after a theme switch with and without retained pages`() = runBlocking {
        val source = BookSource(bookSourceUrl = book.origin, bookSourceName = "theme").apply {
            ruleContent = ContentRule(themeAware = true)
            getContentRule().content = """@js:
                var color = JSON.parse(java.getReadBookConfig()).bgStr.substring(1);
                '<img src="https://theme.example/' + color + '.png"/>';
            """.trimIndent()
        }
        database.database.bookSourceDao.insert(source)
        MangaChapterPageLoader(RuntimeEnvironment.getApplication(), database.database).use { loader ->
            assertEquals("https://theme.example/fedcba.png", loader.load(book, chapter).pages.single().imageUrl)
            ReadSessionState.isDarkThemeOverride = true
            assertEquals("https://theme.example/123456.png", loader.load(book, chapter).pages.single().imageUrl)
            loader.close()
            ReadSessionState.isDarkThemeOverride = false
            assertEquals("https://theme.example/fedcba.png", loader.load(book, chapter).pages.single().imageUrl)
        }
    }

    @Test
    fun `palette changes during every rule evaluation stop after two retries`() = runBlocking {
        val source = source("""{"themeAware":true}""").apply {
            getContentRule().content = """@js:
                var color = JSON.parse(java.getReadBookConfig()).bgStr;
                var attempt = Number(chapter.getVariable('runs') || 0) + 1;
                chapter.putVariable('runs', String(attempt));
                Packages.io.legado.app.help.book.ChapterCacheThemeTest.changePalette(attempt);
                color;
            """.trimIndent()
        }
        val day = checkNotNull(ChapterCacheTheme.current(source)).fingerprint
        val result = WebBook.getChapterContentResult(source, book, chapter, nextChapterUrl = "next")
        assertEquals("3", chapter.getVariable("runs"))
        assertEquals(day, result.themeFingerprint)
        assertTrue(result.content.contains(style.bgStr))
        val current = checkNotNull(ChapterCacheTheme.current(source)).fingerprint
        assertNotEquals(current, result.themeFingerprint)
        assertThrows(NoStackTraceException::class.java) { result.requireCurrentTheme(source) }
        assertNull(BookHelp.getContent(book, chapter, current))
    }

    @Test
    fun `content fetch still returns text when the palette changed during the last attempt`() = runBlocking {
        val source = source("""{"themeAware":true}""").apply {
            getContentRule().content = """@js:
                var attempt = Number(chapter.getVariable('runs') || 0) + 1;
                chapter.putVariable('runs', String(attempt));
                Packages.io.legado.app.help.book.ChapterCacheThemeTest.changePalette(attempt);
                JSON.parse(java.getReadBookConfig()).bgStr;
            """.trimIndent()
        }
        // 非渲染调用方（书源校验/换源搜索/视频音频/Web API）只关心正文，
        // 抓取期间改配色不应让它们失败。
        val content = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertEquals("3", chapter.getVariable("runs"))
        assertTrue(content.contains(style.bgStr))
        // 旧配色的正文依旧不会落盘。
        val current = checkNotNull(ChapterCacheTheme.current(source)).fingerprint
        assertNull(BookHelp.getContent(book, chapter, current))
    }

    companion object {
        private val queueFetches = java.util.concurrent.atomic.AtomicInteger()

        @JvmStatic
        fun flipPalette() {
            queueFetches.incrementAndGet()
            ReadSessionState.isDarkThemeOverride = ReadSessionState.isDarkThemeOverride != true
        }

        @JvmStatic
        fun changePalette(attempt: Int) {
            // Let an unbounded implementation finish too, so it fails the count assertion.
            if (attempt <= 4) ReadSessionState.isDarkThemeOverride = attempt % 2 == 1
        }
    }

    @Test
    fun `fingerprint follows active mode and each effective color input`() {
        fun fingerprint(config: ReadBookConfig.Config, mode: ReadStyleMode = ReadStyleMode.Day) =
            ChapterCacheTheme(config, mode).fingerprint

        val day = fingerprint(style)
        assertEquals(day, fingerprint(style.copy(bgStrNight = "unused")))
        assertNotEquals(day, fingerprint(style.copy(bgStr = "changed")))
        assertNotEquals(day, fingerprint(style.copy(bgType = 2)))
        assertNotEquals(day, fingerprint(style.copy(textColor = "#123456")))
        assertNotEquals(day, fingerprint(style, ReadStyleMode.Night))
        assertNotEquals(day, fingerprint(style, ReadStyleMode.EInk))
    }

    private fun source(rule: String): BookSource = checkNotNull(
        GSON.fromJson("""{"bookSourceUrl":"${book.origin}","ruleContent":$rule}""", BookSource::class.java)
    )

    private fun embeddedSvg(content: String): String {
        val source = checkNotNull(Regex("data:image/svg\\+xml;base64,([A-Za-z0-9+/=]+)").find(content))
        return Base64.getDecoder().decode(source.groupValues[1]).toString(Charsets.UTF_8)
    }
}
