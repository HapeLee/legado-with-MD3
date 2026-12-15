package io.legado.app.help.readaloud.playback

import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.CloudTtsEngineGateway
import io.legado.app.domain.model.readaloud.CloudTtsAudio
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsVoiceConfig
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.domain.model.readaloud.CharacterPerformanceProfile
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.readaloud.SpeechRoleType
import io.legado.app.domain.model.readaloud.profile
import io.legado.app.utils.GSON
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CloudTtsAudioSynthesizer internal constructor(
    private val engineGateway: CloudTtsEngineGateway,
    // 注入点只给测试用：流式/回落两条落盘分支要能用桩 provider 断言，生产走默认注册表
    private val registry: CloudTtsProviderRegistry,
) {
    constructor(engineGateway: CloudTtsEngineGateway) : this(
        engineGateway = engineGateway,
        registry = CloudTtsProviderRegistry(),
    )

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
        /**
         * 合成端承担的倍率（播放-5 的拆分结果）。
         *
         * 调用方按 `ReadAloudSpeedSplit.synthesisPart` 算好再传，避免这里反向依赖设置层；
         * 引擎不支持语速参数时由 [normalizedFor] 归一到 1×，调用方必须用同一个判断算播放端剩余值。
         */
        synthesisSpeedMultiplier: Float = 1f,
    ): Boolean = withContext(Dispatchers.IO) {
        val engine = engineGateway.get(voice.engineId) ?: return@withContext false
        if (!engine.enabled) return@withContext false
        providerByEngineId = providerByEngineId + (engine.id to engine.provider)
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
                    // 音色自己的 speed 与全局拆分倍数相乘：前者是「这条音色听起来多快」，
                    // 后者是「全局倍速里交给合成端的那段」，两者语义独立
                    speed = (config.speed * synthesisSpeedMultiplier).coerceIn(0.1f, 8f),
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
     * 该音色所在引擎是否接受语速参数。
     *
     * 播放端要靠它算「合成端承担了多少」，判断口径必须与 [normalizedFor] 完全一致，
     * 否则会出现「合成端没变速、播放端却少变速」的整章慢放。
     *
     * 引擎查询是挂起函数，而播放参数是同步算的，所以这里只读合成时顺手记下的缓存；
     * 缓存里没有（这一章还没合成过）就按不支持处理——保守方向是「播放端全量变速」，
     * 也就是旧行为，不会出现语速翻倍。
     */
    fun supportsSynthesisSpeed(voice: ReadAloudVoice): Boolean =
        providerByEngineId[voice.engineId]?.profile?.controls?.speed == true

    @Volatile
    private var providerByEngineId: Map<String, CloudTtsProviderType> = emptyMap()

    /**
     * 落盘统一入口：目标格式为 wav 时先试 provider 的流式写入，不支持再回落整段合成。
     * 失败时删掉半截文件，避免留下「头里长度为 0」的残留。
     */
    private suspend fun writeAudio(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
        output: File,
    ): Boolean {
        val provider = registry.get(engine.provider)
        output.parentFile?.mkdirs()
        return try {
            val streamed = request.format == WAV_FORMAT && provider.streamTo(engine, request, output)
            if (!streamed) output.writeBytes(synthesizeWithProvider(engine, request).bytes)
            output.length() > 0
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    private companion object {
        const val WAV_FORMAT = "wav"
    }

    private suspend fun synthesizeWithProvider(
        engine: CloudTtsEngine,
        request: CloudTtsSynthesisRequest,
    ): CloudTtsAudio {
        return try {
            registry.get(engine.provider).synthesizeSuspend(engine, request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            val raw = e.message ?: e.javaClass.simpleName
            val sanitized = CloudTtsErrorSanitizer.sanitize(raw).ifBlank { e.javaClass.simpleName }
            if (sanitized == e.message) throw e
            throw IllegalArgumentException(sanitized, e)
        } catch (t: Exception) {
            val raw = t.message ?: t.javaClass.simpleName
            val sanitized = CloudTtsErrorSanitizer.sanitize(raw).ifBlank { t.javaClass.simpleName }
            if (t is IOException && sanitized == t.message) throw t
            throw IOException(sanitized, t)
        }
    }
}
