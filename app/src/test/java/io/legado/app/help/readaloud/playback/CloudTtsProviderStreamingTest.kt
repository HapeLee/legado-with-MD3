package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CloudTtsProviderStreamingTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val engine = CloudTtsEngine(
        id = "sync",
        name = "sync",
        provider = CloudTtsProviderType.OpenAiSpeech,
    )

    private val request = CloudTtsSynthesisRequest(
        text = "测试",
        voiceId = "v1",
        format = "wav",
    )

    @Test
    fun `未覆盖的实现默认不参与流式`() {
        val provider = object : CloudTtsProvider {
            override val type = CloudTtsProviderType.OpenAiSpeech
            override fun fetchVoices(engine: CloudTtsEngine) = emptyList<CloudTtsVoiceDescriptor>()
            override fun synthesize(
                engine: CloudTtsEngine,
                request: CloudTtsSynthesisRequest,
            ) = CloudTtsAudio(byteArrayOf(1, 2, 3), "wav", 24_000)
        }
        val output = File(folder.root, "fallback.wav")
        assertFalse(provider.streamTo(engine, request, output))
        assertFalse(output.exists())
    }

    @Test
    fun `覆盖后写入的 WAV 可被整段包装复现`() {
        val pcm = ByteArray(2_400) { 7 }
        val provider = object : CloudTtsProvider {
            override val type = CloudTtsProviderType.Mimo
            override fun fetchVoices(engine: CloudTtsEngine) = emptyList<CloudTtsVoiceDescriptor>()
            override fun synthesize(
                engine: CloudTtsEngine,
                request: CloudTtsSynthesisRequest,
            ) = CloudTtsAudio(pcm16MonoToWav(pcm, 24_000), "wav", 24_000)

            override fun streamTo(
                engine: CloudTtsEngine,
                request: CloudTtsSynthesisRequest,
                output: File,
            ): Boolean {
                WavStreamWriter(output, 24_000).use { writer ->
                    pcm.asList().chunked(300).forEach { writer.write(it.toByteArray()) }
                }
                return true
            }
        }
        val output = File(folder.root, "streamed.wav")
        assertTrue(provider.streamTo(engine, request, output))
        assertArrayEquals(pcm16MonoToWav(pcm, 24_000), output.readBytes())
    }
}
