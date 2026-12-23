package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.CloudTtsControlCapabilities
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudTtsProviderCapabilityTest {

    private val declared = mapOf(
        CloudTtsProviderType.OpenAiSpeech to
            CloudTtsControlCapabilities(speed = true, instructions = true),
        CloudTtsProviderType.GeminiTts to
            CloudTtsControlCapabilities(instructions = true),
        CloudTtsProviderType.Mimo to
            CloudTtsControlCapabilities(instructions = true),
        CloudTtsProviderType.BreezeTts to
            CloudTtsControlCapabilities(speed = true, volume = true, instructions = true),
        CloudTtsProviderType.FishAudio to
            CloudTtsControlCapabilities(speed = true, volume = true, instructions = true),
        CloudTtsProviderType.AzureSpeech to
            CloudTtsControlCapabilities(speed = true, pitch = true, volume = true),
        CloudTtsProviderType.AlibabaCloud to
            CloudTtsControlCapabilities(instructions = true),
        CloudTtsProviderType.AwsPolly to
            CloudTtsControlCapabilities(),
        CloudTtsProviderType.Volcengine to
            CloudTtsControlCapabilities(speed = true, pitch = true, volume = true),
    )

    private fun request(
        speed: Float = 1f,
        pitch: Float = 1f,
        volume: Float = 1f,
        instructions: String = "",
        format: String = "mp3",
    ) = CloudTtsSynthesisRequest(
        text = "测试",
        voiceId = "voice-1",
        speed = speed,
        pitch = pitch,
        volume = volume,
        instructions = instructions,
        format = format,
    )

    @Test
    fun `能力位表覆盖全部 provider`() {
        assertEquals(CloudTtsProviderType.entries.toSet(), declared.keys)
    }

    @Test
    fun `声明与 provider 实际行为一致`() {
        declared.forEach { (type, capabilities) ->
            assertEquals(type.storageValue, capabilities, type.profile.controls)
        }
    }

    @Test
    fun `每家的格式表非空且首项即默认值`() {
        declared.keys.forEach { type ->
            val formats = type.profile.audioFormats
            assertTrue("${type.storageValue} 格式表为空", formats.isNotEmpty())
            assertEquals(
                "${type.storageValue} 首项应为小写",
                formats.first().lowercase(),
                formats.first(),
            )
        }
    }

    @Test
    fun `不支持的语速音调音量归一到中性值`() {
        val aggressive = request(speed = 2f, pitch = 1.4f, volume = 0.3f)

        val gemini = aggressive.normalizedFor(CloudTtsProviderType.GeminiTts)
        assertEquals(1f, gemini.speed, 0.0001f)
        assertEquals(1f, gemini.pitch, 0.0001f)
        assertEquals(1f, gemini.volume, 0.0001f)

        val polly = aggressive.normalizedFor(CloudTtsProviderType.AwsPolly)
        assertEquals(1f, polly.speed, 0.0001f)
        assertEquals(1f, polly.volume, 0.0001f)

        val azure = aggressive.normalizedFor(CloudTtsProviderType.AzureSpeech)
        assertEquals(2f, azure.speed, 0.0001f)
        assertEquals(1.4f, azure.pitch, 0.0001f)
        assertEquals(0.3f, azure.volume, 0.0001f)
    }

    @Test
    fun `不支持的指令被丢弃，支持的保留`() {
        val withInstructions = request(instructions = "用绷紧的声线读")

        assertEquals("", withInstructions.normalizedFor(CloudTtsProviderType.AzureSpeech).instructions)
        assertEquals("", withInstructions.normalizedFor(CloudTtsProviderType.Volcengine).instructions)
        assertEquals(
            "用绷紧的声线读",
            withInstructions.normalizedFor(CloudTtsProviderType.FishAudio).instructions,
        )
        assertEquals(
            "用绷紧的声线读",
            withInstructions.normalizedFor(CloudTtsProviderType.Mimo).instructions,
        )
    }

    @Test
    fun `越界的音频格式夹断到声明集合内`() {
        assertEquals(
            "mp3",
            request(format = "wav").normalizedFor(CloudTtsProviderType.Mimo).format,
        )
        assertEquals(
            "mp3",
            request(format = "ogg").normalizedFor(CloudTtsProviderType.OpenAiSpeech).format,
        )
        assertEquals(
            "pcm",
            request(format = "pcm").normalizedFor(CloudTtsProviderType.BreezeTts).format,
        )
        assertEquals(
            "wav",
            request(format = "WAV").normalizedFor(CloudTtsProviderType.AwsPolly).format,
        )
    }

    @Test
    fun `Polly 与火山引擎的格式白名单各自独立`() {
        assertEquals(
            listOf("mp3", "ogg_vorbis", "wav"),
            CloudTtsProviderType.AwsPolly.profile.audioFormats,
        )
        assertEquals(
            listOf("mp3", "ogg_opus", "wav", "pcm"),
            CloudTtsProviderType.Volcengine.profile.audioFormats,
        )
        assertFalse("ogg_opus" in CloudTtsProviderType.AwsPolly.profile.audioFormats)
        assertTrue("ogg_opus" in CloudTtsProviderType.Volcengine.profile.audioFormats)
    }

    @Test
    fun `语速按 provider 区间夹断`() {
        assertEquals(4f, request(speed = 99f).normalizedFor(CloudTtsProviderType.OpenAiSpeech).speed, 0.0001f)
        assertEquals(0.25f, request(speed = 0.01f).normalizedFor(CloudTtsProviderType.OpenAiSpeech).speed, 0.0001f)
        assertEquals(2f, request(speed = 5f).normalizedFor(CloudTtsProviderType.BreezeTts).speed, 0.0001f)
        assertEquals(0.5f, request(speed = 0.01f).normalizedFor(CloudTtsProviderType.FishAudio).speed, 0.0001f)
        assertEquals(3f, request(speed = 5f).normalizedFor(CloudTtsProviderType.Volcengine).speed, 0.0001f)
        assertEquals(0.2f, request(speed = 0.01f).normalizedFor(CloudTtsProviderType.Volcengine).speed, 0.0001f)
    }

    @Test
    fun `不读取模型的 provider 不渲染模型输入`() {
        assertFalse(CloudTtsProviderType.AzureSpeech.profile.modelInputEnabled)
        assertFalse(CloudTtsProviderType.Volcengine.profile.modelInputEnabled)
        declared.keys
            .filterNot {
                it == CloudTtsProviderType.AzureSpeech || it == CloudTtsProviderType.Volcengine
            }
            .forEach { type ->
                assertTrue(type.storageValue, type.profile.modelInputEnabled)
            }
    }
}
