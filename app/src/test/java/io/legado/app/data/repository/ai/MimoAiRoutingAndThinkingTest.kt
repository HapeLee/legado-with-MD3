package io.legado.app.data.repository.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.domain.model.AiCapability
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiGenerationParams
import io.legado.app.domain.model.AiMessage
import io.legado.app.domain.model.AiMessageRole
import io.legado.app.domain.model.AiModelConfig
import io.legado.app.domain.model.AiProtocol
import io.legado.app.domain.model.AiProviderConfig
import io.legado.app.domain.model.AiProviderPresets
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.help.MimoEndpoints
import io.legado.app.utils.GSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MimoAiRoutingAndThinkingTest {

    private fun request(
        protocol: String = AiProtocol.OPENAI_CHAT_COMPLETIONS,
        level: AiReasoningLevel = AiReasoningLevel.OFF,
        capabilities: Set<String> = emptySet(),
        model: String = "mimo-v2.6-flash",
        providerId: String = "xiaomi_mimo",
        url: String = "https://api.xiaomimimo.com/v1",
        temperature: Float? = null,
        maxOutputTokens: Int? = null,
    ) = AiGenerateRequest(
        model = AiModelConfig(
            id = "model-1",
            provider = AiProviderConfig(providerId, providerId, protocol, url, "tp-fake-key-0001"),
            displayName = "MiMo",
            modelId = model,
            capabilities = capabilities,
        ),
        messages = listOf(AiMessage(AiMessageRole.USER, "Analyze chapter")),
        params = AiGenerationParams(
            temperature = temperature,
            maxOutputTokens = maxOutputTokens,
            reasoningLevel = level,
        ),
    )

    private fun wire(request: AiGenerateRequest, maxTokensInBody: Int? = null): JsonObject {
        val body = mutableMapOf<String, Any?>("model" to request.model.modelId)
        if (maxTokensInBody != null) {
            body["max_tokens"] = maxTokensInBody
        }
        when (request.model.provider.protocol) {
            AiProtocol.OPENAI_CHAT_COMPLETIONS -> body.applyChatReasoning(request)
            AiProtocol.ANTHROPIC_MESSAGES -> body.applyAnthropicReasoning(request)
        }
        return JsonParser.parseString(GSON.toJson(body)).asJsonObject
    }

    @Test
    fun `mimo OFF sends thinking disabled without reasoning_effort regardless of capabilities`() {
        val cases = listOf(
            // Identified by providerId
            request(providerId = "xiaomi_mimo", model = "custom-model", url = "https://proxy.example.com/v1"),
            // Identified by model prefix (including vendor/model alias)
            request(providerId = "custom", model = "mimo-v2.6-flash", url = "https://proxy.example.com/v1"),
            request(providerId = "custom", model = "xiaomi/mimo-v2.6-pro", url = "https://proxy.example.com/v1"),
            // Identified by official xiaomimimo.com URL
            request(providerId = "custom", model = "custom-model", url = "https://token-plan-cn.xiaomimimo.com/v1"),
        )
        for (baseCase in cases) {
            for (caps in listOf(emptySet(), setOf(AiCapability.REASONING))) {
                val json = wire(baseCase.copy(model = baseCase.model.copy(capabilities = caps)))
                assertEquals("disabled", json.getAsJsonObject("thinking")?.get("type")?.asString)
                assertFalse(json.has("reasoning_effort"))
            }
        }
    }

    @Test
    fun `mimo enables thinking with valid anthropic budget_tokens leaves AUTO untouched and keeps anthropic temperature on OFF`() {
        val openaiEnabled = wire(request(level = AiReasoningLevel.HIGH, capabilities = setOf(AiCapability.REASONING)))
        assertEquals("enabled", openaiEnabled.getAsJsonObject("thinking")?.get("type")?.asString)
        assertFalse(openaiEnabled.getAsJsonObject("thinking").has("budget_tokens"))
        assertFalse(openaiEnabled.has("reasoning_effort"))

        val auto = wire(request(level = AiReasoningLevel.AUTO, capabilities = setOf(AiCapability.REASONING)))
        assertEquals(setOf("model"), auto.keySet())

        val anthropicOff = wire(
            request(
                protocol = AiProtocol.ANTHROPIC_MESSAGES,
                level = AiReasoningLevel.OFF,
                providerId = "xiaomi_mimo_anthropic",
                model = "mimo-v2.6-pro",
                url = "https://api.xiaomimimo.com/anthropic",
                temperature = 0.2f,
            ),
            maxTokensInBody = 2048,
        )
        assertEquals("disabled", anthropicOff.getAsJsonObject("thinking")?.get("type")?.asString)
        assertFalse(anthropicOff.getAsJsonObject("thinking").has("budget_tokens"))
        assertEquals(0.2f, anthropicOff.get("temperature").asFloat, 0.0001f)
        assertFalse(anthropicOff.has("output_config"))

        // Anthropic enabled must include budget_tokens strictly less than max_tokens
        val anthropicDefaultMax = wire(
            request(
                protocol = AiProtocol.ANTHROPIC_MESSAGES,
                level = AiReasoningLevel.HIGH,
                providerId = "xiaomi_mimo_anthropic",
                model = "mimo-v2.6-pro",
                url = "https://token-plan-cn.xiaomimimo.com/anthropic",
                temperature = 0.5f,
            ),
            maxTokensInBody = 2048,
        )
        val defaultThinking = anthropicDefaultMax.getAsJsonObject("thinking")
        assertEquals("enabled", defaultThinking.get("type").asString)
        val defaultBudget = defaultThinking.get("budget_tokens").asInt
        assertEquals(1024, defaultBudget)
        assertTrue(defaultBudget < 2048)
        assertFalse(anthropicDefaultMax.has("temperature"))
        assertFalse(anthropicDefaultMax.has("output_config"))

        // Larger max_tokens lets higher reasoning levels use their full documented budget while keeping headroom
        val anthropicLargeMax = wire(
            request(
                protocol = AiProtocol.ANTHROPIC_MESSAGES,
                level = AiReasoningLevel.HIGH,
                providerId = "xiaomi_mimo_anthropic",
                model = "mimo-v2.6-pro",
                url = "https://token-plan-cn.xiaomimimo.com/anthropic",
                maxOutputTokens = 16384,
            ),
            maxTokensInBody = 16384,
        )
        assertEquals(8000, anthropicLargeMax.getAsJsonObject("thinking").get("budget_tokens").asInt)

        // Small max_tokens still strictly obeys budget_tokens < max_tokens
        val anthropicSmallMax = wire(
            request(
                protocol = AiProtocol.ANTHROPIC_MESSAGES,
                level = AiReasoningLevel.LOW,
                providerId = "xiaomi_mimo_anthropic",
                model = "mimo-v2.6-pro",
                url = "https://token-plan-cn.xiaomimimo.com/anthropic",
                maxOutputTokens = 512,
            ),
            maxTokensInBody = 512,
        )
        val smallBudget = anthropicSmallMax.getAsJsonObject("thinking").get("budget_tokens").asInt
        assertTrue("Expected 0 < budget_tokens < 512, got $smallBudget", smallBudget in 1 until 512)

        // LOW (1000) raises to Anthropic minimum 1024 when max_tokens allows
        assertEquals(1024, resolveAnthropicThinkingBudget(AiReasoningLevel.LOW, 4096))
        assertEquals(2000, resolveAnthropicThinkingBudget(AiReasoningLevel.MEDIUM, 4096))
    }

    @Test
    fun `non-mimo providers are unaffected by mimoReasoningParameters`() {
        val openai = request(
            providerId = "openai",
            model = "gpt-5.2",
            url = "https://api.openai.com/v1",
            level = AiReasoningLevel.OFF,
        )
        assertNull(openai.mimoReasoningParameters())

        val unsupportedProtocol = request(protocol = AiProtocol.OPENAI_RESPONSES, level = AiReasoningLevel.OFF)
        assertNull(unsupportedProtocol.mimoReasoningParameters())
    }

    @Test
    fun `xiaomi_mimo presets default to mimo-v2_6-flash and mimo-v2_6-pro`() {
        val chatPreset = AiProviderPresets.items.firstOrNull { it.id == "xiaomi_mimo" }
        assertNotNull(chatPreset)
        assertEquals("MiMo V2.6 Flash", chatPreset!!.modelName)
        assertEquals("mimo-v2.6-flash", chatPreset.modelId)

        val anthropicPreset = AiProviderPresets.items.firstOrNull { it.id == "xiaomi_mimo_anthropic" }
        assertNotNull(anthropicPreset)
        assertEquals("MiMo V2.6 Pro", anthropicPreset!!.modelName)
        assertEquals("mimo-v2.6-pro", anthropicPreset.modelId)
    }

    @Test
    fun `shared MimoEndpoints and handlers preserve queries pass through absolute paths and auto-route official hosts`() {
        val fakeTp = "tp-fake-tokenplan-0001"
        val fakeTtp = "ttp-fake-tokenplan-0002"
        val fakeSk = "sk-fake-payg-0003"

        // Shared MimoEndpoints direct contract
        assertTrue(MimoEndpoints.isTokenPlanKey(fakeTp))
        assertTrue(MimoEndpoints.isTokenPlanKey(fakeTtp))
        assertFalse(MimoEndpoints.isTokenPlanKey(fakeSk))
        assertTrue(MimoEndpoints.isPaygKey(fakeSk))
        assertEquals(MimoEndpoints.TOKEN_PLAN_OPENAI_BASE_URL, MimoEndpoints.defaultOpenAiBaseUrl(fakeTp))
        assertEquals(MimoEndpoints.PAYG_OPENAI_BASE_URL, MimoEndpoints.defaultOpenAiBaseUrl(fakeSk))

        val notices = mutableListOf<String>()
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/v1/models?limit=50&filter=a%26b",
            MimoEndpoints.rewriteOfficialUrlIfMismatched(
                url = "https://api.xiaomimimo.com/v1/models?limit=50&filter=a%26b",
                apiKey = fakeTp,
                onNotice = notices::add,
            ),
        )
        assertEquals(1, notices.size)
        assertFalse(notices.single().contains(fakeTp))

        // Trailing slash & accidental suffix normalization
        assertEquals(
            "https://api.openai.com/v1",
            resolveOpenAiCompatibleBaseUrl("https://api.openai.com/v1///", fakeSk),
        )
        assertEquals(
            "https://api.openai.com/v1",
            resolveOpenAiCompatibleBaseUrl("https://api.openai.com/v1/chat/completions/", fakeSk),
        )
        assertEquals("/chat/completions", normalizeEndpointPath("chat/completions", "/chat/completions"))
        assertEquals("/chat/completions", normalizeEndpointPath("  ", "/chat/completions"))
        assertEquals(
            "https://proxy.example.com/custom/models?page=2",
            normalizeEndpointPath("https://proxy.example.com/custom/models?page=2", "/models"),
        )
        assertEquals(
            "https://api.anthropic.com",
            resolveAnthropicCompatibleBaseUrl("https://api.anthropic.com/v1/messages/", fakeSk),
        )

        // Absolute modelsPath passes through without producing /https://... and rewrites official MiMo hosts
        assertEquals(
            "https://proxy.example.com/custom/models?page=2",
            resolveEndpointUrl(
                baseUrl = "https://api.openai.com/v1",
                endpointPath = "https://proxy.example.com/custom/models?page=2",
                fallbackPath = "/models",
                apiKey = fakeSk,
            ),
        )
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/v1/models?limit=20",
            resolveEndpointUrl(
                baseUrl = "https://token-plan-cn.xiaomimimo.com/v1",
                endpointPath = "https://api.xiaomimimo.com/v1/models?limit=20",
                fallbackPath = "/models",
                apiKey = fakeTp,
            ),
        )
        assertEquals(
            "https://api.openai.com/v1/models",
            resolveEndpointUrl(
                baseUrl = "https://api.openai.com/v1",
                endpointPath = "models",
                fallbackPath = "/models",
                apiKey = fakeSk,
            ),
        )

        // OpenAI Chat & Models auto-routing between official MiMo hosts (preserving query params)
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/v1",
            resolveOpenAiCompatibleBaseUrl("https://api.xiaomimimo.com/v1/", fakeTp),
        )
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/v1",
            resolveOpenAiCompatibleBaseUrl("https://api.xiaomimimo.com/v1", fakeTtp),
        )
        assertEquals(
            "https://api.xiaomimimo.com/v1",
            resolveOpenAiCompatibleBaseUrl("https://token-plan-cn.xiaomimimo.com/v1/", fakeSk),
        )
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/v1/models",
            resolveOpenAiCompatibleModelsUrl("https://api.xiaomimimo.com/v1/models/", fakeTp),
        )
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/v1/models?api-version=2026-01&limit=10",
            resolveOpenAiCompatibleModelsUrl("https://api.xiaomimimo.com/v1/models?api-version=2026-01&limit=10", fakeTp),
        )
        assertEquals(
            "https://api.xiaomimimo.com/v1/models?limit=10",
            resolveOpenAiCompatibleModelsUrl("https://token-plan-cn.xiaomimimo.com/v1/models?limit=10", fakeSk),
        )

        // Anthropic Messages auto-routing between official MiMo hosts
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/anthropic",
            resolveAnthropicCompatibleBaseUrl("https://api.xiaomimimo.com/anthropic/", fakeTp),
        )
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/anthropic",
            resolveAnthropicCompatibleBaseUrl("https://api.xiaomimimo.com/anthropic", fakeTtp),
        )
        assertEquals(
            "https://api.xiaomimimo.com/anthropic",
            resolveAnthropicCompatibleBaseUrl("https://token-plan-cn.xiaomimimo.com/anthropic/", fakeSk),
        )

        // Custom third-party proxy URLs must never be hijacked even if path contains official hostname
        assertEquals(
            "https://proxy.example.com/api.xiaomimimo.com/v1",
            resolveOpenAiCompatibleBaseUrl("https://proxy.example.com/api.xiaomimimo.com/v1/", fakeTp),
        )
        assertEquals(
            "https://proxy.example.com/api.xiaomimimo.com/anthropic",
            resolveAnthropicCompatibleBaseUrl("https://proxy.example.com/api.xiaomimimo.com/anthropic/", fakeTp),
        )
    }
}
