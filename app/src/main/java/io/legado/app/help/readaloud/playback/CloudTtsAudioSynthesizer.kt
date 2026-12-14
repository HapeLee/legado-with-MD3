package io.legado.app.help.readaloud.playback

import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.CloudTtsEngineGateway
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceConfig
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.domain.model.readaloud.CharacterPerformanceProfile
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.readaloud.SpeechRoleType
import io.legado.app.utils.GSON
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CloudTtsAudioSynthesizer(
    private val engineGateway: CloudTtsEngineGateway,
) {
    private val registry = CloudTtsProviderRegistry()

    suspend fun fetchVoices(engineId: String): List<CloudTtsVoiceDescriptor> =
        withContext(Dispatchers.IO) {
            val engine = engineGateway.get(engineId) ?: error("云 TTS 引擎不存在")
            require(engine.enabled) { "云 TTS 引擎已停用" }
            registry.get(engine.provider).fetchVoices(engine)
        }

    suspend fun fetchVoices(engine: CloudTtsEngine): List<CloudTtsVoiceDescriptor> =
        withContext(Dispatchers.IO) {
            registry.get(engine.provider).fetchVoices(engine)
        }

    suspend fun searchVoices(
        engine: CloudTtsEngine,
        query: String,
    ): List<CloudTtsVoiceDescriptor> =
        withContext(Dispatchers.IO) {
            registry.get(engine.provider).searchVoices(engine, query)
        }

    internal suspend fun resolveCustomVoices(
        engine: CloudTtsEngine,
        entries: List<BreezeCustomVoiceEntry>,
    ): List<CloudTtsVoiceDescriptor> =
        withContext(Dispatchers.IO) {
            registry.get(engine.provider).resolveCustomVoices(engine, entries)
        }

    suspend fun synthesize(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
        output: File,
    ): Boolean = withContext(Dispatchers.IO) {
        CloudTtsSynthesisQuota.with(engine) {
            writeAudio(
                engine = engine,
                request = request.normalizedFor(engine.provider),
                output = output,
            )
        }
    }

    suspend fun synthesize(
        voice: ReadAloudVoice,
        text: String,
        output: File,
        styleOverride: String = "",
        characterPerformance: CharacterPerformanceProfile? = null,
        roleType: SpeechRoleType = SpeechRoleType.Unknown,
    ): Boolean = withContext(Dispatchers.IO) {
        val engine = engineGateway.get(voice.engineId) ?: return@withContext false
        if (!engine.enabled) return@withContext false
        val config = runCatching {
            GSON.fromJson(voice.traitsJson, CloudTtsVoiceConfig::class.java)
        }.onFailure {
            // 静默回退默认配置的后果是「用户配的音色参数不生效」，没有日志就只能靠猜：
            // 听感变了却找不到原因。回退照旧，但要说一声。
            AppLog.put(
                "音色「${voice.displayName.ifBlank { voice.speakerId }}」参数解析失败，已用默认参数：" +
                    it.localizedMessage
            )
        }.getOrNull() ?: CloudTtsVoiceConfig()
        val supportedStyles = runCatching {
            GSON.fromJson(voice.emotionCatalogJson, Array<String>::class.java).toSet()
        }.getOrDefault(emptySet())
        val emotionControl = if (config.automaticEmotion != false) {
            CloudTtsEmotionMapper.map(engine.provider, styleOverride)
        } else {
            CloudTtsEmotionControl()
        }
        val mappedStyle = emotionControl.style.takeIf { it in supportedStyles }
        val characterInstruction = if (config.characterPersonality != false) {
            CharacterPerformanceInstructionBuilder.build(engine.provider, characterPerformance)
        } else ""
        val roleInstruction = if (config.thoughtPerformance != false) {
            CloudTtsRoleInstructionMapper.map(engine.provider, roleType)
        } else ""
        val instructions = listOfNotNull(
            config.instructions.takeIf(String::isNotBlank),
            characterInstruction.takeIf(String::isNotBlank),
            roleInstruction.takeIf(String::isNotBlank),
            emotionControl.instruction.takeIf(String::isNotBlank),
        ).joinToString(" ")
        CloudTtsSynthesisQuota.with(engine) {
            writeAudio(
                engine = engine,
                request = CloudTtsSynthesisRequest(
                    text = text,
                    voiceId = voice.speakerId,
                    locale = config.locale,
                    style = mappedStyle ?: config.style,
                    role = config.role,
                    instructions = instructions,
                    speed = config.speed,
                    pitch = config.pitch,
                    volume = config.volume,
                    format = config.format,
                    sampleRate = config.sampleRate,
                ).normalizedFor(engine.provider),
                output = output,
            )
        }
    }

    /**
     * 落盘统一入口：目标格式为 wav 时先试 provider 的流式写入，不支持再回落整段合成。
     * 失败时删掉半截文件，避免留下「头里长度为 0」的残留。
     */
    private fun writeAudio(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
        output: File,
    ): Boolean {
        val provider = registry.get(engine.provider)
        output.parentFile?.mkdirs()
        return try {
            val streamed = request.format == WAV_FORMAT && provider.streamTo(engine, request, output)
            if (!streamed) output.writeBytes(provider.synthesize(engine, request).bytes)
            output.length() > 0
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    private companion object {
        const val WAV_FORMAT = "wav"
    }
}
