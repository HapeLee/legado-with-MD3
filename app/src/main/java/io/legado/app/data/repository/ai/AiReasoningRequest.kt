package io.legado.app.data.repository.ai

import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.AiProtocol

private val deepSeekV4 = Regex("^deepseek-v4(?:[.:-]|$)")

/** DeepSeek Flash / V4 have a model-specific switch, independent of imported capability flags.
 * Docs: https://api-docs.deepseek.com/guides/thinking_mode/ (checked 2026-10-27).
 * Legacy R1/reasoner and unrelated models keep their existing protocol behavior.
 */
internal fun AiGenerateRequest.deepSeekReasoningParameters(): Map<String, Any?>? {
    val id = model.modelId.lowercase().substringAfterLast('/')
    val modern = id == "deepseek-flash" || id.startsWith("deepseek-flash-") || id.startsWith("deepseek-flash:") ||
        deepSeekV4.containsMatchIn(id)
    if (!modern || model.provider.protocol !in setOf(AiProtocol.OPENAI_CHAT_COMPLETIONS, AiProtocol.OPENAI_RESPONSES, AiProtocol.ANTHROPIC_MESSAGES)) return null
    val level = params.reasoningLevel
    if (level == AiReasoningLevel.AUTO) return emptyMap()
    val effort = when (level) {
        AiReasoningLevel.OFF -> "none"
        AiReasoningLevel.LOW -> "low"
        AiReasoningLevel.MEDIUM, AiReasoningLevel.HIGH, AiReasoningLevel.XHIGH -> "high"
        AiReasoningLevel.MAX -> "max"
        AiReasoningLevel.AUTO -> error("Auto is handled above")
    }
    if (model.provider.protocol == AiProtocol.OPENAI_RESPONSES) return mapOf("reasoning" to mapOf("effort" to effort))
    return buildMap {
        put("thinking", mapOf("type" to if (level == AiReasoningLevel.OFF) "disabled" else "enabled"))
        if (level != AiReasoningLevel.OFF) {
            if (model.provider.protocol == AiProtocol.ANTHROPIC_MESSAGES) put("output_config", mapOf("effort" to effort))
            else put("reasoning_effort", effort)
        }
    }
}

private const val DEFAULT_ANTHROPIC_MAX_TOKENS = 2048
private const val MIN_ANTHROPIC_THINKING_BUDGET = 1024

/**
 * Xiaomi MiMo models (e.g. `mimo-v2.6-flash`, `mimo-v2.6-pro`) enable thinking by default on
 * official gateways. Explicitly send `{"thinking":{"type":"disabled"}}` when reasoning is `OFF`
 * regardless of imported capability metadata, and never emit `reasoning_effort`.
 *
 * Detection intentionally mirrors `applyZhipuThinking` by matching provider id, official
 * `xiaomimimo.com` base URL, or `mimo-` model prefix so manually added models and MiMo-backed
 * third-party proxies also disable thinking on strict JSON tasks. Note: third-party proxies that
 * reject unknown `thinking` fields can use `AiReasoningLevel.AUTO`, which omits the field.
 *
 * On `ANTHROPIC_MESSAGES`, when `thinking.type == "enabled"` we include a valid `budget_tokens`
 * strictly below `max_tokens` (live-verified HTTP 200 on official MiMo Anthropic `mimo-v2.6-pro`
 * and compliant with strict Anthropic Messages endpoints).
 */
internal fun AiGenerateRequest.mimoReasoningParameters(maxTokens: Int? = null): Map<String, Any?>? {
    val provider = model.provider
    val providerId = provider.id.lowercase()
    val baseUrl = provider.baseUrl.lowercase()
    val normalizedModelId = model.modelId.lowercase().substringAfterLast('/')
    val isMiMo = providerId == "xiaomi_mimo" ||
        providerId == "xiaomi_mimo_anthropic" ||
        "xiaomimimo.com" in baseUrl ||
        normalizedModelId.startsWith("mimo-")
    if (!isMiMo) return null
    if (provider.protocol !in setOf(AiProtocol.OPENAI_CHAT_COMPLETIONS, AiProtocol.ANTHROPIC_MESSAGES)) return null
    val level = params.reasoningLevel
    if (level == AiReasoningLevel.AUTO) return emptyMap()
    val thinking = buildMap<String, Any> {
        put("type", if (level == AiReasoningLevel.OFF) "disabled" else "enabled")
        if (level != AiReasoningLevel.OFF && provider.protocol == AiProtocol.ANTHROPIC_MESSAGES) {
            val effectiveMaxTokens = maxTokens?.takeIf { it > 0 }
                ?: params.maxOutputTokens?.takeIf { it > 0 }
                ?: model.maxOutputTokens.takeIf { it > 0 }
                ?: DEFAULT_ANTHROPIC_MAX_TOKENS
            resolveAnthropicThinkingBudget(level, effectiveMaxTokens)?.let {
                put("budget_tokens", it)
            }
        }
    }
    return mapOf("thinking" to thinking)
}

internal fun resolveAnthropicThinkingBudget(level: AiReasoningLevel, maxTokens: Int): Int? {
    if (level == AiReasoningLevel.OFF || level == AiReasoningLevel.AUTO) return null
    if (maxTokens <= 1) return null
    val desired = level.budgetTokens.coerceAtLeast(MIN_ANTHROPIC_THINKING_BUDGET)
    return if (maxTokens > MIN_ANTHROPIC_THINKING_BUDGET) {
        val upperBound = maxOf(MIN_ANTHROPIC_THINKING_BUDGET, maxTokens / 2).coerceAtMost(maxTokens - 1)
        desired.coerceIn(MIN_ANTHROPIC_THINKING_BUDGET, upperBound)
    } else {
        (maxTokens / 2).coerceIn(1, maxTokens - 1)
    }
}

/** Shared by streaming and non-streaming request construction. */
internal fun MutableMap<String, Any?>.applyChatReasoning(request: AiGenerateRequest) {
    request.deepSeekReasoningParameters()?.let { putAll(it); return }
    request.mimoReasoningParameters()?.let { putAll(it); return }
    if (hasReasoningCapability(request.model.capabilities)) {
        request.params.reasoningLevel.effortFor(request.model.provider)?.let { this["reasoning_effort"] = it }
    }
    applyZhipuThinking(request.model.provider, request.model.modelId, request.params.reasoningLevel)
}

internal fun MutableMap<String, Any?>.applyResponsesReasoning(request: AiGenerateRequest) {
    request.deepSeekReasoningParameters()?.let { putAll(it); return }
    if (hasReasoningCapability(request.model.capabilities)) {
        this["reasoning"] = buildMap<String, Any> {
            put("summary", "auto")
            request.params.reasoningLevel.effortFor(request.model.provider)?.let { put("effort", it) }
        }
    }
}

internal fun MutableMap<String, Any?>.applyAnthropicReasoning(request: AiGenerateRequest) {
    request.deepSeekReasoningParameters()?.let {
        putAll(it)
        if (request.params.reasoningLevel == AiReasoningLevel.OFF) request.params.temperature?.let { value -> this["temperature"] = value }
        return
    }
    request.mimoReasoningParameters(maxTokens = (this["max_tokens"] as? Number)?.toInt())?.let {
        putAll(it)
        if (request.params.reasoningLevel == AiReasoningLevel.OFF) request.params.temperature?.let { value -> this["temperature"] = value }
        return
    }
    val level = request.params.reasoningLevel
    if (hasReasoningCapability(request.model.capabilities)) {
        this["thinking"] = buildMap<String, Any> {
            put("type", if (level == AiReasoningLevel.OFF) "disabled" else "adaptive")
            if (level != AiReasoningLevel.OFF) put("display", "summarized")
        }
        level.effortFor(request.model.provider)?.let { this["output_config"] = mapOf("effort" to it) }
    } else {
        request.params.temperature?.let { this["temperature"] = it }
    }
}
