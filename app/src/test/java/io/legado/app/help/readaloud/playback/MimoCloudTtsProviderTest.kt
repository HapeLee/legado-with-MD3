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
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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
    }

    @Test
    fun `endpoint resolution routes tp ttp sk keys and rejects mismatched official hosts or unsafe urls`() {
        val fakeTpKey = "tp-fake-tokenplan-0001"
        val fakeTtpKey = "ttp-fake-tokenplan-0002"
        val fakeSkKey = "sk-fake-payg-0003"

        assertEquals(
            MimoCloudTtsProvider.TOKEN_PLAN_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint(fakeTpKey).baseUrl,
        )
        assertNull(MimoCloudTtsProvider.resolveEndpoint(fakeTpKey).mismatchError)

        assertEquals(
            MimoCloudTtsProvider.TOKEN_PLAN_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint(fakeTtpKey).baseUrl,
        )
        assertNull(MimoCloudTtsProvider.resolveEndpoint(fakeTtpKey).mismatchError)

        assertEquals(
            MimoCloudTtsProvider.PAYG_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint(fakeSkKey).baseUrl,
        )
        assertNull(MimoCloudTtsProvider.resolveEndpoint(fakeSkKey).mismatchError)

        assertEquals(
            MimoCloudTtsProvider.PAYG_BASE_URL,
            MimoCloudTtsProvider.resolveEndpoint("custom-key-0004").baseUrl,
        )

        val tpOnPayg = MimoCloudTtsProvider.resolveEndpoint(fakeTpKey, "https://api.xiaomimimo.com/v1/")
        assertNotNull(tpOnPayg.mismatchError)
        assertFalse(tpOnPayg.mismatchError!!.contains(fakeTpKey))

        val ttpOnPayg = MimoCloudTtsProvider.resolveEndpoint(fakeTtpKey, "https://api.xiaomimimo.com/v1")
        assertNotNull(ttpOnPayg.mismatchError)
        assertFalse(ttpOnPayg.mismatchError!!.contains(fakeTtpKey))

        val skOnTokenPlan = MimoCloudTtsProvider.resolveEndpoint(fakeSkKey, "https://token-plan-cn.xiaomimimo.com/v1")
        assertNotNull(skOnTokenPlan.mismatchError)
        assertFalse(skOnTokenPlan.mismatchError!!.contains(fakeSkKey))

        val normalizedFullPath = MimoCloudTtsProvider.resolveEndpoint(
            fakeTpKey,
            "https://token-plan-cn.xiaomimimo.com/v1/chat/completions/",
        )
        assertNull(normalizedFullPath.mismatchError)
        assertEquals(MimoCloudTtsProvider.TOKEN_PLAN_BASE_URL, normalizedFullPath.baseUrl)
        assertEquals("${MimoCloudTtsProvider.TOKEN_PLAN_BASE_URL}/chat/completions", normalizedFullPath.chatCompletionsUrl)

        val customProxy = MimoCloudTtsProvider.resolveEndpoint(fakeTpKey, "https://proxy.example.com/v1/")
        assertNull(customProxy.mismatchError)
        assertEquals("https://proxy.example.com/v1", customProxy.baseUrl)

        val unsafeHttp = MimoCloudTtsProvider.resolveEndpoint(fakeSkKey, "http://insecure.example.com/v1")
        assertNotNull(unsafeHttp.mismatchError)

        val loopback = MimoCloudTtsProvider.resolveEndpoint(fakeTpKey, "http://127.0.0.1:8080/v1/")
        assertNull(loopback.mismatchError)
        assertEquals("http://127.0.0.1:8080/v1", loopback.baseUrl)
    }

    @Test
    fun `non-streaming mp3 request uses Bearer auth stream false and decodes mp3 bytes`() = runBlocking {
        val fakeMp3Bytes = byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 0x64, 0xC0.toByte(), 0x11, 0x22, 0x33, 0x44)
        val encodedMp3 = Base64.getEncoder().encodeToString(fakeMp3Bytes)
        val capturedPath = AtomicReference<String>()
        val capturedAuth = AtomicReference<String?>()
        val capturedLegacyKey = AtomicReference<String?>()
        val capturedBody = AtomicReference<String>()

        withLoopbackServer(
            handler = { exchange ->
                capturedPath.set(exchange.requestURI.path)
                capturedAuth.set(exchange.requestHeaders.getFirst("Authorization"))
                capturedLegacyKey.set(exchange.requestHeaders.getFirst("api-key"))
                capturedBody.set(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                val resp = """{"choices":[{"message":{"audio":{"data":"$encodedMp3","format":"mp3"}}}]}"""
                sendResponse(exchange, 200, "application/json", resp)
            },
        ) { baseUrl, client ->
            val provider = MimoCloudTtsProvider(httpClientProvider = { client })
            val audio = provider.synthesizeSuspend(
                engine = CloudTtsEngine(
                    id = "mimo-1",
                    name = "MiMo",
                    provider = CloudTtsProviderType.Mimo,
                    baseUrl = "$baseUrl/v1/",
                    apiKey = "tp-fake-tokenplan-0001",
                    model = "mimo-v2.5-tts",
                ),
                request = CloudTtsSynthesisRequest(
                    text = "你好世界",
                    voiceId = "冰糖",
                    style = "开心",
                    instructions = "轻快自然",
                    format = "wav", // Legacy voice configs must still request MP3
                ),
            )

            assertEquals("/v1/chat/completions", capturedPath.get())
            assertEquals("Bearer tp-fake-tokenplan-0001", capturedAuth.get())
            assertNull(capturedLegacyKey.get())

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
            assertEquals(24_000, audio.sampleRate)
            assertArrayEquals(fakeMp3Bytes, audio.bytes)
        }
    }

    @Test
    fun `retries once after single-attempt timeout and succeeds on second attempt`() = runBlocking {
        val expectedMp3 = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x01, 0x02)
        val encodedMp3 = Base64.getEncoder().encodeToString(expectedMp3)
        val attempts = AtomicInteger(0)
        val releaseFirstAttempt = CountDownLatch(1)

        try {
            withLoopbackServer(
                handler = { exchange ->
                    val current = attempts.incrementAndGet()
                    exchange.requestBody.use { it.readBytes() }
                    if (current == 1) {
                        releaseFirstAttempt.await(5, TimeUnit.SECONDS)
                        runCatching { exchange.close() }
                    } else {
                        releaseFirstAttempt.countDown()
                        val resp = """{"choices":[{"message":{"audio":{"data":"$encodedMp3"}}}]}"""
                        sendResponse(exchange, 200, "application/json", resp)
                    }
                },
            ) { baseUrl, client ->
                val provider = MimoCloudTtsProvider(
                    httpClientProvider = { client },
                    attemptTimeoutMs = 300L,
                    maxRetries = 1,
                    retryDelayMs = 20L,
                )
                val audio = provider.synthesizeSuspend(
                    engine = CloudTtsEngine(
                        id = "mimo-retry",
                        name = "MiMo",
                        provider = CloudTtsProviderType.Mimo,
                        baseUrl = baseUrl,
                        apiKey = "tp-fake-retry-0001",
                        model = "mimo-v2.5-tts",
                    ),
                    request = CloudTtsSynthesisRequest(text = "超时重试测试", voiceId = "mimo_default"),
                )

                assertEquals(2, attempts.get())
                assertEquals("mp3", audio.format)
                assertArrayEquals(expectedMp3, audio.bytes)
            }
        } finally {
            releaseFirstAttempt.countDown()
        }
    }

    @Test
    fun `does not retry on HTTP 401 and sanitizes leaked keys in error message`() = runBlocking {
        val attempts = AtomicInteger(0)
        val leakedTp = "tp-fake-secret-9999"
        val leakedSk = "sk-fake-secret-8888"

        withLoopbackServer(
            handler = { exchange ->
                attempts.incrementAndGet()
                exchange.requestBody.use { it.readBytes() }
                val body = """{"error":"Unauthorized Authorization: Bearer $leakedTp api-key=$leakedSk"}"""
                sendResponse(exchange, 401, "application/json", body)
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
                        id = "mimo-auth",
                        name = "MiMo",
                        provider = CloudTtsProviderType.Mimo,
                        baseUrl = baseUrl,
                        apiKey = leakedTp,
                        model = "mimo-v2.5-tts",
                    ),
                    request = CloudTtsSynthesisRequest(text = "鉴权失败测试", voiceId = "mimo_default"),
                )
                fail("Expected HTTP 401 failure")
            } catch (e: IOException) {
                assertEquals(1, attempts.get())
                val message = e.message.orEmpty()
                assertTrue(message.contains("HTTP 401"))
                assertTrue(message.contains("***"))
                assertFalse("Error message leaked tp- key: $message", message.contains(leakedTp))
                assertFalse("Error message leaked sk- key: $message", message.contains(leakedSk))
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
                    attemptTimeoutMs = 9_000L,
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
    }

    @Test
    fun `error sanitizer redacts secrets and all regexes pass Android ICU4C hazard checks`() {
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

        val patterns = buildMap {
            putAll(CloudTtsErrorSanitizer.regexPatterns())
            putAll(MimoCloudTtsProvider.regexPatterns())
        }
        assertTrue("Expected non-empty regex registry", patterns.size >= 6)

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
    fun `CloudTtsAudioSynthesizer forwards cancellation via synthesizeSuspend and sanitizes errors`() = runBlocking {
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
