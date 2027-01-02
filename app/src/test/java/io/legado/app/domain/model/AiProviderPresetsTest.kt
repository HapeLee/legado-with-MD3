package io.legado.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AiProviderPresetsTest {

    @Test
    fun `preset ids are unique`() {
        val ids = AiProviderPresets.items.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `aiapi_network preset uses chat completions and its own hosts`() {
        val preset = AiProviderPresets.items.single { it.id == "aiapi_network" }
        assertEquals(AiProtocol.OPENAI_CHAT_COMPLETIONS, preset.protocol)
        assertEquals("https://api.aiapi.network/v1", preset.baseUrl)
        assertEquals("https://api.aiapi.network/v1/models", preset.modelsUrl)
    }
}
