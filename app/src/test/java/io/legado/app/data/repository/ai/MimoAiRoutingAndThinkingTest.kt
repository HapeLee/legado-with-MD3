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
    ) = AiGenerateRequest(
        model = AiModelConfig(
            id = "model-1",
            provider = AiProviderConfig(providerId, providerId, protocol, url, "tp-fake-key-0001"),
            displayName = "MiMo",
            modelId = model,
            capabilities = capabilities,
        ),
        messages = listOf(AiMessage(AiMessageRole.USER, "Analyze chapter")),
        params = AiGenerationParams(temperature = temperature, reasoningLevel = level),
    )

    private fun wire(request: AiGenerateRequest): JsonObject {
        val body = mutableMapOf<String, Any?>("model" to request.model.modelId)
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
    fun `mimo enables thinking on explicit levels leaves AUTO untouched and keeps anthropic temperature on OFF`() {
        val enabled = wire(request(level = AiReasoningLevel.HIGH, capabilities = setOf(AiCapability.REASONING)))
        assertEquals("enabled", enabled.getAsJsonObject("thinking")?.get("type")?.asString)
        assertFalse(enabled.has("reasoning_effort"))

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
            )
        )
        assertEquals("disabled", anthropicOff.getAsJsonObject("thinking")?.get("type")?.asString)
        assertEquals(0.2f, anthropicOff.get("temperature").asFloat, 0.0001f)
        assertFalse(anthropicOff.has("output_config"))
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
    fun `xiaomi_mimo presets include mimo-v2_6-flash and mimo-v2_6-pro`() {
        val chatPreset = AiProviderPresets.items.firstOrNull { it.id == "xiaomi_mimo" }
        assertNotNull(chatPreset)
        assertEquals("mimo-v2.6-flash", chatPreset!!.modelId)
        assertTrue(chatPreset.presetModels.map { it.id }.containsAll(listOf("mimo-v2.6-flash", "mimo-v2.6-pro")))

        val anthropicPreset = AiProviderPresets.items.firstOrNull { it.id == "xiaomi_mimo_anthropic" }
        assertNotNull(anthropicPreset)
        assertEquals("mimo-v2.6-pro", anthropicPreset!!.modelId)
        assertTrue(anthropicPreset.presetModels.map { it.id }.containsAll(listOf("mimo-v2.6-flash", "mimo-v2.6-pro")))
    }

    @Test
    fun `handlers normalize trailing slashes and auto-route MiMo Token Plan and pay-as-you-go hosts`() {
        val fakeTp = "tp-fake-tokenplan-0001"
        val fakeTtp = "ttp-fake-tokenplan-0002"
        val fakeSk = "sk-fake-payg-0003"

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
            "https://api.anthropic.com",
            resolveAnthropicCompatibleBaseUrl("https://api.anthropic.com/v1/messages/", fakeSk),
        )

        // OpenAI Chat & Models auto-routing between official MiMo hosts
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
            "https://api.xiaomimimo.com/v1/models",
            resolveOpenAiCompatibleModelsUrl("https://token-plan-cn.xiaomimimo.com/v1/models", fakeSk),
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
