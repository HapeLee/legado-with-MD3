package io.legado.app.help.readaloud.playback

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.profile
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class FishAudioCloudTtsProviderTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var provider: FishAudioCloudTtsProvider
    private val recordedRequests = CopyOnWriteArrayList<RecordedRequest>()

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val query: String,
        val authorization: String?,
        val modelHeader: String?,
        val body: String,
    )

    @Before
    fun setUp() {
        provider = FishAudioCloudTtsProvider(OkHttpClient())
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `parses Fish Audio reference ids and share urls cleanly`() {
        val parsed = BreezeCloudTtsOptions.parseVoiceEntriesText(
            """
            https://fish.audio/m/ca3007f96ae7499ab87d27ea3599956a
            男主=https://fish.audio/m/9a9cf47702da476aa4629e2506d4a857?ref=share
            旁白:abcdef0123456789abcdef0123456789
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                BreezeCustomVoiceEntry("ca3007f96ae7499ab87d27ea3599956a", ""),
                BreezeCustomVoiceEntry("9a9cf47702da476aa4629e2506d4a857", "男主"),
                BreezeCustomVoiceEntry("abcdef0123456789abcdef0123456789", "旁白"),
            ),
            parsed,
        )
    }

    @Test
    fun `Fish profile defaults to paid model without retired option`() {
        assertEquals("s2.1-pro", CloudTtsProviderType.FishAudio.profile.defaultModel)
        assertFalse("s2.1-pro-free" in CloudTtsProviderType.FishAudio.profile.modelOptions)
    }
    @Test
    fun `blank model sends paid default and retired model fails before HTTP`() {
        server.createContext("/v1/tts") { exchange ->
            record(exchange)
            val bytes = "audio".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val baseEngine = CloudTtsEngine(
            id = "fish-default",
            name = "Fish Audio",
            provider = CloudTtsProviderType.FishAudio,
            baseUrl = "$baseUrl/v1",
            apiKey = "fish_test",
        )
        provider.synthesize(
            baseEngine,
            CloudTtsSynthesisRequest(text = "测试", voiceId = FishAudioCloudTtsProvider.DEFAULT_VOICE_ID),
        )
        assertEquals("s2.1-pro", recordedRequests.single().modelHeader)

        recordedRequests.clear()
        val error = runCatching {
            provider.synthesize(
                baseEngine.copy(model = "s2.1-pro-free"),
                CloudTtsSynthesisRequest(text = "测试", voiceId = FishAudioCloudTtsProvider.DEFAULT_VOICE_ID),
            )
        }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("s2.1-pro-free"))
        assertTrue(recordedRequests.isEmpty())
    }
    @Test
    fun `fetchVoices merges custom reference_ids self models popular models and default voice`() {
        server.createContext("/model") { exchange ->
            record(exchange)
            val path = exchange.requestURI.path
            val query = exchange.requestURI.rawQuery.orEmpty()
            val responseJson = when {
                path == "/model/ca3007f96ae7499ab87d27ea3599956a" -> """
                    {"_id":"ca3007f96ae7499ab87d27ea3599956a","type":"tts","title":"E-Girl Voice","languages":["en","zh"]}
                """.trimIndent()

                query.contains("self=true") -> """
                    {
                      "total": 2,
                      "has_more": false,
                      "items": [
                        {"_id":"self_tts_1","type":"tts","title":"My Cloned Voice","languages":["zh"]},
                        {"_id":"self_svc_ignored","type":"svc","title":"Singing Model","languages":["zh"]}
                      ]
                    }
                """.trimIndent()

                query.contains("sort_by=task_count") -> """
                    {
                      "total": 2,
                      "has_more": false,
                      "items": [
                        {"_id":"self_tts_1","type":"tts","title":"Duplicate","languages":["zh"]},
                        {"_id":"9a9cf47702da476aa4629e2506d4a857","type":"tts","title":"Energetic Male","languages":["en"]}
                      ]
                    }
                """.trimIndent()

                else -> """{"total":0,"has_more":false,"items":[]}"""
            }
            respondJson(exchange, responseJson)
        }
        server.start()

        val optionsJson = BreezeCloudTtsOptions.updateCustomVoices(
            optionsJson = "{}",
            customVoicesText = "https://fish.audio/m/ca3007f96ae7499ab87d27ea3599956a\n别名男主=9a9cf47702da476aa4629e2506d4a857",
        )
        val voices = provider.fetchVoices(
            CloudTtsEngine(
                id = "fish-1",
                name = "Fish Audio",
                provider = CloudTtsProviderType.FishAudio,
                baseUrl = "$baseUrl/v1/tts",
                apiKey = "fish_test_token",
                model = "s2.1-pro-free",
                optionsJson = optionsJson,
            )
        )

        assertEquals(
            listOf(
                "ca3007f96ae7499ab87d27ea3599956a",
                "9a9cf47702da476aa4629e2506d4a857",
                "self_tts_1",
                FishAudioCloudTtsProvider.DEFAULT_VOICE_ID,
            ),
            voices.map { it.id },
        )
        assertEquals("E-Girl Voice", voices[0].displayName)
        assertEquals("en, zh", voices[0].locale)
        assertEquals("别名男主", voices[1].displayName)
        assertTrue(recordedRequests.all { it.authorization == "Bearer fish_test_token" })
    }

    @Test
    fun `synthesizes with s2 bracket tags prosody db conversion and advanced options`() {
        server.createContext("/v1/tts") { exchange ->
            record(exchange)
            val audio = "mp3-bytes".toByteArray()
            exchange.responseHeaders.add("Content-Type", "audio/mpeg")
            exchange.sendResponseHeaders(200, audio.size.toLong())
            exchange.responseBody.use { it.write(audio) }
        }
        server.start()

        val engine = CloudTtsEngine(
            id = "fish-1",
            name = "Fish Audio",
            provider = CloudTtsProviderType.FishAudio,
            baseUrl = "$baseUrl/v1",
            apiKey = "fish_secret",
            model = "s2.1-pro",
            optionsJson = """{"latency":"balanced","temperature":0.6,"top_p":0.8,"mp3_bitrate":192,"normalize_loudness":true}""",
        )

        val result = provider.synthesize(
            engine,
            CloudTtsSynthesisRequest(
                text = "你好，欢迎使用 Fish Audio。",
                voiceId = "https://fish.audio/m/ca3007f96ae7499ab87d27ea3599956a",
                instructions = "[whisper] [sad]",
                speed = 1.2f,
                volume = 0.5f,
                format = "mp3",
            ),
        )

        assertArrayEquals("mp3-bytes".toByteArray(), result.bytes)
        assertEquals("mp3", result.format)
        val req = recordedRequests.single()
        assertEquals("/v1/tts", req.path)
        assertEquals("Bearer fish_secret", req.authorization)
        assertEquals("s2.1-pro", req.modelHeader)

        val json = JsonParser.parseString(req.body).asJsonObject
        assertEquals("[whisper] [sad] 你好，欢迎使用 Fish Audio。", json.get("text").asString)
        assertEquals("ca3007f96ae7499ab87d27ea3599956a", json.get("reference_id").asString)
        assertEquals("mp3", json.get("format").asString)
        assertEquals("balanced", json.get("latency").asString)
        assertEquals(0.6, json.get("temperature").asDouble, 0.001)
        assertEquals(0.8, json.get("top_p").asDouble, 0.001)
        assertEquals(192, json.get("mp3_bitrate").asInt)
        val prosody = json.getAsJsonObject("prosody")
        assertEquals(1.2, prosody.get("speed").asDouble, 0.001)
        assertEquals(-6.02, prosody.get("volume").asDouble, 0.05)
        assertTrue(prosody.get("normalize_loudness").asBoolean)
    }

    @Test
    fun `converts s1 tags to parentheses omits default reference_id and wraps pcm as wav`() {
        server.createContext("/v1/tts") { exchange ->
            record(exchange)
            val pcm = byteArrayOf(1, 0, 2, 0)
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, pcm.size.toLong())
            exchange.responseBody.use { it.write(pcm) }
        }
        server.start()

        val result = provider.synthesize(
            CloudTtsEngine(
                id = "fish-s1",
                name = "Fish S1",
                provider = CloudTtsProviderType.FishAudio,
                baseUrl = baseUrl,
                apiKey = "fish_secret",
                model = "s1",
            ),
            CloudTtsSynthesisRequest(
                text = "轻声说一句。",
                voiceId = FishAudioCloudTtsProvider.DEFAULT_VOICE_ID,
                instructions = "[whisper]",
                format = "pcm",
            ),
        )

        val json = JsonParser.parseString(recordedRequests.single().body).asJsonObject
        assertEquals("(whispering) 轻声说一句。", json.get("text").asString)
        assertFalse(json.has("reference_id"))
        assertEquals("wav", result.format)
        assertEquals("RIFF", String(result.bytes.copyOfRange(0, 4)))
        assertEquals(48, result.bytes.size)
    }

    @Test
    fun `ignores natural language instructions and non-whitelisted tags while keeping whitelisted cues`() {
        server.createContext("/v1/tts") { exchange ->
            record(exchange)
            val audio = "mp3-bytes".toByteArray()
            exchange.responseHeaders.add("Content-Type", "audio/mpeg")
            exchange.sendResponseHeaders(200, audio.size.toLong())
            exchange.responseBody.use { it.write(audio) }
        }
        server.start()

        val engine = CloudTtsEngine(
            id = "fish-1",
            name = "Fish Audio",
            provider = CloudTtsProviderType.FishAudio,
            baseUrl = "$baseUrl/v1",
            apiKey = "fish_secret",
            model = "s2.1-pro",
        )

        provider.synthesize(
            engine,
            CloudTtsSynthesisRequest(
                text = "纯自然语言测试。",
                voiceId = FishAudioCloudTtsProvider.DEFAULT_VOICE_ID,
                style = "custom-style",
                instructions = "用温柔的语气朗读",
                format = "mp3",
            ),
        )
        val firstJson = JsonParser.parseString(recordedRequests[0].body).asJsonObject
        assertEquals("纯自然语言测试。", firstJson.get("text").asString)

        provider.synthesize(
            engine,
            CloudTtsSynthesisRequest(
                text = "混合标签测试。",
                voiceId = FishAudioCloudTtsProvider.DEFAULT_VOICE_ID,
                style = "calm",
                instructions = "角色性格：沉稳。 [whisper] [未知标签] (sad)",
                format = "mp3",
            ),
        )
        val secondJson = JsonParser.parseString(recordedRequests[1].body).asJsonObject
        assertEquals("[calm] [whisper] [sad] 混合标签测试。", secondJson.get("text").asString)

        provider.synthesize(
            engine.copy(model = "s1"),
            CloudTtsSynthesisRequest(
                text = "S1 白名单测试。",
                voiceId = FishAudioCloudTtsProvider.DEFAULT_VOICE_ID,
                instructions = "用轻声朗读 (whispering) [unknown]",
                format = "mp3",
            ),
        )
        val thirdJson = JsonParser.parseString(recordedRequests[2].body).asJsonObject
        assertEquals("(whispering) S1 白名单测试。", thirdJson.get("text").asString)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects invalid speed`() {
        provider.synthesize(
            CloudTtsEngine(
                id = "fish-1",
                name = "Fish Audio",
                provider = CloudTtsProviderType.FishAudio,
                apiKey = "fish_secret",
                model = "s2.1-pro-free",
            ),
            CloudTtsSynthesisRequest(
                text = "测试",
                voiceId = FishAudioCloudTtsProvider.DEFAULT_VOICE_ID,
                speed = 3.0f,
            ),
        )
    }

    private fun record(exchange: HttpExchange) {
        val body = exchange.requestBody.bufferedReader().use { it.readText() }
        recordedRequests += RecordedRequest(
            method = exchange.requestMethod,
            path = exchange.requestURI.path,
            query = exchange.requestURI.rawQuery.orEmpty(),
            authorization = exchange.requestHeaders.getFirst("Authorization"),
            modelHeader = exchange.requestHeaders.getFirst("model"),
            body = body,
        )
    }

    private fun respondJson(exchange: HttpExchange, json: String) {
        val bytes = json.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}
