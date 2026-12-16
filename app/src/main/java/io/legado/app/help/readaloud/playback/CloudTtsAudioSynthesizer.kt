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
import java.util.concurrent.ConcurrentHashMap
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
        providerByEngineId[engine.id] = engine.provider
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
        // 引擎不存在/停用属于配置问题：抛出而不是返回 false，调度层才能按 Config（不重试）
        // 当场回落到其它引擎，并给出真实原因。
        val engine = engineGateway.get(voice.engineId)
            ?: throw IllegalArgumentException("云 TTS 引擎不存在")
        require(engine.enabled) { "云 TTS 引擎已停用" }
        providerByEngineId[engine.id] = engine.provider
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
                    // 后者是「全局倍速里交给合成端的那段」，两者语义独立。
                    // 乘积按 provider 声明的取值区间夹取，不能等到 provider 的 require 抛异常；
                    // 非法音色语速（<=0 / NaN）按 1× 处理，与 ReadAloudSpeedSplit 的口径一致。
                    speed = ((config.speed.takeIf { it.isFinite() && it > 0f } ?: 1f) *
                        synthesisSpeedMultiplier).coerceIn(engine.provider.profile.speedRange),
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
     * 该音色所在云引擎允许的合成端语速区间；不支持语速参数或 provider 未知时返回 null。
     *
     * 能力来自 [preloadProviderTypes] 预加载的引擎表（以及每次 [synthesize] 的刷新），
     * 播放端与缓存键都用它算「合成端承担了多少」，口径与 [normalizedFor] 完全一致。
     */
    fun speedRangeFor(voice: ReadAloudVoice): ClosedFloatingPointRange<Float>? {
        if (voice.engineType != ReadAloudVoice.ENGINE_CLOUD) return null
        val profile = providerByEngineId[voice.engineId]?.profile ?: return null
        return if (profile.controls.speed) profile.speedRange else null
    }

    /** 兼容旧调用：引擎是否接受语速参数。 */
    fun supportsSynthesisSpeed(voice: ReadAloudVoice): Boolean = speedRangeFor(voice) != null

    /**
     * 预先加载 engineId → provider 映射。
     *
     * 不能等第一次合成时才顺手记录：播放端的倍速补偿、缓存键后缀在合成前就要算，
     * 服务重启后第一节若查不到能力会按「不支持」处理，和合成完后的播放端口径打架。
     */
    suspend fun preloadProviderTypes() = withContext(Dispatchers.IO) {
        val engines = runCatching { engineGateway.getAll() }.getOrNull() ?: return@withContext
        engines.forEach { providerByEngineId[it.id] = it.provider }
    }

    private val providerByEngineId = ConcurrentHashMap<String, CloudTtsProviderType>()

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
        } catch (e: TtsHttpStatusException) {
            // 非 2xx 已带状态码与 Retry-After，原样抛出供 TtsFailure 分类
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
