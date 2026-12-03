package io.legado.app.help.readaloud.playback

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class MimoEndpointResolution(
    val baseUrl: String,
    val mismatchError: String? = null,
) {
    val chatCompletionsUrl: String
        get() = "${baseUrl.trimEnd('/')}/chat/completions"
}

/**
 * Aligns streamed PCM16 chunks onto 2-byte sample boundaries so an odd-length SSE chunk
 * never shifts subsequent 16-bit samples out of phase.
 */
internal class Pcm16ByteAligner {
    private var carry: Byte? = null

    fun align(chunk: ByteArray): ByteArray {
        if (chunk.isEmpty()) return ByteArray(0)
        val combined = carry?.let { prev ->
            carry = null
            ByteArray(chunk.size + 1).also { out ->
                out[0] = prev
                System.arraycopy(chunk, 0, out, 1, chunk.size)
            }
        } ?: chunk
        if (combined.size % 2 != 0) {
            carry = combined[combined.size - 1]
            return if (combined.size == 1) ByteArray(0) else combined.copyOfRange(0, combined.size - 1)
        }
        return combined
    }

    fun hasCarry(): Boolean = carry != null

    fun reset() {
        carry = null
    }
}

internal class MimoCloudTtsProvider(
    private val httpClientProvider: () -> OkHttpClient = { cloudTtsHttpClient },
    private val attemptTimeoutMs: Long = DEFAULT_ATTEMPT_TIMEOUT_MS,
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
) : CloudTtsProvider {
    override val type = CloudTtsProviderType.Mimo

    override fun fetchVoices(engine: CloudTtsEngine) = BUILT_IN_VOICES

    override fun synthesize(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
    ): CloudTtsAudio = runBlocking {
        synthesizeSuspend(engine, request)
    }

    override suspend fun synthesizeSuspend(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
    ): CloudTtsAudio {
        require(engine.apiKey.isNotBlank()) { "MiMo API Key 不能为空" }
        require(engine.model.isNotBlank()) { "MiMo 模型不能为空" }
        require(request.text.isNotBlank()) { "朗读文本不能为空" }

        val endpoint = resolveEndpoint(engine.apiKey, engine.baseUrl)
        endpoint.mismatchError?.let { errorMessage ->
            throw IllegalArgumentException(CloudTtsErrorSanitizer.sanitize(errorMessage))
        }

        val httpRequest = buildHttpRequest(engine, request, endpoint.chatCompletionsUrl)
        return executeWithRetry(httpRequest)
    }

    private fun buildHttpRequest(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
        chatCompletionsUrl: String,
    ): Request {
        val style = request.style.trim()
        val assistantContent = if (style.isNotEmpty() && !request.text.startsWith("($style)")) {
            "($style)${request.text}"
        } else {
            request.text
        }
        val messages = JsonArray().apply {
            request.instructions.trim().takeIf(String::isNotEmpty)?.let { instruction ->
                add(JsonObject().apply {
                    addProperty("role", "user")
                    addProperty("content", instruction)
                })
            }
            add(JsonObject().apply {
                addProperty("role", "assistant")
                addProperty("content", assistantContent)
            })
        }
        val audio = JsonObject().apply {
            addProperty("format", AUDIO_FORMAT_MP3)
            addProperty("voice", request.voiceId.trim().ifEmpty { DEFAULT_VOICE_ID })
        }
        val body = JsonObject().apply {
            addProperty("model", engine.model.trim())
            add("messages", messages)
            add("audio", audio)
            addProperty("stream", false)
        }
        return Request.Builder()
            .url(chatCompletionsUrl)
            .header("Authorization", "Bearer ${engine.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private suspend fun executeWithRetry(request: Request): CloudTtsAudio {
        val timeoutMs = attemptTimeoutMs.coerceAtLeast(100L)
        val retries = maxRetries.coerceAtLeast(0)
        val attemptClient = clientForAttemptTimeout(httpClientProvider(), timeoutMs)
        var lastError: IOException? = null

        for (attempt in 0..retries) {
            currentCoroutineContext().ensureActive()
            try {
                return executeSingleAttempt(attemptClient, request, timeoutMs)
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                val timeoutSeconds = (timeoutMs + 999L) / 1_000L
                val timeoutError = MimoAttemptException(
                    retryable = true,
                    message = "MiMo TTS 请求超时（${timeoutSeconds}s 无完整响应）",
                    cause = e,
                )
                lastError = timeoutError
                if (attempt < retries) {
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                throw timeoutError
            } catch (e: CancellationException) {
                throw e
            } catch (e: MimoAttemptException) {
                lastError = e
                if (attempt < retries && e.retryable) {
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                throw e
            }
        }
        throw lastError ?: IOException("MiMo TTS 请求失败")
    }

    private suspend fun executeSingleAttempt(
        client: OkHttpClient,
        request: Request,
        timeoutMs: Long,
    ): CloudTtsAudio = withTimeout(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val isTimeout = e is InterruptedIOException
                    val detail = CloudTtsErrorSanitizer.sanitize(e.message ?: e.javaClass.simpleName)
                    val prefix = if (isTimeout) "MiMo TTS 网络超时" else "MiMo TTS 网络错误"
                    val msg = if (detail.isNotBlank()) "$prefix：$detail" else prefix
                    continuation.resumeWithException(
                        MimoAttemptException(retryable = true, message = msg, cause = e)
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            if (!continuation.isActive) return
                            if (!resp.isSuccessful) {
                                val rawBody = runCatching { resp.body.string() }.getOrDefault("")
                                val sanitized = CloudTtsErrorSanitizer.sanitize(rawBody)
                                val suffix = sanitized.takeIf(String::isNotBlank)?.let { "：$it" }.orEmpty()
                                continuation.resumeWithException(
                                    MimoAttemptException(
                                        retryable = isRetryableHttpCode(resp.code),
                                        message = "MiMo TTS 请求失败：HTTP ${resp.code}$suffix",
                                    )
                                )
                                return
                            }
                            val audio = parseResponse(resp) { !continuation.isActive }
                            if (continuation.isActive) {
                                continuation.resume(audio)
                            }
                        }
                    } catch (e: CancellationException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(e)
                        }
                    } catch (e: MimoAttemptException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(e)
                        }
                    } catch (t: Throwable) {
                        if (!continuation.isActive) return
                        val detail = CloudTtsErrorSanitizer.sanitize(t.message ?: t.javaClass.simpleName)
                        val msg = if (detail.isNotBlank()) "MiMo TTS 响应解析失败：$detail" else "MiMo TTS 响应解析失败"
                        continuation.resumeWithException(
                            MimoAttemptException(
                                retryable = t is IOException,
                                message = msg,
                                cause = t,
                            )
                        )
                    }
                }
            })
        }
    }

    private fun parseResponse(
        response: Response,
        isCancelled: () -> Boolean,
    ): CloudTtsAudio {
        val contentType = response.header("Content-Type").orEmpty()
        if (contentType.contains("text/event-stream", ignoreCase = true)) {
            return response.body.source().use { source ->
                parseSseAudio(nextLine = { source.readUtf8Line() }, isCancelled = isCancelled)
            }
        }
        val rawBody = response.body.string()
        if (rawBody.trimStart().startsWith("data:")) {
            val iter = rawBody.lineSequence().iterator()
            return parseSseAudio(nextLine = { if (iter.hasNext()) iter.next() else null }, isCancelled = isCancelled)
        }
        return parseNonStreamingJson(rawBody)
    }

    private class MimoAttemptException(
        val retryable: Boolean,
        message: String,
        cause: Throwable? = null,
    ) : IOException(CloudTtsErrorSanitizer.sanitize(message), cause)

    private data class DecodedAudioPayload(
        val bytes: ByteArray,
        val format: String?,
    )

    internal companion object {
        const val PAYG_BASE_URL = "https://api.xiaomimimo.com/v1"
        const val TOKEN_PLAN_BASE_URL = "https://token-plan-cn.xiaomimimo.com/v1"
        const val PAYG_HOST = "api.xiaomimimo.com"
        const val TOKEN_PLAN_HOST = "token-plan-cn.xiaomimimo.com"
        const val DEFAULT_VOICE_ID = "mimo_default"
        const val AUDIO_FORMAT_MP3 = "mp3"
        const val SAMPLE_RATE = 24_000
        const val DEFAULT_ATTEMPT_TIMEOUT_MS = 9_000L
        const val DEFAULT_MAX_RETRIES = 1
        const val DEFAULT_RETRY_DELAY_MS = 200L

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val LOOPBACK_HTTP = Regex("""(?i)^http://(localhost|127\.0\.0\.1|\[::1\])(:\d+)?(/.*)?$""")
        private val WHITESPACE_CHARS = Regex("""\s+""")

        val STYLES = listOf("开心", "悲伤", "愤怒", "惊讶", "恐惧", "厌恶", "小声", "平静")
        val BUILT_IN_VOICES = listOf(
            CloudTtsVoiceDescriptor("mimo_default", "MiMo 默认", styles = STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("冰糖", "冰糖", "zh-CN", "Female", STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("茉莉", "茉莉", "zh-CN", "Female", STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("苏打", "苏打", "zh-CN", "Male", STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("白桦", "白桦", "zh-CN", "Male", STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("Mia", "Mia", "en", "Female", STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("Chloe", "Chloe", "en", "Female", STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("Milo", "Milo", "en", "Male", STYLES, sampleRate = SAMPLE_RATE),
            CloudTtsVoiceDescriptor("Dean", "Dean", "en", "Male", STYLES, sampleRate = SAMPLE_RATE),
        )

        internal fun regexPatterns(): Map<String, String> = mapOf(
            "MimoCloudTtsProvider.LOOPBACK_HTTP" to LOOPBACK_HTTP.pattern,
            "MimoCloudTtsProvider.WHITESPACE_CHARS" to WHITESPACE_CHARS.pattern,
        )

        internal fun resolveEndpoint(
            apiKey: String,
            configuredBaseUrl: String = "",
        ): MimoEndpointResolution {
            val key = apiKey.trim()
            val isTokenPlan = isTokenPlanKey(key)
            val isPayg = isPaygKey(key)
            val normalizedUrl = normalizeBaseUrl(configuredBaseUrl)
            if (normalizedUrl.isEmpty()) {
                return MimoEndpointResolution(
                    baseUrl = if (isTokenPlan) TOKEN_PLAN_BASE_URL else PAYG_BASE_URL,
                )
            }
            if (!isAllowedEndpointUrl(normalizedUrl)) {
                return MimoEndpointResolution(
                    baseUrl = normalizedUrl,
                    mismatchError = "不安全的端点地址：仅允许 https:// 或本机回环 http://localhost/127.0.0.1",
                )
            }
            val host = extractHost(normalizedUrl)
            if (isTokenPlan && host.equals(PAYG_HOST, ignoreCase = true)) {
                return MimoEndpointResolution(
                    baseUrl = normalizedUrl,
                    mismatchError = "Token Plan 密钥（tp-/ttp-）不能访问按量端点 $PAYG_HOST，请留空自动分流或改为 $TOKEN_PLAN_BASE_URL",
                )
            }
            if (isPayg && host.equals(TOKEN_PLAN_HOST, ignoreCase = true)) {
                return MimoEndpointResolution(
                    baseUrl = normalizedUrl,
                    mismatchError = "按量计费密钥（sk-）不能访问 Token Plan 端点 $TOKEN_PLAN_HOST，请留空自动分流或改为 $PAYG_BASE_URL",
                )
            }
            return MimoEndpointResolution(baseUrl = normalizedUrl)
        }

        internal fun parseNonStreamingJson(rawBody: String): CloudTtsAudio {
            val parsed = extractNonStreamingAudio(rawBody)
                ?: throw MimoAttemptException(retryable = false, message = "MiMo TTS 没有返回音频数据")
            val format = parsed.format?.lowercase(Locale.ROOT)?.ifBlank { AUDIO_FORMAT_MP3 } ?: AUDIO_FORMAT_MP3
            return if (format == "pcm16" || format == "pcm") {
                val aligned = Pcm16ByteAligner().align(parsed.bytes)
                if (aligned.isEmpty()) {
                    throw MimoAttemptException(retryable = false, message = "MiMo TTS 没有返回音频数据")
                }
                CloudTtsAudio(pcm16MonoToWav(aligned, SAMPLE_RATE), "wav", SAMPLE_RATE)
            } else {
                CloudTtsAudio(parsed.bytes, format, SAMPLE_RATE)
            }
        }

        internal fun parseSseAudio(
            nextLine: () -> String?,
            isCancelled: () -> Boolean = { false },
        ): CloudTtsAudio {
            val output = ByteArrayOutputStream()
            val aligner = Pcm16ByteAligner()
            var audioFormat = "pcm16"
            var formatLocked = false
            while (!isCancelled()) {
                val line = nextLine() ?: break
                val trimmed = line.trim()
                if (!trimmed.startsWith("data:")) continue
                val payload = trimmed.removePrefix("data:").trim()
                if (payload.isEmpty()) continue
                if (payload == "[DONE]") break
                val parsed = extractSseAudioChunk(payload) ?: continue
                if (!formatLocked) {
                    if (!parsed.format.isNullOrBlank()) {
                        audioFormat = parsed.format.lowercase(Locale.ROOT)
                    }
                    formatLocked = true
                }
                val chunkBytes = if (audioFormat == "pcm16" || audioFormat == "pcm") {
                    aligner.align(parsed.bytes)
                } else {
                    parsed.bytes
                }
                if (chunkBytes.isNotEmpty()) {
                    output.write(chunkBytes)
                }
            }
            val bytes = output.toByteArray()
            if (bytes.isEmpty()) {
                throw MimoAttemptException(retryable = false, message = "MiMo TTS 没有返回音频数据")
            }
            return if (audioFormat == "pcm16" || audioFormat == "pcm") {
                CloudTtsAudio(pcm16MonoToWav(bytes, SAMPLE_RATE), "wav", SAMPLE_RATE)
            } else {
                CloudTtsAudio(bytes, audioFormat, SAMPLE_RATE)
            }
        }

        private fun clientForAttemptTimeout(base: OkHttpClient, timeoutMs: Long): OkHttpClient {
            val connectMs = minOf(timeoutMs, 5_000L)
            return base.newBuilder()
                .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        }

        private fun isRetryableHttpCode(code: Int): Boolean =
            code == 408 || code == 429 || code >= 500

        private fun isTokenPlanKey(apiKey: String): Boolean {
            val lower = apiKey.lowercase(Locale.ROOT)
            return lower.startsWith("tp-") || lower.startsWith("ttp-")
        }

        private fun isPaygKey(apiKey: String): Boolean =
            apiKey.lowercase(Locale.ROOT).startsWith("sk-")

        private fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            return if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
                trimmed.dropLast("/chat/completions".length).trimEnd('/')
            } else {
                trimmed
            }
        }

        private fun isAllowedEndpointUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.startsWith("https://", ignoreCase = true) && trimmed.length > "https://".length) {
                return extractHost(trimmed)?.isNotBlank() == true
            }
            return LOOPBACK_HTTP.matches(trimmed)
        }

        private fun extractHost(url: String): String? = runCatching {
            URI(url).host
        }.getOrNull()

        private fun extractNonStreamingAudio(jsonBody: String): DecodedAudioPayload? {
            val root = runCatching {
                JsonParser.parseString(jsonBody).takeIf { it.isJsonObject }?.asJsonObject
            }.getOrNull() ?: return null
            val choices = root.optJsonArray("choices") ?: return null
            if (choices.size() == 0) return null
            val firstChoice = choices.get(0)?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val audio = firstChoice.optJsonObject("message")?.optJsonObject("audio") ?: return null
            val data = audio.optString("data") ?: return null
            val bytes = decodeBase64(data)?.takeIf { it.isNotEmpty() } ?: return null
            return DecodedAudioPayload(bytes = bytes, format = audio.optString("format"))
        }

        private fun extractSseAudioChunk(payload: String): DecodedAudioPayload? {
            val root = runCatching {
                JsonParser.parseString(payload).takeIf { it.isJsonObject }?.asJsonObject
            }.getOrNull() ?: return null
            val choices = root.optJsonArray("choices") ?: return null
            if (choices.size() == 0) return null
            val firstChoice = choices.get(0)?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val audio = firstChoice.optJsonObject("delta")?.optJsonObject("audio")
                ?: firstChoice.optJsonObject("message")?.optJsonObject("audio")
                ?: return null
            val data = audio.optString("data") ?: return null
            val bytes = decodeBase64(data)?.takeIf { it.isNotEmpty() } ?: return null
            return DecodedAudioPayload(bytes = bytes, format = audio.optString("format"))
        }

        private fun decodeBase64(raw: String): ByteArray? = runCatching {
            val cleaned = WHITESPACE_CHARS.replace(raw, "")
            if (cleaned.isEmpty()) return@runCatching null
            Base64.getDecoder().decode(cleaned)
        }.getOrNull()

        private fun JsonObject.optJsonObject(name: String): JsonObject? =
            get(name)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject.optJsonArray(name: String): JsonArray? =
            get(name)?.takeIf { it.isJsonArray }?.asJsonArray

        private fun JsonObject.optString(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive }?.asString
    }
}
