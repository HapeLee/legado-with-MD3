package io.legado.app.data.repository.ai

import io.legado.app.domain.model.AiAvailableModel
import org.junit.Assert.assertEquals
import org.junit.Test

class AiModelsParsingTest {

    @Test
    fun objectContextWindowUsesDefaultAndDoesNotFailOtherModels() {
        val models = parseModelsResponse(
            modelsJson(
                """{"id":"plain","object":"model"}""",
                """{"id":"cn:hy4std","object":"model","context_window":{"default":300000,"supported":[300000,600000,960000]},"context_length":300000}""",
                """{"id":"after","object":"model"}"""
            )
        )

        assertEquals(listOf("after", "cn:hy4std", "plain"), models.map { it.id })
        assertEquals(300000, models.first { it.id == "cn:hy4std" }.contextWindow)
        assertEquals(0, models.first { it.id == "plain" }.contextWindow)
    }

    @Test
    fun objectContextWindowFallsBackToFirstSupportedTier() {
        val models = parseModelsResponse(
            modelsJson(
                """{"id":"no-default","context_window":{"supported":[128000,256000]}}""",
                """{"id":"zero-default","context_window":{"default":0,"supported":[64000]}}""",
                """{"id":"bad-supported","context_window":{"supported":["unknown",48000]}}""",
                """{"id":"empty","context_window":{}}"""
            )
        )

        assertEquals(
            mapOf(
                "no-default" to 128000,
                "zero-default" to 64000,
                "bad-supported" to 48000,
                "empty" to 0
            ),
            models.associate { it.id to it.contextWindow }
        )
    }

    @Test
    fun numericContextWindowAndContextLengthAliasesAreAccepted() {
        val models = parseModelsResponse(
            modelsJson(
                """{"id":"window-wins","context_window":131072,"context_length":65536}""",
                """{"id":"context-length","context_length":64000}""",
                """{"id":"camel-length","contextLength":32000}""",
                """{"id":"fallback","context_window":[],"context_length":16000}""",
                """{"id":"numeric-string","context_window":"1.5e5"}"""
            )
        )

        assertEquals(
            mapOf(
                "window-wins" to 131072,
                "context-length" to 64000,
                "camel-length" to 32000,
                "fallback" to 16000,
                "numeric-string" to 150000
            ),
            models.associate { it.id to it.contextWindow }
        )
    }

    @Test
    fun nonNumericMaxTokenMetadataDoesNotBreakModelList() {
        val models = parseModelsResponse(
            modelsJson(
                """{"id":"object","context_window":{"default":100000},"max_tokens":{"default":4096}}""",
                """{"id":"array","maxTokens":["bad"],"max_output_tokens":8192}""",
                """{"id":"string","maxOutputTokens":"not-a-number","max_tokens":"2048"}""",
                """{"id":"boolean","max_tokens":true}"""
            )
        )

        assertEquals(
            mapOf(
                "object" to (100000 to 4096),
                "array" to (0 to 8192),
                "string" to (0 to 2048),
                "boolean" to (0 to 0)
            ),
            models.associate { it.id to (it.contextWindow to it.maxOutputTokens) }
        )
    }

    @Test
    fun keepsNamePrecedenceAndSkipsInvalidItems() {
        val models = parseModelsResponse(
            modelsJson(
                """{"id":"a","name":"Name","displayName":"Camel Name","display_name":"Display Name"}""",
                """{"id":"b","name":"B name"}""",
                """{"name":"missing id"}""",
                """null""",
                """{"id":"a","name":"duplicate"}""",
                """{"id":"c","display_name":{"unexpected":true},"name":"C name"}"""
            )
        )

        assertEquals(listOf("b", "c", "a"), models.map { it.id })
        assertEquals(listOf("B name", "C name", "Display Name"), models.map { it.name })
    }

    @Test
    fun missingDataReturnsEmptyList() {
        assertEquals(emptyList<AiAvailableModel>(), parseModelsResponse(null))
        assertEquals(emptyList<AiAvailableModel>(), parseModelsResponse("""{"object":"list"}"""))
        assertEquals(emptyList<AiAvailableModel>(), parseModelsResponse("""{"data":{}}"""))
    }

    private fun modelsJson(vararg items: String) = """{"object":"list","data":[${items.joinToString(",")}]}"""
}
