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
        speed = if (controls.speed) speed else 1f,
        pitch = if (controls.pitch) pitch else 1f,
        volume = if (controls.volume) volume else 1f,
        instructions = if (controls.instructions) instructions else "",
    )
}

internal fun Response.requireCloudTtsSuccessful(providerName: String): Response {
    if (isSuccessful) return this
    val detail = body.string().trim().take(2_000)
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
