package io.legado.app.data.repository

import android.app.Application
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.CheckSourceSettings
import io.legado.app.domain.gateway.CheckSourceSettingsGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.utils.GSON
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BookSourceCheckRepositoryTest {
    private lateinit var server: HttpServer
    private lateinit var database: InMemoryAppDatabaseFixture

    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            respond(exchange, """<ul class="list"><li><a class="name" href="/book/1">Book</a><span class="author">Author</span></li></ul>""")
        }
        server.createContext("/list") { exchange ->
            respond(exchange, """<ul><li><a href="/book/1">Book</a><span>Author</span></li></ul>""")
        }
        server.createContext("/book/1") { exchange ->
            respond(exchange, """<div class="title">Book</div><span class="author">Author</span><a class="toc" href="/toc">目录</a>""")
        }
        server.createContext("/toc") { exchange ->
            respond(exchange, """<div class="chapter"><a href="/chap/1">One</a><a href="/chap/2">Two</a></div>""")
        }
        server.createContext("/chap/1") { exchange ->
            respond(exchange, """<div id="content">Hello content</div>""")
        }
        server.start()
        database = InMemoryAppDatabaseFixture(RuntimeEnvironment.getApplication())
        stopKoin()
        startKoin {
            modules(module {
                single<DownloadCacheSettingsGateway> { DownloadGateway() }
                single<OtherSettingsGateway> { OtherGateway() }
                single<ReadSettingsGateway> { ReadGateway() }
                single<AppShellSettingsGateway> { ShellGateway() }
                single<CheckSourceSettingsGateway> { CheckGateway() }
            })
        }
    }

    @After
    fun tearDown() {
        server.stop(0)
        database.close()
        stopKoin()
    }

    @Test
    fun `local book source check succeeds end to end`() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        val source = BookSource(
            bookSourceUrl = base,
            bookSourceName = "Local",
            searchUrl = "$base/search?q={{key}}&page={{page}}",
            exploreUrl = null,
            ruleSearch = SearchRule(
                bookList = "class.list@li",
                name = "class.name@text",
                author = "class.author@text",
                bookUrl = "class.name@href",
            ),
            ruleBookInfo = BookInfoRule(
                name = "class.title@text",
                author = "class.author@text",
                tocUrl = "class.toc@href",
            ),
            ruleToc = TocRule(
                chapterList = "class.chapter@a",
                chapterName = "text",
                chapterUrl = "href",
            ),
            ruleContent = ContentRule(content = "id.content@text"),
        )
        database.database.bookSourceDao.insert(source)
        val repository = BookSourceCheckRepository(
            BookSourceRepository(database.database.bookSourceDao),
            org.koin.core.context.GlobalContext.get().get<CheckSourceSettingsGateway>(),
        )

        val result = withTimeout(20_000) {
            repository.check(setOf(source.bookSourceUrl), "test")
            repository.state.value
        }

        println(GSON.toJson(result))
        assertTrue("completed", !result.isRunning)
        assertEquals(1, result.succeededCount)
        assertEquals(0, result.failedCount)
    }

    @Test
    fun `many local sources checked in parallel all succeed`() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        val sources = (0 until 24).map { index ->
            BookSource(
                bookSourceUrl = "$base/source/$index",
                bookSourceName = "Local $index",
                searchUrl = "$base/search?q={{key}}&source=$index",
                ruleSearch = SearchRule(
                    bookList = "class.list@li",
                    name = "class.name@text",
                    author = "class.author@text",
                    bookUrl = "class.name@href",
                ),
                ruleBookInfo = BookInfoRule(
                    name = "class.title@text",
                    author = "class.author@text",
                    tocUrl = "class.toc@href",
                ),
                ruleToc = TocRule(
                    chapterList = "class.chapter@a",
                    chapterName = "text",
                    chapterUrl = "href",
                ),
                ruleContent = ContentRule(content = "id.content@text"),
            )
        }
        database.database.bookSourceDao.insert(*sources.toTypedArray())
        val repository = BookSourceCheckRepository(
            BookSourceRepository(database.database.bookSourceDao),
            org.koin.core.context.GlobalContext.get().get<CheckSourceSettingsGateway>(),
        )

        val result = withTimeout(30_000) {
            repository.check(sources.map { it.bookSourceUrl }.toSet(), "test")
            repository.state.value
        }

        println(GSON.toJson(result))
        assertTrue("completed", !result.isRunning)
        assertEquals(24, result.succeededCount)
        assertEquals(0, result.failedCount)
    }

    @Test
    fun `javascript ajax rule inside source check completes`() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        val source = BookSource(
            bookSourceUrl = "$base/js-source",
            bookSourceName = "JS Local",
            searchUrl = "$base/search?q={{key}}",
            ruleSearch = SearchRule(
                bookList = """@js:
                    var html = String(java.ajax('$base/list'));
                    var out = [];
                    var re = /<li><a href="([^"]+)">([^<]+)<\/a><span>([^<]+)<\/span><\/li>/g;
                    var m;
                    while ((m = re.exec(html)) !== null) out.push({name: m[2], author: m[3], bookUrl: m[1]});
                    out;""".trimIndent(),
                name = "$.name",
                author = "$.author",
                bookUrl = "$.bookUrl",
            ),
            ruleBookInfo = BookInfoRule(
                name = "class.title@text",
                author = "class.author@text",
                tocUrl = "class.toc@href",
            ),
            ruleToc = TocRule(
                chapterList = "class.chapter@a",
                chapterName = "text",
                chapterUrl = "href",
            ),
            ruleContent = ContentRule(content = "id.content@text"),
        )
        database.database.bookSourceDao.insert(source)
        val repository = BookSourceCheckRepository(
            BookSourceRepository(database.database.bookSourceDao),
            org.koin.core.context.GlobalContext.get().get<CheckSourceSettingsGateway>(),
        )

        val result = withTimeout(20_000) {
            repository.check(setOf(source.bookSourceUrl), "test")
            repository.state.value
        }

        println(GSON.toJson(result))
        assertEquals(1, result.succeededCount)
        assertEquals(0, result.failedCount)
    }

    @Test
    fun `manual verification JS fails fast during source check instead of hanging it`() = runBlocking {
        val base = "http://127.0.0.1:${server.address.port}"
        val source = BookSource(
            bookSourceUrl = "$base/verification-source",
            bookSourceName = "Verification",
            searchUrl = "$base/search?q={{key}}",
            ruleSearch = SearchRule(
                bookList = "@js:java.startBrowserAwait('https://example.com/verify', 'verify'); []",
                name = "class.name@text",
                author = "class.author@text",
                bookUrl = "class.name@href",
            ),
        )
        database.database.bookSourceDao.insert(source)
        val repository = BookSourceCheckRepository(
            BookSourceRepository(database.database.bookSourceDao),
            org.koin.core.context.GlobalContext.get().get<CheckSourceSettingsGateway>(),
        )

        val result = withTimeout(10_000) {
            repository.check(setOf(source.bookSourceUrl), "test")
            repository.state.value
        }

        assertEquals(1, result.failedCount)
        assertEquals(0, result.succeededCount)
        assertEquals(
            "校验时跳过需要人工验证的书源",
            result.results.getValue(source.bookSourceUrl).detail,
        )
    }

    private fun respond(exchange: com.sun.net.httpserver.HttpExchange, body: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private class DownloadGateway : DownloadCacheSettingsGateway {
        override val currentSettings = DownloadCacheSettings()
        override val settings = flowOf(currentSettings)
        override suspend fun update(transform: (DownloadCacheSettings) -> DownloadCacheSettings) = Unit
    }

    private class OtherGateway : OtherSettingsGateway {
        override val currentSettings = OtherSettings(blockSourceBrowser = true)
        override val settings = flowOf(currentSettings)
        override suspend fun update(transform: (OtherSettings) -> OtherSettings) = Unit
    }

    private class ReadGateway : ReadSettingsGateway {
        override val currentSettings = ReadSettings()
        override val settings = flowOf(currentSettings)
        override suspend fun update(transform: (ReadSettings) -> ReadSettings) = Unit
    }

    private class ShellGateway : AppShellSettingsGateway {
        override val currentSettings = AppShellSettings()
        override val settings = flowOf(currentSettings)
        override suspend fun update(transform: (AppShellSettings) -> AppShellSettings) = Unit
    }

    private class CheckGateway : CheckSourceSettingsGateway {
        private val mutableSettings = MutableStateFlow(CheckSourceSettings(timeoutMillis = 15_000L))
        override val currentSettings get() = mutableSettings.value
        override val settings = mutableSettings
        override suspend fun update(settings: CheckSourceSettings) {
            mutableSettings.value = settings
        }
    }
}
