package io.legado.app.help.readaloud.playback

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.log10

internal class FishAudioCloudTtsProvider(
    private val httpClient: OkHttpClient = cloudTtsHttpClient,
) : CloudTtsProvider {
    override val type = CloudTtsProviderType.FishAudio

    override fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor> {
        require(engine.apiKey.isNotBlank()) { "Fish Audio API Key 不能为空" }
        val baseUrl = endpoint(engine)
        val customEntries = BreezeCloudTtsOptions.parseCustomVoices(engine.optionsJson)
        val selfVoices = fetchModelPages(
            baseUrl = baseUrl,
            apiKey = engine.apiKey,
            filterQuery = "self=true",
            maxPages = MAX_SELF_PAGES,
        )
        val popularVoices = runCatching {
            fetchModelPages(
                baseUrl = baseUrl,
                apiKey = engine.apiKey,
                filterQuery = "sort_by=task_count",
                maxPages = 1,
            )
        }.getOrDefault(emptyList())

        val remoteById = (selfVoices + popularVoices).associateBy(CloudTtsVoiceDescriptor::id)
        val resolvedCustom = customEntries.map { entry ->
            val remote = remoteById[entry.id] ?: fetchSingleModelOrNull(baseUrl, engine.apiKey, entry.id)
            if (remote != null) {
                remote.copy(
                    displayName = entry.name.ifBlank { remote.displayName.ifBlank { entry.id } },
                )
            } else {
                CloudTtsVoiceDescriptor(
                    id = entry.id,
                    displayName = entry.name.ifBlank { entry.id },
                    styles = COMMON_STYLES,
                    supportedModels = SUPPORTED_MODELS,
                    sampleRate = DEFAULT_SAMPLE_RATE,
                )
            }
        }

        val defaultVoice = CloudTtsVoiceDescriptor(
            id = DEFAULT_VOICE_ID,
            displayName = "Fish Audio 默认音色",
            styles = COMMON_STYLES,
            supportedModels = SUPPORTED_MODELS,
            sampleRate = DEFAULT_SAMPLE_RATE,
        )

        return (resolvedCustom + selfVoices + popularVoices + defaultVoice)
            .distinctBy(CloudTtsVoiceDescriptor::id)
    }

    override fun searchVoices(engine: CloudTtsEngine, query: String): List<CloudTtsVoiceDescriptor> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return fetchVoices(engine)
        require(engine.apiKey.isNotBlank()) { "Fish Audio API Key 不能为空" }
        val baseUrl = endpoint(engine)
        val manualEntries = BreezeCloudTtsOptions.parseVoiceEntriesText(trimmed)
        val directIds = manualEntries.filter { looksLikeModelId(it.id) }

        val searched = if (directIds.size <= 1) {
            runCatching {
                fetchModelPages(
                    baseUrl = baseUrl,
                    apiKey = engine.apiKey,
                    filterQuery = "title=${encode(trimmed)}&sort_by=score",
                    maxPages = 1,
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val searchedById = searched.associateBy(CloudTtsVoiceDescriptor::id)
        val directMatches = directIds.map { entry ->
            val remote = searchedById[entry.id] ?: fetchSingleModelOrNull(baseUrl, engine.apiKey, entry.id)
            if (remote != null) {
                remote.copy(displayName = entry.name.ifBlank { remote.displayName.ifBlank { entry.id } })
            } else {
                CloudTtsVoiceDescriptor(
                    id = entry.id,
                    displayName = entry.name.ifBlank { entry.id },
                    styles = COMMON_STYLES,
                    supportedModels = SUPPORTED_MODELS,
                    sampleRate = DEFAULT_SAMPLE_RATE,
                )
            }
        }
        return (directMatches + searched).distinctBy(CloudTtsVoiceDescriptor::id)
    }

    override fun resolveCustomVoices(
        engine: CloudTtsEngine,
        entries: List<BreezeCustomVoiceEntry>,
    ): List<CloudTtsVoiceDescriptor> {
        if (entries.isEmpty()) return emptyList()
        val baseUrl = endpoint(engine)
        return entries.map { entry ->
            val remote = if (engine.apiKey.isNotBlank() && entry.id != DEFAULT_VOICE_ID) {
                fetchSingleModelOrNull(baseUrl, engine.apiKey, entry.id)
            } else {
                null
            }
            if (remote != null) {
                remote.copy(displayName = entry.name.ifBlank { remote.displayName.ifBlank { entry.id } })
            } else {
                CloudTtsVoiceDescriptor(
                    id = entry.id,
                    displayName = entry.name.ifBlank { entry.id },
                    styles = COMMON_STYLES,
                    supportedModels = SUPPORTED_MODELS,
                    sampleRate = DEFAULT_SAMPLE_RATE,
                )
            }
        }
    }

    override fun synthesize(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
    ): CloudTtsAudio {
        require(engine.apiKey.isNotBlank()) { "Fish Audio API Key 不能为空" }
        require(request.text.isNotBlank()) { "朗读文本不能为空" }
        require(request.speed.isFinite() && request.speed in 0.5f..2.0f) {
            "Fish Audio 语速必须在 0.5 到 2.0 之间"
        }
        require(request.volume.isFinite() && request.volume in 0.1f..2.0f) {
            "Fish Audio 音量必须在 0.1 到 2.0 之间"
        }
        val format = request.format.lowercase().ifBlank { "mp3" }
        require(format in FORMATS) { "Fish Audio 不支持音频格式：$format" }

        val model = engine.model.trim().ifBlank { DEFAULT_MODEL }
        require(model != RETIRED_FREE_MODEL) {
            "Fish Audio 已停止 s2.1-pro-free，请在引擎编辑器中选择并保存付费模型 s2.1-pro"
        }
        val options = BreezeCloudTtsOptions.parseJsonObjectOrNull(engine.optionsJson)
        val referenceId = BreezeCloudTtsOptions.normalizeVoiceIdToken(request.voiceId)
            .takeIf { it.isNotBlank() && it != DEFAULT_VOICE_ID }
        val formattedText = applyExpressionTags(request.text, request.style, request.instructions, model)

        val body = JsonObject().apply {
            addProperty("text", formattedText)
            if (referenceId != null) {
                addProperty("reference_id", referenceId)
            }
            addProperty("format", format)
            buildProsody(request, options)?.let { add("prosody", it) }
            applyAdvancedOptions(this, options, format, request.sampleRate)
        }

        val httpRequest = Request.Builder()
            .url("${endpoint(engine)}/v1/tts")
            .header("Authorization", "Bearer ${engine.apiKey}")
            .header("Content-Type", "application/json")
            .header("model", model)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return httpClient.newCall(httpRequest).execute().use { response ->
            val bytes = response.requireCloudTtsSuccessful("Fish Audio").body.bytes()
            require(bytes.isNotEmpty()) { "Fish Audio 没有返回音频数据" }
            val sampleRate = request.sampleRate
                ?: options?.intOrNull("sample_rate")
                ?: if (format == "opus") OPUS_SAMPLE_RATE else DEFAULT_SAMPLE_RATE
            if (format == "pcm") {
                CloudTtsAudio(pcm16MonoToWav(bytes, sampleRate), "wav", sampleRate)
            } else {
                CloudTtsAudio(bytes, format, sampleRate)
            }
        }
    }

    private fun buildProsody(
        request: CloudTtsSynthesisRequest,
        options: JsonObject?,
    ): JsonObject? {
        val normalizeLoudness = options?.run { BreezeCloudTtsOptions.run { booleanOrNull("normalize_loudness") } }
        val hasCustomSpeed = request.speed != 1f
        val hasCustomVolume = request.volume != 1f
        if (!hasCustomSpeed && !hasCustomVolume && normalizeLoudness == null) return null
        val volumeDb = linearVolumeToDb(request.volume)
        return JsonObject().apply {
            addProperty("speed", request.speed.toCleanNumber())
            addProperty("volume", volumeDb)
            if (normalizeLoudness != null) {
                addProperty("normalize_loudness", normalizeLoudness)
            }
        }
    }

    private fun applyAdvancedOptions(
        body: JsonObject,
        options: JsonObject?,
        format: String,
        requestSampleRate: Int?,
    ) {
        val sampleRate = requestSampleRate ?: options?.intOrNull("sample_rate")
        if (sampleRate != null) {
            body.addProperty("sample_rate", sampleRate)
        }
        if (options == null) return
        options.run {
            BreezeCloudTtsOptions.run {
                floatOrNull("temperature")?.let { value ->
                    require(value in 0f..1f) { "Fish Audio temperature 必须在 0.0 到 1.0 之间" }
                    body.addProperty("temperature", value.toCleanNumber())
                }
                floatOrNull("top_p")?.let { value ->
                    require(value in 0f..1f) { "Fish Audio top_p 必须在 0.0 到 1.0 之间" }
                    body.addProperty("top_p", value.toCleanNumber())
                }
                stringOrEmpty("latency").trim().takeIf(String::isNotEmpty)?.let { value ->
                    require(value in LATENCY_OPTIONS) { "Fish Audio latency 仅支持 low、normal、balanced" }
                    body.addProperty("latency", value)
                }
                booleanOrNull("normalize")?.let { body.addProperty("normalize", it) }
                stringOrEmpty("language").trim().takeIf(String::isNotEmpty)?.let {
                    body.addProperty("language", it)
                }
                intOrNull("chunk_length")?.let { value ->
                    require(value in 100..300) { "Fish Audio chunk_length 必须在 100 到 300 之间" }
                    body.addProperty("chunk_length", value)
                }
                floatOrNull("repetition_penalty")?.let { value ->
                    body.addProperty("repetition_penalty", value.toCleanNumber())
                }
                if (format == "mp3") {
                    intOrNull("mp3_bitrate")?.let { body.addProperty("mp3_bitrate", it) }
                }
                if (format == "opus") {
                    intOrNull("opus_bitrate")?.let { body.addProperty("opus_bitrate", it) }
                }
            }
        }
    }

    private fun applyExpressionTags(
        text: String,
        style: String,
        instructions: String,
        model: String,
    ): String {
        val isLegacyS1 = model.equals("s1", ignoreCase = true)
        val styleTag = style.trim()
            .removeSurrounding("[", "]")
            .removeSurrounding("(", ")")
            .let(::normalizeExpressionTag)
        val instructionTags = TAG_EXTRACT_REGEX.findAll(instructions)
            .mapNotNull { normalizeExpressionTag(it.groupValues[1]) }
            .toList()
        val formattedTags = buildList {
            if (styleTag != null) add(styleTag)
            addAll(instructionTags)
        }
            .distinct()
            .joinToString(" ") { tag ->
                if (isLegacyS1) {
                    val s1Tag = if (tag == "whisper") "whispering" else tag
                    "($s1Tag)"
                } else {
                    "[$tag]"
                }
            }
        return if (formattedTags.isEmpty()) text else "$formattedTags $text"
    }

    private fun normalizeExpressionTag(raw: String): String? {
        val normalized = raw.trim().lowercase()
        val canonical = if (normalized == "whispering") "whisper" else normalized
        return canonical.takeIf { it in ALLOWED_EXPRESSION_TAGS }
    }

    private fun fetchModelPages(
        baseUrl: String,
        apiKey: String,
        filterQuery: String,
        maxPages: Int,
    ): List<CloudTtsVoiceDescriptor> {
        val result = mutableListOf<CloudTtsVoiceDescriptor>()
        var page = 1
        var hasMore: Boolean
        do {
            val query = buildList {
                if (filterQuery.isNotBlank()) add(filterQuery)
                add("page_size=$PAGE_SIZE")
                add("page_number=$page")
            }.joinToString("&")
            val request = Request.Builder()
                .url("$baseUrl/model?$query")
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            val root = httpClient.newCall(request).execute().use { response ->
                val text = response.requireCloudTtsSuccessful("Fish Audio").body.string()
                JsonParser.parseString(text).asJsonObject
            }
            val items = BreezeCloudTtsOptions.run { root.getAsJsonArrayOrNull("items") }
            var pageItemsCount = 0
            items?.forEach { element ->
                if (element.isJsonObject) {
                    pageItemsCount++
                    parseModelObject(element.asJsonObject)?.let(result::add)
                }
            }
            hasMore = BreezeCloudTtsOptions.run { root.booleanOrNull("has_more") }
                ?: (pageItemsCount >= PAGE_SIZE)
            page++
        } while (hasMore && page <= maxPages)
        return result
    }

    private fun fetchSingleModelOrNull(
        baseUrl: String,
        apiKey: String,
        modelId: String,
    ): CloudTtsVoiceDescriptor? = runCatching {
        val request = Request.Builder()
            .url("$baseUrl/model/${encodePathSegment(modelId)}")
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val obj = JsonParser.parseString(response.body.string()).asJsonObject
            parseModelObject(obj)
        }
    }.getOrNull()

    private fun parseModelObject(model: JsonObject): CloudTtsVoiceDescriptor? =
        BreezeCloudTtsOptions.run {
            val type = model.stringOrEmpty("type").trim()
            if (type.isNotEmpty() && !type.equals("tts", ignoreCase = true)) return null
            val id = model.stringOrEmpty("_id").trim()
            if (id.isEmpty()) return null
            val title = model.stringOrEmpty("title").trim().ifBlank { id }
            val languages = model.getAsJsonArrayOrNull("languages")
                ?.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
            CloudTtsVoiceDescriptor(
                id = id,
                displayName = title,
                locale = languages.joinToString(", "),
                styles = COMMON_STYLES,
                supportedModels = SUPPORTED_MODELS,
                sampleRate = DEFAULT_SAMPLE_RATE,
            )
        }

    internal fun endpoint(engine: CloudTtsEngine): String {
        val raw = engine.baseUrl.trim().trimEnd('/')
        if (raw.isEmpty()) return DEFAULT_BASE_URL
        return raw.replace(TTS_OR_V1_SUFFIX_REGEX, "").trimEnd('/')
    }

    private fun looksLikeModelId(value: String): Boolean =
        MODEL_ID_REGEX.matches(value.trim())

    private fun linearVolumeToDb(linear: Float): BigDecimal {
        if (linear == 1f) return BigDecimal.ZERO
        val db = (20.0 * log10(linear.toDouble())).coerceIn(-20.0, 20.0)
        return BigDecimal.valueOf(db).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros()
    }

    private fun JsonObject.intOrNull(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive && !it.isJsonNull }
            ?.let { runCatching { it.asInt }.getOrNull() }

    private fun Float.toCleanNumber(): BigDecimal = BigDecimal(toString()).stripTrailingZeros()

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun encodePathSegment(value: String): String =
        encode(value).replace("+", "%20")

    internal companion object {
        const val DEFAULT_BASE_URL = "https://api.fish.audio"
        const val DEFAULT_MODEL = "s2.1-pro"
        const val RETIRED_FREE_MODEL = "s2.1-pro-free"
        const val DEFAULT_VOICE_ID = "__fish_default__"
        private const val DEFAULT_SAMPLE_RATE = 44_100
        private const val OPUS_SAMPLE_RATE = 48_000
        private const val PAGE_SIZE = 100
        private const val MAX_SELF_PAGES = 5
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val FORMATS = setOf("mp3", "wav", "opus", "pcm")
        private val LATENCY_OPTIONS = setOf("low", "normal", "balanced")
        private val SUPPORTED_MODELS = listOf("s2.1-pro", "s2-pro", "drama-3", "s3-pro", "s1")
        private val COMMON_STYLES = listOf(
            "happy", "sad", "angry", "excited", "calm", "whisper", "surprised", "scared", "disgusted",
        )
        private val ALLOWED_EXPRESSION_TAGS = COMMON_STYLES.mapTo(linkedSetOf()) { it.lowercase() }
        private val TTS_OR_V1_SUFFIX_REGEX = Regex("(?:/v1(?:/tts)?|/model(?:/.*)?)$", RegexOption.IGNORE_CASE)
        private val MODEL_ID_REGEX = Regex("^[a-fA-F0-9]{24,64}$")
        private val TAG_EXTRACT_REGEX = Regex("[\\[\\(]([^\\]\\)]+)[\\]\\)]")
    }
}
