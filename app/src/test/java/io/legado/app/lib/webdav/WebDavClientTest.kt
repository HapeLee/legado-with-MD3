package io.legado.app.lib.webdav

import android.app.Application
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.entities.BookProgress
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.help.AppWebDav
import io.legado.app.help.WebDavConfigState
import io.legado.app.help.classifyWebDavFailure
import io.legado.app.utils.GSON
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class WebDavClientTest {

    private lateinit var server: HttpServer
    private lateinit var serverExecutor: ExecutorService
    private lateinit var baseUrl: String
    private lateinit var tempDir: File
    private val fakeGateway = MutableBackupSettingsGateway()
    private val auth = Authorization("user", "pass")

    private val handlerRef = AtomicReference<(HttpExchange) -> Unit> { exchange ->
        respond(exchange, 200, "")
    }

    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        tempDir = File(RuntimeEnvironment.getApplication().cacheDir, "webdav_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        serverExecutor = Executors.newCachedThreadPool()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = serverExecutor
            createContext("/") { exchange ->
                try {
                    handlerRef.get().invoke(exchange)
                } finally {
                    exchange.close()
                }
            }
            start()
        }
        baseUrl = "http://127.0.0.1:${server.address.port}/dav/"
        stopKoin()
        startKoin {
            modules(
                module {
                    single<BackupSettingsGateway> { fakeGateway }
                    single<DownloadCacheSettingsGateway> { FakeDownloadCacheSettingsGateway }
                    single<OtherSettingsGateway> { FakeOtherSettingsGateway }
                },
            )
        }
        runBlocking { AppWebDav.resetStateForTest() }
    }

    @After
    fun tearDown() {
        runBlocking { AppWebDav.resetStateForTest() }
        stopKoin()
        server.stop(0)
        serverExecutor.shutdownNow()
        tempDir.deleteRecursively()
    }

    @Test
    fun `checkOrThrow accepts valid collection and 404 and sends no-cache header`() = runBlocking {
        val observedCacheControl = mutableListOf<String?>()
        listOf(200 to davCollectionXml, 207 to davCollectionXml, 404 to "").forEach { (status, body) ->
            handlerRef.set { exchange ->
                observedCacheControl += exchange.requestHeaders.getFirst("Cache-Control")
                respond(exchange, status, body)
            }
            val client = WebDav(baseUrl, auth)
            client.checkOrThrow()
            if (status == 404) {
                assertFalse("404 directory should fail check()", client.check())
            } else {
                assertTrue("status=$status should pass check()", client.check())
            }
        }
        assertTrue(observedCacheControl.all { it != null && "no-cache" in it.lowercase() })
    }

    @Test
    fun `混合命名空间列表按成功属性组解析并保留资源实际路径`() = runBlocking {
        val body = """
            <multistatus xmlns="DAV:" xmlns:d="DAV:">
              <response><d:href>/dav/</d:href><propstat>
                <prop><d:resourcetype><collection/></d:resourcetype></prop>
                <status>HTTP/1.1 200 OK</status>
              </propstat></response>
              <r:response xmlns:r="DAV:">
                <href>/dav/resource</href>
                <propstat><prop><displayname>错误名称</displayname></prop>
                  <d:status>HTTP/1.1 403 Forbidden</d:status></propstat>
                <d:propstat><prop>
                  <displayname>backup.zip</displayname>
                  <d:getcontentlength>42</d:getcontentlength>
                  <resourcetype><d:collection xmlns:d="urn:other"/></resourcetype>
                </prop><status>HTTP/1.1 200 OK</status></d:propstat>
              </r:response>
              <response><href>/dav/books</href><propstat>
                <prop><resourcetype><c:collection xmlns:c="DAV:"/></resourcetype></prop>
                <status>HTTP/1.1 200 OK</status>
              </propstat></response>
            </multistatus>
        """.trimIndent()
        handlerRef.set { exchange -> respond(exchange, 207, body) }
        val client = WebDav(baseUrl, auth)
        assertTrue(client.check())
        val entries = client.listFiles()
        assertEquals(listOf("backup.zip", "books"), entries.map { it.displayName })
        assertEquals("${baseUrl}resource", entries[0].path)
        assertEquals(42L, entries[0].size)
        assertFalse(entries[0].isDir)
        assertTrue(entries[1].isDir)
        assertEquals("${baseUrl}books/", entries[1].path)
    }

    @Test
    fun `单项查询不借用子项的属性而目录列表保留可读子项`() = runBlocking {
        val body = """
            <multistatus xmlns="DAV:">
              <response><href>/dav/</href><status>HTTP/1.1 403 Forbidden</status></response>
              <response><href>/dav/books/</href><propstat>
                <prop><resourcetype><collection/></resourcetype></prop>
                <status>HTTP/1.1 200 OK</status>
              </propstat></response>
            </multistatus>
        """.trimIndent()
        handlerRef.set { exchange -> respond(exchange, 207, body) }
        val client = WebDav(baseUrl, auth)
        assertFalse(client.check())
        assertNull(client.getWebDavFile())
        assertEquals(listOf("books"), client.listFiles().map { it.displayName })
    }

    @Test
    fun `check and checkOrThrow reject login HTML and empty 200 responses`() = runBlocking {
        listOf("", "<html><body>Login</body></html>").forEach { body ->
            handlerRef.set { exchange -> respond(exchange, 200, body) }
            val client = WebDav(baseUrl, auth)
            assertFalse(client.check())
            try {
                client.checkOrThrow()
                fail("Expected WebDavException for non-DAV response")
            } catch (e: WebDavException) {
                val reason = if (body.isBlank()) "响应为空" else "返回了 HTML 页面"
                assertEquals("未收到有效的 WebDAV 目录响应（HTTP 200，$reason）", e.message)
            }
        }
    }

    @Test
    fun `checkOrThrow throws WebDavHttpException for 401, 403, and 500 and check returns false`() = runBlocking {
        listOf(401, 403, 500).forEach { status ->
            handlerRef.set { exchange -> respond(exchange, status, "error") }
            val client = WebDav(baseUrl, auth)
            try {
                client.checkOrThrow()
                fail("Expected WebDavHttpException for status $status")
            } catch (e: WebDavHttpException) {
                assertEquals(status, e.code)
            }
            assertFalse("status=$status should fail check()", client.check())
        }
    }

    @Test
    fun `check and checkOrThrow do not return stale cached success when server switches from 200 to 401`() = runBlocking {
        val callCount = AtomicInteger(0)
        handlerRef.set { exchange ->
            val current = callCount.incrementAndGet()
            exchange.responseHeaders.add("Cache-Control", "max-age=3600")
            if (current == 1) {
                respond(exchange, 200, davCollectionXml)
            } else {
                respond(exchange, 401, "unauthorized")
            }
        }
        val client = WebDav(baseUrl, auth)
        assertTrue(client.check())
        assertFalse(client.check())
        assertEquals(2, callCount.get())
    }

    @Test
    fun `check returns false and checkOrThrow throws IOException when server is unreachable`() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val client = WebDav("http://127.0.0.1:$closedPort/dav/", auth)
        try {
            client.checkOrThrow()
            fail("Expected IOException for unreachable port")
        } catch (_: IOException) {
            // expected
        }
        assertFalse(client.check())
    }

    @Test
    fun `checkOrThrow throws WebDavInvalidUrlException for non-http scheme`() = runBlocking {
        val client = WebDav("ftp://127.0.0.1/dav/", auth)
        try {
            client.checkOrThrow()
            fail("Expected WebDavInvalidUrlException")
        } catch (_: WebDavInvalidUrlException) {
            // expected
        }
        assertFalse(client.check())
    }

    @Test
    fun `downloadTo respects coroutine cancellation mid-stream`() = runBlocking {
        val firstChunkSent = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        handlerRef.set { exchange ->
            exchange.sendResponseHeaders(200, 0)
            val out = exchange.responseBody
            val chunk = ByteArray(4096) { 0x41 }
            try {
                out.write(chunk)
                out.flush()
                firstChunkSent.countDown()
                // Hold stream open so coroutine cancellation can interrupt the read loop.
                releaseServer.await(5, TimeUnit.SECONDS)
                repeat(64) {
                    out.write(chunk)
                    out.flush()
                }
            } catch (_: IOException) {
                // client closed connection upon cancellation
            }
        }

        val target = File(tempDir, "cancel_test.bin")
        var thrownInside: Throwable? = null
        val downloadJob = async(Dispatchers.IO) {
            try {
                WebDav("${baseUrl}large.bin", auth).downloadTo(target.absolutePath, true)
            } catch (t: Throwable) {
                thrownInside = t
                throw t
            }
        }
        assertTrue("first chunk should be flushed", firstChunkSent.await(3, TimeUnit.SECONDS))
        downloadJob.cancel()

        // Intentionally do NOT releaseServer before await(): cancellation must close the socket/call immediately.
        val cancelled = try {
            withTimeout(3_000) {
                try {
                    downloadJob.await()
                    false
                } catch (_: CancellationException) {
                    true
                }
            }
        } finally {
            releaseServer.countDown()
        }
        assertTrue("downloadTo should terminate with CancellationException while server blocks", cancelled)
        assertTrue(
            "downloadTo itself must rethrow CancellationException instead of IOException",
            thrownInside is CancellationException,
        )
    }

    @Test
    fun `AppWebDav getBookProgressResult distinguishes 404 from 401, 500, invalid JSON, and unconfigured`() = runBlocking {
        val expectedProgress = BookProgress(
            name = "TestBook",
            author = "AuthorA",
            durChapterIndex = 12,
            durChapterPos = 345,
            durChapterTime = 1700000000000L,
            durChapterTitle = "Chapter 12",
        )
        val progressResponseStatus = AtomicInteger(200)
        val progressResponseBody = AtomicReference(GSON.toJson(expectedProgress))

        handlerRef.set { exchange ->
            val path = exchange.requestURI.path
            when (exchange.requestMethod) {
                "PROPFIND" -> respond(exchange, 207, davCollectionXml)
                "MKCOL" -> respond(exchange, 201, "")
                "GET" -> {
                    if ("/bookProgress/" in path) {
                        respond(exchange, progressResponseStatus.get(), progressResponseBody.get())
                    } else {
                        respond(exchange, 404, "")
                    }
                }
                else -> respond(exchange, 200, "")
            }
        }

        // 1. Unconfigured credentials -> failure(CREDENTIALS_EMPTY)
        fakeGateway.set(BackupSettings(webDavUrl = baseUrl, webDavAccount = "", webDavPassword = ""))
        val unconfigured = AppWebDav.getBookProgressResult("TestBook", "AuthorA")
        assertTrue(unconfigured.isFailure)
        assertEquals(
            WebDavFailureKind.CREDENTIALS_EMPTY,
            (unconfigured.exceptionOrNull() as WebDavFailureException).kind,
        )

        // Configure valid loopback WebDAV
        fakeGateway.set(
            BackupSettings(
                webDavUrl = baseUrl,
                webDavAccount = "user",
                webDavPassword = "pass",
                webDavDir = "legado",
            ),
        )

        // 2. HTTP 200 valid JSON -> Result.success(progress)
        val okResult = AppWebDav.getBookProgressResult("TestBook", "AuthorA")
        assertTrue(okResult.isSuccess)
        val loaded = okResult.getOrNull()
        assertNotNull(loaded)
        assertEquals(12, loaded!!.durChapterIndex)
        assertEquals(345, loaded.durChapterPos)

        // 3. HTTP 404 -> Result.success(null) (no cloud progress yet)
        progressResponseStatus.set(404)
        progressResponseBody.set("Not Found")
        val notFoundResult = AppWebDav.getBookProgressResult("TestBook", "AuthorA")
        assertTrue("404 must be Result.success(null)", notFoundResult.isSuccess)
        assertNull(notFoundResult.getOrNull())

        // 3b. HTTP 404 with SabreDAV ObjectNotFound XML -> Result.success(null)
        progressResponseStatus.set(404)
        progressResponseBody.set(
            """<d:error xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns"><s:exception>ObjectNotFound</s:exception></d:error>"""
        )
        val sabreNotFoundResult = AppWebDav.getBookProgressResult("TestBook", "AuthorA")
        assertTrue("SabreDAV 404 must be Result.success(null)", sabreNotFoundResult.isSuccess)
        assertNull(sabreNotFoundResult.getOrNull())

        // 4. HTTP 401 -> Result.failure(AUTHENTICATION)
        progressResponseStatus.set(401)
        progressResponseBody.set("Unauthorized")
        val authFailure = AppWebDav.getBookProgressResult("TestBook", "AuthorA")
        assertTrue("401 must be Result.failure", authFailure.isFailure)
        assertEquals(
            WebDavFailureKind.AUTHENTICATION,
            (authFailure.exceptionOrNull() as WebDavFailureException).kind,
        )

        // 5. HTTP 500 -> Result.failure(REMOTE_SERVICE)
        progressResponseStatus.set(500)
        progressResponseBody.set("Internal Server Error")
        val serverFailure = AppWebDav.getBookProgressResult("TestBook", "AuthorA")
        assertTrue("500 must be Result.failure", serverFailure.isFailure)
        assertEquals(
            WebDavFailureKind.REMOTE_SERVICE,
            (serverFailure.exceptionOrNull() as WebDavFailureException).kind,
        )

        // 6. HTTP 200 malformed JSON object body -> Result.failure(REMOTE_SERVICE)
        progressResponseStatus.set(200)
        progressResponseBody.set("{bad json}")
        val badJsonFailure = AppWebDav.getBookProgressResult("TestBook", "AuthorA")
        assertTrue("Malformed JSON must be Result.failure", badJsonFailure.isFailure)
        assertEquals(
            WebDavFailureKind.REMOTE_SERVICE,
            (badJsonFailure.exceptionOrNull() as WebDavFailureException).kind,
        )
    }

    @Test
    fun `upload and makeAsDirOrThrow preserve 401 and network failure classification`() = runBlocking {
        val uploadFile = File(tempDir, "backup.zip").apply { writeText("zip-bytes") }
        handlerRef.set { exchange -> respond(exchange, 401, "Unauthorized") }
        val uploadAuthFailure = runCatching {
            WebDav("${baseUrl}backup.zip", auth).upload(uploadFile)
        }.exceptionOrNull()!!
        assertTrue(uploadAuthFailure is WebDavHttpException)
        assertEquals(WebDavFailureKind.AUTHENTICATION, classifyWebDavFailure(uploadAuthFailure).kind)

        val dirAuthFailure = runCatching {
            WebDav("${baseUrl}dir/", auth).makeAsDirOrThrow()
        }.exceptionOrNull()!!
        assertTrue(dirAuthFailure is WebDavHttpException)
        assertEquals(WebDavFailureKind.AUTHENTICATION, classifyWebDavFailure(dirAuthFailure).kind)

        val closedPort = ServerSocket(0).use { it.localPort }
        val uploadNetworkFailure = runCatching {
            WebDav("http://127.0.0.1:$closedPort/dav/backup.zip", auth).upload(byteArrayOf(1, 2, 3))
        }.exceptionOrNull()!!
        assertEquals(WebDavFailureKind.NETWORK, classifyWebDavFailure(uploadNetworkFailure).kind)
    }

    @Test
    fun `upConfig cancellation does not leave configState wedged in Preparing`() = runBlocking {
        val propFindStarted = CountDownLatch(1)
        val releasePropFind = CountDownLatch(1)
        handlerRef.set { exchange ->
            propFindStarted.countDown()
            releasePropFind.await(5, TimeUnit.SECONDS)
            respond(exchange, 207, davCollectionXml)
        }
        fakeGateway.set(
            BackupSettings(
                webDavUrl = baseUrl,
                webDavAccount = "user",
                webDavPassword = "pass",
                webDavDir = "legado",
            ),
        )
        val job = async(Dispatchers.IO) { AppWebDav.upConfig() }
        assertTrue(propFindStarted.await(3, TimeUnit.SECONDS))
        delay(50)
        job.cancel()
        releasePropFind.countDown()
        try {
            job.await()
        } catch (_: CancellationException) {
            // expected
        }
        assertNotEquals(WebDavConfigState.Preparing, AppWebDav.configState.value)
    }

    @Test
    fun `SabreDAV 404 with blank HTTP reason throws ObjectNotFoundException`() = runBlocking {
        val rawServer = ServerSocket(0)
        val body = """<d:error xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns"><s:exception>ObjectNotFound</s:exception><s:message>missing</s:message></d:error>"""
        val acceptThread = Thread {
            rawServer.use { srv ->
                srv.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = sock.getOutputStream()
                    out.write(
                        ("HTTP/1.1 404 \r\nContent-Type: application/xml\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body")
                            .toByteArray(Charsets.UTF_8)
                    )
                    out.flush()
                }
            }
        }
        acceptThread.start()
        val rawUrl = "http://127.0.0.1:${rawServer.localPort}/dav/bookProgress/a.json"
        val err = runCatching { WebDav(rawUrl, auth).download() }.exceptionOrNull()
        acceptThread.join(3000)
        assertTrue("Expected ObjectNotFoundException, got $err", err is ObjectNotFoundException)
    }

    @Test
    fun `retention skips unnamed devices and deletes only matching href before config changes`() = runBlocking {
        val settings = BackupSettings(
            webDavUrl = baseUrl, webDavAccount = "user", webDavPassword = "pass", webDavDir = "legado"
        )
        fakeGateway.set(settings)
        val config = AppWebDav.AppliedWebDavConfig(baseUrl, "user", "pass", "legado")
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        val entries = listOf("03-A", "02-A", "01-A", "03-B", "03").joinToString("") {
            """<d:response><d:href>/dav/legado/resource-$it</d:href>
                <d:propstat><d:prop><d:displayname>backup2026-12-$it.zip</d:displayname></d:prop>
                <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"""
        }
        handlerRef.set { exchange ->
            requests += "${exchange.requestMethod} ${exchange.requestURI.path}"
            if (exchange.requestMethod == "DELETE") {
                fakeGateway.set(settings.copy(webDavDir = "other"))
                respond(exchange, 204, "")
            } else {
                respond(exchange, 207, davCollectionXml.replace("</d:multistatus>", "$entries</d:multistatus>"))
            }
        }
        AppWebDav.pruneOldBackups(config, "backup2026-12-03.zip", 1)
        assertTrue(requests.isEmpty())
        AppWebDav.pruneOldBackups(config, "backup2026-12-03-A.zip", 1)
        assertEquals(listOf("PROPFIND /dav/legado/", "DELETE /dav/legado/resource-02-A"), requests)
    }

    @Test
    fun `AppWebDav hasBackUp initializes on cold start and checks existence`() = runBlocking {
        handlerRef.set { exchange ->
            val path = exchange.requestURI.path
            when {
                exchange.requestMethod == "PROPFIND" && path.endsWith("/backup2026-12-09.zip") ->
                    respond(exchange, 207, "")
                exchange.requestMethod == "PROPFIND" && path.endsWith("/missing.zip") ->
                    respond(exchange, 404, "")
                exchange.requestMethod == "PROPFIND" -> respond(exchange, 207, davCollectionXml)
                exchange.requestMethod == "MKCOL" -> respond(exchange, 201, "")
                else -> respond(exchange, 200, "")
            }
        }
        fakeGateway.set(
            BackupSettings(
                webDavUrl = baseUrl,
                webDavAccount = "user",
                webDavPassword = "pass",
                webDavDir = "legado",
            ),
        )
        assertNull("cold start should begin without authorization", AppWebDav.authorization)
        assertTrue(AppWebDav.hasBackUp("backup2026-12-09.zip"))
        assertNotNull("hasBackUp should initialize authorization", AppWebDav.authorization)
        assertFalse(AppWebDav.hasBackUp("missing.zip"))
    }

    @Test
    fun `AppWebDav lastBackUp returns null when unconfigured and failure when configured server fails`() = runBlocking {
        fakeGateway.set(BackupSettings(webDavUrl = baseUrl, webDavAccount = "", webDavPassword = ""))
        val unconfigured = AppWebDav.lastBackUp()
        assertTrue(unconfigured.isSuccess)
        assertNull(unconfigured.getOrNull())

        handlerRef.set { exchange -> respond(exchange, 401, "Unauthorized") }
        fakeGateway.set(
            BackupSettings(
                webDavUrl = baseUrl,
                webDavAccount = "user",
                webDavPassword = "wrong",
                webDavDir = "legado",
            ),
        )
        val failed = AppWebDav.lastBackUp()
        assertTrue(failed.isFailure)
        assertEquals(
            WebDavFailureKind.AUTHENTICATION,
            (failed.exceptionOrNull() as WebDavFailureException).kind,
        )
    }

    @Test
    fun `AppWebDav testWebDav throws structured failures and authorizes valid service`() = runBlocking {
        fakeGateway.set(BackupSettings(webDavUrl = baseUrl, webDavAccount = "", webDavPassword = ""))
        try {
            AppWebDav.testWebDav()
            fail("Expected CREDENTIALS_EMPTY")
        } catch (e: WebDavFailureException) {
            assertEquals(WebDavFailureKind.CREDENTIALS_EMPTY, e.kind)
        }

        fakeGateway.set(BackupSettings(webDavUrl = "ftp://127.0.0.1/dav/", webDavAccount = "user", webDavPassword = "pass"))
        try {
            AppWebDav.testWebDav()
            fail("Expected INVALID_ADDRESS")
        } catch (e: WebDavFailureException) {
            assertEquals(WebDavFailureKind.INVALID_ADDRESS, e.kind)
        }

        handlerRef.set { exchange -> respond(exchange, 401, "Unauthorized") }
        fakeGateway.set(BackupSettings(webDavUrl = baseUrl, webDavAccount = "user", webDavPassword = "wrong"))
        try {
            AppWebDav.testWebDav()
            fail("Expected AUTHENTICATION")
        } catch (e: WebDavFailureException) {
            assertEquals(WebDavFailureKind.AUTHENTICATION, e.kind)
        }

        handlerRef.set { exchange -> respond(exchange, 500, "Internal Server Error") }
        fakeGateway.set(BackupSettings(webDavUrl = baseUrl, webDavAccount = "user", webDavPassword = "pass"))
        try {
            AppWebDav.testWebDav()
            fail("Expected REMOTE_SERVICE")
        } catch (e: WebDavFailureException) {
            assertEquals(WebDavFailureKind.REMOTE_SERVICE, e.kind)
        }

        handlerRef.set { exchange ->
            when (exchange.requestMethod) {
                "PROPFIND" -> respond(exchange, 207, davCollectionXml)
                "MKCOL" -> respond(exchange, 201, "")
                else -> respond(exchange, 200, "")
            }
        }
        fakeGateway.set(
            BackupSettings(
                webDavUrl = baseUrl,
                webDavAccount = "user",
                webDavPassword = "pass",
                webDavDir = "legado",
            ),
        )
        assertTrue(AppWebDav.testWebDav())
        assertNotNull(AppWebDav.authorization)
    }

    @Test
    fun `downloadTo deletes partial file when HTTP response fails`() = runBlocking {
        handlerRef.set { exchange -> respond(exchange, 500, "Server error") }
        val target = File(RuntimeEnvironment.getApplication().cacheDir, "partial-download-test.bin")
        target.writeText("stale")

        val error = runCatching {
            WebDav("${baseUrl}broken.zip", Authorization("user", "pass"))
                .downloadTo(target.absolutePath, replaceExisting = true)
        }.exceptionOrNull()

        assertTrue(error is WebDavHttpException)
        assertFalse("下载失败后不得残留未完成文件", target.exists())
    }

    private val davCollectionXml = """
        <d:multistatus xmlns:d="DAV:">
          <d:response>
            <d:href>/dav/</d:href>
            <d:propstat>
              <d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
              <d:status>HTTP/1.1 200 OK</d:status>
            </d:propstat>
          </d:response>
        </d:multistatus>
    """.trimIndent()

    private fun respond(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) {
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    private class MutableBackupSettingsGateway(
        initial: BackupSettings = BackupSettings(),
    ) : BackupSettingsGateway {
        private val state = MutableStateFlow(initial)
        override val currentSettings: BackupSettings get() = state.value
        override val settings: Flow<BackupSettings> = state
        override suspend fun update(transform: (BackupSettings) -> BackupSettings) {
            state.value = transform(state.value)
        }
        fun set(value: BackupSettings) {
            state.value = value
        }
    }

    private object FakeDownloadCacheSettingsGateway : DownloadCacheSettingsGateway {
        private val state = MutableStateFlow(DownloadCacheSettings(userAgent = "LegadoTest", cronetEnabled = false))
        override val currentSettings: DownloadCacheSettings get() = state.value
        override val settings: Flow<DownloadCacheSettings> = state
        override suspend fun update(transform: (DownloadCacheSettings) -> DownloadCacheSettings) {
            state.value = transform(state.value)
        }
    }

    private object FakeOtherSettingsGateway : OtherSettingsGateway {
        private val state = MutableStateFlow(OtherSettings())
        override val currentSettings: OtherSettings get() = state.value
        override val settings: Flow<OtherSettings> = state
        override suspend fun update(transform: (OtherSettings) -> OtherSettings) {
            state.value = transform(state.value)
        }
    }
}
