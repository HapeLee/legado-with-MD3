package io.legado.app.help.readaloud.playback

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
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

class BreezeCloudTtsProviderTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var provider: BreezeCloudTtsProvider
    private val recordedRequests = CopyOnWriteArrayList<RecordedRequest>()

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val query: String,
        val apiKey: String?,
        val body: String,
    )

    @Before
    fun setUp() {
        provider = BreezeCloudTtsProvider(OkHttpClient())
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `parses and formats multiple voc entries while preserving advanced options`() {
        val rawText = """
            旁白=voc_m4twhy7ms5kk
            女主:voc_xeh3w54cqvnp，voc_8rsb3nhb7645=男主
            voc_plain123; voc_m4twhy7ms5kk
        """.trimIndent()

        val parsed = BreezeCloudTtsOptions.parseVoiceEntriesText(rawText)
        assertEquals(
            listOf(
                BreezeCustomVoiceEntry("voc_m4twhy7ms5kk", "旁白"),
                BreezeCustomVoiceEntry("voc_xeh3w54cqvnp", "女主"),
                BreezeCustomVoiceEntry("voc_8rsb3nhb7645", "男主"),
                BreezeCustomVoiceEntry("voc_plain123", ""),
            ),
            parsed,
        )

        val updatedJson = BreezeCloudTtsOptions.updateCustomVoices(
            optionsJson = """{"guidance_scale":2.5,"use_speaker_boost":true}""",
            customVoicesText = rawText,
        )
        val root = JsonParser.parseString(updatedJson).asJsonObject
        assertEquals(2.5f, root.get("guidance_scale").asFloat)
        assertTrue(root.get("use_speaker_boost").asBoolean)

        val formatted = BreezeCloudTtsOptions.formatCustomVoicesText(updatedJson)
        assertEquals(
            "旁白=voc_m4twhy7ms5kk\n女主=voc_xeh3w54cqvnp\n男主=voc_8rsb3nhb7645\nvoc_plain123",
            formatted,
        )
    }

    @Test
    fun `normalizes Fish share URLs before aliases and preserves bare identity`() {
        val id = "abc123"
        assertEquals(
            BreezeCustomVoiceEntry(id, ""),
            BreezeCloudTtsOptions.parseVoiceEntriesText("https://fish.audio/m/$id?ref=share").single(),
        )
        assertEquals(
            BreezeCustomVoiceEntry(id, "旁白"),
            BreezeCloudTtsOptions.parseVoiceEntriesText("旁白=https://fish.audio/m/$id?ref=share").single(),
        )
        assertEquals(id, BreezeCloudTtsOptions.normalizeVoiceIdToken("https://fish.audio/m/$id?ref=share"))
        assertEquals(id, BreezeCloudTtsOptions.normalizeVoiceIdToken(id))
    }

    @Test
    fun `rejects overlong opus and flac before HTTP`() {
        server.createContext("/v1/text-to-speech/") { exchange ->
            record(exchange)
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        server.start()
        val engine = CloudTtsEngine(
            id = "breeze-limit",
            name = "Breeze",
            provider = CloudTtsProviderType.BreezeTts,
            baseUrl = "$baseUrl/v1",
            apiKey = "brz_test",
            model = "breeze-tts-2",
        )
        listOf("opus", "flac").forEach { format ->
            val error = runCatching {
                provider.synthesize(
                    engine,
                    CloudTtsSynthesisRequest(
                        text = "x".repeat(1_001),
                        voiceId = "voc_limit",
                        format = format,
                    ),
                )
            }.exceptionOrNull()
            assertTrue(error?.message.orEmpty().contains("1,000"))
        }
        assertTrue(recordedRequests.isEmpty())
    }
    @Test
    fun `fetchVoices merges custom vocs personal favorites and trend catalog without duplicates`() {
        server.createContext("/v1/voices") { exchange ->
            record(exchange)
            val path = exchange.requestURI.path
            val query = exchange.requestURI.rawQuery.orEmpty()
            val responseJson = when {
                path == "/v1/voices/voc_shared" -> """
                    {"voice_id":"voc_shared","name":"Shared Narrator","language_code":"zh","gender":"male","accent":"mandarin_beijing"}
                """.trimIndent()

                path == "/v1/voices/voc_private_unlisted" -> {
                    exchange.sendResponseHeaders(404, -1)
                    exchange.close()
                    return@createContext
                }

                query.contains("voice_type=personal") && !query.contains("next_page_token") -> """
                    {
                      "voices":[{"voice_id":"voc_p1","name":"Personal One","language_code":"zh","gender":"female"}],
                      "has_more":true,
                      "next_page_token":"tok_2"
                    }
                """.trimIndent()

                query.contains("voice_type=personal") && query.contains("next_page_token=tok_2") -> """
                    {
                      "voices":[{"voice_id":"voc_p2","name":"Personal Two","language_code":"en","gender":"male","accent":"british"}],
                      "has_more":false
                    }
                """.trimIndent()

                query.contains("favorites_only=true") -> """
                    {
                      "voices":[{"voice_id":"voc_fav","name":"Studio Favorite","language_code":"zh","gender":"female"}],
                      "has_more":false
                    }
                """.trimIndent()

                query.contains("voice_type=default") -> """
                    {
                      "voices":[
                        {"voice_id":"voc_p1","name":"Duplicate Personal","language_code":"zh","gender":"female"},
                        {"voice_id":"voc_pub","name":"Trending Public","language_code":"ja","gender":"neutral"}
                      ],
                      "has_more":true,
                      "next_page_token":"ignored_second_page"
                    }
                """.trimIndent()

                else -> """{"voices":[],"has_more":false}"""
            }
            respondJson(exchange, responseJson)
        }
        server.start()

        val optionsJson = BreezeCloudTtsOptions.updateCustomVoices(
            optionsJson = "{}",
            customVoicesText = "自定义旁白=voc_p2\nvoc_shared\n神秘角色=voc_private_unlisted",
        )
        val voices = provider.fetchVoices(
            CloudTtsEngine(
                id = "breeze-1",
                name = "Breeze",
                provider = CloudTtsProviderType.BreezeTts,
                baseUrl = baseUrl,
                apiKey = "brz_test_key",
                model = "breeze-tts-2",
                optionsJson = optionsJson,
            )
        )

        assertEquals(
            listOf("voc_p2", "voc_shared", "voc_private_unlisted", "voc_p1", "voc_fav", "voc_pub"),
            voices.map { it.id },
        )
        assertEquals("自定义旁白", voices[0].displayName)
        assertEquals("en (british)", voices[0].locale)
        assertEquals("Shared Narrator", voices[1].displayName)
        assertEquals("zh (mandarin_beijing)", voices[1].locale)
        assertEquals("神秘角色", voices[2].displayName)
        assertTrue(recordedRequests.all { it.apiKey == "brz_test_key" })
    }

    @Test
    fun `synthesizes multiple distinct voc voices with expected headers query and body`() {
        server.createContext("/v1/text-to-speech/") { exchange ->
            record(exchange)
            val audio = "audio-${exchange.requestURI.path.substringAfterLast('/')}".toByteArray()
            exchange.responseHeaders.add("Content-Type", "audio/mpeg")
            exchange.sendResponseHeaders(200, audio.size.toLong())
            exchange.responseBody.use { it.write(audio) }
        }
        server.start()

        val engine = CloudTtsEngine(
            id = "breeze-1",
            name = "Breeze",
            provider = CloudTtsProviderType.BreezeTts,
            // Verify pasting full HTTP TTS URL still normalizes cleanly to /v1
            baseUrl = "$baseUrl/v1/text-to-speech/voc_old_hardcoded",
            apiKey = "brz_secret",
            model = "breeze-tts-2",
            optionsJson = """{"guidance_scale":2.0,"language_code":"zh"}""",
        )

        val audioA = provider.synthesize(
            engine,
            CloudTtsSynthesisRequest(
                text = "第一句旁白。",
                voiceId = "voc_m4twhy7ms5kk",
                instructions = "用沉稳的语气朗读",
                speed = 1.25f,
                volume = 1.1f,
                format = "mp3",
            ),
        )
        val audioB = provider.synthesize(
            engine,
            CloudTtsSynthesisRequest(
                text = "第二句角色台词！",
                voiceId = "voc_xeh3w54cqvnp",
                format = "mp3",
            ),
        )

        assertArrayEquals("audio-voc_m4twhy7ms5kk".toByteArray(), audioA.bytes)
        assertArrayEquals("audio-voc_xeh3w54cqvnp".toByteArray(), audioB.bytes)
        assertEquals(2, recordedRequests.size)

        val first = recordedRequests[0]
        assertEquals("/v1/text-to-speech/voc_m4twhy7ms5kk", first.path)
        assertEquals("output_format=mp3", first.query)
        assertEquals("brz_secret", first.apiKey)
        val firstJson = JsonParser.parseString(first.body).asJsonObject
        assertEquals("第一句旁白。", firstJson.get("text").asString)
        assertEquals("breeze-tts-2", firstJson.get("model_id").asString)
        assertEquals("zh", firstJson.get("language_code").asString)
        assertEquals("用沉稳的语气朗读", firstJson.get("instructions").asString)
        val settings = firstJson.getAsJsonObject("voice_settings")
        assertEquals(1.25, settings.get("speed").asDouble, 0.001)
        assertEquals(1.1, settings.get("volume").asDouble, 0.001)
        assertEquals(2.0, settings.get("guidance_scale").asDouble, 0.001)

        val second = recordedRequests[1]
        assertEquals("/v1/text-to-speech/voc_xeh3w54cqvnp", second.path)
        val secondJson = JsonParser.parseString(second.body).asJsonObject
        assertFalse(secondJson.has("instructions"))
    }

    @Test
    fun `splits overlong text into chunks and wraps pcm output as wav`() {
        server.createContext("/v1/text-to-speech/") { exchange ->
            record(exchange)
            val pcmSamples = byteArrayOf(1, 0, 2, 0)
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, pcmSamples.size.toLong())
            exchange.responseBody.use { it.write(pcmSamples) }
        }
        server.start()

        val longText = buildString {
            repeat(60) { append("这是一段用于验证超长正文自动分段合成的测试句子。") }
        }
        val audio = provider.synthesize(
            CloudTtsEngine(
                id = "breeze-1",
                name = "Breeze",
                provider = CloudTtsProviderType.BreezeTts,
                baseUrl = "$baseUrl/v1",
                apiKey = "brz_secret",
                model = "breeze-tts-2",
            ),
            CloudTtsSynthesisRequest(
                text = longText,
                voiceId = "voc_m4twhy7ms5kk",
                format = "wav",
            ),
        )

        assertTrue(recordedRequests.size >= 2)
        assertTrue(recordedRequests.all { it.query == "output_format=pcm" })
        assertEquals("wav", audio.format)
        assertEquals("RIFF", String(audio.bytes.copyOfRange(0, 4)))
        assertEquals(44 + recordedRequests.size * 4, audio.bytes.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects out of range speed`() {
        provider.synthesize(
            CloudTtsEngine(
                id = "breeze-1",
                name = "Breeze",
                provider = CloudTtsProviderType.BreezeTts,
                apiKey = "brz_secret",
                model = "breeze-tts-2",
            ),
            CloudTtsSynthesisRequest(
                text = "测试",
                voiceId = "voc_m4twhy7ms5kk",
                speed = 2.5f,
            ),
        )
    }

    private fun record(exchange: HttpExchange) {
        val body = exchange.requestBody.bufferedReader().use { it.readText() }
        recordedRequests += RecordedRequest(
            method = exchange.requestMethod,
            path = exchange.requestURI.path,
            query = exchange.requestURI.rawQuery.orEmpty(),
            apiKey = exchange.requestHeaders.getFirst("xi-api-key"),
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
