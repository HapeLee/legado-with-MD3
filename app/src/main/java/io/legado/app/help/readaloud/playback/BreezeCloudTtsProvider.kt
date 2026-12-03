package io.legado.app.help.readaloud.playback

import com.google.gson.JsonArray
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
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal data class BreezeCustomVoiceEntry(
    val id: String,
    val name: String = "",
)

internal object BreezeCloudTtsOptions {
    private const val KEY_CUSTOM_VOICES = "custom_voices"
    private const val KEY_VOICES_FALLBACK = "voices"
    private const val KEY_VOICE_IDS_FALLBACK = "voice_ids"
    private val LINE_SEPARATORS = Regex("[\\r\\n,;，；]+")

    /**
     * 解析用户在多行文本框或手动音色框填写的多个 `voc` 条目。
     * 支持纯 ID（`voc_xxx`）以及带别名（`旁白=voc_xxx`、`旁白:voc_xxx`、`voc_xxx=旁白`）。
     */
    fun parseVoiceEntriesText(text: String): List<BreezeCustomVoiceEntry> {
        if (text.isBlank()) return emptyList()
        return text.split(LINE_SEPARATORS)
            .mapNotNull(::parseSingleToken)
            .distinctBy { it.id }
    }

    private fun parseSingleToken(raw: String): BreezeCustomVoiceEntry? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val fishMatch = FISH_MODEL_URL_REGEX.find(trimmed)
        if (fishMatch != null) {
            val id = fishMatch.groupValues.getOrNull(1)?.trim().orEmpty()
            if (id.isBlank()) return null
            val beforeUrl = trimmed.substring(0, fishMatch.range.first).trim()
            val beforeSeparator = beforeUrl.lastIndexOfAny(charArrayOf('=', ':', '：'))
            if (beforeSeparator > 0) {
                return BreezeCustomVoiceEntry(id, beforeUrl.substring(0, beforeSeparator).trim())
            }
            val afterUrl = trimmed.substring(fishMatch.range.last + 1).trim()
            val suffixAlias = if (afterUrl.startsWith("=") || afterUrl.startsWith(":")) {
                afterUrl.substring(1).trim()
            } else {
                ""
            }
            return BreezeCustomVoiceEntry(id, suffixAlias)
        }
        val separatorIndex = findAliasSeparatorIndex(trimmed)
        if (separatorIndex <= 0 || separatorIndex >= trimmed.lastIndex) {
            return BreezeCustomVoiceEntry(id = normalizeVoiceIdToken(trimmed))
        }
        val left = trimmed.substring(0, separatorIndex).trim()
        val right = trimmed.substring(separatorIndex + 1).trim()
        if (left.isEmpty() || right.isEmpty()) {
            return BreezeCustomVoiceEntry(id = normalizeVoiceIdToken(left.ifEmpty { right }))
        }
        return if (left.startsWith("voc_", ignoreCase = true) &&
            !right.startsWith("voc_", ignoreCase = true)
        ) {
            BreezeCustomVoiceEntry(id = normalizeVoiceIdToken(left), name = right)
        } else {
            BreezeCustomVoiceEntry(id = normalizeVoiceIdToken(right), name = left)
        }
    }

    private fun findAliasSeparatorIndex(value: String): Int {
        if (FISH_MODEL_URL_REGEX.containsMatchIn(value)) return -1
        val equalsIndex = value.indexOf('=')
        if (equalsIndex > 0) return equalsIndex
        for (i in value.indices) {
            val ch = value[i]
            if (ch == '：') return i
            if (ch == ':') {
                val isUrlScheme = i + 2 < value.length && value[i + 1] == '/' && value[i + 2] == '/'
                if (!isUrlScheme) return i
            }
        }
        return -1
    }

    /**
     * 兼容直接粘贴 Fish Audio 分享链接（如 `https://fish.audio/m/ca3007f96ae7499ab87d27ea3599956a`），
     * 自动提取其中的 `reference_id`。
     */
    internal fun normalizeVoiceIdToken(raw: String): String {
        val trimmed = raw.trim()
        val match = FISH_MODEL_URL_REGEX.find(trimmed)
        return match?.groupValues?.getOrNull(1)?.trim()?.takeIf(String::isNotEmpty) ?: trimmed
    }

    private val FISH_MODEL_URL_REGEX = Regex("(?:https?://)?(?:www\\.)?fish\\.audio/m/([^/?#\\s]+)", RegexOption.IGNORE_CASE)

    fun parseCustomVoices(optionsJson: String): List<BreezeCustomVoiceEntry> {
        val root = parseJsonObjectOrNull(optionsJson) ?: return emptyList()
        val array = root.getAsJsonArrayOrNull(KEY_CUSTOM_VOICES)
            ?: root.getAsJsonArrayOrNull(KEY_VOICES_FALLBACK)
            ?: root.getAsJsonArrayOrNull(KEY_VOICE_IDS_FALLBACK)
            ?: return emptyList()
        return buildList {
            for (element in array) {
                when {
                    element.isJsonPrimitive -> {
                        parseSingleToken(element.asString)?.let(::add)
                    }

                    element.isJsonObject -> {
                        val obj = element.asJsonObject
                        val id = BreezeCloudTtsOptions.normalizeVoiceIdToken(
                            obj.stringOrEmpty("id").ifBlank { obj.stringOrEmpty("voice_id") }
                        ).trim()
                        val name = obj.stringOrEmpty("name").trim()
                        if (id.isNotEmpty()) add(BreezeCustomVoiceEntry(id = id, name = name))
                    }
                }
            }
        }.distinctBy { it.id }
    }

    fun formatCustomVoicesText(optionsJson: String): String =
        parseCustomVoices(optionsJson).joinToString("\n") { entry ->
            if (entry.name.isBlank() || entry.name == entry.id) {
                entry.id
            } else {
                "${entry.name}=${entry.id}"
            }
        }

    fun updateCustomVoices(optionsJson: String, customVoicesText: String): String {
        val root = parseJsonObjectOrNull(optionsJson) ?: JsonObject()
        val entries = parseVoiceEntriesText(customVoicesText)
        root.remove(KEY_VOICES_FALLBACK)
        root.remove(KEY_VOICE_IDS_FALLBACK)
        if (entries.isEmpty()) {
            root.remove(KEY_CUSTOM_VOICES)
        } else {
            val array = JsonArray()
            entries.forEach { entry ->
                val item = JsonObject().apply {
                    addProperty("id", entry.id)
                    if (entry.name.isNotBlank()) {
                        addProperty("name", entry.name)
                    }
                }
                array.add(item)
            }
            root.add(KEY_CUSTOM_VOICES, array)
        }
        return if (root.entrySet().isEmpty()) "{}" else root.toString()
    }

    internal fun parseJsonObjectOrNull(json: String): JsonObject? =
        runCatching {
            if (json.isBlank()) null else JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull()

    internal fun JsonObject.getAsJsonArrayOrNull(key: String): JsonArray? =
        get(key)?.takeIf(JsonElement::isJsonArray)?.asJsonArray

    internal fun JsonObject.stringOrEmpty(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive && !it.isJsonNull }?.asString.orEmpty()

    internal fun JsonObject.floatOrNull(key: String): Float? =
        get(key)?.takeIf { it.isJsonPrimitive && !it.isJsonNull }
            ?.let { runCatching { it.asFloat }.getOrNull() }

    internal fun JsonObject.booleanOrNull(key: String): Boolean? =
        get(key)?.takeIf { it.isJsonPrimitive && !it.isJsonNull }
            ?.let { runCatching { it.asBoolean }.getOrNull() }
}

internal class BreezeCloudTtsProvider(
    private val httpClient: OkHttpClient = cloudTtsHttpClient,
) : CloudTtsProvider {
    override val type = CloudTtsProviderType.BreezeTts

    override fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor> {
        require(engine.apiKey.isNotBlank()) { "Breeze API Key 不能为空" }
        val baseUrl = endpoint(engine)
        val customEntries = BreezeCloudTtsOptions.parseCustomVoices(engine.optionsJson)
        val personalVoices = fetchVoicePages(baseUrl, engine.apiKey, "voice_type=personal")
        val favoritedVoices = runCatching {
            fetchVoicePages(baseUrl, engine.apiKey, "favorites_only=true")
        }.getOrDefault(emptyList())
        val defaultVoices = runCatching {
            fetchVoicePages(
                baseUrl = baseUrl,
                apiKey = engine.apiKey,
                filterQuery = "voice_type=default&sort=trend",
                maxPages = 1,
            )
        }.getOrDefault(emptyList())

        val remoteById = (personalVoices + favoritedVoices + defaultVoices)
            .associateBy(CloudTtsVoiceDescriptor::id)

        val resolvedCustom = customEntries.map { entry ->
            val remote = remoteById[entry.id] ?: fetchSingleVoiceOrNull(baseUrl, engine.apiKey, entry.id)
            if (remote != null) {
                remote.copy(
                    displayName = entry.name.ifBlank { remote.displayName.ifBlank { entry.id } },
                )
            } else {
                CloudTtsVoiceDescriptor(
                    id = entry.id,
                    displayName = entry.name.ifBlank { entry.id },
                    sampleRate = SAMPLE_RATE,
                )
            }
        }

        return (resolvedCustom + personalVoices + favoritedVoices + defaultVoices)
            .distinctBy(CloudTtsVoiceDescriptor::id)
    }

    override fun searchVoices(engine: CloudTtsEngine, query: String): List<CloudTtsVoiceDescriptor> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return fetchVoices(engine)
        require(engine.apiKey.isNotBlank()) { "Breeze API Key 不能为空" }
        val baseUrl = endpoint(engine)
        val manualEntries = BreezeCloudTtsOptions.parseVoiceEntriesText(trimmed)
            .filter { it.id.startsWith("voc_", ignoreCase = true) }

        val searched = if (manualEntries.size <= 1) {
            runCatching {
                fetchVoicePages(
                    baseUrl = baseUrl,
                    apiKey = engine.apiKey,
                    filterQuery = "search=${encode(trimmed)}",
                    maxPages = 1,
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val searchedById = searched.associateBy(CloudTtsVoiceDescriptor::id)
        val directMatches = manualEntries.map { entry ->
            val remote = searchedById[entry.id] ?: fetchSingleVoiceOrNull(baseUrl, engine.apiKey, entry.id)
            if (remote != null) {
                remote.copy(displayName = entry.name.ifBlank { remote.displayName.ifBlank { entry.id } })
            } else {
                CloudTtsVoiceDescriptor(
                    id = entry.id,
                    displayName = entry.name.ifBlank { entry.id },
                    sampleRate = SAMPLE_RATE,
                )
            }
        }
        return (directMatches + searched).distinctBy(CloudTtsVoiceDescriptor::id)
    }

    /**
     * 解析引擎自定义 `voc` 列表的展示信息（不拉取公共目录，专供保存引擎时快速同步音色预设）。
     */
    override fun resolveCustomVoices(
        engine: CloudTtsEngine,
        entries: List<BreezeCustomVoiceEntry>,
    ): List<CloudTtsVoiceDescriptor> {
        if (entries.isEmpty()) return emptyList()
        val baseUrl = endpoint(engine)
        return entries.map { entry ->
            val remote = if (engine.apiKey.isNotBlank()) {
                fetchSingleVoiceOrNull(baseUrl, engine.apiKey, entry.id)
            } else {
                null
            }
            if (remote != null) {
                remote.copy(displayName = entry.name.ifBlank { remote.displayName.ifBlank { entry.id } })
            } else {
                CloudTtsVoiceDescriptor(
                    id = entry.id,
                    displayName = entry.name.ifBlank { entry.id },
                    sampleRate = SAMPLE_RATE,
                )
            }
        }
    }

    override fun synthesize(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
    ): CloudTtsAudio {
        require(engine.apiKey.isNotBlank()) { "Breeze API Key 不能为空" }
        require(request.voiceId.isNotBlank()) { "Breeze 音色不能为空" }
        require(request.text.isNotBlank()) { "朗读文本不能为空" }
        require(request.speed.isFinite() && request.speed in 0.5f..2.0f) {
            "Breeze TTS 语速必须在 0.5 到 2.0 之间"
        }
        require(request.volume.isFinite() && request.volume in 0.01f..2.0f) {
            "Breeze TTS 音量必须在 0.01 到 2.0 之间"
        }
        val format = request.format.lowercase().ifBlank { "mp3" }
        require(format in FORMATS) { "Breeze TTS 不支持音频格式：$format" }
        require(request.text.length <= MAX_TEXT_LENGTH || format !in UNSUPPORTED_LONG_TEXT_FORMATS) {
            "Breeze TTS 的 $format 格式单次最多支持 1,000 个字符；请改用 mp3、wav、aac 或 pcm 以自动分段"
        }

        val chunks = if (request.text.length > MAX_TEXT_LENGTH && format in CHUNKABLE_FORMATS) {
            splitLongText(request.text, CHUNK_TARGET_LENGTH)
        } else {
            listOf(request.text)
        }

        if (chunks.size == 1) {
            val bytes = requestAudioChunk(engine, request, chunks.single(), format)
            return if (format == "pcm") {
                CloudTtsAudio(pcm16MonoToWav(bytes, SAMPLE_RATE), "wav", SAMPLE_RATE)
            } else {
                CloudTtsAudio(bytes, format, SAMPLE_RATE)
            }
        }

        val wireFormat = if (format == "wav") "pcm" else format
        val combined = ByteArrayOutputStream()
        for (chunk in chunks) {
            combined.write(requestAudioChunk(engine, request, chunk, wireFormat))
        }
        val bytes = combined.toByteArray()
        require(bytes.isNotEmpty()) { "Breeze TTS 没有返回音频数据" }
        return if (wireFormat == "pcm") {
            CloudTtsAudio(pcm16MonoToWav(bytes, SAMPLE_RATE), "wav", SAMPLE_RATE)
        } else {
            CloudTtsAudio(bytes, format, SAMPLE_RATE)
        }
    }

    private fun requestAudioChunk(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
        textChunk: String,
        outputFormat: String,
    ): ByteArray {
        val options = BreezeCloudTtsOptions.parseJsonObjectOrNull(engine.optionsJson)
        val instructions = listOfNotNull(
            request.style.takeIf(String::isNotBlank),
            request.instructions.takeIf(String::isNotBlank),
        ).joinToString(" ").trim().take(MAX_INSTRUCTIONS_LENGTH)

        val body = JsonObject().apply {
            addProperty("text", textChunk)
            engine.model.trim().takeIf(String::isNotEmpty)?.let { modelId ->
                addProperty("model_id", modelId)
            }
            val explicitLang = options?.run {
                BreezeCloudTtsOptions.run { stringOrEmpty("language_code") }
            }?.trim()?.lowercase().orEmpty()
            if (LANGUAGE_CODE_REGEX.matches(explicitLang)) {
                addProperty("language_code", explicitLang)
            }
            if (instructions.isNotEmpty()) {
                addProperty("instructions", instructions)
            }
            buildVoiceSettings(request, options)?.let { settings ->
                add("voice_settings", settings)
            }
        }

        val voicePath = encodePathSegment(request.voiceId.trim())
        val url = "${endpoint(engine)}/text-to-speech/$voicePath?output_format=$outputFormat"
        val httpRequest = Request.Builder()
            .url(url)
            .header(HEADER_API_KEY, engine.apiKey)
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return httpClient.newCall(httpRequest).execute().use { response ->
            val bytes = response.requireCloudTtsSuccessful("Breeze TTS").body.bytes()
            require(bytes.isNotEmpty()) { "Breeze TTS 没有返回音频数据" }
            bytes
        }
    }

    private fun buildVoiceSettings(
        request: CloudTtsSynthesisRequest,
        options: JsonObject?,
    ): JsonObject? {
        val guidanceScale = options?.run { BreezeCloudTtsOptions.run { floatOrNull("guidance_scale") } }
        val useSpeakerBoost = options?.run { BreezeCloudTtsOptions.run { booleanOrNull("use_speaker_boost") } }
        if (guidanceScale != null) {
            require(guidanceScale.isFinite() && guidanceScale in 1.0f..10.0f) {
                "Breeze TTS guidance_scale 必须在 1.0 到 10.0 之间"
            }
        }
        val settings = JsonObject().apply {
            if (request.speed != 1f) addProperty("speed", request.speed.toCleanNumber())
            if (request.volume != 1f) addProperty("volume", request.volume.toCleanNumber())
            if (guidanceScale != null) addProperty("guidance_scale", guidanceScale.toCleanNumber())
            if (useSpeakerBoost != null) addProperty("use_speaker_boost", useSpeakerBoost)
        }
        return settings.takeIf { it.entrySet().isNotEmpty() }
    }

    private fun fetchVoicePages(
        baseUrl: String,
        apiKey: String,
        filterQuery: String,
        maxPages: Int = MAX_VOICE_PAGES,
    ): List<CloudTtsVoiceDescriptor> {
        val result = mutableListOf<CloudTtsVoiceDescriptor>()
        var nextPageToken: String? = null
        var pageCount = 0
        do {
            val query = buildList {
                if (filterQuery.isNotBlank()) add(filterQuery)
                add("page_size=$PAGE_SIZE")
                nextPageToken?.takeIf(String::isNotBlank)?.let { add("next_page_token=${encode(it)}") }
            }.joinToString("&")
            val request = Request.Builder()
                .url("$baseUrl/voices?$query")
                .header(HEADER_API_KEY, apiKey)
                .get()
                .build()
            val root = httpClient.newCall(request).execute().use { response ->
                val text = response.requireCloudTtsSuccessful("Breeze TTS").body.string()
                JsonParser.parseString(text).asJsonObject
            }
            val voices = BreezeCloudTtsOptions.run { root.getAsJsonArrayOrNull("voices") }
            voices?.forEach { element ->
                if (element.isJsonObject) {
                    parseVoiceObject(element.asJsonObject)?.let(result::add)
                }
            }
            val hasMore = BreezeCloudTtsOptions.run { root.booleanOrNull("has_more") } == true
            nextPageToken = if (hasMore) {
                BreezeCloudTtsOptions.run { root.stringOrEmpty("next_page_token") }.takeIf(String::isNotBlank)
            } else {
                null
            }
            pageCount++
        } while (nextPageToken != null && pageCount < maxPages)
        return result
    }

    private fun fetchSingleVoiceOrNull(
        baseUrl: String,
        apiKey: String,
        voiceId: String,
    ): CloudTtsVoiceDescriptor? = runCatching {
        val request = Request.Builder()
            .url("$baseUrl/voices/${encodePathSegment(voiceId)}")
            .header(HEADER_API_KEY, apiKey)
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val obj = JsonParser.parseString(response.body.string()).asJsonObject
            parseVoiceObject(obj)
        }
    }.getOrNull()

    private fun parseVoiceObject(voice: JsonObject): CloudTtsVoiceDescriptor? =
        BreezeCloudTtsOptions.run {
            val id = voice.stringOrEmpty("voice_id").trim()
            if (id.isEmpty()) return null
            val name = voice.stringOrEmpty("name").trim().ifBlank { id }
            val language = voice.stringOrEmpty("language_code").trim()
            val accent = voice.stringOrEmpty("accent").trim()
            val gender = voice.stringOrEmpty("gender").trim().replaceFirstChar { it.uppercaseChar() }
            val locale = if (language.isNotEmpty() && accent.isNotEmpty()) {
                "$language ($accent)"
            } else {
                language
            }
            CloudTtsVoiceDescriptor(
                id = id,
                displayName = name,
                locale = locale,
                gender = gender,
                supportedModels = SUPPORTED_MODELS,
                sampleRate = SAMPLE_RATE,
            )
        }

    internal fun endpoint(engine: CloudTtsEngine): String {
        val raw = engine.baseUrl.trim().trimEnd('/')
        if (raw.isEmpty()) return DEFAULT_BASE_URL
        val withoutTtsPath = raw.replace(TTS_SUFFIX_REGEX, "").trimEnd('/')
        val uriPath = runCatching { URI(withoutTtsPath).path.orEmpty().trimEnd('/') }.getOrDefault("")
        return if (uriPath.isEmpty()) "$withoutTtsPath/v1" else withoutTtsPath
    }

    private fun splitLongText(text: String, maxChunkLength: Int): List<String> {
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val remaining = text.length - start
            if (remaining <= maxChunkLength) {
                chunks += text.substring(start).trim().ifEmpty { text.substring(start) }
                break
            }
            val limit = start + maxChunkLength
            var splitAt = -1
            for (i in (limit - 1) downTo (start + maxChunkLength / 3)) {
                if (text[i] in SPLIT_PUNCTUATION) {
                    splitAt = i + 1
                    break
                }
            }
            if (splitAt <= start) {
                for (i in (limit - 1) downTo (start + maxChunkLength / 2)) {
                    if (text[i].isWhitespace()) {
                        splitAt = i + 1
                        break
                    }
                }
            }
            if (splitAt <= start) splitAt = limit
            val piece = text.substring(start, splitAt)
            if (piece.isNotBlank()) chunks += piece
            start = splitAt
        }
        return chunks.ifEmpty { listOf(text) }
    }

    private fun Float.toCleanNumber(): BigDecimal = BigDecimal(toString()).stripTrailingZeros()

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun encodePathSegment(value: String): String =
        encode(value).replace("+", "%20")

    private companion object {
        const val DEFAULT_BASE_URL = "https://api.breeze.blue/v1"
        // Breeze API standard authentication header name (not a credential value).
        const val HEADER_API_KEY = "xi-api-key"
        const val SAMPLE_RATE = 24_000
        const val PAGE_SIZE = 100
        const val MAX_VOICE_PAGES = 5
        const val MAX_TEXT_LENGTH = 1_000
        const val CHUNK_TARGET_LENGTH = 900
        const val MAX_INSTRUCTIONS_LENGTH = 1_000
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
        val FORMATS = setOf("mp3", "wav", "aac", "opus", "flac", "pcm")
        val CHUNKABLE_FORMATS = setOf("mp3", "wav", "aac", "pcm")
        val UNSUPPORTED_LONG_TEXT_FORMATS = setOf("opus", "flac")
        val SUPPORTED_MODELS = listOf("breeze-tts-2", "breeze-tts-2-multilingual")
        val LANGUAGE_CODE_REGEX = Regex("^[a-z]{2}$")
        val TTS_SUFFIX_REGEX = Regex("/text-to-speech(?:/.*)?$", RegexOption.IGNORE_CASE)
        val SPLIT_PUNCTUATION = setOf('。', '！', '？', '；', '…', '\n', '.', '!', '?', ';', '，', ',')
    }
}
