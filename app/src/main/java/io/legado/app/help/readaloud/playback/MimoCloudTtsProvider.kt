package io.legado.app.help.readaloud.playback

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.help.MimoEndpoints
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
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class MimoEndpointResolution(
    val baseUrl: String,
    val invalidUrlError: String? = null,
) {
    val chatCompletionsUrl: String
        get() = "${baseUrl.trimEnd('/')}/chat/completions"
}

/**
 * Fallback helper only: the primary MiMo TTS path requests non-streaming MP3 (`stream = false`,
 * `audio.format = "mp3"`). This aligner is used only when a server or proxy downgrades the
 * response to `text/event-stream` (or raw `pcm16`), keeping streamed PCM16 chunks aligned on
 * 2-byte sample boundaries so an odd-length chunk never shifts subsequent samples out of phase.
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
    private val attemptTimeoutMs: Long? = null,
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
    private val maxRetryAfterDelayMs: Long = MAX_RETRY_AFTER_DELAY_MS,
) : CloudTtsProvider {
    override val type = CloudTtsProviderType.Mimo

    override fun fetchVoices(engine: CloudTtsEngine) = BUILT_IN_VOICES

    /**
     * Synchronous interface compatibility bridge for [CloudTtsProvider.synthesize].
     *
     * Production callers use [synthesizeSuspend] (via [CloudTtsAudioSynthesizer]). Do NOT invoke
     * this from the main thread: [runBlocking] blocks the calling thread until synthesis finishes
     * or times out and cannot participate in structured coroutine cancellation.
     */
    @Deprecated(
        message = "Use synthesizeSuspend to support coroutine cancellation",
        replaceWith = ReplaceWith("synthesizeSuspend(engine, request)"),
    )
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

        val format = normalizeRequestedFormat(request.format)
        require(format in FORMATS) { "MiMo TTS 不支持音频格式：${request.format}" }

        val endpoint = resolveEndpoint(engine.apiKey, engine.baseUrl)
        endpoint.invalidUrlError?.let { errorMessage ->
            throw IllegalArgumentException(CloudTtsErrorSanitizer.sanitize(errorMessage))
        }

        val budgetMs = (attemptTimeoutMs ?: computeAttemptTimeoutMs(request.text.length))
            .coerceAtLeast(100L)
        val httpRequest = buildHttpRequest(engine, request, format, endpoint.chatCompletionsUrl)
        return executeWithRetry(httpRequest, budgetMs)
    }

    private fun buildHttpRequest(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
        format: String,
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
            addProperty("format", format)
            addProperty("voice", request.voiceId.trim().ifEmpty { DEFAULT_VOICE_ID })
        }
        val body = JsonObject().apply {
            addProperty("model", engine.model.trim())
            add("messages", messages)
            add("audio", audio)
            addProperty("stream", false)
        }
        val trimmedKey = engine.apiKey.trim()
        return Request.Builder()
            .url(chatCompletionsUrl)
            // Send both Authorization Bearer and legacy api-key headers: verified HTTP 200 on
            // official MiMo TTS endpoints while preserving compatibility with self-hosted proxies
            // built around the legacy api-key header.
            .header("Authorization", "Bearer $trimmedKey")
            .header("api-key", trimmedKey)
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private suspend fun executeWithRetry(request: Request, budgetMs: Long): CloudTtsAudio {
        val retries = maxRetries.coerceAtLeast(0)
        val attemptClient = clientForAttemptTimeout(httpClientProvider(), budgetMs)
        var lastError: IOException? = null

        for (attempt in 0..retries) {
            currentCoroutineContext().ensureActive()
            try {
                return executeSingleAttempt(attemptClient, request, budgetMs)
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                // Do not blindly resend timed-out synthesis requests so Token Plan / pay-as-you-go
                // endpoints are never double-billed after already processing the request.
                throw TtsNonRetryableException(
                    message = timeoutMessage(budgetMs),
                    userReason = "连接超时",
                    cause = e,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: MimoAttemptException) {
                lastError = e
                if (attempt < retries && e.retryable) {
                    val waitMs = e.retryAfterDelayMs ?: retryDelayMs
                    if (waitMs > 0L) delay(waitMs)
                    continue
                }
                throw e.toPublicException(innerRetried = retries > 0 && attempt > 0)
            }
        }
        throw lastError ?: IOException("MiMo TTS 请求失败")
    }

    private suspend fun executeSingleAttempt(
        client: OkHttpClient,
        request: Request,
        budgetMs: Long,
    ): CloudTtsAudio = withTimeout(budgetMs) {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val msg = if (e is InterruptedIOException) {
                        timeoutMessage(budgetMs)
                    } else {
                        val detail = CloudTtsErrorSanitizer.sanitize(e.message ?: e.javaClass.simpleName)
                        if (detail.isNotBlank()) "MiMo TTS 网络错误：$detail" else "MiMo TTS 网络错误"
                    }
                    continuation.resumeWithException(
                        MimoAttemptException(
                            retryable = isRetryableNetworkFailure(e),
                            message = msg,
                            cause = e,
                        )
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
                                val retryAfterMs = if (resp.code == 429 || resp.code == 503) {
                                    parseRetryAfterDelayMs(
                                        headerValue = resp.header("Retry-After"),
                                        maxDelayMs = maxRetryAfterDelayMs,
                                    )
                                } else {
                                    null
                                }
                                continuation.resumeWithException(
                                    MimoAttemptException(
                                        retryable = isRetryableHttpCode(resp.code),
                                        retryAfterDelayMs = retryAfterMs,
                                        httpCode = resp.code,
                                        retryAfterSeconds = retryAfterMs?.let { ((it + 999L) / 1000L) },
                                        bodyHead = sanitized,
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
                                retryable = isRetryableNetworkFailure(t),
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
        val retryAfterDelayMs: Long? = null,
        val httpCode: Int? = null,
        val retryAfterSeconds: Long? = null,
        val bodyHead: String = "",
        message: String,
        cause: Throwable? = null,
    ) : IOException(CloudTtsErrorSanitizer.sanitize(message), cause) {
        fun toPublicException(innerRetried: Boolean): IOException {
            val finalRetryable = retryable && !innerRetried
            val code = httpCode
            if (code != null) {
                return TtsHttpStatusException(
                    code = code,
                    retryAfterSeconds = retryAfterSeconds,
                    bodyHead = bodyHead,
                    retryable = finalRetryable,
                )
            }
            if (!finalRetryable) {
                val reason = if (cause is SocketTimeoutException) "连接超时" else "网络连接失败"
                return TtsNonRetryableException(
                    message = message ?: "MiMo TTS 请求失败",
                    userReason = reason,
                    cause = cause ?: this,
                )
            }
            return this
        }
    }

    private data class DecodedAudioPayload(
        val bytes: ByteArray,
        val format: String?,
    )

    internal companion object {
        const val DEFAULT_VOICE_ID = "mimo_default"
        const val AUDIO_FORMAT_MP3 = "mp3"
        const val SAMPLE_RATE = 24_000
        const val MIN_ATTEMPT_TIMEOUT_MS = 20_000L
        const val BASE_ATTEMPT_TIMEOUT_MS = 8_000L
        const val MS_PER_CHAR = 80L
        const val MAX_ATTEMPT_TIMEOUT_MS = 60_000L
        const val OKHTTP_TIMEOUT_BACKSTOP_MS = 2_000L
        const val CONNECT_TIMEOUT_CAP_MS = 10_000L
        const val DEFAULT_MAX_RETRIES = 0
        const val DEFAULT_RETRY_DELAY_MS = 200L
        const val MAX_RETRY_AFTER_DELAY_MS = 5_000L

        private val FORMATS = setOf(AUDIO_FORMAT_MP3)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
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

        internal fun computeAttemptTimeoutMs(textLength: Int): Long {
            val safeLength = textLength.coerceAtLeast(0).toLong()
            return maxOf(MIN_ATTEMPT_TIMEOUT_MS, BASE_ATTEMPT_TIMEOUT_MS + safeLength * MS_PER_CHAR)
                .coerceAtMost(MAX_ATTEMPT_TIMEOUT_MS)
        }

        internal fun normalizeRequestedFormat(rawFormat: String): String {
            val normalized = rawFormat.trim().lowercase(Locale.ROOT)
            return when {
                normalized.isEmpty() || normalized == "wav" -> AUDIO_FORMAT_MP3
                else -> normalized
            }
        }

        internal fun resolveEndpoint(
            apiKey: String,
            configuredBaseUrl: String = "",
            onNotice: (String) -> Unit = MimoEndpoints::logNoticeOnce,
        ): MimoEndpointResolution {
            val normalizedUrl = MimoEndpoints.normalizeBaseUrl(configuredBaseUrl, "/chat/completions")
            if (normalizedUrl.isEmpty()) {
                return MimoEndpointResolution(
                    baseUrl = MimoEndpoints.defaultOpenAiBaseUrl(apiKey),
                )
            }
            val parsedUri = runCatching { URI(normalizedUrl) }.getOrNull()
            val scheme = parsedUri?.scheme?.lowercase(Locale.ROOT)
            val host = parsedUri?.host
            if ((scheme != "http" && scheme != "https") || host.isNullOrBlank()) {
                return MimoEndpointResolution(
                    baseUrl = normalizedUrl,
                    invalidUrlError = "无效的端点地址：仅支持 http:// 或 https:// 地址",
                )
            }
            val effectiveUrl = MimoEndpoints.rewriteOfficialUrlIfMismatched(
                url = normalizedUrl,
                apiKey = apiKey,
                defaultPathIfMissing = "/v1",
                onNotice = onNotice,
            )
            val effectiveUri = runCatching { URI(effectiveUrl) }.getOrNull()
            val effectiveScheme = effectiveUri?.scheme?.lowercase(Locale.ROOT)
            val effectiveHost = effectiveUri?.host.orEmpty()
            if (effectiveScheme == "http" && !isLoopbackHost(effectiveHost)) {
                onNotice(
                    "MiMo TTS 正在使用非回环明文 HTTP 端点（$effectiveHost），API Key 将以明文传输，建议仅在可信局域网内使用或改用 HTTPS"
                )
            }
            return MimoEndpointResolution(baseUrl = effectiveUrl)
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
                CloudTtsAudio(parsed.bytes, format)
            }
        }

        /**
         * Fallback parser only: the primary MiMo TTS path uses non-streaming MP3 (`stream = false`).
         * Invoked only when a server or proxy downgrades the response to `text/event-stream` (or
         * raw `data:` SSE lines), assembling streamed audio chunks and wrapping PCM16 as 24kHz WAV.
         */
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
                CloudTtsAudio(bytes, audioFormat)
            }
        }

        internal fun parseRetryAfterDelayMs(
            headerValue: String?,
            maxDelayMs: Long = MAX_RETRY_AFTER_DELAY_MS,
            nowEpochMs: Long = System.currentTimeMillis(),
        ): Long? {
            val trimmed = headerValue?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val cap = maxDelayMs.coerceAtLeast(0L)
            trimmed.toDoubleOrNull()?.let { seconds ->
                if (!seconds.isFinite() || seconds < 0.0) return null
                val millis = (seconds * 1_000.0).coerceAtMost(cap.toDouble()).toLong()
                return millis.coerceIn(0L, cap)
            }
            return runCatching {
                val targetEpochMs = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli()
                (targetEpochMs - nowEpochMs).coerceIn(0L, cap)
            }.getOrNull()
        }

        internal fun isRetryableNetworkFailure(error: Throwable): Boolean {
            var current: Throwable? = error
            var sawConnectFailure = false
            while (current != null) {
                when (current) {
                    is CancellationException,
                    is IllegalArgumentException,
                    is SSLException,
                    is UnknownHostException,
                    is InterruptedIOException -> return false
                    is ConnectException -> sawConnectFailure = true
                }
                current = current.cause
            }
            return sawConnectFailure
        }

        internal fun isRetryableHttpCode(code: Int): Boolean =
            code == 429 || code in 500..599

        internal fun decodeBase64(raw: String): ByteArray? {
            val stripped = WHITESPACE_CHARS.replace(raw, "")
            if (stripped.isEmpty()) return null
            val padded = when (stripped.length % 4) {
                0 -> stripped
                2 -> "$stripped=="
                3 -> "$stripped="
                else -> stripped
            }
            return (runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
                ?: runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
                ?: runCatching { Base64.getMimeDecoder().decode(padded) }.getOrNull())
                ?.takeIf { it.isNotEmpty() }
        }

        private fun timeoutMessage(budgetMs: Long): String {
            val timeoutSeconds = (budgetMs + 999L) / 1_000L
            return "MiMo TTS 请求超时（${timeoutSeconds}s 无完整响应）"
        }

        private fun clientForAttemptTimeout(base: OkHttpClient, budgetMs: Long): OkHttpClient {
            // Keep OkHttp timeouts strictly above withTimeout(budgetMs) so coroutine timeout
            // acts as the single deterministic control point without racing OkHttp's callTimeout.
            val backstopMs = budgetMs + OKHTTP_TIMEOUT_BACKSTOP_MS
            val connectMs = minOf(backstopMs, CONNECT_TIMEOUT_CAP_MS)
            return base.newBuilder()
                .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
                .writeTimeout(backstopMs, TimeUnit.MILLISECONDS)
                .readTimeout(backstopMs, TimeUnit.MILLISECONDS)
                .callTimeout(backstopMs, TimeUnit.MILLISECONDS)
                .build()
        }

        private fun isLoopbackHost(host: String): Boolean {
            val normalized = host.trim().lowercase(Locale.ROOT).removeSurrounding("[", "]")
            return normalized == "localhost" ||
                normalized == "127.0.0.1" ||
                normalized == "::1" ||
                normalized == "0:0:0:0:0:0:0:1"
        }

        private fun extractNonStreamingAudio(jsonBody: String): DecodedAudioPayload? {
            val root = runCatching {
                JsonParser.parseString(jsonBody).takeIf { it.isJsonObject }?.asJsonObject
            }.getOrNull() ?: return null
            val choices = root.optJsonArray("choices") ?: return null
            if (choices.size() == 0) return null
            val firstChoice = choices.get(0)?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val audio = firstChoice.optJsonObject("message")?.optJsonObject("audio") ?: return null
            val data = audio.optString("data") ?: return null
            val bytes = decodeBase64(data) ?: return null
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
            val bytes = decodeBase64(data) ?: return null
            return DecodedAudioPayload(bytes = bytes, format = audio.optString("format"))
        }

        private fun JsonObject.optJsonObject(name: String): JsonObject? =
            get(name)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject.optJsonArray(name: String): JsonArray? =
            get(name)?.takeIf { it.isJsonArray }?.asJsonArray

        private fun JsonObject.optString(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive }?.asString
    }
}
