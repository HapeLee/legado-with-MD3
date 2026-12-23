package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.ReadAloudVoice
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadAloudVoiceAvailabilityTest {
    private fun voice(id: String, type: String, engineId: String) = ReadAloudVoice(
        id = id,
        engineType = type,
        engineId = engineId,
        speakerId = "spk-$id",
        displayName = id,
    )

    @Test
    fun `云引擎被停用后其音色被剔除`() {
        val voices = listOf(
            voice("a", ReadAloudVoice.ENGINE_CLOUD, "engine-1"),
            voice("b", ReadAloudVoice.ENGINE_CLOUD, "engine-2"),
        )
        val kept = ReadAloudVoiceAvailability.filter(
            voices = voices,
            cloudEngineIds = setOf("engine-1"),
            httpSourceIds = emptySet(),
            systemEngineAvailable = { true },
        )
        assertEquals(listOf("a"), kept.map { it.id })
    }

    @Test
    fun `系统引擎卸载后其音色被剔除，前缀不影响判断`() {
        val voices = listOf(
            voice("sys-ok", ReadAloudVoice.ENGINE_SYSTEM, "system:com.google.android.tts"),
            voice("sys-gone", ReadAloudVoice.ENGINE_SYSTEM, "system:com.xiaomi.tts"),
        )
        val checked = mutableListOf<String>()
        val kept = ReadAloudVoiceAvailability.filter(
            voices = voices,
            cloudEngineIds = emptySet(),
            httpSourceIds = emptySet(),
            systemEngineAvailable = { pkg ->
                checked += pkg
                pkg == "com.google.android.tts"
            },
        )
        assertEquals(listOf("sys-ok"), kept.map { it.id })
        assertEquals(listOf("com.google.android.tts", "com.xiaomi.tts"), checked)
    }

    @Test
    fun `HTTP 源删除后其音色被剔除`() {
        val voices = listOf(
            voice("h1", ReadAloudVoice.ENGINE_HTTP, "1902"),
            voice("h2", ReadAloudVoice.ENGINE_HTTP, "1903"),
        )
        val kept = ReadAloudVoiceAvailability.filter(
            voices = voices,
            cloudEngineIds = emptySet(),
            httpSourceIds = setOf("1902"),
            systemEngineAvailable = { true },
        )
        assertEquals(listOf("h1"), kept.map { it.id })
    }

    @Test
    fun `系统默认引擎的空包名不做包查询且保留`() {
        val voices = listOf(
            voice("sys-default", ReadAloudVoice.ENGINE_SYSTEM, ""),
            voice("sys-prefix-only", ReadAloudVoice.ENGINE_SYSTEM, "system:"),
            voice("sys-gone", ReadAloudVoice.ENGINE_SYSTEM, "system:com.xiaomi.tts"),
        )
        val checked = mutableListOf<String>()
        val kept = ReadAloudVoiceAvailability.filter(
            voices = voices,
            cloudEngineIds = emptySet(),
            httpSourceIds = emptySet(),
            systemEngineAvailable = { pkg ->
                checked += pkg
                pkg == "com.google.android.tts"
            },
        )
        assertEquals(listOf("sys-default", "sys-prefix-only"), kept.map { it.id })
        assertEquals(listOf("com.xiaomi.tts"), checked)
    }

    @Test
    fun `引擎都在时原样返回并保持顺序`() {
        val voices = listOf(
            voice("h1", ReadAloudVoice.ENGINE_HTTP, "1"),
            voice("c1", ReadAloudVoice.ENGINE_CLOUD, "cloud-1"),
            voice("s1", ReadAloudVoice.ENGINE_SYSTEM, "system:a.b"),
        )
        val kept = ReadAloudVoiceAvailability.filter(
            voices = voices,
            cloudEngineIds = setOf("cloud-1"),
            httpSourceIds = setOf("1"),
            systemEngineAvailable = { true },
        )
        assertEquals(listOf("h1", "c1", "s1"), kept.map { it.id })
    }
}
