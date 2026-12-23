package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.ReadAloudVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechFallbackChainTest {

    private fun voice(
        id: String,
        engineType: String,
        engineId: String,
        enabled: Boolean = true,
        available: Boolean = true,
        excluded: Boolean = false,
    ) = ReadAloudVoice(
        id = id,
        engineType = engineType,
        engineId = engineId,
        speakerId = "",
        displayName = id,
        enabled = enabled,
        available = available,
        excluded = excluded,
    )

    @Test
    fun `跳过刚失败的引擎`() {
        val failed = voice("a", ReadAloudVoice.ENGINE_HTTP, "1")
        val other = voice("b", ReadAloudVoice.ENGINE_CLOUD, "2")
        val next = SpeechFallbackChain.next(
            failedEngineKeys = setOf(SpeechFallbackChain.engineKey(failed)),
            candidates = listOf(failed, other),
        )
        assertEquals("b", next?.id)
    }

    @Test
    fun `同一引擎只取一个候选`() {
        val first = voice("a", ReadAloudVoice.ENGINE_HTTP, "1")
        val second = voice("b", ReadAloudVoice.ENGINE_HTTP, "1")
        val next = SpeechFallbackChain.next(emptySet(), listOf(first, second))
        assertEquals("a", next?.id)
    }

    @Test
    fun `不可用或排除的音色不进候选`() {
        val disabled = voice("a", ReadAloudVoice.ENGINE_HTTP, "1", enabled = false)
        val unavailable = voice("b", ReadAloudVoice.ENGINE_CLOUD, "2", available = false)
        val excluded = voice("c", ReadAloudVoice.ENGINE_SYSTEM, "com.x", excluded = true)
        assertNull(
            SpeechFallbackChain.next(emptySet(), listOf(disabled, unavailable, excluded))
        )
    }

    @Test
    fun `没有候选时返回 null`() {
        val only = voice("a", ReadAloudVoice.ENGINE_CLOUD, "1")
        assertNull(
            SpeechFallbackChain.next(
                failedEngineKeys = setOf(SpeechFallbackChain.engineKey(only)),
                candidates = listOf(only),
            )
        )
    }

    @Test
    fun `引擎键区分类型与实例`() {
        assertEquals(
            "http:12",
            SpeechFallbackChain.engineKey(voice("a", ReadAloudVoice.ENGINE_HTTP, "12")),
        )
        assertEquals(
            "system:com.google.android.tts",
            SpeechFallbackChain.engineKey(
                voice("b", ReadAloudVoice.ENGINE_SYSTEM, "com.google.android.tts")
            ),
        )
    }
}
