package io.legado.app.help.readaloud.playback

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.domain.gateway.CloudTtsEngineGateway
import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.domain.model.readaloud.profile
import io.legado.app.help.MimoEndpoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.lang.reflect.Modifier
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLHandshakeException

class MimoCloudTtsProviderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `exposes the official built in voice directory`() {
        val voices = MimoCloudTtsProvider().fetchVoices(
            CloudTtsEngine(
                id = "mimo",
                name = "MiMo",
                provider = CloudTtsProviderType.Mimo,
            ),
        )

        assertEquals(
            listOf("mimo_default", "冰糖", "茉莉", "苏打", "白桦", "Mia", "Chloe", "Milo", "Dean"),
            voices.map { it.id },
        )
        assertTrue(voices.all { it.styles.isNotEmpty() })
        assertEquals(listOf("mp3"), CloudTtsProviderType.Mimo.profile.audioFormats)
    }

    @Test
    fun `endpoint resolution rewrites mismatched official hosts allows LAN http with notice and rejects invalid schemes`() {
        val fakeTpKey = "tp-fake-tokenplan-0001"
        val fakeTtpKey = "ttp-fake-tokenplan-0002"
        val fakeSkKey = "sk-fake-payg-0003"

        val defaultNotices = mutableListOf<String>()
        assertEquals(
            MimoEndpoints.TOKEN_PLAN_OPENAI_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint(fakeTpKey, onNotice = defaultNotices::add).baseUrl,
        )
        assertEquals(
            MimoEndpoints.TOKEN_PLAN_OPENAI_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint(fakeTtpKey, onNotice = defaultNotices::add).baseUrl,
        )
        assertEquals(
            MimoEndpoints.PAYG_OPENAI_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint(fakeSkKey, onNotice = defaultNotices::add).baseUrl,
        )
        assertEquals(
            MimoEndpoints.PAYG_OPENAI_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint("custom-key-0004", onNotice = defaultNotices::add).baseUrl,
        )
        assertTrue(defaultNotices.isEmpty())

        // Official MiMo host mismatch is auto-rewritten (unified with AI handlers) with a sanitized notice
        val tpNotices = mutableListOf<String>()
        val tpOnPayg = MimoCloudTtsProvider.resolveEndpoint(
            apiKey = fakeTpKey,
            configuredBaseUrl = "https://api.xiaomimimo.com/v1/",
            onNotice = tpNotices::add,
        )
        assertNull(tpOnPayg.invalidUrlError)
        assertEquals(MimoEndpoints.TOKEN_PLAN_OPENAI_BASE_URL, tpOnPayg.baseUrl)
        assertEquals(1, tpNotices.size)
        assertFalse(tpNotices.single().contains(fakeTpKey))

        val ttpNotices = mutableListOf<String>()
        val ttpOnPayg = MimoCloudTtsProvider.resolveEndpoint(
            apiKey = fakeTtpKey,
            configuredBaseUrl = "https://api.xiaomimimo.com/v1",
            onNotice = ttpNotices::add,
        )
        assertNull(ttpOnPayg.invalidUrlError)
        assertEquals(MimoEndpoints.TOKEN_PLAN_OPENAI_BASE_URL, ttpOnPayg.baseUrl)
        assertEquals(1, ttpNotices.size)

        val skNotices = mutableListOf<String>()
        val skOnTokenPlan = MimoCloudTtsProvider.resolveEndpoint(
            apiKey = fakeSkKey,
            configuredBaseUrl = "https://token-plan-cn.xiaomimimo.com/v1",
            onNotice = skNotices::add,
        )
        assertNull(skOnTokenPlan.invalidUrlError)
        assertEquals(MimoEndpoints.PAYG_OPENAI_BASE_URL, skOnTokenPlan.baseUrl)
        assertEquals(1, skNotices.size)
        assertFalse(skNotices.single().contains(fakeSkKey))

        val normalizedFullPath = MimoCloudTtsProvider.resolveEndpoint(
            apiKey = fakeTpKey,
            configuredBaseUrl = "https://token-plan-cn.xiaomimimo.com/v1/chat/completions/",
            onNotice = defaultNotices::add,
        )
        assertNull(normalizedFullPath.invalidUrlError)
        assertEquals(MimoEndpoints.TOKEN_PLAN_OPENAI_BASE_URL, normalizedFullPath.baseUrl)
        assertEquals(
            "${MimoEndpoints.TOKEN_PLAN_OPENAI_BASE_URL}/chat/completions",
            normalizedFullPath.chatCompletionsUrl,
        )

        // Third-party proxies must never be hijacked
        val proxyNotices = mutableListOf<String>()
        val customProxy = MimoCloudTtsProvider.resolveEndpoint(
            apiKey = fakeTpKey,
            configuredBaseUrl = "https://proxy.example.com/api.xiaomimimo.com/v1/",
            onNotice = proxyNotices::add,
        )
        assertNull(customProxy.invalidUrlError)
        assertEquals("https://proxy.example.com/api.xiaomimimo.com/v1", customProxy.baseUrl)
        assertTrue(proxyNotices.isEmpty())

        // Loopback HTTP is allowed silently without warning
        val loopbackNotices = mutableListOf<String>()
        for (url in listOf(
            "http://127.0.0.1:8080/v1/",
            "http://localhost:8080/v1",
            "http://[::1]:8080/v1",
        )) {
            val res = MimoCloudTtsProvider.resolveEndpoint(fakeTpKey, url, onNotice = loopbackNotices::add)
            assertNull("Expected loopback URL to succeed: $url", res.invalidUrlError)
        }
        assertTrue("Loopback HTTP should not emit plaintext warning", loopbackNotices.isEmpty())

        // Non-loopback LAN HTTP is allowed with a reminder notice instead of being blocked
        val lanNotices = mutableListOf<String>()
        val lanProxy = MimoCloudTtsProvider.resolveEndpoint(
            apiKey = fakeSkKey,
            configuredBaseUrl = "http://192.168.1.50:8080/v1/",
            onNotice = lanNotices::add,
        )
        assertNull(lanProxy.invalidUrlError)
        assertEquals("http://192.168.1.50:8080/v1", lanProxy.baseUrl)
        assertEquals(1, lanNotices.size)
        assertTrue(lanNotices.single().contains("192.168.1.50"))
        assertFalse(lanNotices.single().contains(fakeSkKey))

        // Non-http/https schemes and malformed URLs are still rejected
        for (badUrl in listOf("ftp://example.com/v1", "file:///etc/passwd", "https://", "not-a-url")) {
            val bad = MimoCloudTtsProvider.resolveEndpoint(fakeSkKey, badUrl, onNotice = {})
            assertNotNull("Expected invalid scheme/url to fail: $badUrl", bad.invalidUrlError)
        }
    }

    @Test
    fun `dynamic attempt timeout scales with text length and clamps between 20s and 60s`() {
        assertEquals(20_000L, MimoCloudTtsProvider.computeAttemptTimeoutMs(0))
        assertEquals(20_000L, MimoCloudTtsProvider.computeAttemptTimeoutMs(50))
        assertEquals(20_000L, MimoCloudTtsProvider.computeAttemptTimeoutMs(150))
        assertEquals(24_000L, MimoCloudTtsProvider.computeAttemptTimeoutMs(200))
        assertEquals(40_000L, MimoCloudTtsProvider.computeAttemptTimeoutMs(400))
        assertEquals(60_000L, MimoCloudTtsProvider.computeAttemptTimeoutMs(650))
        assertEquals(60_000L, MimoCloudTtsProvider.computeAttemptTimeoutMs(5_000))
    }

    @Test
    fun `non-streaming mp3 sends dual auth headers normalizes legacy wav leaves sampleRate null and rejects unsupported formats`() =
        runBlocking {
            val fakeMp3Bytes = byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 0x64, 0xC0.toByte(), 0x11, 0x22, 0x33, 0x44)
            val encodedMp3 = Base64.getEncoder().encodeToString(fakeMp3Bytes)
            val capturedPath = AtomicReference<String>()
            val capturedAuth = AtomicReference<String?>()
            val capturedLegacyKey = AtomicReference<String?>()
            val capturedBody = AtomicReference<String>()
            val serverHits = AtomicInteger(0)

            withLoopbackServer(
                handler = { exchange ->
                    serverHits.incrementAndGet()
                    capturedPath.set(exchange.requestURI.path)
                    capturedAuth.set(exchange.requestHeaders.getFirst("Authorization"))
                    capturedLegacyKey.set(exchange.requestHeaders.getFirst("api-key"))
                    capturedBody.set(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                    val resp = """{"choices":[{"message":{"audio":{"data":"$encodedMp3","format":"mp3"}}}]}"""
                    sendResponse(exchange, 200, "application/json", resp)
                },
            ) { baseUrl, client ->
                val provider = MimoCloudTtsProvider(httpClientProvider = { client })
                val engine = CloudTtsEngine(
                    id = "mimo-1",
                    name = "MiMo",
                    provider = CloudTtsProviderType.Mimo,
                    baseUrl = "$baseUrl/v1/",
                    apiKey = "tp-fake-tokenplan-0001",
                    model = "mimo-v2.5-tts",
                )

                val audio = provider.synthesizeSuspend(
                    engine = engine,
                    request = CloudTtsSynthesisRequest(
                        text = "你好世界",
                        voiceId = "冰糖",
                        style = "开心",
                        instructions = "轻快自然",
                        format = "wav", // Legacy persisted format must normalize to mp3
                    ),
                )

                assertEquals("/v1/chat/completions", capturedPath.get())
                assertEquals("Bearer tp-fake-tokenplan-0001", capturedAuth.get())
                assertEquals("tp-fake-tokenplan-0001", capturedLegacyKey.get())

                val reqJson = JsonParser.parseString(capturedBody.get()).asJsonObject
                assertEquals("mimo-v2.5-tts", reqJson.get("model").asString)
                assertFalse(reqJson.get("stream").asBoolean)
                assertEquals("mp3", reqJson.getAsJsonObject("audio").get("format").asString)
                assertEquals("冰糖", reqJson.getAsJsonObject("audio").get("voice").asString)
                val messages = reqJson.getAsJsonArray("messages")
                assertEquals(2, messages.size())
                assertEquals("user", messages.get(0).asJsonObject.get("role").asString)
                assertEquals("轻快自然", messages.get(0).asJsonObject.get("content").asString)
                assertEquals("assistant", messages.get(1).asJsonObject.get("role").asString)
                assertEquals("(开心)你好世界", messages.get(1).asJsonObject.get("content").asString)

                assertEquals("mp3", audio.format)
                assertNull("MP3 result must not hardcode a PCM sampleRate", audio.sampleRate)
                assertArrayEquals(fakeMp3Bytes, audio.bytes)

                // Blank format also normalizes to mp3
                val blankFormatAudio = provider.synthesizeSuspend(
                    engine = engine,
                    request = CloudTtsSynthesisRequest(text = "空白格式测试", voiceId = "mimo_default", format = "  "),
                )
                assertEquals("mp3", blankFormatAudio.format)
                assertNull(blankFormatAudio.sampleRate)
                assertEquals(2, serverHits.get())

                // Explicitly unsupported format throws IllegalArgumentException before any HTTP call
                try {
                    provider.synthesizeSuspend(
                        engine = engine,
                        request = CloudTtsSynthesisRequest(text = "不支持格式", voiceId = "mimo_default", format = "ogg"),
                    )
                    fail("Expected IllegalArgumentException for unsupported format")
                } catch (e: IllegalArgumentException) {
                    assertTrue(e.message.orEmpty().contains("ogg"))
                }
                assertEquals(2, serverHits.get())
            }
        }

    @Test
    fun `lenient base64 decoder supports missing padding whitespace and URL-safe variants`() {
        // Choose bytes that produce '+' and '/' in standard Base64 ('-' and '_' in URL-safe) and require padding
        val payloadOnePad = byteArrayOf(0xFB.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0x3F, 0xFF.toByte())
        val payloadTwoPad = byteArrayOf(0xFB.toByte(), 0xEF.toByte(), 0xBE.toByte(), 0xFE.toByte())

        val unpaddedStd1 = Base64.getEncoder().withoutPadding().encodeToString(payloadOnePad)
        val unpaddedStd2 = Base64.getEncoder().withoutPadding().encodeToString(payloadTwoPad)
        val unpaddedUrlSafe = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadOnePad)
        assertTrue("Expected URL-safe alphabet chars (- or _) in $unpaddedUrlSafe", '-' in unpaddedUrlSafe || '_' in unpaddedUrlSafe)
        assertFalse(unpaddedStd1.endsWith("="))
        assertFalse(unpaddedStd2.endsWith("="))
        assertFalse(unpaddedUrlSafe.endsWith("="))

        val whitespaceWrapped = unpaddedStd1.chunked(3).joinToString("\r\n ")

        assertArrayEquals(payloadOnePad, MimoCloudTtsProvider.decodeBase64(unpaddedStd1))
        assertArrayEquals(payloadTwoPad, MimoCloudTtsProvider.decodeBase64(unpaddedStd2))
        assertArrayEquals(payloadOnePad, MimoCloudTtsProvider.decodeBase64(unpaddedUrlSafe))
        assertArrayEquals(payloadOnePad, MimoCloudTtsProvider.decodeBase64(whitespaceWrapped))

        val parsedFromUrlSafeJson = MimoCloudTtsProvider.parseNonStreamingJson(
            """{"choices":[{"message":{"audio":{"data":"$unpaddedUrlSafe","format":"mp3"}}}]}"""
        )
        assertEquals("mp3", parsedFromUrlSafeJson.format)
        assertNull(parsedFromUrlSafeJson.sampleRate)
        assertArrayEquals(payloadOnePad, parsedFromUrlSafeJson.bytes)
    }

    @Test
    fun `retries once on HTTP 503 ConnectException and HTTP 429 honoring clamped Retry-After`() = runBlocking {
        val expectedMp3 = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x01, 0x02)
        val encodedMp3 = Base64.getEncoder().encodeToString(expectedMp3)

        // Direct Retry-After parser checks (delta-seconds, clamping, HTTP-date, past/invalid)
        val fixedNow = 1_700_000_000_000L
        val futureDate = DateTimeFormatter.RFC_1123_DATE_TIME
            .withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochMilli(fixedNow + 3_000L))
        val pastDate = DateTimeFormatter.RFC_1123_DATE_TIME
            .withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochMilli(fixedNow - 5_000L))
        assertEquals(2_000L, MimoCloudTtsProvider.parseRetryAfterDelayMs("2", 5_000L, fixedNow))
        assertEquals(500L, MimoCloudTtsProvider.parseRetryAfterDelayMs("0.5", 5_000L, fixedNow))
        assertEquals(5_000L, MimoCloudTtsProvider.parseRetryAfterDelayMs("120", 5_000L, fixedNow))
        assertEquals(3_000L, MimoCloudTtsProvider.parseRetryAfterDelayMs(futureDate, 5_000L, fixedNow))
        assertEquals(0L, MimoCloudTtsProvider.parseRetryAfterDelayMs(pastDate, 5_000L, fixedNow))
        assertNull(MimoCloudTtsProvider.parseRetryAfterDelayMs("not-a-number", 5_000L, fixedNow))
        assertNull(MimoCloudTtsProvider.parseRetryAfterDelayMs(null, 5_000L, fixedNow))

        // 1) HTTP 429 with Retry-After clamped to 150ms retries once and succeeds
        val attempts429 = AtomicInteger(0)
        withLoopbackServer(
            handler = { exchange ->
                val attempt = attempts429.incrementAndGet()
                exchange.requestBody.use { it.readBytes() }
                if (attempt == 1) {
                    exchange.responseHeaders.set("Retry-After", "30")
                    sendResponse(exchange, 429, "application/json", """{"error":"rate limited"}""")
                } else {
                    sendResponse(
                        exchange,
                        200,
                        "application/json",
                        """{"choices":[{"message":{"audio":{"data":"$encodedMp3","format":"mp3"}}}]}""",
                    )
                }
            },
        ) { baseUrl, client ->
            val provider = MimoCloudTtsProvider(
                httpClientProvider = { client },
                attemptTimeoutMs = 2_000L,
                maxRetries = 1,
                retryDelayMs = 10L,
                maxRetryAfterDelayMs = 150L,
            )
            val startNanos = System.nanoTime()
            val audio = provider.synthesizeSuspend(
                engine = CloudTtsEngine(
                    id = "mimo-429",
                    name = "MiMo",
                    provider = CloudTtsProviderType.Mimo,
                    baseUrl = baseUrl,
                    apiKey = "tp-fake-429-0001",
                    model = "mimo-v2.5-tts",
                ),
                request = CloudTtsSynthesisRequest(text = "限流重试测试", voiceId = "mimo_default"),
            )
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            assertEquals(2, attempts429.get())
            assertTrue("Expected Retry-After delay >= 120ms, was ${elapsedMs}ms", elapsedMs >= 120L)
            assertTrue("Expected Retry-After to clamp well below 30s, was ${elapsedMs}ms", elapsedMs < 5_000L)
            assertArrayEquals(expectedMp3, audio.bytes)
        }

        // 2) HTTP 503 retries once and succeeds
        val attempts503 = AtomicInteger(0)
        withLoopbackServer(
            handler = { exchange ->
                val attempt = attempts503.incrementAndGet()
                exchange.requestBody.use { it.readBytes() }
                if (attempt == 1) {
                    sendResponse(exchange, 503, "application/json", """{"error":"service unavailable"}""")
                } else {
                    sendResponse(
                        exchange,
                        200,
                        "application/json",
                        """{"choices":[{"message":{"audio":{"data":"$encodedMp3","format":"mp3"}}}]}""",
                    )
                }
            },
        ) { baseUrl, client ->
            val provider = MimoCloudTtsProvider(
                httpClientProvider = { client },
                attemptTimeoutMs = 2_000L,
                maxRetries = 1,
                retryDelayMs = 10L,
            )
            val audio = provider.synthesizeSuspend(
                engine = CloudTtsEngine(
                    id = "mimo-503",
                    name = "MiMo",
                    provider = CloudTtsProviderType.Mimo,
                    baseUrl = baseUrl,
                    apiKey = "tp-fake-503-0001",
                    model = "mimo-v2.5-tts",
                ),
                request = CloudTtsSynthesisRequest(text = "5xx 重试测试", voiceId = "mimo_default"),
            )
            assertEquals(2, attempts503.get())
            assertArrayEquals(expectedMp3, audio.bytes)
        }

        // 3) ConnectException retries once and succeeds
        val connectAttempts = AtomicInteger(0)
        withLoopbackServer(
            handler = { exchange ->
                exchange.requestBody.use { it.readBytes() }
                sendResponse(
                    exchange,
                    200,
                    "application/json",
                    """{"choices":[{"message":{"audio":{"data":"$encodedMp3","format":"mp3"}}}]}""",
                )
            },
        ) { baseUrl, baseClient ->
            val connectFlakyClient = baseClient.newBuilder()
                .addInterceptor { chain ->
                    if (connectAttempts.incrementAndGet() == 1) {
                        throw ConnectException("Connection refused")
                    }
                    chain.proceed(chain.request())
                }
                .build()
            val provider = MimoCloudTtsProvider(
                httpClientProvider = { connectFlakyClient },
                attemptTimeoutMs = 2_000L,
                maxRetries = 1,
                retryDelayMs = 10L,
            )
            val audio = provider.synthesizeSuspend(
                engine = CloudTtsEngine(
                    id = "mimo-connect",
                    name = "MiMo",
                    provider = CloudTtsProviderType.Mimo,
                    baseUrl = baseUrl,
                    apiKey = "tp-fake-connect-0001",
                    model = "mimo-v2.5-tts",
                ),
                request = CloudTtsSynthesisRequest(text = "连接失败重试测试", voiceId = "mimo_default"),
            )
            assertEquals(2, connectAttempts.get())
            assertArrayEquals(expectedMp3, audio.bytes)
        }
    }

    @Test
    fun `does not retry timeouts TLS DNS or HTTP 400 401 403 and emits deterministic timeout message`() = runBlocking {
        // 1) Timeout must NOT retry (prevents duplicate billing) and must emit deterministic withTimeout message
        val timeoutAttempts = AtomicInteger(0)
        val releaseHanging = CountDownLatch(1)
        try {
            withLoopbackServer(
                handler = { exchange ->
                    timeoutAttempts.incrementAndGet()
                    exchange.requestBody.use { it.readBytes() }
                    releaseHanging.await(5, TimeUnit.SECONDS)
                    runCatching { exchange.close() }
                },
            ) { baseUrl, client ->
                val provider = MimoCloudTtsProvider(
                    httpClientProvider = { client },
                    attemptTimeoutMs = 250L,
                    maxRetries = 1,
                    retryDelayMs = 10L,
                )
                try {
                    provider.synthesizeSuspend(
                        engine = CloudTtsEngine(
                            id = "mimo-timeout",
                            name = "MiMo",
                            provider = CloudTtsProviderType.Mimo,
                            baseUrl = baseUrl,
                            apiKey = "tp-fake-timeout-0001",
                            model = "mimo-v2.5-tts",
                        ),
                        request = CloudTtsSynthesisRequest(text = "超时不重发测试", voiceId = "mimo_default"),
                    )
                    fail("Expected timeout IOException")
                } catch (e: IOException) {
                    assertEquals("Timed-out request must not be retried", 1, timeoutAttempts.get())
                    assertEquals("MiMo TTS 请求超时（1s 无完整响应）", e.message)
                }
            }
        } finally {
            releaseHanging.countDown()
        }

        // 2) SSLException, UnknownHostException, and SocketTimeoutException must NOT retry
        val nonRetryableFailures: List<Pair<String, () -> IOException>> = listOf(
            "SSLException" to { SSLHandshakeException("PKIX path building failed") },
            "UnknownHostException" to { UnknownHostException("missing.invalid") },
            "SocketTimeoutException" to { SocketTimeoutException("read timed out") },
        )
        for ((label, factory) in nonRetryableFailures) {
            val attempts = AtomicInteger(0)
            val failingClient = OkHttpClient.Builder()
                .addInterceptor { _ ->
                    attempts.incrementAndGet()
                    throw factory()
                }
                .build()
            try {
                val provider = MimoCloudTtsProvider(
                    httpClientProvider = { failingClient },
                    attemptTimeoutMs = 2_000L,
                    maxRetries = 1,
                    retryDelayMs = 10L,
                )
                try {
                    provider.synthesizeSuspend(
                        engine = CloudTtsEngine(
                            id = "mimo-$label",
                            name = "MiMo",
                            provider = CloudTtsProviderType.Mimo,
                            baseUrl = "https://proxy.example.com/v1",
                            apiKey = "tp-fake-net-0001",
                            model = "mimo-v2.5-tts",
                        ),
                        request = CloudTtsSynthesisRequest(text = "网络异常分类", voiceId = "mimo_default"),
                    )
                    fail("Expected IOException for $label")
                } catch (_: IOException) {
                    assertEquals("$label must not be retried", 1, attempts.get())
                }
            } finally {
                failingClient.dispatcher.executorService.shutdownNow()
                failingClient.connectionPool.evictAll()
            }
        }

        // 3) HTTP 400 / 401 / 403 must NOT retry and must redact leaked keys
        val leakedTp = "tp-fake-secret-9999"
        val leakedSk = "sk-fake-secret-8888"
        for (statusCode in listOf(400, 401, 403)) {
            val attempts = AtomicInteger(0)
            withLoopbackServer(
                handler = { exchange ->
                    attempts.incrementAndGet()
                    exchange.requestBody.use { it.readBytes() }
                    val body = """{"error":"Rejected Authorization: Bearer $leakedTp api-key=$leakedSk"}"""
                    sendResponse(exchange, statusCode, "application/json", body)
                },
            ) { baseUrl, client ->
                val provider = MimoCloudTtsProvider(
                    httpClientProvider = { client },
                    attemptTimeoutMs = 2_000L,
                    maxRetries = 1,
                    retryDelayMs = 10L,
                )
                try {
                    provider.synthesizeSuspend(
                        engine = CloudTtsEngine(
                            id = "mimo-http-$statusCode",
                            name = "MiMo",
                            provider = CloudTtsProviderType.Mimo,
                            baseUrl = baseUrl,
                            apiKey = leakedTp,
                            model = "mimo-v2.5-tts",
                        ),
                        request = CloudTtsSynthesisRequest(text = "客户端错误测试", voiceId = "mimo_default"),
                    )
                    fail("Expected HTTP $statusCode failure")
                } catch (e: IOException) {
                    assertEquals("HTTP $statusCode must not be retried", 1, attempts.get())
                    val message = e.message.orEmpty()
                    assertTrue(message.contains("HTTP $statusCode"))
                    assertTrue(message.contains("***"))
                    assertFalse("Error message leaked tp- key: $message", message.contains(leakedTp))
                    assertFalse("Error message leaked sk- key: $message", message.contains(leakedSk))
                }
            }
        }
    }

    @Test
    fun `默认不内层重试并向调用方标记最终是否可重试`() = runBlocking {
        for (status in listOf(400, 503)) {
            val attempts = AtomicInteger(0)
            withLoopbackServer(
                handler = { exchange ->
                    attempts.incrementAndGet()
                    exchange.requestBody.use { it.readBytes() }
                    sendResponse(exchange, status, "application/json", """{"error":"failed"}""")
                },
            ) { baseUrl, client ->
                val provider = MimoCloudTtsProvider(httpClientProvider = { client })
                val error = try {
                    provider.synthesizeSuspend(
                        engine = CloudTtsEngine(
                            id = "mimo-default-$status",
                            name = "MiMo",
                            provider = CloudTtsProviderType.Mimo,
                            baseUrl = baseUrl,
                            apiKey = "tp-fake-default-0001",
                            model = "mimo-v2.5-tts",
                        ),
                        request = CloudTtsSynthesisRequest(text = "默认重试次数", voiceId = "mimo_default"),
                    )
                    fail("Expected HTTP $status failure")
                } catch (e: IOException) {
                    e
                }
                assertEquals("HTTP $status 默认只请求一次", 1, attempts.get())
                val httpError = error as TtsHttpStatusException
                assertEquals(status, httpError.code)
                assertEquals(status == 503, httpError.retryable)
            }
        }
    }

    @Test
    fun `coroutine cancellation aborts in-flight HTTP call immediately without retrying`() = runBlocking {
        val attempts = AtomicInteger(0)
        val requestArrived = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        val observedCancellation = AtomicBoolean(false)

        try {
            withLoopbackServer(
                handler = { exchange ->
                    attempts.incrementAndGet()
                    exchange.requestBody.use { it.readBytes() }
                    requestArrived.countDown()
                    releaseServer.await(5, TimeUnit.SECONDS)
                    runCatching { exchange.close() }
                },
            ) { baseUrl, client ->
                val provider = MimoCloudTtsProvider(
                    httpClientProvider = { client },
                    attemptTimeoutMs = 20_000L,
                    maxRetries = 1,
                    retryDelayMs = 20L,
                )
                val job = launch(Dispatchers.IO) {
                    try {
                        provider.synthesizeSuspend(
                            engine = CloudTtsEngine(
                                id = "mimo-cancel",
                                name = "MiMo",
                                provider = CloudTtsProviderType.Mimo,
                                baseUrl = baseUrl,
                                apiKey = "tp-fake-cancel-0001",
                                model = "mimo-v2.5-tts",
                            ),
                            request = CloudTtsSynthesisRequest(text = "取消测试", voiceId = "mimo_default"),
                        )
                    } catch (e: CancellationException) {
                        observedCancellation.set(true)
                        throw e
                    }
                }

                assertTrue("Server did not receive request in time", requestArrived.await(5, TimeUnit.SECONDS))
                job.cancel()
                withTimeout(3_000L) { job.join() }

                assertTrue("Expected CancellationException to propagate", observedCancellation.get())
                assertEquals("Cancelled call must not retry", 1, attempts.get())
            }
        } finally {
            releaseServer.countDown()
        }
    }

    @Test
    fun `sse fallback aligns odd-byte PCM16 chunks across carry boundary into valid WAV`() = runBlocking {
        val aligner = Pcm16ByteAligner()
        assertArrayEquals(byteArrayOf(1, 2), aligner.align(byteArrayOf(1, 2, 3)))
        assertTrue(aligner.hasCarry())
        assertArrayEquals(byteArrayOf(3, 4), aligner.align(byteArrayOf(4)))
        assertFalse(aligner.hasCarry())
        assertArrayEquals(ByteArray(0), aligner.align(byteArrayOf(5)))
        assertTrue(aligner.hasCarry())
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), aligner.align(byteArrayOf(6, 7, 8)))
        assertFalse(aligner.hasCarry())

        val chunk1 = Base64.getEncoder().encodeToString(byteArrayOf(0x01, 0x02, 0x03))
        val chunk2 = Base64.getEncoder().encodeToString(byteArrayOf(0x04, 0x05, 0x06))
        val sseBody = buildString {
            append("data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"audio\":null}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"audio\":{\"data\":\"$chunk1\"}}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"audio\":{\"data\":\"$chunk2\"}}}]}\n\n")
            append("data: [DONE]\n\n")
        }

        withLoopbackServer(
            handler = { exchange ->
                exchange.requestBody.use { it.readBytes() }
                sendResponse(exchange, 200, "text/event-stream", sseBody)
            },
        ) { baseUrl, client ->
            val provider = MimoCloudTtsProvider(httpClientProvider = { client })
            val audio = provider.synthesizeSuspend(
                engine = CloudTtsEngine(
                    id = "mimo-sse",
                    name = "MiMo",
                    provider = CloudTtsProviderType.Mimo,
                    baseUrl = baseUrl,
                    apiKey = "tp-fake-sse-0001",
                    model = "mimo-v2.5-tts",
                ),
                request = CloudTtsSynthesisRequest(text = "流式兜底", voiceId = "mimo_default"),
            )

            assertEquals("wav", audio.format)
            assertEquals(24_000, audio.sampleRate)
            assertEquals(44 + 6, audio.bytes.size)
            assertEquals("RIFF", String(audio.bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(audio.bytes, 8, 4, Charsets.US_ASCII))
            assertArrayEquals(
                byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06),
                audio.bytes.copyOfRange(44, audio.bytes.size),
            )
        }

        // MP3 chunks over SSE must not hardcode PCM sampleRate
        val mp3Bytes = byteArrayOf(0x49, 0x44, 0x33, 0x03)
        val mp3B64 = Base64.getEncoder().encodeToString(mp3Bytes)
        val mp3SseLines = listOf(
            """data: {"choices":[{"delta":{"audio":{"data":"$mp3B64","format":"mp3"}}}]}""",
            "data: [DONE]",
        ).iterator()
        val mp3Audio = MimoCloudTtsProvider.parseSseAudio(
            nextLine = { if (mp3SseLines.hasNext()) mp3SseLines.next() else null },
        )
        assertEquals("mp3", mp3Audio.format)
        assertNull("SSE MP3 fallback must not hardcode 24000 sampleRate", mp3Audio.sampleRate)
        assertArrayEquals(mp3Bytes, mp3Audio.bytes)
    }

    @Test
    fun `error sanitizer redacts secrets and reflection-scanned regexes pass Android ICU4C hazard checks`() {
        val raw = "Failed Authorization: Bearer tp-fake-bearer-1234, api-key: sk-fake-hdr-5678, " +
            "\"api_key\":\"rawSecretToken\", ttp-fake-token-9012\n\t   tail"
        val sanitized = CloudTtsErrorSanitizer.sanitize(raw, maxLen = 240)
        assertFalse(sanitized.contains("tp-fake-bearer-1234"))
        assertFalse(sanitized.contains("sk-fake-hdr-5678"))
        assertFalse(sanitized.contains("rawSecretToken"))
        assertFalse(sanitized.contains("ttp-fake-token-9012"))
        assertTrue(sanitized.contains("Bearer ***"))
        assertFalse(sanitized.contains('\n'))

        assertEquals(12, CloudTtsErrorSanitizer.sanitize("a".repeat(50), maxLen = 12).length)

        val patterns = collectRegexFields(
            CloudTtsErrorSanitizer::class.java to CloudTtsErrorSanitizer,
            MimoCloudTtsProvider::class.java to null,
            MimoCloudTtsProvider.Companion::class.java to MimoCloudTtsProvider.Companion,
        )
        assertTrue(
            "Reflection must discover sanitizer & MiMo regexes, found: ${patterns.keys}",
            patterns.keys.containsAll(
                listOf(
                    "CloudTtsErrorSanitizer.SENSITIVE_BEARER",
                    "CloudTtsErrorSanitizer.SENSITIVE_HEADER_KEY",
                    "CloudTtsErrorSanitizer.SENSITIVE_PREFIX_KEY",
                    "CloudTtsErrorSanitizer.WHITESPACE",
                    "MimoCloudTtsProvider.WHITESPACE_CHARS",
                )
            ),
        )

        val violations = mutableListOf<String>()
        for ((name, pattern) in patterns) {
            Regex(pattern)
            violations += findAndroidIcuRegexHazards(name, pattern)
        }
        assertTrue(
            "Found Android ICU4C regex hazards:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )

        // Confirm static guard catches known Android ICU4C character-class hazards
        assertTrue(findAndroidIcuRegexHazards("badStart", "[:=]").isNotEmpty())
        assertTrue(findAndroidIcuRegexHazards("badEnd", "[A-Za-z0-9:]").isNotEmpty())
        assertTrue(findAndroidIcuRegexHazards("badDiff", "[a-z--b]").isNotEmpty())
        assertTrue(findAndroidIcuRegexHazards("badIntersect", "[a-z&&[b-c]]").isNotEmpty())
    }

    @Test
    fun `CloudTtsAudioSynthesizer preserves cancellation and IllegalArgumentException while sanitizing errors`() =
        runBlocking {
            val leakedKey = "tp-fake-synth-7777"
            val started = CompletableDeferred<Unit>()
            val cancelled = AtomicBoolean(false)

            val hangingProvider = object : CloudTtsProvider {
                override val type = CloudTtsProviderType.Mimo
                override fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor> = emptyList()
                override fun synthesize(engine: CloudTtsEngine, request: CloudTtsSynthesisRequest): CloudTtsAudio =
                    error("synthesize() blocking path should not be invoked when synthesizeSuspend is overridden")

                override suspend fun synthesizeSuspend(
                    engine: CloudTtsEngine,
                    request: CloudTtsSynthesisRequest,
                ): CloudTtsAudio {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } catch (e: CancellationException) {
                        cancelled.set(true)
                        throw e
                    }
                }
            }

            val engine = CloudTtsEngine(
                id = "mimo-1",
                name = "MiMo",
                provider = CloudTtsProviderType.Mimo,
                apiKey = leakedKey,
                model = "mimo-v2.5-tts",
            )
            val fakeGateway = object : CloudTtsEngineGateway {
                override fun observeAll(): Flow<List<CloudTtsEngine>> = MutableStateFlow(listOf(engine))
                override suspend fun getAll(): List<CloudTtsEngine> = listOf(engine)
                override suspend fun get(id: String): CloudTtsEngine? = engine.takeIf { it.id == id }
                override suspend fun upsert(engine: CloudTtsEngine) = Unit
                override suspend fun delete(engine: CloudTtsEngine) = Unit
            }

            val cancelSynthesizer = CloudTtsAudioSynthesizer(
                engineGateway = fakeGateway,
                registry = CloudTtsProviderRegistry(listOf(hangingProvider)),
            )
            val job = launch(Dispatchers.IO) {
                cancelSynthesizer.synthesize(
                    engine = engine,
                    request = CloudTtsSynthesisRequest(text = "取消透传", voiceId = "mimo_default"),
                    output = File(tempFolder.root, "cancelled.mp3"),
                )
            }
            withTimeout(5_000L) { started.await() }
            job.cancel()
            withTimeout(3_000L) { job.join() }
            assertTrue("Expected synthesizeSuspend to receive coroutine cancellation", cancelled.get())

            // IllegalArgumentException from require(...) must stay IllegalArgumentException (NOT wrapped as IOException)
            val mimoSynthesizer = CloudTtsAudioSynthesizer(
                engineGateway = fakeGateway,
                registry = CloudTtsProviderRegistry(listOf(MimoCloudTtsProvider())),
            )
            try {
                mimoSynthesizer.synthesize(
                    engine = engine.copy(apiKey = "  "),
                    request = CloudTtsSynthesisRequest(text = "缺少 Key", voiceId = "mimo_default"),
                    output = File(tempFolder.root, "missing_key.mp3"),
                )
                fail("Expected IllegalArgumentException for blank API key")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("API Key"))
            }

            // Even if IllegalArgumentException carries a leaked secret, it remains IllegalArgumentException and redacts it
            val badArgProvider = object : CloudTtsProvider {
                override val type = CloudTtsProviderType.Mimo
                override fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor> = emptyList()
                override fun synthesize(engine: CloudTtsEngine, request: CloudTtsSynthesisRequest): CloudTtsAudio =
                    throw IllegalArgumentException("bad config Authorization: Bearer $leakedKey")
            }
            val badArgSynthesizer = CloudTtsAudioSynthesizer(
                engineGateway = fakeGateway,
                registry = CloudTtsProviderRegistry(listOf(badArgProvider)),
            )
            try {
                badArgSynthesizer.synthesize(
                    engine = engine,
                    request = CloudTtsSynthesisRequest(text = "参数脱敏", voiceId = "mimo_default"),
                    output = File(tempFolder.root, "bad_arg.mp3"),
                )
                fail("Expected sanitized IllegalArgumentException")
            } catch (e: IllegalArgumentException) {
                val msg = e.message.orEmpty()
                assertTrue(msg.contains("Bearer ***"))
                assertFalse("IllegalArgumentException leaked key: $msg", msg.contains(leakedKey))
            }

            // Runtime/network/server failures are wrapped in sanitized IOException
            val failingProvider = object : CloudTtsProvider {
                override val type = CloudTtsProviderType.Mimo
                override fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor> = emptyList()
                override fun synthesize(engine: CloudTtsEngine, request: CloudTtsSynthesisRequest): CloudTtsAudio =
                    error("boom Authorization: Bearer $leakedKey")
            }
            val errorSynthesizer = CloudTtsAudioSynthesizer(
                engineGateway = fakeGateway,
                registry = CloudTtsProviderRegistry(listOf(failingProvider)),
            )
            try {
                errorSynthesizer.synthesize(
                    engine = engine,
                    request = CloudTtsSynthesisRequest(text = "脱敏透传", voiceId = "mimo_default"),
                    output = File(tempFolder.root, "error.mp3"),
                )
                fail("Expected sanitized IOException")
            } catch (e: IOException) {
                val msg = e.message.orEmpty()
                assertTrue(msg.contains("Bearer ***"))
                assertFalse("Error message leaked key: $msg", msg.contains(leakedKey))
            }
        }

    private suspend fun withLoopbackServer(
        handler: (HttpExchange) -> Unit,
        block: suspend (baseUrl: String, client: OkHttpClient) -> Unit,
    ) {
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> handler(exchange) }
            this.executor = executor
            start()
        }
        val client = OkHttpClient.Builder().build()
        try {
            block("http://127.0.0.1:${server.address.port}", client)
        } finally {
            server.stop(0)
            executor.shutdownNow()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
        }
    }

    private fun sendResponse(
        exchange: HttpExchange,
        code: Int,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", contentType)
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun collectRegexFields(vararg targets: Pair<Class<*>, Any?>): Map<String, String> =
        buildMap {
            for ((clazz, instance) in targets) {
                for (field in clazz.declaredFields) {
                    if (field.type == Regex::class.java) {
                        field.isAccessible = true
                        val receiver = if (Modifier.isStatic(field.modifiers)) null else instance
                        val regex = field.get(receiver) as? Regex ?: continue
                        put("${clazz.simpleName}.${field.name}", regex.pattern)
                    }
                }
            }
        }

    /**
     * Static guard for Android ICU4C (`com.android.icu.util.regex.PatternNative`) regex hazards:
     * rejects `[:`, `:]`, `--`, `&&`, unescaped `[` inside `[...]`, and unescaped `]` outside `[...]`.
     */
    private fun findAndroidIcuRegexHazards(name: String, pattern: String): List<String> {
        val issues = mutableListOf<String>()
        var inCharClass = false
        var escaped = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (ch == '\\') {
                escaped = true
                i++
                continue
            }
            if (!inCharClass) {
                if (ch == '[') {
                    inCharClass = true
                    if (i + 1 < pattern.length && pattern[i + 1] == ':') {
                        issues += "$name: character class starts with '[:' at index $i -> $pattern"
                    }
                } else if (ch == ']') {
                    issues += "$name: unescaped ']' outside character class at index $i -> $pattern"
                }
            } else {
                when {
                    ch == ']' -> inCharClass = false
                    ch == '[' -> issues += "$name: unescaped '[' inside character class at index $i -> $pattern"
                    ch == ':' && i + 1 < pattern.length && pattern[i + 1] == ']' -> {
                        issues += "$name: character class ends with ':]' at index $i -> $pattern"
                    }
                    ch == '-' && i + 1 < pattern.length && pattern[i + 1] == '-' -> {
                        issues += "$name: '--' inside character class at index $i -> $pattern"
                    }
                    ch == '&' && i + 1 < pattern.length && pattern[i + 1] == '&' -> {
                        issues += "$name: '&&' inside character class at index $i -> $pattern"
                    }
                }
            }
            i++
        }
        if (inCharClass) {
            issues += "$name: unclosed character class -> $pattern"
        }
        return issues
    }
}
