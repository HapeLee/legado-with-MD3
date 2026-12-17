package io.legado.app.domain.model.readaloud

data class CloudTtsEngine(
    val id: String,
    val name: String,
    val provider: CloudTtsProviderType,
    val baseUrl: String = "",
    val apiKey: String = "",
    val secretKey: String = "",
    val region: String = "",
    val appId: String = "",
    val model: String = "",
    val optionsJson: String = "{}",
    /** 单引擎合成并发上限；0 = 不设上限。 */
    val maxConcurrency: Int = 0,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

enum class CloudTtsProviderType(val storageValue: String) {
    OpenAiSpeech("openai_speech"),
    GeminiTts("gemini_tts"),
    Mimo("mimo"),
    BreezeTts("breeze_tts"),
    FishAudio("fish_audio"),
    AzureSpeech("azure_speech"),
    AlibabaCloud("alibaba_cloud"),
    AwsPolly("aws_polly"),
    Volcengine("volcengine");

    companion object {
        fun fromStorage(value: String): CloudTtsProviderType =
            entries.firstOrNull { it.storageValue == value } ?: Mimo
    }
}

/**
 * 一家 provider 真正吃得下哪些控制参数。
 *
 * 判据是合成实现里有没有把这个值写进请求，不是厂商文档是否支持；声明为 false 的项
 * 既不渲染输入框，也不会被送进请求。
 */
data class CloudTtsControlCapabilities(
    val speed: Boolean = false,
    val pitch: Boolean = false,
    val volume: Boolean = false,
    val instructions: Boolean = false,
    /**
     * 是否为时间锚点（字词边界）扩展点。
     * 内置 provider 目前均未实现，声明为 true 前需要 provider 返回有效的 [CloudTtsAudio.boundaries]；
     * 当前朗读时间轴只按字符比例估算，不读取该字段。
     */
    val boundaries: Boolean = false,
)

/**
 * 单句内的时间边界，用于按真实播放进度高亮而不是按字符比例反推。
 *
 * 预留的扩展点：内置 provider 目前不产出该数据，[CloudTtsAudio.boundaries] 恒为空。
 */
data class CloudTtsBoundary(
    val offsetInText: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String = "",
)

data class CloudTtsProviderProfile(
    val displayName: String,
    val defaultModel: String = "",
    val apiKeyLabel: String = "API Key",
    val modelLabel: String = "模型",
    val modelOptions: List<String> = emptyList(),
    val regionOptions: List<String> = emptyList(),
    val audioFormats: List<String> = listOf("mp3"),
    val voiceCatalogType: CloudTtsVoiceCatalogType = CloudTtsVoiceCatalogType.BuiltIn,
    val controls: CloudTtsControlCapabilities = CloudTtsControlCapabilities(),
    /**
     * 该 provider 实际接受的 speed 区间；provider 的 `require` 校验必须落在这个区间内，
     * 合成前由 [CloudTtsSynthesisRequest.normalizedFor] 统一夹取，不能等到发请求时才抛。
     */
    val speedRange: ClosedFloatingPointRange<Float> = 0.1f..8f,
    /** provider 是否真的读取 engine.model；为 false 时不渲染模型输入框。 */
    val modelInputEnabled: Boolean = true,
)

enum class CloudTtsVoiceCatalogType {
    BuiltIn,
    Remote,
    Partial,
}

val CloudTtsProviderType.profile: CloudTtsProviderProfile
    get() = when (this) {
        CloudTtsProviderType.OpenAiSpeech -> CloudTtsProviderProfile(
            displayName = "OpenAI Speech",
            defaultModel = "gpt-4o-mini-tts",
            modelOptions = listOf(
                "gpt-4o-mini-tts",
                "gpt-4o-mini-tts-2025-12-15",
                "tts-1",
                "tts-1-hd",
            ),
            audioFormats = listOf("mp3", "opus", "aac", "flac", "wav", "pcm"),
            controls = CloudTtsControlCapabilities(speed = true, instructions = true),
            speedRange = 0.25f..4f,
        )
        CloudTtsProviderType.GeminiTts -> CloudTtsProviderProfile(
            displayName = "Google Gemini TTS",
            defaultModel = "gemini-3.1-flash-tts-preview",
            modelOptions = listOf(
                "gemini-3.1-flash-tts-preview",
                "gemini-2.5-flash-preview-tts",
                "gemini-2.5-pro-preview-tts",
            ),
            audioFormats = listOf("wav"),
            controls = CloudTtsControlCapabilities(instructions = true),
        )
        CloudTtsProviderType.Mimo -> CloudTtsProviderProfile(
            displayName = "Xiaomi MiMo",
            defaultModel = "mimo-v2.5-tts",
            audioFormats = listOf("mp3"),
            controls = CloudTtsControlCapabilities(instructions = true),
        )
        CloudTtsProviderType.BreezeTts -> CloudTtsProviderProfile(
            displayName = "Breeze TTS",
            defaultModel = "breeze-tts-2",
            modelOptions = listOf(
                "breeze-tts-2",
                "breeze-tts-2-multilingual",
            ),
            audioFormats = listOf("mp3", "wav", "aac", "opus", "flac", "pcm"),
            voiceCatalogType = CloudTtsVoiceCatalogType.Remote,
            controls = CloudTtsControlCapabilities(speed = true, volume = true, instructions = true),
            speedRange = 0.5f..2f,
        )
        CloudTtsProviderType.FishAudio -> CloudTtsProviderProfile(
            displayName = "Fish Audio",
            defaultModel = "s2.1-pro",
            modelOptions = listOf(
                "s2.1-pro",
                "s2-pro",
                "drama-3",
                "s3-pro",
                "s1",
            ),
            audioFormats = listOf("mp3", "wav", "opus", "pcm"),
            voiceCatalogType = CloudTtsVoiceCatalogType.Remote,
            controls = CloudTtsControlCapabilities(speed = true, volume = true, instructions = true),
            speedRange = 0.5f..2f,
        )
        CloudTtsProviderType.AzureSpeech -> CloudTtsProviderProfile(
            displayName = "Microsoft Azure Speech",
            apiKeyLabel = "Speech Key",
            modelLabel = "模型（可选）",
            regionOptions = listOf(
                "eastasia", "southeastasia", "australiaeast", "northeurope", "westeurope",
                "eastus", "eastus2", "southcentralus", "westus2", "westus3",
                "japaneast", "koreacentral", "centralindia",
            ),
            audioFormats = listOf("mp3", "wav", "ogg"),
            voiceCatalogType = CloudTtsVoiceCatalogType.Remote,
            controls = CloudTtsControlCapabilities(speed = true, pitch = true, volume = true),
            modelInputEnabled = false,
        )
        CloudTtsProviderType.AlibabaCloud -> CloudTtsProviderProfile(
            displayName = "Alibaba Cloud Model Studio",
            defaultModel = "qwen3-tts-flash",
            modelOptions = listOf("qwen3-tts-flash", "qwen3-tts-instruct-flash"),
            audioFormats = listOf("wav"),
            voiceCatalogType = CloudTtsVoiceCatalogType.Partial,
            controls = CloudTtsControlCapabilities(instructions = true),
        )
        CloudTtsProviderType.AwsPolly -> CloudTtsProviderProfile(
            displayName = "Amazon Polly",
            defaultModel = "neural",
            apiKeyLabel = "Access Key ID",
            modelLabel = "合成引擎",
            modelOptions = listOf("standard", "neural", "long-form", "generative"),
            regionOptions = listOf(
                "us-east-1", "us-east-2", "us-west-2", "ca-central-1",
                "eu-central-1", "eu-west-1", "eu-west-2", "eu-west-3",
                "ap-south-1", "ap-southeast-1", "ap-southeast-2",
                "ap-northeast-1", "ap-northeast-2",
            ),
            audioFormats = listOf("mp3", "ogg_vorbis", "wav"),
            voiceCatalogType = CloudTtsVoiceCatalogType.Remote,
        )
        CloudTtsProviderType.Volcengine -> CloudTtsProviderProfile(
            displayName = "Volcengine Speech",
            apiKeyLabel = "Access Token",
            modelLabel = "模型（可选）",
            audioFormats = listOf("mp3", "ogg_opus", "wav", "pcm"),
            voiceCatalogType = CloudTtsVoiceCatalogType.Partial,
            controls = CloudTtsControlCapabilities(speed = true, pitch = true, volume = true),
            speedRange = 0.2f..3f,
            modelInputEnabled = false,
        )
    }

data class CloudTtsVoiceDescriptor(
    val id: String,
    val displayName: String,
    val locale: String = "",
    val gender: String = "",
    val styles: List<String> = emptyList(),
    val roles: List<String> = emptyList(),
    val supportedModels: List<String> = emptyList(),
    val sampleRate: Int? = null,
)

data class CloudTtsSynthesisRequest(
    val text: String,
    val voiceId: String,
    val locale: String = "",
    val style: String = "",
    val role: String = "",
    val instructions: String = "",
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val volume: Float = 1f,
    val format: String = "mp3",
    val sampleRate: Int? = null,
)

data class CloudTtsAudio(
    val bytes: ByteArray,
    val format: String,
    val sampleRate: Int? = null,
    /** 时间锚点扩展点，见 [CloudTtsBoundary]；内置 provider 目前恒返回空列表。 */
    val boundaries: List<CloudTtsBoundary> = emptyList(),
)
