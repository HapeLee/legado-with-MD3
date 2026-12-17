package io.legado.app.help.readaloud.playback

import io.legado.app.domain.gateway.CloudTtsEngineGateway
import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.readaloud.profile
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云合成落盘两条分支（切片 7 的测试落点）：wav 流式边收边写、不支持/失败时回落整段。
 * 用桩 provider 注入注册表，钉住「流式成功不再整段合成」「回落覆盖半截文件」
 * 「异常清掉半截文件」三个口径。
 */
class CloudTtsAudioSynthesizerTest {

    private class StubProvider(
        override val type: CloudTtsProviderType,
        private val fullBytes: ByteArray = ByteArray(0),
        private val streamBehavior: (File) -> Boolean = { false },
    ) : CloudTtsProvider {
        var synthesizeCalls = 0
        var streamCalls = 0

        override fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor> = emptyList()

        override fun synthesize(engine: CloudTtsEngine, request: CloudTtsSynthesisRequest): CloudTtsAudio {
            synthesizeCalls++
            return CloudTtsAudio(fullBytes, request.format)
        }

        override fun streamTo(engine: CloudTtsEngine, request: CloudTtsSynthesisRequest, output: File): Boolean {
            streamCalls++
            return streamBehavior(output)
        }
    }

    private class FakeGateway(private val engine: CloudTtsEngine) : CloudTtsEngineGateway {
        override fun observeAll(): Flow<List<CloudTtsEngine>> = flowOf(listOf(engine))
        override suspend fun getAll(): List<CloudTtsEngine> = listOf(engine)
        override suspend fun get(id: String): CloudTtsEngine? = engine.takeIf { it.id == id }
        override suspend fun upsert(engine: CloudTtsEngine) = Unit
        override suspend fun delete(engine: CloudTtsEngine) = Unit
    }

    private fun engine(provider: CloudTtsProviderType) =
        CloudTtsEngine(id = "eng-1", name = "测试引擎", provider = provider)

    private fun request(format: String) =
        CloudTtsSynthesisRequest(text = "你好，世界。", voiceId = "v1", format = format)

    private suspend fun withOutput(block: suspend (File) -> Unit) {
        val output = File.createTempFile("cloud-tts-synth-test", ".bin")
        try {
            block(output)
        } finally {
            output.delete()
        }
    }

    @Test fun `wav流式成功时逐段落盘且不再整段合成`() = runTest {
        val first = ByteArray(44) { it.toByte() }
        val second = ByteArray(128) { (it + 1).toByte() }
        val provider = StubProvider(
            type = CloudTtsProviderType.AlibabaCloud,
            streamBehavior = { file ->
                FileOutputStream(file).use { it.write(first) }
                FileOutputStream(file, true).use { it.write(second) }
                true
            },
        )
        val synthesizer = CloudTtsAudioSynthesizer(
            FakeGateway(engine(CloudTtsProviderType.AlibabaCloud)),
            CloudTtsProviderRegistry(listOf(provider)),
        )
        withOutput { output ->
            val ok = synthesizer.synthesize(engine(CloudTtsProviderType.AlibabaCloud), request("wav"), output)
            assertTrue(ok)
            assertArrayEquals(first + second, output.readBytes())
            assertEquals(1, provider.streamCalls)
            assertEquals("流式成功后不得再整段合成", 0, provider.synthesizeCalls)
        }
    }

    @Test fun `provider不支持流式时回落整段合成并覆盖半截文件`() = runTest {
        val full = ByteArray(256) { it.toByte() }
        val provider = StubProvider(
            type = CloudTtsProviderType.AlibabaCloud,
            fullBytes = full,
            streamBehavior = { file ->
                file.writeBytes(ByteArray(10))
                false
            },
        )
        val synthesizer = CloudTtsAudioSynthesizer(
            FakeGateway(engine(CloudTtsProviderType.AlibabaCloud)),
            CloudTtsProviderRegistry(listOf(provider)),
        )
        withOutput { output ->
            val ok = synthesizer.synthesize(engine(CloudTtsProviderType.AlibabaCloud), request("wav"), output)
            assertTrue(ok)
            assertArrayEquals("回落必须整段覆盖，不能留着流式的半截头", full, output.readBytes())
            assertEquals(1, provider.streamCalls)
            assertEquals(1, provider.synthesizeCalls)
        }
    }

    @Test fun `流式写入中途失败时清掉半截文件并抛出`() = runTest {
        val provider = StubProvider(
            type = CloudTtsProviderType.AlibabaCloud,
            streamBehavior = { file ->
                file.writeBytes(ByteArray(10))
                error("连接中断")
            },
        )
        val synthesizer = CloudTtsAudioSynthesizer(
            FakeGateway(engine(CloudTtsProviderType.AlibabaCloud)),
            CloudTtsProviderRegistry(listOf(provider)),
        )
        withOutput { output ->
            val thrown = runCatching {
                synthesizer.synthesize(engine(CloudTtsProviderType.AlibabaCloud), request("wav"), output)
            }.exceptionOrNull()
            assertEquals("连接中断", thrown?.message)
            assertFalse("半截文件必须被清掉，不能留下长度为 0 头的残留", output.exists())
        }
    }

    @Test fun `非wav格式不尝试流式直接整段合成`() = runTest {
        val full = ByteArray(64) { it.toByte() }
        val provider = StubProvider(
            type = CloudTtsProviderType.OpenAiSpeech,
            fullBytes = full,
            streamBehavior = { error("非 wav 不应走流式") },
        )
        val synthesizer = CloudTtsAudioSynthesizer(
            FakeGateway(engine(CloudTtsProviderType.OpenAiSpeech)),
            CloudTtsProviderRegistry(listOf(provider)),
        )
        withOutput { output ->
            val ok = synthesizer.synthesize(engine(CloudTtsProviderType.OpenAiSpeech), request("mp3"), output)
            assertTrue(ok)
            assertArrayEquals(full, output.readBytes())
            assertEquals(0, provider.streamCalls)
            assertEquals(1, provider.synthesizeCalls)
        }
    }

    @Test fun `停用引擎时抛出配置异常而不是返回false`() = runTest {
        val disabled = engine(CloudTtsProviderType.AlibabaCloud).copy(enabled = false)
        val provider = StubProvider(type = CloudTtsProviderType.AlibabaCloud)
        val synthesizer = CloudTtsAudioSynthesizer(
            FakeGateway(disabled),
            CloudTtsProviderRegistry(listOf(provider)),
        )
        val voice = ReadAloudVoice(
            id = "v1",
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = disabled.id,
            speakerId = "s1",
            displayName = "音色",
        )
        withOutput { output ->
            val thrown = runCatching {
                synthesizer.synthesize(voice, "你好", output)
            }.exceptionOrNull()
            assertTrue(thrown is IllegalArgumentException)
            assertEquals("云 TTS 引擎已停用", thrown?.message)
            assertEquals("停用引擎不得发起合成", 0, provider.synthesizeCalls)
        }
    }

    @Test fun `预加载后播放端能查到引擎的语速区间`() = runTest {
        val synthesizer = CloudTtsAudioSynthesizer(
            FakeGateway(engine(CloudTtsProviderType.Volcengine)),
            CloudTtsProviderRegistry(listOf(StubProvider(CloudTtsProviderType.Volcengine))),
        )
        val voice = ReadAloudVoice(
            id = "v1",
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = "eng-1",
            speakerId = "s1",
            displayName = "音色",
        )
        assertEquals(null, synthesizer.speedRangeFor(voice))

        synthesizer.preloadProviderTypes()

        assertEquals(
            CloudTtsProviderType.Volcengine.profile.speedRange,
            synthesizer.speedRangeFor(voice),
        )
    }

    @Test fun `整段合成返回空音频时判失败`() = runTest {
        val provider = StubProvider(type = CloudTtsProviderType.AlibabaCloud, fullBytes = ByteArray(0))
        val synthesizer = CloudTtsAudioSynthesizer(
            FakeGateway(engine(CloudTtsProviderType.AlibabaCloud)),
            CloudTtsProviderRegistry(listOf(provider)),
        )
        withOutput { output ->
            val ok = synthesizer.synthesize(engine(CloudTtsProviderType.AlibabaCloud), request("wav"), output)
            assertFalse("0 字节不是可播音频", ok)
        }
    }
}