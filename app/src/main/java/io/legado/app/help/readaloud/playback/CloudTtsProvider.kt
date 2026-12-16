package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.domain.model.readaloud.profile
import io.legado.app.help.http.okHttpClient
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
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

    /**
     * 直接把 WAV 边收边写进 [output]；返回 false 表示不支持，调用方回落 [synthesize]。
     * 只有目标格式为 wav 时才会被调用。写入方负责在异常时清掉半截文件。
     *
     * 预留的扩展点：内置 provider 目前均未覆盖，统一返回 false，
     * 合成仍走 [synthesize] 整段拿到音频后落盘，起播要等整段合成完成。
     */
    fun streamTo(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
        output: File,
    ): Boolean = false

    /**
     * 挂起式合成入口：给需要自行调度线程、超时与重试的 provider 留的扩展点。
     * 默认直接转 [synthesize]，存量 provider 不需要改。
     */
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
 * 把旧配置里残留的、当前引擎吃不下的值归一到中性值。
 * 界面已按能力位隐藏控件，但历史配置与导入数据仍可能带着这些值。
 */
internal fun CloudTtsSynthesisRequest.normalizedFor(
    provider: CloudTtsProviderType,
): CloudTtsSynthesisRequest {
    val profile = provider.profile
    val controls = profile.controls
    val format = format.lowercase()
        .takeIf { it.isNotBlank() && it in profile.audioFormats }
        ?: profile.audioFormats.first()
    return copy(
        format = format,
        speed = if (controls.speed) speed.coerceIn(profile.speedRange) else 1f,
        pitch = if (controls.pitch) pitch else 1f,
        volume = if (controls.volume) volume else 1f,
        instructions = if (controls.instructions) instructions else "",
    )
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
    // 保留状态码与 Retry-After，交给 TtsFailure / TtsRetryPolicy 分类：
    // 压成一句普通字符串的话，429 退避、鉴权/参数错误不重试、审核拦截都会失效。
    throw TtsHttpStatusException(
        code = code,
        retryAfterSeconds = parseRetryAfterSeconds(header("Retry-After")),
        bodyHead = listOf(providerName, detail).filter { it.isNotBlank() }.joinToString("："),
    )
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
    val header = wavHeader(pcm.size, sampleRate)
    return ByteArray(header.size + pcm.size).also { output ->
        System.arraycopy(header, 0, output, 0, header.size)
        System.arraycopy(pcm, 0, output, header.size, pcm.size)
    }
}
