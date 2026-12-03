package io.legado.app.data.repository.ai

import androidx.annotation.Keep
import io.legado.app.domain.gateway.AiStreamEvent
import io.legado.app.domain.model.AiAvailableModel
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiGenerateResponse
import io.legado.app.domain.model.AiHttpException
import io.legado.app.domain.model.AiMessage
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiProtocol
import io.legado.app.domain.model.AiProviderConfig
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.AiToolDefinition
import io.legado.app.help.MimoEndpoints
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.newCallStrResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.postJson
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OpenAiChatHandler : AiProtocolHandler {

    override val protocols = setOf(AiProtocol.OPENAI_CHAT_COMPLETIONS)

    override suspend fun generate(request: AiGenerateRequest): Result<AiGenerateResponse> =
        withContext(Dispatchers.IO) {
            runCatching { generateInternal(request) }
        }

    override suspend fun stream(
        request: AiGenerateRequest,
        emitEvent: suspend (AiStreamEvent) -> Unit
    ) {
        streamInternal(request, emitEvent)
    }

    override suspend fun fetchModels(provider: AiProviderConfig): Result<List<AiAvailableModel>> =
        withContext(Dispatchers.IO) {
            runCatching { fetchModelsInternal(provider) }
        }

    private suspend fun generateInternal(request: AiGenerateRequest): AiGenerateResponse {
        val provider = request.model.provider
        require(provider.baseUrl.isNotBlank() && provider.apiKey.isNotBlank() && request.model.modelId.isNotBlank()) {
            "OpenAI-compatible configuration incomplete: baseUrl, apiKey, and model are required"
        }
        val keyRotator = KeyRotator(provider.apiKey)
        val params = request.params
        val body = mutableMapOf<String, Any?>(
            "model" to request.model.modelId,
            "messages" to request.messages.toOpenAiChatMessages()
        )
        request.tools.takeIf { it.isNotEmpty() }?.let { body["tools"] = it.toOpenAiChatTools() }
        params.temperature?.let { body["temperature"] = it }
        params.maxOutputTokens?.let { body["max_tokens"] = it }
        params.topP?.let { body["top_p"] = it }
        body.applyChatReasoning(request)

        return retryWithBackoff(maxAttempts = 3, keyRotator = keyRotator) {
            val activeKey = keyRotator.currentKey
            val effectiveBaseUrl = resolveOpenAiCompatibleBaseUrl(provider.baseUrl, activeKey)
            val chatUrl = resolveEndpointUrl(effectiveBaseUrl, provider.chatPath, "/chat/completions", activeKey)
            val response = request.httpClient().newCallStrResponse {
                url(chatUrl)
                postJson(GSON.toJson(body))
                addHeaders(
                    provider.aiRequestHeaders(
                        sessionId = request.sessionId,
                        protocolHeaders = mapOf(
                            "Authorization" to "Bearer $activeKey",
                            "Content-Type" to "application/json"
                        )
                    )
                )
            }
            if (!response.isSuccessful()) {
                throw AiHttpException(response.code(), response.httpErrorMessage())
            }
            val json = GSON.fromJson(response.body, OpenAiChatResponse::class.java)
            val message = json?.choices?.firstOrNull()?.message
            val text = message?.content
            if (text.isNullOrBlank()) {
                if (!message?.reasoningContent.isNullOrBlank()) {
                    throw Exception("AI response contains only reasoning content; disable thinking for this model")
                }
                throw Exception("Empty AI response")
            } else {
                AiGenerateResponse(text = text, rawBody = response.body)
            }
        }
    }

    private suspend fun streamInternal(
        request: AiGenerateRequest,
        emitEvent: suspend (AiStreamEvent) -> Unit
    ) {
        val provider = request.model.provider
        require(provider.baseUrl.isNotBlank() && provider.apiKey.isNotBlank() && request.model.modelId.isNotBlank()) {
            "OpenAI-compatible configuration incomplete: baseUrl, apiKey, and model are required"
        }
        val keyRotator = KeyRotator(provider.apiKey)
        val params = request.params
        val body = mutableMapOf<String, Any?>(
            "model" to request.model.modelId,
            "messages" to request.messages.toOpenAiChatMessages(),
            "stream" to true
        )
        request.tools.takeIf { it.isNotEmpty() }?.let { body["tools"] = it.toOpenAiChatTools() }
        params.temperature?.let { body["temperature"] = it }
        params.maxOutputTokens?.let { body["max_tokens"] = it }
        params.topP?.let { body["top_p"] = it }
        body.applyChatReasoning(request)

        // For streaming, we retry before establishing the SSE connection.
        // Once streaming starts, errors are not retried (partial output would be confusing).
        val response = retryWithBackoff(maxAttempts = 3, keyRotator = keyRotator) {
            val activeKey = keyRotator.currentKey
            val effectiveBaseUrl = resolveOpenAiCompatibleBaseUrl(provider.baseUrl, activeKey)
            val chatUrl = resolveEndpointUrl(effectiveBaseUrl, provider.chatPath, "/chat/completions", activeKey)
            request.httpClient().newCallResponse {
                url(chatUrl)
                postJson(GSON.toJson(body))
                addHeaders(
                    provider.aiRequestHeaders(
                        sessionId = request.sessionId,
                        protocolHeaders = mapOf(
                            "Authorization" to "Bearer $activeKey",
                            "Content-Type" to "application/json"
                        )
                    )
                )
            }.also {
                if (!it.isSuccessful) {
                    throw AiHttpException(it.code, it.httpErrorMessage())
                }
            }
        }
        try {
            response.readSseData { data ->
                val root = data.toJsonObject()
                root?.extractApiErrorMessage()?.let { throw Exception(it) }
                runCatching {
                    val chunk = GSON.fromJson(data, OpenAiChatStreamChunk::class.java)
                    val delta = chunk?.choices?.firstOrNull()?.delta
                    val reasoning = delta?.reasoning_content ?: delta?.reasoning
                    if (!reasoning.isNullOrEmpty()) {
                        emitEvent(AiStreamEvent.Reasoning(reasoning))
                    }
                    val content = delta?.content
                    if (!content.isNullOrEmpty()) {
                        emitEvent(AiStreamEvent.Content(content))
                    }
                    delta?.tool_calls?.forEach { toolCall ->
                        emitEvent(
                            AiStreamEvent.ToolCallDelta(
                                id = toolCall.id,
                                index = toolCall.index,
                                name = toolCall.function?.name,
                                argumentsDelta = toolCall.function?.arguments,
                                rawType = toolCall.type ?: "tool_call"
                            )
                        )
                    }
                }.getOrElse {
                    throw Exception("Invalid OpenAI chat stream chunk", it)
                }
            }
        } finally {
            response.close()
        }
    }

    private suspend fun fetchModelsInternal(provider: AiProviderConfig): List<AiAvailableModel> {
        require(provider.baseUrl.isNotBlank() && provider.apiKey.isNotBlank()) {
            "AI provider configuration incomplete: baseUrl and apiKey are required"
        }
        val keyRotator = KeyRotator(provider.apiKey)
        return retryWithBackoff(maxAttempts = 2, keyRotator = keyRotator) {
            val activeKey = keyRotator.currentKey
            val effectiveBaseUrl = resolveOpenAiCompatibleBaseUrl(provider.baseUrl, activeKey)
            val modelsUrl = provider.modelsPath?.let {
                resolveEndpointUrl(effectiveBaseUrl, it, "/models", activeKey)
            } ?: provider.modelsUrl?.let { resolveOpenAiCompatibleModelsUrl(it, activeKey) }
                ?: (effectiveBaseUrl + "/models")
            val response = okHttpClient.newCallStrResponse {
                url(modelsUrl)
                addHeaders(
                    provider.aiRequestHeaders(
                        sessionId = null,
                        protocolHeaders = mapOf(
                            "Authorization" to "Bearer $activeKey",
                            "Content-Type" to "application/json"
                        )
                    )
                )
            }
            if (!response.isSuccessful()) {
                throw AiHttpException(response.code(), response.httpErrorMessage())
            }
            val json = GSON.fromJson(response.body, OpenAiModelsResponse::class.java)
            json?.data.toAvailableModels()
        }
    }
}

internal fun normalizeEndpointPath(path: String, fallback: String): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return fallback
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        return trimmed
    }
    return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
}

/**
 * Joins [baseUrl] and [endpointPath], passing through absolute `http://`/`https://` endpoint URLs
 * without mangling them into `/https://...` and preserving query parameters across MiMo rewrites.
 */
internal fun resolveEndpointUrl(
    baseUrl: String,
    endpointPath: String,
    fallbackPath: String,
    apiKey: String,
): String {
    val normalized = normalizeEndpointPath(endpointPath, fallbackPath)
    if (normalized.startsWith("http://", ignoreCase = true) ||
        normalized.startsWith("https://", ignoreCase = true)
    ) {
        val cleaned = if ('?' in normalized) normalized else normalized.trimEnd('/')
        return MimoEndpoints.rewriteOfficialUrlIfMismatched(cleaned, apiKey)
    }
    return baseUrl + normalized
}

/**
 * Normalizes trailing slashes / accidental `/chat/completions` suffix and automatically routes
 * official MiMo endpoints by key prefix (`tp-`/`ttp-` -> Token Plan, `sk-` -> pay-as-you-go).
 */
internal fun resolveOpenAiCompatibleBaseUrl(baseUrl: String, apiKey: String): String {
    val normalized = MimoEndpoints.normalizeBaseUrl(baseUrl, "/chat/completions")
    return MimoEndpoints.rewriteOfficialUrlIfMismatched(
        url = normalized,
        apiKey = apiKey,
        defaultPathIfMissing = "/v1",
    )
}

internal fun resolveOpenAiCompatibleModelsUrl(modelsUrl: String, apiKey: String): String {
    val trimmed = modelsUrl.trim()
    val normalized = if ('?' in trimmed) trimmed else trimmed.trimEnd('/')
    return MimoEndpoints.rewriteOfficialUrlIfMismatched(
        url = normalized,
        apiKey = apiKey,
        defaultPathIfMissing = "/v1/models",
    )
}

/**
 * GLM models on Zhipu's Chat Completions API enable thinking by default.
 * Send the documented object form even when the model was added manually and
 * therefore has no reasoning capability metadata.
 */
internal fun MutableMap<String, Any?>.applyZhipuThinking(
    provider: AiProviderConfig,
    modelId: String,
    reasoningLevel: AiReasoningLevel
) {
    val identity = "${provider.id} ${provider.name} ${provider.baseUrl}".lowercase()
    val isZhipuProvider = "zhipu" in identity || "bigmodel" in identity
    val isGlmModel = modelId.lowercase().startsWith("glm-")
    if (!isZhipuProvider && !isGlmModel) return
    // GLM-5.3 系列官方标注为强制思考，thinking.type=disabled 会被拒绝；想关只能不发这个参数。
    if (reasoningLevel == AiReasoningLevel.OFF && isAlwaysThinkingGlm(modelId)) return
    this["thinking"] = mapOf(
        "type" to if (reasoningLevel == AiReasoningLevel.OFF) "disabled" else "enabled"
    )
}

/**
 * GLM-5.3 / GLM-5.3-Flash 强制思考，无法通过 thinking.type 关闭（z.ai 文档），
 * 对这些模型发 disabled 只会换回一个错误响应。
 */
internal fun isAlwaysThinkingGlm(modelId: String): Boolean =
    modelId.lowercase().startsWith("glm-5.3")

// ---- Message & tool format converters ----

internal fun List<AiMessage>.toOpenAiChatMessages(): List<Map<String, Any?>> {
    return mapNotNull { message ->
        when {
            message.role == AiMessageRole.TOOL -> mapOf(
                "role" to "tool",
                "tool_call_id" to message.toolCallId,
                "content" to message.content
            )
            message.toolCalls.isNotEmpty() -> {
                buildMap {
                    put("role", "assistant")
                    put("content", message.content.takeIf { it.isNotBlank() })
                    put(
                        "tool_calls",
                        message.toolCalls.map {
                            mapOf(
                                "id" to it.id,
                                "type" to "function",
                                "function" to mapOf(
                                    "name" to it.name,
                                    "arguments" to it.arguments
                                )
                            )
                        }
                    )
                }
            }
            else -> mapOf("role" to message.role, "content" to if (message.images.isEmpty()) message.content else buildList {
                add(mapOf("type" to "text", "text" to message.content))
                message.images.forEach { add(mapOf("type" to "image_url", "image_url" to mapOf("url" to it.dataUrl))) }
            })
        }
    }
}

internal fun List<AiToolDefinition>.toOpenAiChatTools(): List<Map<String, Any?>> {
    return map {
        mapOf(
            "type" to "function",
            "function" to mapOf(
                "name" to it.name,
                "description" to it.description,
                "parameters" to it.inputSchema
            )
        )
    }
}

private fun List<OpenAiModelItem>?.toAvailableModels(): List<AiAvailableModel> {
    return orEmpty()
        .mapNotNull { item ->
            val id = item.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            AiAvailableModel(
                id = id,
                name = item.display_name?.takeIf { it.isNotBlank() }
                    ?: item.displayName?.takeIf { it.isNotBlank() }
                    ?: item.name?.takeIf { it.isNotBlank() }
                    ?: id,
                contextWindow = item.context_window ?: item.contextWindow ?: 0,
                maxOutputTokens = item.max_tokens
                    ?: item.maxTokens
                    ?: item.max_output_tokens
                    ?: item.maxOutputTokens
                    ?: 0
            )
        }
        .distinctBy { it.id }
        .sortedBy { it.name.lowercase() }
}

// ---- Data classes ----

@Keep
internal data class OpenAiChatResponse(
    val choices: List<OpenAiChatChoice>?
)

@Keep
internal data class OpenAiChatChoice(
    val message: OpenAiChatMessage?
)

@Keep
internal data class OpenAiChatMessage(
    val content: String?,
    val reasoning_content: String?,
    val reasoning: String?
) {
    val reasoningContent: String?
        get() = reasoning_content ?: reasoning
}

@Keep
internal data class OpenAiModelsResponse(
    val data: List<OpenAiModelItem>?
)

@Keep
internal data class OpenAiModelItem(
    val id: String?,
    val name: String?,
    val display_name: String?,
    val displayName: String?,
    val context_window: Int?,
    val contextWindow: Int?,
    val max_tokens: Int?,
    val maxTokens: Int?,
    val max_output_tokens: Int?,
    val maxOutputTokens: Int?
)

@Keep
internal data class OpenAiChatStreamChunk(
    val choices: List<OpenAiChatStreamChoice>?
)

@Keep
internal data class OpenAiChatStreamChoice(
    val delta: OpenAiChatStreamDelta?
)

@Keep
internal data class OpenAiChatStreamDelta(
    val content: String?,
    val reasoning_content: String?,
    val reasoning: String?,
    val tool_calls: List<OpenAiChatToolCall>?
)

@Keep
internal data class OpenAiChatToolCall(
    val index: Int?,
    val id: String?,
    val type: String?,
    val function: OpenAiChatToolCallFunction?
)

@Keep
internal data class OpenAiChatToolCallFunction(
    val name: String?,
    val arguments: String?
)
