package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.help.http.okHttpClient
import okhttp3.OkHttpClient
import okhttp3.Response
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

internal interface CloudTtsProvider {
    val type: CloudTtsProviderType
    fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor>
    fun searchVoices(engine: CloudTtsEngine, query: String): List<CloudTtsVoiceDescriptor> =
        fetchVoices(engine).filter { voice ->
            query.isBlank() ||
                voice.displayName.contains(query, ignoreCase = true) ||
                voice.locale.contains(query, ignoreCase = true) ||
                voice.id.contains(query, ignoreCase = true)
        }
    fun resolveCustomVoices(
        engine: CloudTtsEngine,
        entries: List<BreezeCustomVoiceEntry>,
    ): List<CloudTtsVoiceDescriptor> = entries.map { entry ->
        CloudTtsVoiceDescriptor(id = entry.id, displayName = entry.name.ifBlank { entry.id })
    }
    fun synthesize(engine: CloudTtsEngine, request: CloudTtsSynthesisRequest): CloudTtsAudio

    suspend fun synthesizeSuspend(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
    ): CloudTtsAudio = synthesize(engine, request)
}

internal class CloudTtsProviderRegistry(
    providers: List<CloudTtsProvider> = listOf(
        OpenAiCloudTtsProvider(),
        GeminiCloudTtsProvider(),
        MimoCloudTtsProvider(),
        BreezeCloudTtsProvider(),
        FishAudioCloudTtsProvider(),
        AzureSpeechCloudTtsProvider(),
        AlibabaCloudTtsProvider(),
        AwsPollyCloudTtsProvider(),
        VolcengineCloudTtsProvider(),
    ),
) {
    private val providersByType = providers.associateBy(CloudTtsProvider::type)

    fun get(type: CloudTtsProviderType): CloudTtsProvider =
        providersByType[type] ?: error("不支持的云 TTS 引擎：${type.storageValue}")
}

internal val cloudTtsHttpClient: OkHttpClient by lazy {
    okHttpClient.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
}

/**
 * Sanitizes and truncates cloud TTS error text so Authorization Bearer tokens, api-key headers,
 * and key prefixes (`sk-` / `tp-` / `ttp-`) are never leaked into logs or user-facing messages.
 *
 * All regexes avoid Android ICU4C character-class hazards (`[:`, `:]`, `--`, `&&`).
 */
internal object CloudTtsErrorSanitizer {
    private val SENSITIVE_BEARER = Regex("""(?i)Bearer\s+[A-Za-z0-9:._\-+=/]+""")
    private val SENSITIVE_HEADER_KEY = Regex("""(?i)(api[-_]?key["']?\s*(?:=|:)\s*["']?)[A-Za-z0-9:._\-+=/]+""")
    private val SENSITIVE_PREFIX_KEY = Regex("""(?i)\b(?:sk|ttp|tp)-[A-Za-z0-9_\-]{4,}""")
    private val WHITESPACE = Regex("""\s+""")

    fun sanitize(raw: String?, maxLen: Int = 240): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        val limit = maxLen.coerceAtLeast(1)
        return runCatching {
            text
                .replace(SENSITIVE_BEARER, "Bearer ***")
                .replace(SENSITIVE_HEADER_KEY, "$1***")
                .replace(SENSITIVE_PREFIX_KEY, "***")
                .replace(WHITESPACE, " ")
                .trim()
                .take(limit)
        }.getOrElse {
            text.take(limit)
        }
    }
}

internal fun Response.requireCloudTtsSuccessful(providerName: String): Response {
    if (isSuccessful) return this
    val rawBody = runCatching { body.string() }.getOrDefault("")
    val detail = CloudTtsErrorSanitizer.sanitize(rawBody)
    val suffix = detail.takeIf(String::isNotBlank)?.let { "：$it" }.orEmpty()
    error("$providerName 请求失败：HTTP $code$suffix")
}

internal fun String.escapeXml(): String = buildString(length) {
    this@escapeXml.forEach { char ->
        append(when (char) {
            '&' -> "&amp;"
            '<' -> "&lt;"
            '>' -> "&gt;"
            '\"' -> "&quot;"
            '\'' -> "&apos;"
            else -> char
        })
    }
}

internal fun pcm16MonoToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
    val output = ByteBuffer.allocate(WAV_HEADER_SIZE + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
    output.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray())
    output.put("fmt ".toByteArray()).putInt(16).putShort(1.toShort()).putShort(1.toShort())
    output.putInt(sampleRate).putInt(sampleRate * 2).putShort(2.toShort()).putShort(16.toShort())
    output.put("data".toByteArray()).putInt(pcm.size).put(pcm)
    return output.array()
}

private const val WAV_HEADER_SIZE = 44
