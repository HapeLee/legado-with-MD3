package io.legado.app.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.script.ScriptException
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.VoiceEffectPreset
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.domain.gateway.CloudTtsEngineGateway
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.domain.gateway.ReadAloudVoiceGateway
import io.legado.app.domain.model.readaloud.ReadAloudPlaybackCursor
import io.legado.app.domain.model.readaloud.ReadAloudPlaybackQueue
import io.legado.app.domain.model.readaloud.CloudTtsVoiceConfig
import io.legado.app.domain.model.readaloud.PronunciationLexicon
import io.legado.app.domain.model.readaloud.ReadAloudSpeedLimit
import io.legado.app.domain.model.readaloud.ReadAloudSpeedSplit
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.readaloud.SpeechEngineRoute
import io.legado.app.domain.model.readaloud.SpeechRoleType
import io.legado.app.domain.model.readaloud.SpeechTimingEstimator
import io.legado.app.domain.model.readaloud.SpeechVoiceRouter
import io.legado.app.domain.model.readaloud.SystemTtsVoiceConfig
import io.legado.app.domain.model.readaloud.shouldSpeakChapterTitle
import io.legado.app.domain.model.settings.ReadAloudContentSplitMode
import io.legado.app.domain.model.settings.ReadAloudSettings
import io.legado.app.exception.NoStackTraceException
import io.legado.app.feature.reader.core.readaloud.ReaderReadAloudChapter
import io.legado.app.feature.reader.core.readaloud.readAloudSpeechText
import io.legado.app.help.book.BookHelp
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.exoplayer.InputStreamDataSource
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.readaloud.effect.VoiceEffectAudio
import io.legado.app.help.readaloud.effect.VoiceEffectStore
import io.legado.app.help.readaloud.playback.CharacterPerformanceInstructionBuilder
import io.legado.app.help.readaloud.playback.CloudTtsAudioSynthesizer
import io.legado.app.help.readaloud.playback.CloudTtsEmotionMapper
import io.legado.app.help.readaloud.playback.CloudTtsRoleInstructionMapper
import io.legado.app.help.readaloud.playback.HttpTtsAudioSynthesizer
import io.legado.app.help.readaloud.playback.HttpTtsEmotionMapper
import io.legado.app.help.readaloud.playback.PlaybackSpeedLimits
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import io.legado.app.help.readaloud.playback.ReadAloudDownloadQueue
import io.legado.app.help.readaloud.playback.SpeechFallbackChain
import io.legado.app.help.readaloud.playback.SpeakFilePublisher
import io.legado.app.help.readaloud.playback.SynthesisFailureNotice
import io.legado.app.help.readaloud.playback.SystemTtsFileSynthesizer
import io.legado.app.help.readaloud.playback.SystemTtsRateCeiling
import io.legado.app.help.readaloud.playback.TtsCacheTextIndex
import io.legado.app.help.readaloud.playback.TtsContentException
import io.legado.app.help.readaloud.playback.TtsFailure
import io.legado.app.help.readaloud.playback.TtsRetryPolicy
import io.legado.app.help.readaloud.playback.httpTtsAudioCacheSourceKey
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.readaloud.ReadAloudBookSession
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import org.koin.java.KoinJavaComponent.get
import org.mozilla.javascript.WrappedException
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 在线朗读
 */
@SuppressLint("UnsafeOptInUsageError")
class HttpReadAloudService : BaseReadAloudService(),
    Player.Listener {
    override val useSpeechPlaybackQueue: Boolean = true

    protected override val currentSpeechRate: Float
        get() = synthesisSpeed(ReadAloud.httpTTS) * globalPlaybackSpeed

    private val httpAudioSynthesizer = HttpTtsAudioSynthesizer(GlobalContext.get().get<HttpTtsRepository>())
    private val readAloudSettingsGateway = GlobalContext.get().get<ReadAloudSettingsGateway>()
    private var readAloudSettings: ReadAloudSettings = readAloudSettingsGateway.currentSettings

    private val speechRatePlay: Int
        get() = if (readAloudSettings.ttsFollowSys) 5 else readAloudSettings.ttsSpeechRate

    /**
     * 全局语速倍率, 由设置里的朗读语速换算而来, 在播放端 (ExoPlayer) 变速,
     * 对所有来源的音频 (http/系统/云端合成) 统一生效。
     *
     * ExoPlayer 的默认音频链路在 DefaultAudioSink.setPlaybackParameters() 里把倍率夹到
     * 8.0×；这里先按同一上限收敛，保证进度估算与 UI 显示的倍率一致。
     */
    private val globalPlaybackSpeed: Float
        get() = ReadAloudSpeedLimit.clampRate(
            (speechRatePlay + 5) / 10f,
            readAloudSettings.playbackSpeedCap,
        ).coerceAtMost(PlaybackSpeedLimits.EXOPLAYER_MAX)

    /**
     * 源级合成语速倍率, 仅当源接口支持语速参数 ({{speakSpeed}}) 时影响返回的音频。
     * 全局语速不参与合成, 避免与播放端变速叠加。
     */
    private fun synthesisSpeed(httpTts: HttpTTS?): Float =
        ((httpTts?.speed ?: DEFAULT_TTS_SPEED) + 5) / 10f

    /** 云引擎在合成端承担的倍率；关闭开关或引擎不接受语速参数时恒为 1×。 */
    private fun cloudSynthesisSpeedMultiplier(voice: ReadAloudVoice): Float {
        if (voice.engineType != ReadAloudVoice.ENGINE_CLOUD) return 1f
        val speedRange = cloudTtsAudioSynthesizer.speedRangeFor(voice) ?: return 1f
        val voiceSpeed = runCatching {
            GSON.fromJson(voice.traitsJson, CloudTtsVoiceConfig::class.java)?.speed
        }.getOrNull() ?: 1f
        return ReadAloudSpeedSplit.synthesisPart(
            globalRate = globalPlaybackSpeed,
            enabled = readAloudSettings.synthesisSpeedSplit,
            supportsSynthesisSpeed = true,
            voiceSpeed = voiceSpeed,
            speedRange = speedRange,
        )
    }

    /**
     * 云引擎能力表在进播放/下载/预合成前先加载好。
     *
     * 服务重启后内存表是空的，若等第一句合成时才记录 provider，缓存键、合成倍数和播放端
     * 补偿会在这之前先算一遍，拿到的结论互相打架（首句 1× 合成却按拆分播放）。
     */
    private suspend fun ensureCloudProviderTypesLoaded() {
        if (cloudProviderTypesLoaded) return
        cloudProviderTypesMutex.withLock {
            if (cloudProviderTypesLoaded) return@withLock
            cloudTtsAudioSynthesizer.preloadProviderTypes()
            cloudProviderTypesLoaded = true
        }
    }

    private val cloudProviderTypesMutex = Mutex()
    @Volatile
    private var cloudProviderTypesLoaded = false

    /** 全局任务上限；实际源的配额在共用合成器中约束。 */
    private fun synthesisConcurrency(): Int = readAloudSettings.ttsPreSynthesisConcurrency
        .coerceIn(1, HttpTTS.MAX_SYNTHESIS_THREAD_COUNT)

    /**
     * 合成失败对用户的呈现。静音占位保证播放不中断，但用户听到的是整句消失，
     * 所以逐句提示前两句、章末汇总其余，避免整章失败时刷屏。
     */
    private val synthesisFailures = SynthesisFailureNotice(
        notify = { message -> AppLog.put(message, null, true) },
    )

    /** 单引擎重试策略：429 读 `Retry-After`、5xx 指数退避、审核/配置类当场放弃。 */
    private val retryPolicy = TtsRetryPolicy()

    /**
     * 回落候选来自已保存的音色表；引擎可用性过滤在仓库侧已完成。
     *
     * 取用放在 lazy 里：它只在回落真正发生时才需要，构造期就去解析会让只跑播放路径的
     * 单测（没装音色仓库）直接 NoDefinitionFound。
     */
    private val readAloudVoiceGateway by lazy { GlobalContext.get().get<ReadAloudVoiceGateway>() }

    private data class PreDownloadChapter(
        val chapterTitle: String,
        val queue: ReadAloudPlaybackQueue,
        val contentList: List<String>,
    )

    private val exoPlayer: ExoPlayer by lazy {
        ExoPlayer.Builder(this).build()
    }

    /** 变声器的会话级效果（混响 / 带通）挂在朗读播放器上，随当前条切换。 */
    private val voiceEffectAudio by lazy { VoiceEffectAudio() }

    /** 只是用来把「读时长排音效位置」推到下一帧，不是计时器（计时交给媒体时钟）。 */
    private val soundHandler = Handler(Looper.getMainLooper())

    private fun cueEffect(index: Int): VoiceEffectPreset? =
        playbackQueue.cues.getOrNull(index)
            ?.let { VoiceEffectStore.ofSpeech(it.voiceEffect, it.characterId) }

    /**
     * 把这一单元身上的音效排到**媒体时钟**的命中位置上。
     *
     * 音效串来自 [takeCueSounds]（格式契约在 RegexCastSplitter 底部），落到
     * [io.legado.app.help.readaloud.playback.ReadAloudEffectPlayer] 的 prime + play。
     * 起播时刻用 `PlayerMessage.setPosition` 投递——它按真正播出的位置触发；换句回调比
     * 出声位置提前一整段管线缓冲，不能做基准。时长要等下一循环帧再读（见 [soundHandler]），
     * 文件则现在就 [io.legado.app.help.readaloud.playback.ReadAloudEffectPlayer.prime] 读完，
     * 到点只剩 `start()`。
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun scheduleCueSounds(index: Int) {
        val sounds = takeCueSounds(index)
        if (sounds.isEmpty()) return
        sounds.forEach { (path, permille) ->
            readAloudEffect.prime(path)
            if (permille <= 0) {
                readAloudEffect.play(path)
                return@forEach
            }
            // 转场那一刻 `duration` 可能还是上一条的，下一帧再读时长算位置
            soundHandler.post {
                val durationMs = exoPlayer.duration
                if (durationMs == C.TIME_UNSET || durationMs <= 0L) {
                    readAloudEffect.play(path)
                    return@post
                }
                val target = (exoPlayer.currentPosition + durationMs * permille / 1000L)
                    .coerceAtMost(durationMs)
                val sent = runCatching {
                    exoPlayer.createMessage { _, _ -> readAloudEffect.play(path) }
                        .setType(SOUND_MESSAGE_TYPE)
                        .setLooper(Looper.getMainLooper())
                        .setPosition(exoPlayer.currentMediaItemIndex, target)
                        .setDeleteAfterDelivery(true)
                        .send()
                    true
                }.getOrDefault(false)
                if (!sent) readAloudEffect.play(path)
            }
        }
    }

    /** 某一句应该有的播放参数：这一句的音高/语速 × 全局语速，最终再按 ExoPlayer 链路封顶。 */
    private fun playbackParametersFor(index: Int) =
        VoiceEffectAudio.parameters(
            cueEffect(index),
            playbackSpeedFor(index),
            PlaybackSpeedLimits.EXOPLAYER_MAX,
        )

    /**
     * 这一句播放端该用多大倍率。
     *
     * 云引擎开启合成端拆分后，合成出来的音频本身已经是「全局倍率 / 播放端倍数」的速度，
     * 播放端再套全局倍率会得到两倍于设置的语速。所以这里按 cue 自己的音色回算剩余倍数：
     * 没开拆分或引擎不接受语速参数时，剩余倍数等于全局倍率，与旧行为完全一致。
     */
    private fun playbackSpeedFor(index: Int): Float {
        // 优先用这一格音频实际烘焙时的倍率：播放中改全局倍速或拆分开关时，队列里旧音频
        // 的合成倍率不会跟着变，按当前设置重算会把语速叠成 2× 或 4×。
        val baked = playbackCueBakedSpeeds[index]
        if (baked != null && baked > 0f) {
            return ReadAloudSpeedSplit.playerPart(globalPlaybackSpeed, baked)
        }
        val voice = playbackFallbackVoices[index]
            ?: playbackQueue.cues.getOrNull(index)?.voice
            ?: defaultCloudRouteVoice()
        if (voice == null) return globalPlaybackSpeed
        return ReadAloudSpeedSplit.playerPart(
            globalPlaybackSpeed,
            cloudSynthesisSpeedMultiplier(voice),
        )
    }

    private fun recordCueBakedSpeed(index: Int, voice: ReadAloudVoice) {
        playbackCueBakedSpeeds[index] = cloudSynthesisSpeedMultiplier(voice)
    }

    private fun clearPlaybackCueState() {
        playbackFallbackVoices.clear()
        playbackCueBakedSpeeds.clear()
    }

    /**
     * 默认路由走云引擎时 cue 自己不带 voice（`cue.voice == null`），不能因此跳过合成端补偿，
     * 否则总倍速会变成「全局倍率 × 合成端倍数」。
     */
    private fun defaultCloudRouteVoice(): ReadAloudVoice? {
        if (ReadAloud.coordinatorDefaultEngineType != ReadAloudVoice.ENGINE_CLOUD) return null
        val engineId = ReadAloud.coordinatorDefaultEngineId
        if (engineId.isBlank()) return null
        return ReadAloudVoice(
            id = "runtime-cloud:$engineId",
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = engineId,
            speakerId = ReadAloud.coordinatorDefaultSpeakerId ?: "",
            displayName = "",
        )
    }

    /**
     * 换句时把这一句的音高/语速设到播放器上。
     *
     * 句边界串音没有干净的解：`playbackParameters` 在解码链当前位置生效，与出声位置隔着
     * 管线缓冲；本仓库锁的 media3 1.11 没有「参数绑到单条 MediaItem」的 API，只能按
     * 朗读设置里的「音效提前量」打一点提前量逼近。要根除只能把音高烘进合成文件本身
     * （云端引擎请求里有 pitch 字段，本地 TTS Server 只收文本+语速，做不到）。
     */
    private fun applyCuePitch(index: Int) {
        exoPlayer.playbackParameters = playbackParametersFor(index)
    }

    /** 只切会话级效果（混响 / 带通）：这一层挂在音频会话上，播出那一刻才听得到。 */
    private fun applyCueSessionEffect(index: Int) {
        voiceEffectAudio.attach(exoPlayer.audioSessionId)
        voiceEffectAudio.apply(cueEffect(index))
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun applyCueVoiceEffect(index: Int) {
        val preset = cueEffect(index)
        applyCuePitch(index)
        // 混响/金属感挂在音频会话上，是播出那一刻生效的，切在句边界正好
        applyCueSessionEffect(index)
        // 只在预设真的换了时留一行，逐句都写会把日志刷满
        if (preset?.name != effectLogName) {
            effectLogName = preset?.name
            AppLog.putDebug(
                "变声器→句 $index 预设=${preset?.name ?: "无"} 会话=${exoPlayer.audioSessionId}"
            )
        }
        scheduleNextCueEffect(index)
    }

    /** 上一次记日志时生效的预设名。 */
    private var effectLogName: String? = null

    /**
     * 排期消息的载荷：句下标 + 队列代次 + 这一条只管哪一层。
     *
     * 两层各一条消息，因为它们生效的位置不同：音高/语速在解码链上生效，比出声位置早
     * 一整段管线缓冲，要提前「音效提前量」才落在句边界；混响/带通挂在
     * 输出会话上，作用在正在出声的信号上，只提前 [EFFECT_SESSION_LEAD_MS]。
     */
    private class CuePitchTick(val index: Int, val generation: Int, val pitch: Boolean)

    /** 排下去还没投递的两条消息；换队列时要收回，不然旧句的参数会扣在新句上。 */
    private var pendingPitchMessage: PlayerMessage? = null
    private var pendingSessionMessage: PlayerMessage? = null

    /** 队列代次：播放器一重置就 +1，之前的排期全部作废。 */
    private var pitchGeneration = 0

    /** 播放器重置（重新开播、停止、销毁）：作废所有还没投递的排期。 */
    private fun resetPitchSchedule() {
        pitchGeneration++
        pendingPitchMessage?.cancel()
        pendingPitchMessage = null
        pendingSessionMessage?.cancel()
        pendingSessionMessage = null
    }

    /**
     * 把下一句的变声器（音高/语速 + 混响/带通）排在**本句结束前一点**投递。
     *
     * `PlayerMessage` 由媒体时钟（真正播出的位置）投递，但两层的生效点不一样：
     * `playbackParameters` 在解码链当前位置生效，比出声位置早一整段还没出声的管线缓冲，
     * 所以要提前那么多才落在句边界——等换句回调再设，这一句开头就还带着上一句的音色。
     * 音频会话上的效果作用在**正在出声**的信号上，只能贴边换。提前量落在合成音频自带的
     * 句尾静音里；句子很短时按 duration 的三分之一收窄，不啃真正的说话内容。
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun scheduleNextCueEffect(index: Int) {
        val next = index + 1
        if (next > playbackQueue.cues.lastIndex) return
        val durationMs = exoPlayer.duration
        if (durationMs == C.TIME_UNSET || durationMs <= 0) return
        val sessionLead = minOf(EFFECT_SESSION_LEAD_MS, durationMs / 3)
        // 提前量可配：设备解码链缓冲差异很大（蓝牙耳机比有线多 200–400ms），
        // 固定 900ms 在慢设备上仍会晚、在快设备上会提前换掉上一句的尾巴
        val pitchLead = minOf(readAloudSettings.effectLeadMs.toLong(), durationMs / 3)
        pendingPitchMessage?.cancel()
        pendingSessionMessage?.cancel()
        runCatching {
            // 音高层提前得多（补解码链那段缓冲），会话层贴边换（它作用在正在出声的信号上）
            pendingSessionMessage = exoPlayer
                .createMessage { _, payload ->
                    val tick = payload as? CuePitchTick
                    if (tick != null && !tick.pitch && tick.generation == pitchGeneration) {
                        applyCueSessionEffect(tick.index)
                    }
                }
                .setType(PITCH_MESSAGE_TYPE)
                .setPayload(CuePitchTick(next, pitchGeneration, pitch = false))
                .setLooper(Looper.getMainLooper())
                .setPosition(exoPlayer.currentMediaItemIndex, durationMs - sessionLead)
                .setDeleteAfterDelivery(true)
                .send()
            pendingPitchMessage = exoPlayer
                .createMessage { _, payload ->
                    val tick = payload as? CuePitchTick
                    if (tick != null && tick.pitch && tick.generation == pitchGeneration) {
                        applyCuePitch(tick.index)
                    }
                }
                .setType(PITCH_MESSAGE_TYPE)
                .setPayload(CuePitchTick(next, pitchGeneration, pitch = true))
                .setLooper(Looper.getMainLooper())
                .setPosition(exoPlayer.currentMediaItemIndex, durationMs - pitchLead)
                .setDeleteAfterDelivery(true)
                .send()
        }.onFailure {
            AppLog.putDebug("变声器提前排期失败(句 $next): ${it.message}")
        }
    }

    // 缓存目录优先外部存储，externalCacheDir 不可用时退回内部 cacheDir
    private val ttsFolderPath: String by lazy {
        val baseDir = externalCacheDir ?: cacheDir
        baseDir.absolutePath + File.separator + "httpTTS" + File.separator
    }

    private val cache by lazy {
        val baseDir = externalCacheDir ?: cacheDir
        SimpleCache(
            File(baseDir, "httpTTS_cache"),
            LeastRecentlyUsedCacheEvictor(128 * 1024 * 1024),
            StandaloneDatabaseProvider(appCtx)
        )
    }
    private val cacheDataSinkFactory by lazy {
        CacheDataSink.Factory()
            .setCache(cache)
    }
    private val loadErrorHandlingPolicy by lazy {
        CustomLoadErrorHandlingPolicy()
    }
    private var speechRate: Int = speechRatePlay + 5
    private var downloadTask: Coroutine<*>? = null
    private var preDownloadJob: Job? = null
    private var playIndexJob: Job? = null
    private var playbackGeneration = 0L
    private var synthesisNeedsRestart = false
    private var paragraphIntervalJob: Coroutine<*>? = null
    private var paragraphResumeJob: Coroutine<*>? = null
    private val playbackFallbackVoices = ConcurrentHashMap<Int, ReadAloudVoice>()
    private val playbackCueBakedSpeeds = ConcurrentHashMap<Int, Float>()
    private val fallbackDownloadPresence = ChapterLookupCache<Boolean> { bookUrl, chapterIndex ->
        runCatching { ReadAloudAudioStore.hasDownload(bookUrl, chapterIndex) }.getOrDefault(false)
    }
    private val fallbackDownloadVoices = ChapterLookupCache<List<ReadAloudVoice>> { _, _ ->
        runCatching { readAloudVoiceGateway.getVoices() }.getOrNull()
            ?.sortedBy { voice ->
                if (voice.enabled && voice.available && !voice.excluded) 0 else 1
            }
            .orEmpty()
    }
    private fun resetFallbackDownloadLookup() {
        fallbackDownloadPresence.invalidate()
        fallbackDownloadVoices.invalidate()
    }
    private val downloadErrorNo = AtomicInteger(0)
    private var playErrorNo = 0
    private val downloadTaskActiveLock = Mutex()
    private val systemTtsFileSynthesizer by lazy { SystemTtsFileSynthesizer(this) }
    private val cloudTtsAudioSynthesizer by lazy {
        CloudTtsAudioSynthesizer(get(CloudTtsEngineGateway::class.java))
    }

    override fun onCreate() {
        super.onCreate()
        exoPlayer.addListener(this)
        applyCueVoiceEffect(nowSpeak)
        // 上一次会话没走到 onDestroy 留下的缓存音频在这里清掉，理由见 [sweepBurnAfterReadLeftovers]。
        // 半截文件独立扫：保留期模式下整目录不能动，但 `.part` 在任何模式下都没有保留价值。
        Coroutine.async {
            sweepPartLeftovers()
            sweepBurnAfterReadLeftovers()
        }
        lifecycleScope.launch {
            readAloudSettingsGateway.settings.collectLatest {
                readAloudSettings = it
                // 全局语速为播放端变速, 设置变化即时生效, 无需重新合成
                applyCueVoiceEffect(nowSpeak)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        downloadTask?.cancel()
        preDownloadJob?.cancel()
        audioDownloadTask?.cancel()
        // 服务被销毁（用户退出朗读、任务被划掉、系统回收）时下载协程会被取消，
        // 而取消不会走 onError：不在这里收尾，界面会一直显示「下载中」。
        ReadAloudAudioStore.finishProgress()
        resetPitchSchedule()
        clearPlaybackCueState()
        // 会话效果挂在播放器持有的音频会话上，服务销毁前不放手就留在一条死会话里
        voiceEffectAudio.release()
        exoPlayer.release()
        cache.release()
        Coroutine.async {
            systemTtsFileSynthesizer.close()
            removeCacheFile()
        }
    }

    override fun play() {
        playbackGeneration++
        pageChanged = false
        exoPlayer.stop()
        resetPitchSchedule()
        paragraphIntervalJob?.cancel()
        paragraphResumeJob?.cancel()
        if (!requestFocus()) return
        if (contentList.isEmpty()) {
            AppLog.putDebug("朗读列表为空")
            preparePlayback()
        } else {
            synthesisNeedsRestart = false
            super.play()
            if (useStreamPlayback()) {
                downloadAndPlayAudiosStream()
            } else {
                downloadAndPlayAudios()
            }
        }
    }

    /**
     * 直读（流式）还是文件合成由这一个判断决定；段落间隔续播 [playNextParagraph] 必须走同一支，
     * 否则两条路算出的缓存文件名不是同一个。
     */
    private fun useStreamPlayback(): Boolean =
        readAloudSettings.streamReadAloudAudio && !hasFileSynthesisCue()

    /**
     * 段落间隔到点后的续播：只把「现在该播的这一格」交给播放器，不重建本章的合成任务。
     *
     * 约束：不能改用 [play]。它会 cancel 本章的合成循环，而 [createSpeakFile] 每读一块就 ensureActive，
     * 于是正在途的那一句连同服务端已回全的响应一起被丢掉，下一轮再向 TTS 请求同一句，
     * 段间静音就成了「一次完整重合成的耗时」，与 [ReadAloudSettings.ttsParagraphInterval] 无关。
     * 这一格的音频正由 [downloadAndPlayAudios] 那条还在跑的循环写进缓存，这里等它出现即可。
     */
    private fun playNextParagraph() {
        pageChanged = false
        resetPitchSchedule()
        if (!requestFocus()) return
        if (contentList.isEmpty()) return
        super.play()
        val httpTts = ReadAloud.httpTTS ?: return
        val index = nowSpeak
        val stream = useStreamPlayback()
        paragraphResumeJob?.cancel()
        // 在本线程（这里是主线程）算这一格的输入：contentList / nowSpeak / playbackQueue 都归主线程，
        // 挪进 IO 协程里读就是跨线程读一份会变的列表。
        val synthesis = cueSynthesisFor(index, httpTts, stream) ?: return
        val bookUrl = bookSession.book?.bookUrl
        val generation = playbackGeneration
        paragraphResumeJob = execute(executeContext = IO) {
            val downloaded = downloadedSpeechItem(bookUrl, synthesis, index)
            val resumeFileName = if (downloaded == null && !stream) {
                val resolved = awaitResumeFile(index, synthesis, httpTts)
                if (resolved == null) {
                    // 合成任务已经不在这句话上了（本章循环跑完或出错）：退回完整重播，不能让朗读停死
                    launch(Main) { if (index == nowSpeak && !pause) play() }
                    return@execute
                }
                if (!playbackCueBakedSpeeds.containsKey(index)) {
                    recordCueBakedSpeed(index, playbackFallbackVoices[index] ?: synthesis.voice)
                }
                resolved
            } else null
            if (downloaded == null && stream) {
                recordCueBakedSpeed(index, synthesis.voice)
            }
            launch(Main) {
                if (generation != playbackGeneration || index != nowSpeak || pause ||
                    exoPlayer.mediaItemCount != 0
                ) return@launch
                if (downloaded != null) {
                    exoPlayer.setMediaItem(downloaded)
                } else if (stream) {
                    val factory = createDataSourceFactory(
                        synthesis.httpTts, synthesis.speakText, synthesis.voice, synthesis.emotion,
                    )
                    exoPlayer.setMediaSource(createMediaSource(factory, synthesis.fileName, synthesis.position))
                } else {
                    exoPlayer.setMediaItem(
                        MediaItem.Builder()
                            .setUri(Uri.fromFile(speakFileForPlay(requireNotNull(resumeFileName))))
                            .setTag(synthesis.position).build()
                    )
                }
                exoPlayer.prepare()
            }
        }.onError {
            if (it !is CancellationException) failSynthesis(generation, it)
        }
    }

    /**
     * 续播时按主循环记录的回落音色重算回落键。主循环把回落产物写进回落键
     * （见 [synthesizeFileWithRetry]），续播若只认原始路由键会干等到超时。
     * 未回落或回落音色已不可解析时返回 null。
     */
    private fun fallbackFileNameFor(
        index: Int,
        synthesis: CueSynthesis,
        httpTts: HttpTTS,
    ): String? {
        val voice = playbackFallbackVoices[index] ?: return null
        return runCatching {
            md5SpeakFileName(
                synthesis.text,
                sourceKey = sourceKeyForCue(voice, synthesis.cue, httpTts),
            )
        }.getOrNull()
    }

    /**
     * 等到这一格**有音频可播**：原始路由键或已记录的回落键任一就绪即可。
     *
     * 就绪只看正式名非空，不看 [hasSpeakFile]：无可发音字符的那一格（空行、只剩角色标记、
     * `——`/`……` 这类纯符号段）不请求引擎，循环给它的只有 [createSilentSound] 那份占位，
     * 而 [hasSpeakFile] 有意不把占位算成命中（占位是空壳，认了等于把这一句永久静音）。
     * 两边共用 hasSpeakFile 的话这一格永远不就绪，续播要白等满 [SPEAK_FILE_WAIT_MILLIS]
     * 才退回 [play]，那段时间播放停死、引擎侧一个请求也没有，退回后整章重新请求一遍。
     *
     * 只看正式名非空不会认下半截文件：占位与真人声都由 [commitSpeakPart] 改名落成正式名，
     * 写完之前挂的是 `.part` 那个名字。
     */
    private suspend fun awaitResumeFile(
        index: Int,
        synthesis: CueSynthesis,
        httpTts: HttpTTS,
    ): String? {
        fun readyFile(): String? {
            if (speakFileForPlay(synthesis.fileName).length() > 0L) return synthesis.fileName
            val fallbackName = fallbackFileNameFor(index, synthesis, httpTts) ?: return null
            return fallbackName.takeIf { speakFileForPlay(it).length() > 0L }
        }
        var waitedMillis = 0L
        while (true) {
            readyFile()?.let { return it }
            if (downloadTask?.isActive != true) break
            if (waitedMillis >= SPEAK_FILE_WAIT_MILLIS) break
            delay(SPEAK_FILE_POLL_MILLIS)
            waitedMillis += SPEAK_FILE_POLL_MILLIS
        }
        return readyFile()
    }

    /**
     * 段落之间的停顿还没走完。合成循环自己也会给「现在该播的这一格」上条目
     * （见 [downloadAndPlayAudios] 的 ttsParagraphInterval 分支），停顿期间不能让那一条抢先起播，
     * 否则间隔被吃掉；这一格的起播统一交给 [playNextParagraph]。
     */
    private val paragraphGapPending: Boolean
        get() = paragraphIntervalJob?.isActive == true || paragraphResumeJob?.isActive == true

    override fun playStop() {
        playbackGeneration++
        synthesisNeedsRestart = false
        downloadTask?.cancel()
        playIndexJob?.cancel()
        preDownloadJob?.cancel()
        paragraphIntervalJob?.cancel()
        paragraphResumeJob?.cancel()
        resetFallbackDownloadLookup()
        clearPlaybackCueState()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        resetPitchSchedule()
    }

    // ---- 听书音频下载 ----

    /** 当前这一批下载。完成回调要按身份判断自己还是不是「当前」，所以必须跨线程可见。 */
    @Volatile
    private var audioDownloadTask: Coroutine<*>? = null

    /** 这批下载是否只为下载而开服务：决定结束后要不要自停（取消路径也要用）。 */
    @Volatile
    private var audioDownloadOnly = false

    /** 句子计数：并发合成时只有这一个写入点，用原子计数免得加锁。 */
    private val audioDownloadSentences = java.util.concurrent.atomic.AtomicInteger(0)

    /** 这一批里合成失败、没落进下载区的句子数。 */
    private val audioDownloadFailed = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * 把 [start]..[end] 章的朗读音频合成到下载区（含只有本章：start == end）。
     *
     * 完全复用实时朗读那一条链路——同一个音色路由、同一个文件名算法、同一套引擎分派，
     * 只是不播。每句先合成进缓存目录，再把文件复制进下载区：缓存目录那套「临时名 + 改名」
     * 已经处理过「半截文件被当成缓存」的坑，不重做一遍；而缓存会被清、下载区不会。
     */
    private fun startAudioDownload(bookUrl: String, start: Int, end: Int) {
        // 没有在播 = 这次开服务只为下载，下完就自己收，别留一个空转的朗读服务
        val downloadOnly = exoPlayer.mediaItemCount == 0 && !exoPlayer.isPlaying
        val last = end.coerceAtLeast(start)
        // 先把引用摘掉再取消：上一批的完成回调要按这个引用判断自己还是不是「当前」，
        // 只要还挂着，它就会把这一批的进度清掉、甚至把服务停掉
        val previous = audioDownloadTask
        audioDownloadTask = null
        previous?.cancel()
        audioDownloadOnly = downloadOnly
        audioDownloadFailed.set(0)
        // 这里只写内存状态：onStartCommand 跑在主线程，查书、解析合成源都放到下载协程里，
        // 否则服务冷启动时阅读界面会先卡一下（Room 开了 allowMainThreadQueries，不报错只阻塞）
        ReadAloudAudioStore.beginDownload(bookUrl, last - start + 1)
        val task = execute(executeContext = IO) {
            ensureCloudProviderTypesLoaded()
            val book = appDb.bookDao.getBook(bookUrl)
            if (book == null) {
                toastOnUi("找不到这本书，听书下载已取消")
                return@execute
            }
            // 合成源不能用 ReadAloud.httpTTS 直读：进程刚起、还没进过朗读时它是 null，
            // 那样第一次点下载就会被判成「没有引擎」，既不开始也不收尾
            val httpTts = ReadAloud.resolveHttpTts() ?: run {
                toastOnUi("听书下载要用文件合成引擎：请选 HTTP/云端引擎，或打开多角色朗读")
                return@execute
            }
            var chapterDone = 0
            var consecutiveFailures = 0
            for (index in start..last) {
                ensureActive()
                val chapter = appDb.bookChapterDao.getChapter(bookUrl, index) ?: break
                val prepared = getPreDownloadChapter(book, chapter)
                chapterDone++
                if (prepared == null) {
                    consecutiveFailures++
                    if (consecutiveFailures >= 5) break
                    continue
                }
                consecutiveFailures = 0
                downloadChapterAudio(book, chapter.index, prepared, httpTts, chapterDone)
            }
            upAudioDownloadNotification(force = true)
            toastOnUi("听书音频下载结束")
        }.onError {
            if (it !is CancellationException) {
                AppLog.put("听书音频下载失败\n${it.localizedMessage}", it)
                toastOnUi("听书音频下载失败：${it.localizedMessage}")
            }
        }
        audioDownloadTask = task
        // 正常结束、取消、异常、服务销毁都会走到这里。收尾放在完成回调里，是因为
        // Coroutine 的 onError 在协程被取消时不会执行（dispatchCallback 先看 isActive），
        // 只靠它收尾会让 progress 永远停在 running=true：按钮永久禁用、取消也没得点。
        task.invokeOnCompletion {
            // 已经被新一批下载顶掉时不能收尾：这时 audioDownloadTask 指向新任务，
            // 收尾会清掉新任务的进度，还会把正在跑新任务的服务停掉。
            if (audioDownloadTask !== task) return@invokeOnCompletion
            audioDownloadTask = null
            ReadAloudAudioStore.finishProgress()
            notificationManager.cancel(NotificationId.ReadAloudAudioDownload)
            stopSelfIfDownloadOnly(audioDownloadOnly)
        }
    }

    /**
     * 只为下载而开着的服务在下完后自己关掉。
     *
     * 判断以**当前**播放状态为准：下载期间用户点了朗读就当他要继续听，不能把他停掉。
     * 问播放状态必须切回主线程——ExoPlayer 只允许在创建它的线程访问，而这里的调用点
     * 在下载协程（IO 线程）里，直接读就抛「Player is accessed on the wrong thread」。
     */
    private fun stopSelfIfDownloadOnly(startedAsDownloadOnly: Boolean) {
        if (!startedAsDownloadOnly) return
        // context 要显式给 Main：Coroutine 用 withContext(scope + context) 跑块，
        // 不写的话它默认是 IO，会把 launch 的调度器盖掉，又回到错的线程上。
        execute(context = Main) {
            // 排队到主线程这段时间里可能已经起了新一批下载（用户取消后立刻重下）：
            // 这个判断和 audioDownloadTask 的赋值都在主线程上，天然串行，不会误停新任务
            if (audioDownloadTask != null) return@execute
            if (!exoPlayer.isPlaying && exoPlayer.mediaItemCount == 0) {
                stopSelf()
            }
        }
    }

    private suspend fun downloadChapterAudio(
        book: Book,
        chapterIndex: Int,
        prepared: PreDownloadChapter,
        httpTts: HttpTTS,
        chapterDone: Int,
    ) = coroutineScope {
        val bookUrl = book.bookUrl
        val concurrency = synthesisConcurrency()
        val semaphore = kotlinx.coroutines.sync.Semaphore(concurrency)
        val speakableIndices = prepared.contentList.indices.filter { index ->
            speechText(prepared.contentList[index]).readAloudSpeechText().isNotEmpty()
        }
        val total = speakableIndices.size
        audioDownloadSentences.set(0)
        ReadAloudAudioStore.updateProgress {
            it.copy(
                chapterDone = chapterDone - 1,
                currentChapter = prepared.chapterTitle,
                sentenceTotal = total,
                sentenceDone = 0,
            )
        }
        // 文件名要和朗读时算出来的一模一样，所以文本、引擎、语速全都沿用那一条路径
        val files = ArrayList<String>(total)
        // 一批一批地跑：整章一次性 map 出协程，几百句就是几百个任务，而且中间没有取消点。
        // 批大小给到并发的两倍，真正的并发上限还是 semaphore 管。
        val batchSize = (concurrency * 2).coerceAtLeast(2)
        var base = 0
        while (base < total) {
            ensureActive()
            val end = minOf(base + batchSize, total)
            (base until end).map { position ->
                val index = speakableIndices[position]
                val raw = prepared.contentList[index]
                async {
                    semaphore.acquire()
                    try {
                        // 单句上限：引擎不回调、服务端不回应时，这一句按失败处理，
                        // 整章还能往下走。没有它 awaitAll 会永远停在这一句上。
                        // 用完成标记区分「超时」（null）和「合成失败」（也是 null，但失败
                        // 已经在 downloadAudioSentence 里记过账，不能重复计数）。
                        var fileName: String? = null
                        val finished = withTimeoutOrNull(AUDIO_DOWNLOAD_SENTENCE_TIMEOUT_MS) {
                            fileName = downloadAudioSentence(bookUrl, prepared, index, raw, httpTts)
                            true
                        }
                        if (finished == null) {
                            AppLog.put("听书下载单句超时：${prepared.chapterTitle} 第 ${index + 1} 句")
                            audioDownloadFailed.incrementAndGet()
                        }
                        fileName
                    } finally {
                        semaphore.release()
                    }
                }
            }.awaitAll().filterNotNull().let(files::addAll)
            base = end
        }
        ReadAloudAudioStore.record(bookUrl, chapterIndex, prepared.chapterTitle, files, total)
        resetFallbackDownloadLookup()
        ReadAloudAudioStore.updateProgress {
            it.copy(chapterDone = chapterDone, failed = audioDownloadFailed.get())
        }
        upAudioDownloadNotification(force = true)
    }

    /** 合成并落盘一句，返回文件名；合成失败返回 null，并当场记一次失败计数。 */
    private suspend fun downloadAudioSentence(
        bookUrl: String,
        prepared: PreDownloadChapter,
        index: Int,
        raw: String,
        httpTts: HttpTTS,
    ): String? {
        val content = speechText(raw)
        val routedVoice = voiceForCue(prepared.queue, index, httpTts)
        val cue = prepared.queue.cues.getOrNull(index)
        val fileName = md5SpeakFileName(
            content, prepared.chapterTitle,
            sourceKey = sourceKeyForCue(routedVoice, cue, httpTts),
        )
        if (ReadAloudAudioStore.downloadedFile(bookUrl, fileName) != null) {
            return finishAudioDownloadSentence(bookUrl, fileName)
        }
        val actualFileName = synthesizeCueWithSystemFile(
                routedVoice, cue, content, prepared.chapterTitle, httpTts, fileName
            )
        if (actualFileName != null) {
            return finishAudioDownloadSentence(bookUrl, actualFileName)
        }
        // 合成失败就什么都不写。落一份无声占位当「下载成功」，这一句以后永远
        // 播空白：朗读侧在缓存里认到同名文件就不再重新合成，下载区那份又优先
        // 于缓存，连清缓存都救不回来。
        audioDownloadFailed.incrementAndGet()
        return null
    }

    /** 合成好的那份从缓存目录落进下载区，顺带推进句子计数。 */
    private suspend fun finishAudioDownloadSentence(
        bookUrl: String,
        fileName: String,
    ): String? {
        ReadAloudAudioStore.saveFrom(
            bookUrl, fileName, getSpeakFileAsMd5(fileName)
        ) ?: run {
            // 合成说成功、缓存里却没有可复制的完整文件（被清/被并发删掉）：
            // 这一句同样没进下载区，计数要跟上，否则界面上是「少了句但 0 失败」
            audioDownloadFailed.incrementAndGet()
            return null
        }
        // 播放先认下载区（见 [speakFileForPlay]），落进下载区后缓存这份副本没有别的用途。即听即焚下
        // 当场删：一次下载能合成整本书，等不到起手那次清扫，占用会一路涨。
        if (cacheBurnAfterRead) {
            FileUtils.delete(getSpeakFileAsMd5(fileName).absolutePath)
        }
        val done = audioDownloadSentences.incrementAndGet()
        ReadAloudAudioStore.updateProgress {
            it.copy(sentenceDone = maxOf(it.sentenceDone, done))
        }
        if (done % 8 == 0) upAudioDownloadNotification()
        return fileName
    }

    /**
     * 预合成那份分派不认系统引擎（系统音色是直读的），下载必须认，否则用系统音色的书一句都下不来。
     *
     * 返回实际落盘的文件名（回落成功时是回落音色的键），失败返回 null。
     */
    private suspend fun synthesizeCueWithSystemFile(
        routedVoice: ReadAloudVoice,
        cue: io.legado.app.domain.model.readaloud.ReadAloudPlaybackCue?,
        content: String,
        chapterTitle: String,
        httpTts: HttpTTS,
        fileName: String,
    ): String? {
        if (routedVoice.engineType != ReadAloudVoice.ENGINE_SYSTEM) {
            val speakText = content.readAloudSpeechText()
            if (speakText.isEmpty()) {
                createSilentSound(fileName)
                return fileName
            }
            val result = synthesizeFileWithRetry(
                routedVoice, cue, speakText, fileName, httpTts,
            ) { voice ->
                md5SpeakFileName(
                    content, chapterTitle,
                    sourceKey = sourceKeyForCue(voice, cue, httpTts),
                )
            }
            return (result as? CueSynthesisResult.Success)?.fileName
        }
        val speakText = content.readAloudSpeechText()
        if (speakText.isEmpty()) {
            createSilentSound(fileName)
            return fileName
        }
        val config = runCatching {
            GSON.fromJson(routedVoice.traitsJson, SystemTtsVoiceConfig::class.java)
        }.getOrNull() ?: SystemTtsVoiceConfig()
        // 与实时播放那条路共用一把句级锁：听书下载和播放可能同时要这一句，
        // 锁内先看缓存，已经合好就直接复用，不再向引擎发第二次请求。
        val synthesized = withSpeakFileLock(fileName) {
            if (hasSpeakFile(fileName)) {
                true
            } else runCatching {
                synthesizeSpeakFile(fileName) { output ->
                    systemTtsFileSynthesizer.synthesize(
                        routedVoice.engineId,
                        routedVoice.speakerId,
                        speakText,
                        output,
                        config.speechRate ?: 1f,
                        config.pitch ?: 1f,
                    )
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                AppLog.put("系统引擎听书下载合成失败：${it.localizedMessage}", it)
                false
            }
        }
        if (synthesized) {
            writeTextIndexEntry(fileName, speakText)
            return fileName
        }
        return null
    }

    private fun cancelAudioDownload() {
        val task = audioDownloadTask
        audioDownloadTask = null
        task?.cancel()
        ReadAloudAudioStore.finishProgress()
        notificationManager.cancel(NotificationId.ReadAloudAudioDownload)
        // 完成回调被上面的身份判断挡掉了（这里已经把 task 置空），
        // 所以「只为下载而起的服务」得在这一条路上自己收，否则又是僵尸服务
        stopSelfIfDownloadOnly(audioDownloadOnly)
    }

    /** 下载通知：章节走进度条，句子数写在正文里，两个维度都看得见。 */
    private fun upAudioDownloadNotification(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAudioDownloadNotifyMs < 500L) return
        lastAudioDownloadNotifyMs = now
        val progress = ReadAloudAudioStore.progress.value
        if (!progress.running) {
            notificationManager.cancel(NotificationId.ReadAloudAudioDownload)
            return
        }
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download_done)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentTitle(getString(R.string.read_aloud_audio_download))
            .setContentText(
                getString(
                    R.string.read_aloud_audio_download_progress,
                    progress.chapterDone, progress.chapterTotal,
                    progress.sentenceDone, progress.sentenceTotal,
                )
            )
            .setProgress(progress.chapterTotal, progress.chapterDone, false)
            .build()
        notificationManager.notify(NotificationId.ReadAloudAudioDownload, notification)
    }

    private var lastAudioDownloadNotifyMs = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.downloadReadAloudAudio -> startAudioDownload(
                intent.getStringExtra("bookUrl").orEmpty(),
                intent.getIntExtra("startChapter", ReadBook.durChapterIndex),
                intent.getIntExtra("endChapter", ReadBook.durChapterIndex),
            )

            IntentAction.cancelDownloadReadAloudAudio -> cancelAudioDownload()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun updateNextPos(naturalCompletion: Boolean = false) {
        if (!playbackQueue.isEmpty) {
            val current = playbackCursor ?: ReadAloudPlaybackCursor(nowSpeak, paragraphStartPos)
            playbackQueue.next(current)?.let(::moveToPlaybackCursor) ?: if (naturalCompletion) {
                completeCurrentChapter()
            } else {
                nextChapter()
            }
            return
        }
        readAloudNumber += contentList[nowSpeak].length + 1 - paragraphStartPos
        // 页内切段不引入换行符，累加会漂移，用段落绝对位置重算
        readAloudNumber = paragraphChapterPositionAt(nowSpeak + 1) ?: 0
        paragraphStartPos = 0
        if (nowSpeak < contentList.lastIndex) {
            nowSpeak++
        } else {
            if (naturalCompletion) completeCurrentChapter() else nextChapter()
        }
    }

    /**
     * 同一句的合成互斥与落盘。
     *
     * 实时播放、后续章节预合成、听书下载三条路径都是「先查缓存，没有就向 TTS 发请求」，
     * 而一次合成要几秒、期间 `.part` 和正式文件都还没落盘，另一条路径查缓存必然查不到、
     * 跟着重复请求。上锁排队 + 拿到锁后再查一次缓存，把重复请求压成一次。
     *
     * 锁与临时文件都交给 [SpeakFilePublisher]：那里的分片锁不会因为某一句释放而失效，
     * 临时文件也是一句一个独立路径。
     */
    private val speakFiles by lazy { SpeakFilePublisher { File(ttsFolderPath) } }

    private suspend fun <T> withSpeakFileLock(
        fileName: String,
        block: suspend () -> T,
    ): T = speakFiles.withLock(fileName) { block() }

    private fun downloadAndPlayAudios() {
        clearPlaybackCueState()
        resetFallbackDownloadLookup()
        exoPlayer.clearMediaItems()
        downloadTask?.cancel()
        preDownloadJob?.cancel()
        val bookUrl = bookSession.book?.bookUrl
        val generation = playbackGeneration
        downloadTask = execute {
            downloadTaskActiveLock.withLock {
                ensureActive()
                ensureCloudProviderTypesLoaded()
                val httpTts = ReadAloud.httpTTS ?: throw NoStackTraceException("tts is null")

                contentList.forEachIndexed { index, _ ->
                    ensureActive()
                    if (index < nowSpeak) return@forEachIndexed
                    val synthesis = cueSynthesisFor(index, httpTts, stream = false)
                        ?: return@forEachIndexed
                    val downloaded = downloadedSpeechItem(bookUrl, synthesis, index)
                    val routedVoice = synthesis.voice
                    val cue = synthesis.cue
                    val fileName = synthesis.fileName
                    val speakText = synthesis.speakText
                    var effectiveFileName = fileName
                    var bakedMultiplier = cloudSynthesisSpeedMultiplier(routedVoice)
                    if (downloaded == null && speakText.isEmpty()) {
                        AppLog.put("阅读段落内容为空，使用无声音频代替。\n朗读文本：${synthesis.text}")
                        createSilentSound(fileName)
                        bakedMultiplier = 1f
                    } else if (downloaded == null && !hasSpeakFile(fileName)) {
                        // 等锁、查缓存、合成、分类重试、跨引擎回落都收在同一个函数里，
                        // 实时路径与预合成/听书下载用的是同一套失败处理。
                        val result = synthesizeFileWithRetry(
                            routedVoice = routedVoice,
                            cue = cue,
                            speakText = speakText,
                            fileName = fileName,
                            httpTts = httpTts,
                        ) { voice ->
                            // 回落音色可能换了引擎/音色，必须用它的源键另算缓存名
                            md5SpeakFileName(
                                synthesis.text,
                                sourceKey = sourceKeyForCue(voice, cue, httpTts),
                            )
                        }
                        when (result) {
                            is CueSynthesisResult.Failure -> {
                                withContext(Main) {
                                    failSynthesis(generation, NoStackTraceException(result.userReason))
                                }
                                return@execute
                            }
                            is CueSynthesisResult.Success -> {
                                effectiveFileName = result.fileName
                                bakedMultiplier = result.bakedSpeedMultiplier
                                if (result.voice != routedVoice) {
                                    playbackFallbackVoices[index] = result.voice
                                } else {
                                    playbackFallbackVoices.remove(index)
                                }
                            }
                        }
                    }
                    if (downloaded == null) {
                        playbackCueBakedSpeeds[index] = bakedMultiplier
                    }
                    if (downloaded == null && speakText.isNotEmpty() && hasSpeakFile(effectiveFileName)) {
                        writeTextIndexEntry(effectiveFileName, speakText)
                    }
                    val mediaItem = downloaded ?: MediaItem.Builder()
                        .setUri(Uri.fromFile(speakFileForPlay(effectiveFileName))).setTag(synthesis.position).build()
                    launch(Main) {
                        if (generation != playbackGeneration) return@launch
                        if (readAloudSettings.ttsParagraphInterval > 0) {
                            if (index == nowSpeak && exoPlayer.mediaItemCount == 0 && !paragraphGapPending) {
                                exoPlayer.setMediaItem(mediaItem)
                                if (!pause) {
                                    exoPlayer.prepare()
                                }
                            }
                        } else {
                            if (exoPlayer.mediaItemCount == 0) {
                                exoPlayer.setMediaItem(mediaItem)
                                if (!pause) {
                                    exoPlayer.prepare()
                                }
                            } else {
                                exoPlayer.addMediaItem(mediaItem)
                            }
                        }
                    }
                }
                // 当前章所有段落均已合成完成（间隔模式仅当前段入队），才启动后续章节的预合成，避免抢占当前章的 TTS 配额与带宽
                ensureActive()
                launch(Main) {
                    launchPreDownload(httpTts)
                }
            }
        }.onError {
            if (it !is CancellationException) failSynthesis(generation, it)
        }
    }

    /**
     * 异步启动后续章节的预合成，与当前章节播放并行。
     * 不持有 downloadTaskActiveLock，不阻塞当前章节的合成和播放。
     */
    private fun launchPreDownload(httpTts: HttpTTS) {
        preDownloadJob?.cancel()
        preDownloadJob = lifecycleScope.launch {
            preDownloadAudios(httpTts)
        }
    }

    private suspend fun getPreDownloadChapter(
        book: Book,
        chapter: BookChapter,
    ): PreDownloadChapter? {
        // 预合成必须与实时朗读用同一种划分方式解析，否则预合成好的音频与实际朗读单元对不上
        val contentSplitMode = resolveContentSplitMode(
            ReadAloudContentSplitMode.fromStorage(readAloudSettings.contentSplitMode)
        )
        val splitByPage = contentSplitMode == ReadAloudContentSplitMode.Page
        val request = withContext(Main) {
            val playback = bookSession.state.value.takeIf { it.book?.bookUrl == book.bookUrl }
            val captured = playback?.takeIf {
                it.environment != null || (it.input != null && it.pagination != null)
            } ?: ReadAloudBookSession.captureReader()?.takeIf { it.book?.bookUrl == book.bookUrl }
                ?: playback
            // 下载专用服务仍支持普通段落模式，按页模式必须拿到这本书真实的分页环境。
            val base = captured ?: ReadAloudBookSession.Snapshot(
                book = book.copy(),
                titleMode = ReadBookConfig.titleMode,
                paragraphIndent = ReadBookConfig.paragraphIndent,
                textFullJustify = ReadBookConfig.textFullJustify,
                styleName = ReadBookConfig.durConfig.name,
            )
            base.copy(
                chapterIndex = chapter.index,
                chapterPosition = 0,
                input = base.input?.takeIf { it.chapter.index == chapter.index },
                pagination = base.pagination?.takeIf { it.chapterIndex == chapter.index },
                environment = base.environment.takeIf { splitByPage },
            )
        }
        if (splitByPage && request.pagination == null && request.environment == null) {
            throw NoStackTraceException("按页下载需要这本书的分页信息，请先打开这本书再下载听书音频")
        }
        val content = if (request.input == null) BookHelp.getContent(requireNotNull(request.book), chapter) ?: return null else null
        val prepared = bookSession.prepareChapter(request, content)
        val input = requireNotNull(prepared.input)
        val displayTitle = input.displayTitle
        val splitPolicy = contentSplitPolicy(contentSplitMode)
        val readAloudChapter = ReaderReadAloudChapter.create(
            chapterIndex = chapter.index,
            title = displayTitle,
            semanticContent = input.source.semanticContent,
            pageStarts = prepared.pagination?.pageStarts.orEmpty(),
            contentSplitMode = contentSplitMode,
            contentSplitSymbols = splitPolicy.symbols.map { it.toString() },
        )
        val plan = buildSpeechPlan(
            bookUrl = book.bookUrl,
            chapterIndex = chapter.index,
            paragraphs = readAloudChapter.canonicalSpeechParagraphs(splitByPage, splitPolicy),
            splitPolicy = splitPolicy,
        )
        // 与实时朗读共用同一条标题判定：预合成文件名与播放队列必须逐句对齐，
        // 否则开关关掉后播放端少一条 cue，整章文件下标会错位
        val paragraphs = readAloudChapter.readAloudParagraphs(splitByPage, splitPolicy)
        val speakTitle = shouldSpeakChapterTitle(
            readTitleEnabled = readAloudSettings.readChapterTitle,
            title = displayTitle,
            hasReadableParagraphs = paragraphs.isNotEmpty(),
            startsAtChapterBeginning = true,
        )
        val queue = runCatching {
            buildPlaybackQueue(book.bookUrl, plan)
                .let { if (speakTitle) it.withChapterTitle(displayTitle) else it }
        }.getOrDefault(ReadAloudPlaybackQueue.Empty)
        val contentList = if (!queue.isEmpty) {
            queue.cues.map { it.text }
        } else {
            // 与实时朗读同一份单元集合：不发声段不进列表，预合成文件名才会与播放时对上
            val titleUnits = if (speakTitle) listOf(displayTitle.trim()).filter { it.isNotEmpty() } else emptyList()
            titleUnits + paragraphs.map { it.text }
        }
        return PreDownloadChapter(displayTitle, queue, contentList)
    }

    private suspend fun preDownloadAudios(httpTts: HttpTTS) {
        ensureCloudProviderTypesLoaded()
        val book = bookSession.book ?: return
        val currentIdx = bookSession.chapterIndex
        val limit = readAloudSettings.audioPreDownloadNum
        val concurrency = synthesisConcurrency()
        var consecutiveFailures = 0

        try {
            for (i in 1..limit) {
                currentCoroutineContext().ensureActive()
                if (consecutiveFailures >= TtsRetryPolicy.MAX_CONSECUTIVE_FAILED_CHAPTERS) {
                    AppLog.put("TTS预合成连续失败${consecutiveFailures}章，已停止预合成")
                    break
                }
                val targetIndex = currentIdx + i
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, targetIndex) ?: break
                val prepared = getPreDownloadChapter(book, chapter) ?: continue
                val chapterFailed = synthesizeChapterCues(prepared, httpTts, concurrency)
                consecutiveFailures = if (chapterFailed) consecutiveFailures + 1 else 0
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("听书预下载异常: ${e.localizedMessage}", e)
        }
    }

    /**
     * 并行合成一个章节的所有 cue，通过 Semaphore 控制并发。
     * 返回 true 表示该章节合成失败（超过半数 cue 失败）。
     */
    private suspend fun synthesizeChapterCues(
        prepared: PreDownloadChapter,
        httpTts: HttpTTS,
        concurrency: Int,
    ): Boolean = coroutineScope {
        val semaphore = kotlinx.coroutines.sync.Semaphore(concurrency)
        val failedCount = AtomicInteger(0)
        val totalCues = prepared.contentList.size
        // 上一章若被切章/取消打断，不会走到章末汇总，计数会带进这一章；
        // 开头清一次，保证汇总只统计本章。
        synthesisFailures.reset()

        // 预合成的文本与实时那条一致：标记不进合成，也不进文件名
        prepared.contentList.map(::speechText).mapIndexed { index, content ->
            async {
                semaphore.acquire()
                try {
                    val routedVoice = voiceForCue(prepared.queue, index, httpTts)
                    if (routedVoice.engineType == ReadAloudVoice.ENGINE_SYSTEM) {
                        return@async
                    }
                    val cue = prepared.queue.cues.getOrNull(index)
                    val sourceKey = sourceKeyForCue(routedVoice, cue, httpTts)
                    val fileName = md5SpeakFileName(
                        content, prepared.chapterTitle, sourceKey = sourceKey,
                    )
                    if (hasSpeakFile(fileName)) return@async

                    val failureReason = synthesizeSingleCueWithRetry(
                        routedVoice, cue, content, prepared.chapterTitle, httpTts,
                    )
                    if (failureReason != null) {
                        createSilentSound(fileName)
                        failedCount.incrementAndGet()
                        synthesisFailures.onSentenceFailure(index + 1, failureReason)
                    }
                } finally {
                    semaphore.release()
                }
            }
        }.awaitAll()

        synthesisFailures.onChapterFinished(prepared.chapterTitle, totalCues)
        failedCount.get() > totalCues / 2
    }

    /**
     * 单个 cue 合成 + 重试。返回 null 表示成功，否则返回给用户看的失败原因。
     *
     * 重试间隔与次数由 [TtsRetryPolicy] 决定：429 读 `Retry-After`、5xx 指数退避、
     * 审核类与配置类当场放弃，不再用固定的 500ms 把各种失败一视同仁地重试一次。
     * 失败原因透传给逐句提示（[SynthesisFailureNotice]），用户能区分网络/限流/审核/配置。
     */
    private suspend fun synthesizeSingleCueWithRetry(
        routedVoice: ReadAloudVoice,
        cue: io.legado.app.domain.model.readaloud.ReadAloudPlaybackCue?,
        content: String,
        chapterTitle: String,
        httpTts: HttpTTS,
    ): String? {
        val speakText = content.readAloudSpeechText()
        val sourceKey = sourceKeyForCue(routedVoice, cue, httpTts)
        val fileName = md5SpeakFileName(content, chapterTitle, sourceKey = sourceKey)
        if (speakText.isEmpty()) {
            createSilentSound(fileName)
            return null
        }
        val result = synthesizeFileWithRetry(
            routedVoice, cue, speakText, fileName, httpTts,
        ) { voice ->
            md5SpeakFileName(
                content, chapterTitle,
                sourceKey = sourceKeyForCue(voice, cue, httpTts),
            )
        }
        return (result as? CueSynthesisResult.Failure)?.userReason
    }

    /** 回落候选：库里启用且可用的音色里，换一个引擎。 */
    private suspend fun fallbackVoiceFor(failedEngineKey: String): ReadAloudVoice? = runCatching {
        SpeechFallbackChain.next(
            failedEngineKeys = setOf(failedEngineKey),
            candidates = readAloudVoiceGateway.getEnabledVoices(),
        )
    }.getOrElse {
        AppLog.put("查询回落音色失败：${it.localizedMessage}")
        null
    }

    /** 一次句子合成的结果：成功时记录实际落盘键与产出音频的音色，失败时携带用户可读原因。 */
    private sealed interface CueSynthesisResult {
        data class Success(
            val fileName: String,
            val voice: ReadAloudVoice,
            val bakedSpeedMultiplier: Float,
        ) : CueSynthesisResult
        data class Failure(val userReason: String) : CueSynthesisResult
    }

    /**
     * 把一句合成到 [fileName]：同引擎按 [TtsRetryPolicy] 重试，仍失败按 [SpeechFallbackChain]
     * 换引擎再试。首路结果写进 [fileName]；回落成功时用 [fallbackFileName] 按回落音色重算
     * 缓存键再落盘，绝不把回落音色的音频写进原音色的缓存槽位，否则原引擎恢复后同一句会
     * 命中错音色的音频，播放端还会按原音色的合成倍速补偿而把语速算歪。
     *
     * 实时播放、后续章节预合成、流式预合成与听书下载共用这一个入口。
     * 实时播放与听书下载必须使用返回的 [CueSynthesisResult.Success.fileName] 与
     * [CueSynthesisResult.Success.voice]，而不是调用方预先算好的原始路由值。
     */
    private suspend fun synthesizeFileWithRetry(
        routedVoice: ReadAloudVoice,
        cue: io.legado.app.domain.model.readaloud.ReadAloudPlaybackCue?,
        speakText: String,
        fileName: String,
        httpTts: HttpTTS,
        fallbackFileName: (ReadAloudVoice) -> String,
    ): CueSynthesisResult {
        var attempt = 0
        while (true) {
            attempt++
            var lastError: Throwable? = null
            val bakedMultiplier = cloudSynthesisSpeedMultiplier(routedVoice)
            val success = synthesizeCueToFile(
                routedVoice, cue, speakText, fileName, httpTts,
                onFailure = { lastError = it },
                synthesisSpeedMultiplier = bakedMultiplier,
            )
            if (success) {
                writeTextIndexEntry(fileName, speakText)
                return CueSynthesisResult.Success(fileName, routedVoice, bakedMultiplier)
            }
            val failure = TtsFailure.of(lastError ?: TtsContentException("未返回音频"))
            when (val decision = retryPolicy.decide(failure, attempt)) {
                is TtsRetryPolicy.Decision.Retry -> {
                    AppLog.put("${retryPolicy.describe(failure)}，${decision.delayMs}ms 后重试第 $attempt 次")
                    delay(decision.delayMs)
                }

                is TtsRetryPolicy.Decision.Fallback -> {
                    AppLog.put("本句合成失败：${decision.reason}，尝试改用其他引擎")
                    val fallback = fallbackVoiceFor(SpeechFallbackChain.engineKey(routedVoice))
                        ?: return CueSynthesisResult.Failure(failure.userReason)
                    val fallbackName = fallbackFileName(fallback)
                    val fallbackBakedMultiplier = cloudSynthesisSpeedMultiplier(fallback)
                    val fallbackSuccess = synthesizeCueToFile(
                        fallback, cue, speakText, fallbackName, httpTts,
                        synthesisSpeedMultiplier = fallbackBakedMultiplier,
                    )
                    if (fallbackSuccess) {
                        writeTextIndexEntry(fallbackName, speakText)
                        AppLog.put(
                            "本句已改用「${fallback.displayName.ifBlank { fallback.engineType }}」合成"
                        )
                        return CueSynthesisResult.Success(
                            fallbackName,
                            fallback,
                            fallbackBakedMultiplier,
                        )
                    }
                    return CueSynthesisResult.Failure(failure.userReason)
                }
            }
        }
    }

    /**
     * 把这一句合到**指定文件名**。
     *
     * 文件名由调用方按本次尝试的音色算好传进来；跨引擎回落时会按回落音色重算自己的键，
     * 这样缓存槽位始终对应产出该音频的音色。
     */
    private suspend fun synthesizeCueToFile(
        routedVoice: ReadAloudVoice,
        cue: io.legado.app.domain.model.readaloud.ReadAloudPlaybackCue?,
        speakText: String,
        fileName: String,
        httpTts: HttpTTS,
        onFailure: (Throwable) -> Unit = {},
        synthesisSpeedMultiplier: Float = cloudSynthesisSpeedMultiplier(routedVoice),
    ): Boolean {
        val success = withSpeakFileLock(fileName) {
            if (hasSpeakFile(fileName)) {
                // 实时播放那条路径正在合成这一句：等它，别再向 TTS 发第二次请求
                true
            } else runCatching {
            when (routedVoice.engineType) {
                ReadAloudVoice.ENGINE_CLOUD -> {
                    synthesizeSpeakFile(fileName) { output ->
                        cloudTtsAudioSynthesizer.synthesize(
                            routedVoice, speakText, output,
                            styleOverride = cue?.emotion.orEmpty(),
                            characterPerformance = cue?.characterPerformance,
                            roleType = cue?.roleType ?: SpeechRoleType.Unknown,
                            synthesisSpeedMultiplier = synthesisSpeedMultiplier,
                        )
                    }
                }

                ReadAloudVoice.ENGINE_HTTP -> {
                    val itemHttpTts = httpSourceForVoice(routedVoice, httpTts)
                    val inputStream = getSpeakStream(
                        itemHttpTts, speakText, routedVoice, cue?.emotion.orEmpty()
                    )
                    if (inputStream != null) {
                        createSpeakFile(fileName, inputStream)
                        true
                    } else {
                        throw TtsContentException("HTTP 引擎未返回音频")
                    }
                }

                // 系统引擎原先直接返回 false，等于跨引擎回落永远回不到系统引擎。
                ReadAloudVoice.ENGINE_SYSTEM -> {
                    val config = runCatching {
                        GSON.fromJson(routedVoice.traitsJson, SystemTtsVoiceConfig::class.java)
                    }.getOrNull() ?: SystemTtsVoiceConfig()
                    synthesizeSpeakFile(fileName) { output ->
                        systemTtsFileSynthesizer.synthesize(
                            routedVoice.engineId,
                            routedVoice.speakerId,
                            speakText,
                            output,
                            config.speechRate ?: 1f,
                            config.pitch ?: 1f,
                        )
                    }
                }

                else -> false
            }
        }.getOrElse {
            when (it) {
                is CancellationException -> throw it
                else -> {
                    AppLog.put("TTS预合成cue失败: ${it.localizedMessage}")
                    onFailure(it)
                    false
                }
            }
        }
        }
        return success
    }

    /**
     * 将合成的文件名和对应文字写入索引，供缓存管理界面显示。
     *
     * 追加一条就够了：早期实现是每句把整份 JSON 读出来再整份写回，索引一过 2000 条
     * 每次写盘几百 KB，还按先来后到丢掉窗口外的文字；细节与压缩策略见 [TtsCacheTextIndex]。
     */
    private fun writeTextIndexEntry(fileName: String, text: String) {
        val dir = File(externalCacheDir ?: cacheDir, "httpTTS")
        val maxEntries = TtsCacheTextIndex.normalizeMaxEntries(readAloudSettings.cacheTextIndexEntries)
        if (!TtsCacheTextIndex.append(dir, fileName, text, maxEntries)) {
            AppLog.put("TTS 缓存索引写入失败：$fileName")
        }
    }

    private fun downloadAndPlayAudiosStream() {
        clearPlaybackCueState()
        resetFallbackDownloadLookup()
        exoPlayer.clearMediaItems()
        downloadTask?.cancel()
        preDownloadJob?.cancel()
        val bookUrl = bookSession.book?.bookUrl
        val generation = playbackGeneration
        downloadTask = execute {
            downloadTaskActiveLock.withLock {
                ensureActive()
                ensureCloudProviderTypesLoaded()
                val httpTts = ReadAloud.httpTTS ?: throw NoStackTraceException("tts is null")
                val concurrency = synthesisConcurrency()
                val downloaderChannel = ReadAloudDownloadQueue.open<Downloader>(
                    scope = this,
                    concurrency = concurrency,
                    onError = { AppLog.put("流式朗读音频下载失败", it) },
                ) { downloader -> downloader.download(null) }
                contentList.forEachIndexed { index, _ ->
                    ensureActive()
                    if (index < nowSpeak) return@forEachIndexed
                    val synthesis = cueSynthesisFor(index, httpTts, stream = true)
                        ?: return@forEachIndexed
                    val downloaded = downloadedSpeechItem(bookUrl, synthesis, index)
                    if (downloaded == null) {
                        recordCueBakedSpeed(index, synthesis.voice)
                    }
                    val mediaSource = if (downloaded != null) {
                        DefaultMediaSourceFactory(this@HttpReadAloudService).createMediaSource(downloaded)
                    } else {
                        val speakText = synthesis.speakText
                        if (speakText.isEmpty()) {
                            AppLog.put("阅读段落内容为空，使用无声音频代替。\n朗读文本：${synthesis.text}")
                        }
                        val fileName = synthesis.fileName
                        val dataSourceFactory = createDataSourceFactory(
                            synthesis.httpTts, speakText, synthesis.voice, synthesis.emotion,
                        )
                        downloaderChannel.send(createDownloader(dataSourceFactory, fileName))
                        createMediaSource(dataSourceFactory, fileName, synthesis.position)
                    }
                    launch(Main) {
                        if (generation != playbackGeneration) return@launch
                        if (readAloudSettings.ttsParagraphInterval > 0) {
                            if (index == nowSpeak && exoPlayer.mediaItemCount == 0 && !paragraphGapPending) {
                                exoPlayer.setMediaSource(mediaSource)
                                if (!pause) {
                                    exoPlayer.prepare()
                                }
                            }
                        } else {
                            if (exoPlayer.mediaItemCount == 0) {
                                exoPlayer.setMediaSource(mediaSource)
                                if (!pause) {
                                    exoPlayer.prepare()
                                }
                            } else {
                                exoPlayer.addMediaSource(mediaSource)
                            }
                        }
                    }
                }
                // 当前章所有段落均已送入下载/媒体通道后，才启动后续章节的流式预合成
                ensureActive()
                launch(Main) {
                    launchPreDownloadStream(httpTts, downloaderChannel)
                }
            }
        }.onError {
            if (it !is CancellationException) failSynthesis(generation, it)
        }
    }

    private fun launchPreDownloadStream(httpTts: HttpTTS, downloaderChannel: Channel<Downloader>) {
        preDownloadJob?.cancel()
        preDownloadJob = lifecycleScope.launch {
            preDownloadAudiosStream(httpTts, downloaderChannel)
        }
    }

    private suspend fun preDownloadAudiosStream(
        httpTts: HttpTTS,
        downloaderChannel: Channel<Downloader>
    ) {
        ensureCloudProviderTypesLoaded()
        val book = bookSession.book ?: return
        val currentIdx = bookSession.chapterIndex
        val limit = readAloudSettings.audioPreDownloadNum
        val concurrency = synthesisConcurrency()
        var consecutiveFailures = 0

        try {
            for (i in 1..limit) {
                currentCoroutineContext().ensureActive()
                if (consecutiveFailures >= TtsRetryPolicy.MAX_CONSECUTIVE_FAILED_CHAPTERS) {
                    AppLog.put("TTS流式预合成连续失败${consecutiveFailures}章，已停止")
                    break
                }
                val targetIndex = currentIdx + i
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, targetIndex) ?: break
                val prepared = getPreDownloadChapter(book, chapter) ?: continue
                val chapterFailed = synthesizeChapterCuesStream(
                    prepared, httpTts, concurrency, downloaderChannel,
                )
                consecutiveFailures = if (chapterFailed) consecutiveFailures + 1 else 0
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("听书流式预下载异常: ${e.localizedMessage}", e)
        }
    }

    /**
     * 流式模式下并行预合成一个章节的 cue
     */
    private suspend fun synthesizeChapterCuesStream(
        prepared: PreDownloadChapter,
        httpTts: HttpTTS,
        concurrency: Int,
        downloaderChannel: Channel<Downloader>,
    ): Boolean = coroutineScope {
        val semaphore = kotlinx.coroutines.sync.Semaphore(concurrency)
        val failedCount = AtomicInteger(0)
        val totalCues = prepared.contentList.size
        synthesisFailures.reset()

        // 预合成的文本与实时那条一致：标记不进合成，也不进文件名
        prepared.contentList.map(::speechText).mapIndexed { index, content ->
            async {
                semaphore.acquire()
                try {
                    val routedVoice = voiceForCue(prepared.queue, index, httpTts)
                    if (routedVoice.engineType == ReadAloudVoice.ENGINE_SYSTEM) {
                        return@async
                    }
                    val cue = prepared.queue.cues.getOrNull(index)
                    if (routedVoice.engineType == ReadAloudVoice.ENGINE_CLOUD) {
                        val sourceKey = sourceKeyForCue(routedVoice, cue, httpTts)
                        val fileName = md5SpeakFileName(
                            content, prepared.chapterTitle, sourceKey = sourceKey,
                        )
                        if (hasSpeakFile(fileName)) return@async
                        val failureReason = synthesizeSingleCueWithRetry(
                            routedVoice, cue, content, prepared.chapterTitle, httpTts,
                        )
                        if (failureReason != null) {
                            createSilentSound(fileName)
                            failedCount.incrementAndGet()
                            synthesisFailures.onSentenceFailure(index + 1, failureReason)
                        }
                    } else {
                        val speakText = content.readAloudSpeechText()
                        val sourceKey = sourceKeyForCue(routedVoice, cue, httpTts)
                        val fileName = md5SpeakFileName(
                            content, prepared.chapterTitle, sourceKey = sourceKey,
                        )
                        // 路由出来的引擎才是这句该用的源，直接用 httpTts 会拿默认源
                        // 去配这条路由的音色 id
                        val itemHttpTts = httpSourceForVoice(routedVoice, httpTts)
                        val dataSourceFactory = createDataSourceFactory(
                            itemHttpTts, speakText, routedVoice, cue?.emotion.orEmpty()
                        )
                        val downloader = createDownloader(dataSourceFactory, fileName)
                        downloaderChannel.send(downloader)
                    }
                } finally {
                    semaphore.release()
                }
            }
        }.awaitAll()

        synthesisFailures.onChapterFinished(prepared.chapterTitle, totalCues)
        failedCount.get() > totalCues / 2
    }

    private fun createDataSourceFactory(
        httpTts: HttpTTS,
        speakText: String,
        voice: ReadAloudVoice? = null,
        emotionTag: String = "",
    ): CacheDataSource.Factory {
        val upstreamFactory = DataSource.Factory {
            InputStreamDataSource {
                if (speakText.isEmpty()) {
                    resources.openRawResource(R.raw.silent_sound)
                } else {
                    val streamOwner = lifecycleScope.coroutineContext[Job]!!
                    runBlocking(streamOwner) {
                        // 预取和播放器共用缓存。只有播放器推进到失败的媒体时才处理停播。
                        getSpeakStream(httpTts, speakText, voice, emotionTag, streamOwner, reportErrors = false)
                            ?: throw IOException("HTTP 引擎未返回当前句的音频")
                    }
                }
            }
        }
        val factory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setCacheWriteDataSinkFactory(cacheDataSinkFactory)
        return factory
    }

    private fun failSynthesis(generation: Long, error: Throwable, retryOffset: Int? = null) {
        if (generation != playbackGeneration || !isRun) return
        // 调用方在主线程同步提交失败，再清掉已排队的音频。继续时从保留位置重建整章剩余队列。
        AppLog.put("朗读音频失败，已暂停；继续朗读将重试当前句", error, true)
        pauseReadAloud()
        if (!isChapterTitleAt(nowSpeak)) {
            paragraphStartPos = (retryOffset ?: (currentProgress - readAloudNumber))
                .coerceIn(0, contentList.getOrNull(nowSpeak)?.length ?: 0)
        }
        playStop()
        synthesisNeedsRestart = true
    }

    private fun createDownloader(factory: CacheDataSource.Factory, fileName: String): Downloader {
        val uri = fileName.toUri()
        val request = DownloadRequest.Builder(fileName, uri).build()
        return DefaultDownloaderFactory(factory, okHttpClient.dispatcher.executorService)
            .createDownloader(request)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun createMediaSource(
        factory: DataSource.Factory,
        fileName: String,
        position: HttpReadAloudSpeechPosition,
    ): MediaSource {
        return DefaultMediaSourceFactory(this)
            .setDataSourceFactory(factory)
            .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            .createMediaSource(MediaItem.Builder().setUri(fileName).setTag(position).build())
    }

    private suspend fun getSpeakStream(
        httpTts: HttpTTS,
        speakText: String,
        voice: ReadAloudVoice? = null,
        emotionTag: String = "",
        streamOwner: Job? = null,
        reportErrors: Boolean = true,
    ): InputStream? {
        var streamRetries = 0
        while (true) {
            try {
                return httpAudioSynthesizer.openStream(
                    httpTts, speakText, voice, emotionTag, streamOwner ?: currentCoroutineContext()[Job]
                ).also {
                    if (reportErrors) downloadErrorNo.set(0)
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (e is CancellationException) throw e
                if (!reportErrors) {
                    val retryable = e is SocketTimeoutException || e is ConnectException
                    if (retryable && streamRetries < 5) {
                        streamRetries++
                        continue
                    }
                    throw if (e is IOException) e else IOException(e.localizedMessage, e)
                }
                when (e) {
                    is ScriptException, is WrappedException -> {
                        AppLog.put("js错误\n${e.localizedMessage}", e, true)
                        e.printOnDebug()
                        throw e
                    }

                    is SocketTimeoutException, is ConnectException -> {
                        val errors = downloadErrorNo.incrementAndGet()
                        if (errors > TtsRetryPolicy.MAX_CONSECUTIVE_DOWNLOAD_ERRORS) {
                            val msg = "tts超时或连接错误超过${TtsRetryPolicy.MAX_CONSECUTIVE_DOWNLOAD_ERRORS}次\n${e.localizedMessage}"
                            AppLog.put(msg, e, true)
                            throw e
                        }
                    }

                    else -> {
                        val errors = downloadErrorNo.incrementAndGet()
                        AppLog.put("tts下载错误\n${e.localizedMessage}", e)
                        e.printOnDebug()
                        if (errors > TtsRetryPolicy.MAX_CONSECUTIVE_DOWNLOAD_ERRORS) {
                            AppLog.put(
                                "TTS服务器连续${TtsRetryPolicy.MAX_CONSECUTIVE_DOWNLOAD_ERRORS}次错误，已暂停阅读。",
                                e,
                                true,
                            )
                        }
                        // 失败原因（HTTP 状态码、Retry-After、审核/配置信息）要交给重试策略分类，
                        // 不能像过去那样返回 null 让上层统一猜成「未返回音频」。
                        throw e
                    }
                }
            }
        }
    }

    /**
     * 生成音频文件名
     *
     * 键里**不放全局语速**（缓存-1）：全局倍率默认全部由播放端施加，合成请求里没有它，
     * 同一段文本在不同语速下拿到的音频字节完全一样；把它写进键只会让用户调一次语速
     * 就丢掉整章缓存、重新合成一遍。
     *
     * 真正会进合成请求的倍率只有云引擎在播放-5 开启时那一份，已经由
     * [sourceKeyForCue] 的云分支并进 `sourceKey`，所以这里按内容 + 源键做键即可。
     */
    private fun md5SpeakFileName(
        content: String,
        chapterTitle: String = readerReadAloudChapter?.title.orEmpty(),
        httpTts: HttpTTS? = ReadAloud.httpTTS,
        sourceKey: String = httpTts?.url.orEmpty(),
    ): String {
        val lexiconPart = PronunciationLexicon.fingerprint.let {
            if (it.isEmpty()) "" else "-|-$it"
        }
        return MD5Utils.md5Encode16(chapterTitle) + "_" +
                MD5Utils.md5Encode16("$sourceKey-|-$content$lexiconPart")
    }

    private fun Long?.orZero(): Long = this ?: 0L

    private fun hasFileSynthesisCue(): Boolean {
        val default = ReadAloud.httpTTS ?: return false
        if (playbackQueue.isEmpty) {
            return needsFileSynthesis(listOf(voiceForCue(playbackQueue, 0, default).engineType))
        }
        // play() 在主线程决定播放模式，只读取一次引擎 ID，避免每个 cue 都查整行源。
        val engineIds = appDb.httpTTSDao.getIds().mapTo(mutableSetOf()) { it.toString() }
        return needsFileSynthesis(playbackQueue.cues.indices.map { index ->
            voiceForCue(playbackQueue, index, default, engineIds).engineType
        })
    }

    /**
     * 当前正在朗读的某一格里，送去合成的文本、用的引擎音色与缓存文件名。
     *
     * 同一份输入的三个消费者：[downloadAndPlayAudios]、[downloadAndPlayAudiosStream] 与 [playNextParagraph]
     * 都从这里取同一份输入——缓存文件名必须与写进缓存时算出的完全一致，
     * 否则段落间隔续播会认不出循环刚合成好的那一句，只能再向 TTS 请求一遍。
     */
    private class CueSynthesis(
        val text: String,
        val speakText: String,
        val fileName: String,
        val downloadedFileName: String,
        val position: HttpReadAloudSpeechPosition,
        val httpTts: HttpTTS,
        val voice: ReadAloudVoice,
        val emotion: String,
        val cue: io.legado.app.domain.model.readaloud.ReadAloudPlaybackCue?,
    )

    private fun cueSynthesisFor(index: Int, default: HttpTTS, stream: Boolean): CueSynthesis? {
        val content = contentList.getOrNull(index) ?: return null
        val startOffset = if (index == nowSpeak) paragraphStartPos.coerceIn(0, content.length) else 0
        val position = HttpReadAloudSpeechPosition(spokenFor(content), startOffset)
        val text = position.remainingText
        val fullText = position.spoken.text
        val cue = playbackQueue.cues.getOrNull(index)
        val downloadVoice = voiceForCue(playbackQueue, index, default)
        // 流式通常已经是 HTTP 路由，复用本次结果，避免在主线程重复查询音色和源表。
        val voice = if (stream && downloadVoice.engineType != ReadAloudVoice.ENGINE_HTTP) {
            httpVoiceForCue(index, default)
        } else downloadVoice
        val itemHttpTts = httpSourceForVoice(voice, default)
        val emotion = cue?.emotion.orEmpty()
        val downloadSourceKey = sourceKeyForCue(downloadVoice, cue, default)
        val sourceKey = if (voice === downloadVoice) downloadSourceKey else httpSourceKey(voice, emotion, default)
        return CueSynthesis(
            text = text,
            speakText = text.readAloudSpeechText(),
            fileName = md5SpeakFileName(text, httpTts = itemHttpTts, sourceKey = sourceKey),
            downloadedFileName = md5SpeakFileName(fullText, sourceKey = downloadSourceKey),
            position = position,
            httpTts = itemHttpTts,
            voice = voice,
            emotion = emotion,
            cue = cue,
        )
    }

    /**
     * 下载时首路失败走过回落，下载区副本按回落音色键保存；回放按路由键找不到时，
     * 在当前章确实有下载记录的前提下，按库里保存过的音色逐个重算下载文件名并核对。
     * 回落音色后来被停用/不可用时也能命中本地副本，且返回实际音色用于倍速补偿。
     */
    private suspend fun fallbackDownloadedFile(
        bookUrl: String?,
        synthesis: CueSynthesis,
    ): Pair<File, ReadAloudVoice>? {
        if (bookUrl.isNullOrEmpty()) return null
        val chapterIndex = bookSession.chapterIndex
        if (!fallbackDownloadPresence.get(bookUrl, chapterIndex)) return null
        val routedEngineKey = SpeechFallbackChain.engineKey(synthesis.voice)
        val voices = fallbackDownloadVoices.get(bookUrl, chapterIndex)
        val fullText = synthesis.position.spoken.text
        for (voice in voices) {
            if (SpeechFallbackChain.engineKey(voice) == routedEngineKey) continue
            val sourceKey = runCatching {
                sourceKeyForCue(voice, synthesis.cue, synthesis.httpTts)
            }.getOrNull() ?: continue
            val fileName = md5SpeakFileName(fullText, sourceKey = sourceKey)
            val file = ReadAloudAudioStore.downloadedFile(bookUrl, fileName)
            if (file != null) return file to voice
        }
        return null
    }

    private suspend fun downloadedSpeechItem(
        bookUrl: String?,
        synthesis: CueSynthesis,
        index: Int,
    ): MediaItem? {
        var file = ReadAloudAudioStore.downloadedFile(bookUrl, synthesis.downloadedFileName)
        if (file != null) {
            playbackFallbackVoices.remove(index)
            recordCueBakedSpeed(index, synthesis.voice)
        } else {
            val fallback = fallbackDownloadedFile(bookUrl, synthesis)
            if (fallback != null) {
                file = fallback.first
                playbackFallbackVoices[index] = fallback.second
                recordCueBakedSpeed(index, fallback.second)
            }
        }
        if (file == null) return null
        val item = MediaItem.Builder().setUri(Uri.fromFile(file)).setTag(synthesis.position)
        if (synthesis.position.startFraction > 0.0) {
            // 下载区保存整段。句中续听按正文比例裁去已读部分，进度仍以剩余音频为准。
            val duration = runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } finally {
                    retriever.release()
                }
            }.getOrNull()?.takeIf { it > 0 }
                // 取不到时长（容器缺头、格式不被探针支持）时不能放弃裁剪：放弃等于把已经听过的
                // 半句从头再放一遍。按文本加权估一个时长，宁可偏一点也不要重复。
                ?: SpeechTimingEstimator.estimateMs(
                    synthesis.position.spoken.text,
                    // speechRate 是 0.1× 刻度的整数（5 = 1.0×），不是倍率：
                    // 直接 toFloat() 会被当成 5 倍速，时长低估 5–10 倍，裁剪点跑到句子中段
                    (speechRate / 10f).coerceIn(0.25f, SystemTtsRateCeiling.MAX_RATE),
                )
            item.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs((duration * synthesis.position.startFraction).toLong().coerceAtMost(duration - 1))
                    .build()
            )
        }
        return item.build()
    }

    /**
     * 根据引擎类型生成用于文件名和缓存的 sourceKey
     */
    private fun sourceKeyForCue(
        routedVoice: ReadAloudVoice,
        cue: io.legado.app.domain.model.readaloud.ReadAloudPlaybackCue?,
        httpTts: HttpTTS,
    ): String {
        val cueEmotion = cue?.emotion.orEmpty()
        val characterPerformance = cue?.characterPerformance
        val cueRoleType = cue?.roleType ?: SpeechRoleType.Unknown
        return when (routedVoice.engineType) {
            ReadAloudVoice.ENGINE_SYSTEM ->
                "system:${routedVoice.id}:${routedVoice.revision}:${routedVoice.engineId}:${routedVoice.speakerId}"

            ReadAloudVoice.ENGINE_CLOUD ->
                "cloud:${routedVoice.id}:${routedVoice.revision}:" +
                        "${CloudTtsEmotionMapper.VERSION}:$cueEmotion:" +
                        "${CharacterPerformanceInstructionBuilder.VERSION}:" +
                        "${characterPerformance?.characterId.orEmpty()}:" +
                        "${characterPerformance?.updatedAt.orZero()}:" +
                        "${CloudTtsRoleInstructionMapper.VERSION}:" +
                        cueRoleType.storageValue +
                        // 只有这一种引擎会让「全局倍率」改变音频字节（播放-5 开启时合成端也变速），
                        // 所以倍率只进云这条键：HTTP 与系统引擎的音频只由音色自带参数决定，
                        // 把全局倍率写进它们的键等于改一次语速就丢一次缓存（缓存-1）。
                        // 合成端不分担倍速时 suffix 为空串，键与旧行为一致，缓存可继续复用。
                        ReadAloudSpeedSplit.cacheKeySuffix(cloudSynthesisSpeedMultiplier(routedVoice))

            else -> httpSourceKey(routedVoice, cueEmotion, httpTts)
        }
    }

    /**
     * HTTP 源的缓存键。
     *
     * 必须带上音色与情绪：`currentToneID` 这些变量会拼进 URL，只认 URL 的话
     * 同一句换角色会命中上一句用别的音色合成好的缓存。
     */
    private fun httpSourceKey(
        routedVoice: ReadAloudVoice,
        cueEmotion: String,
        httpTts: HttpTTS,
    ): String {
        val itemHttpTts = httpSourceForVoice(routedVoice, httpTts)
        val effectiveVoice = if (HttpTtsEmotionMapper.parseCatalog(routedVoice.emotionCatalogJson).isEmpty()) {
            routedVoice.copy(
                emotionCatalogJson = appDb.readAloudVoiceDao.getHttpEmotionCatalog(routedVoice.engineId) ?: "[]"
            )
        } else routedVoice
        return httpTtsAudioCacheSourceKey(itemHttpTts, effectiveVoice, cueEmotion)
    }

    private fun httpSourceForVoice(voice: ReadAloudVoice, default: HttpTTS): HttpTTS {
        if (voice.engineType != ReadAloudVoice.ENGINE_HTTP) return default
        return voice.engineId.toLongOrNull()?.let(appDb.httpTTSDao::get)
            ?: throw NoStackTraceException("HTTP TTS 引擎不存在：${voice.engineId}")
    }

    private fun isVoiceExecutable(voice: ReadAloudVoice): Boolean =
        voice.engineType != ReadAloudVoice.ENGINE_HTTP ||
            voice.engineId.toLongOrNull()?.let(appDb.httpTTSDao::get) != null

    private fun coordinatorDefaultRoute(default: HttpTTS, engineIds: Set<String>? = null): SpeechEngineRoute {
        val type = ReadAloud.coordinatorDefaultEngineType
        val id = ReadAloud.coordinatorDefaultEngineId
        val httpExists = engineIds?.contains(id) ?: (id.toLongOrNull()?.let(appDb.httpTTSDao::get) != null)
        if (type == ReadAloudVoice.ENGINE_HTTP && !httpExists) {
            // 整体回落，不能携带已删除引擎的 toneID。
            return SpeechEngineRoute(ReadAloudVoice.ENGINE_HTTP, default.id.toString())
        }
        return SpeechEngineRoute(type, id, ReadAloud.coordinatorDefaultSpeakerId)
    }

    private fun voiceForCue(
        queue: ReadAloudPlaybackQueue,
        index: Int,
        default: HttpTTS,
        engineIds: Set<String>? = null,
    ): ReadAloudVoice {
        val cue = queue.cues.getOrNull(index)
        return SpeechVoiceRouter.route(
            cue = cue,
            isExecutable = { voice ->
                voice.engineType != ReadAloudVoice.ENGINE_HTTP ||
                    (engineIds?.contains(voice.engineId) ?: isVoiceExecutable(voice))
            },
            supportedEngineTypes = setOf(
                ReadAloudVoice.ENGINE_HTTP,
                ReadAloudVoice.ENGINE_SYSTEM,
                ReadAloudVoice.ENGINE_CLOUD,
            ),
            defaultRoute = coordinatorDefaultRoute(default, engineIds),
        ).voice!!
    }

    /** 流式路径用的角色路由结果：带音色 id，合成时要传给源脚本。 */
    private fun httpVoiceForCue(index: Int, default: HttpTTS): ReadAloudVoice {
        return httpVoiceForCue(playbackQueue, index, default)
    }

    private fun httpVoiceForCue(
        queue: ReadAloudPlaybackQueue,
        index: Int,
        default: HttpTTS,
    ): ReadAloudVoice {
        val fallback = ReadAloudVoice(
            id = "runtime-http:${default.id}",
            engineType = ReadAloudVoice.ENGINE_HTTP,
            engineId = default.id.toString(),
            speakerId = "",
            displayName = default.name,
        )
        val cue = queue.cues.getOrNull(index) ?: return fallback
        return SpeechVoiceRouter.route(
            cue = cue,
            isExecutable = ::isVoiceExecutable,
            supportedEngineTypes = setOf(ReadAloudVoice.ENGINE_HTTP),
            defaultRoute = SpeechEngineRoute(
                engineType = ReadAloudVoice.ENGINE_HTTP,
                engineId = default.id.toString(),
            ),
        ).voice ?: fallback
    }

    /**
     * 无声占位：这一句读不出来，用一段静音顶过去，保证时间轴不断。
     *
     * 锁内先看有没有真人音频：两条路径都失败时会各写一次占位，
     * 但只要有任意一条已经合成成功，这里就不能把结果覆盖成静音——
     * 覆盖之后 [hasSpeakFile] 认下的是占位，这一句此后永久无声。
     */
    private suspend fun createSilentSound(fileName: String) {
        withSpeakFileLock(fileName) {
            if (!hasSpeakFile(fileName)) {
                val part = createSpeakPartFile()
                part.outputStream().use { resources.openRawResource(R.raw.silent_sound).copyTo(it) }
                commitSpeakPart(fileName, part)
            }
        }
    }

    /**
     * 缓存命中判定：正式名存在且非空，下载区里那份也算命中。
     *
     * 只判存在会认下一半截文件——预合成的并发写就在这儿和播放抢同一个名字。
     * 也不认无声占位：那是合成失败留下的空壳，认了就等于把这一句永久静音。
     */
    private fun hasSpeakFile(name: String): Boolean {
        val file = speakFileForPlay(name)
        return file.length() > 0L && !ReadAloudAudioStore.isSilentPlaceholder(file)
    }

    /**
     * 播放取文件：下载区优先，其次缓存。
     *
     * 下载目录和缓存目录用**同一套文件名**，所以「播下载好的音频」只是换个查找顺序。
     * 写入路径不走这里——清缓存、重新合成永远只落在缓存目录，下载区不会被覆盖。
     */
    private fun speakFileForPlay(name: String): File {
        return ReadAloudAudioStore.downloadedFile(bookSession.book?.bookUrl, name)
            ?: getSpeakFileAsMd5(name)
    }

    private fun getSpeakFileAsMd5(name: String): File = speakFiles.target(name)

    /** 合成中间文件：每路一个独立路径，写完原子替换成正式名。 */
    private fun createSpeakPartFile(): File = speakFiles.createPart()

    /**
     * 把合成好的临时文件转成正式缓存。
     *
     * 长句合成得久，正好撞上「文件已存在但只写了一半」时 ExoPlayer 认不出容器，
     * 直接报 Source error 把整句跳过（错误类型 UnrecognizedInputFormatException）。
     * 原子替换保证正式名只可能指向一份写完的文件，不暴露复制中的中间态。
     */
    private fun commitSpeakPart(name: String, part: File): Boolean =
        speakFiles.commit(name, part)

    /**
     * 引擎直接写文件的合成（系统 TTS 文件合成、云端）走同一个临时名。
     */
    private suspend fun synthesizeSpeakFile(
        fileName: String,
        synthesize: suspend (File) -> Boolean,
    ): Boolean {
        val part = createSpeakPartFile()
        return try {
            // 失败原因必须原样抛给调用方（调度层据此分类/重试/回落）；只吞掉取消，不吞业务异常。
            val synthesized = synthesize(part)
            currentCoroutineContext().ensureActive()
            synthesized && commitSpeakPart(fileName, part)
        } finally {
            part.delete()
        }
    }

    private suspend fun createSpeakFile(name: String, inputStream: InputStream) {
        inputStream.use { input ->
            val part = createSpeakPartFile()
            try {
                part.outputStream().use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                }
                currentCoroutineContext().ensureActive()
                commitSpeakPart(name, part)
            } finally {
                part.delete()
            }
        }
    }

    /** 「音频缓存保留时间」= 0：用户要即听即焚，缓存目录里不该长期留下任何一份音频。 */
    private val cacheBurnAfterRead: Boolean
        get() = readAloudSettings.audioCacheCleanTime <= 0

    /**
     * 即听即焚的残留清扫，只在服务起手时跑。
     *
     * 跨文件依赖：[removeCacheFile] 唯一的调用点在 [onDestroy]，进程被杀、划掉最近任务、崩溃都到不了
     * 那里，上一次会话留在 `httpTTS` 里的音频就没人管。这个语义下没有需要保护的正文，起手删干净即可；
     * 保留一段时间的模式不在这里动手，否则当前章的缓存会在开播前删掉，逼出整章重复合成。
     */
    private fun sweepBurnAfterReadLeftovers() {
        if (!cacheBurnAfterRead) return
        FileUtils.listDirsAndFiles(ttsFolderPath)?.forEach {
            FileUtils.delete(it.absolutePath)
        }
    }

    /**
     * 半截文件清扫，与保留时间无关。
     *
     * `.part` 是合成或复制中途被打断留下的，既不会被播放器认领，也不会被保留期回收逻辑
     * 当成「过期缓存」删掉（它刚写出来，时间戳是新的），不单独扫就会一直占盘。
     */
    private fun sweepPartLeftovers() {
        FileUtils.listDirsAndFiles(ttsFolderPath)?.forEach { file ->
            if (file.isFile && file.name.endsWith(".part")) {
                FileUtils.delete(file.absolutePath)
            }
        }
    }

    /**
     * 移除缓存文件
     * 如果时间设置为0，则不再保护当前章节，退出即全删。
     */
    private fun removeCacheFile() {
        val keepTime = readAloudSettings.audioCacheCleanTime * 60 * 1000L
        // 只有当时间大于0时，才需要保护当前章节。如果为0，说明用户想彻底不留缓存。
        val protectCurrentChapter = keepTime > 0
        val titleMd5 = if (protectCurrentChapter) MD5Utils.md5Encode16(readerReadAloudChapter?.title.orEmpty()) else ""

        FileUtils.listDirsAndFiles(ttsFolderPath)?.forEach {
            // 无声占位文件不算缓存，任何时候都可以删
            val isSilentSound = ReadAloudAudioStore.isSilentPlaceholder(it)

            // 保留时间为 0 即听即焚；否则保护当前章节，只删过期的
            val shouldDelete = if (keepTime == 0L) {
                // 模式：即听即焚 (保留时间0)
                true
            } else {
                // 模式：保留一段时间
                // 条件：(不是当前章节) 且 (时间过期了)
                !it.name.startsWith(titleMd5) && (System.currentTimeMillis() - it.lastModified() > keepTime)
            }

            if (shouldDelete || isSilentSound) {
                FileUtils.delete(it.absolutePath)
            }
        }
    }


    override fun pauseReadAloud(abandonFocus: Boolean) {
        super.pauseReadAloud(abandonFocus)
        paragraphIntervalJob?.cancel()
        paragraphResumeJob?.cancel()
        kotlin.runCatching {
            playIndexJob?.cancel()
            exoPlayer.pause()
        }
    }

    override fun resumeReadAloud() {
        if (resumeAfterPreparation()) return
        if (synthesisNeedsRestart) {
            play()
            return
        }
        super.resumeReadAloud()
        kotlin.runCatching {
            if (pageChanged) {
                play()
            } else if (exoPlayer.mediaItemCount == 0) {
                // 段间停顿或等文件时暂停过：没有媒体可供 ExoPlayer.play() 恢复。
                // 重新接续当前格，保留仍在进行的本章合成。
                playNextParagraph()
            } else {
                exoPlayer.play()
                upPlayPos()
            }
        }
    }

    private fun upPlayPos() {
        playIndexJob?.cancel()
        val index = nowSpeak
        if (readerReadAloudChapter == null || isChapterTitleAt(index)) return
        val paragraphLength = contentList.getOrNull(index)?.length ?: return
        val startOffset = paragraphStartPos
        if (paragraphLength <= startOffset) return
        val position = exoPlayer.currentMediaItem?.localConfiguration?.tag as? HttpReadAloudSpeechPosition
            ?: HttpReadAloudSpeechPosition(spokenFor(contentList[index]), startOffset)
        val chapterStart = readAloudNumber
        val mediaIndex = exoPlayer.currentMediaItemIndex
        playIndexJob = lifecycleScope.launch {
            var lastOffset = -1
            while (isActive && !pause && nowSpeak == index && exoPlayer.currentMediaItemIndex == mediaIndex) {
                // 媒体时间会随语速变化，缓冲时则停住。按实际播放头更新进度。
                if (exoPlayer.isPlaying) {
                    val offset = position.storedOffset(exoPlayer.currentPosition, exoPlayer.duration)
                    if (offset > lastOffset) {
                        val chapterPosition = chapterStart + offset
                        updateReadAloudProgressSnapshot(chapterPosition)
                        val pageChanged = moveToReadAloudPage(chapterPosition)
                        if (lastOffset < 0 || pageChanged) upTtsProgress(chapterPosition)
                        lastOffset = offset
                    }
                }
                delay(40)
            }
        }
    }

    /**
     * 更新朗读速度
     * 全局语速走播放端 (ExoPlayer) 变速, 对已合成音频即时生效, 无需重新下载。
     */
    override fun upSpeechRate(reset: Boolean) {
        applyCueVoiceEffect(nowSpeak)
        upMediaMetadata()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        super.onPlaybackStateChanged(playbackState)
        when (playbackState) {
            Player.STATE_IDLE -> {
                // 空闲
            }

            Player.STATE_BUFFERING -> {
                // 缓冲中
            }

            Player.STATE_READY -> {
                // 准备好
                // 会话号是 Media3 在播放线程异步生成的：切条时可能还是 0，效果会静默丢掉，
                // 开播这一刻一定有了，所以在这里补挂一次（VoiceEffectAudio 记着当前预设）
                voiceEffectAudio.attach(exoPlayer.audioSessionId)
                // 这一刻才拿到本条音频的时长，提前排下一句的变声（换句回调那次可能还是未知）
                scheduleNextCueEffect(nowSpeak)
                if (pause) return
                exoPlayer.play()
                upPlayPos()
            }

            Player.STATE_ENDED -> {
                // 结束
                playErrorNo = 0
                val interval = readAloudSettings.ttsParagraphInterval.toLong()
                if (interval > 0) {
                    val isLastParagraph = nowSpeak >= contentList.lastIndex
                    updateNextPos(naturalCompletion = true)
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                    if (!pause && !isLastParagraph) {
                        AppLog.putDebug("HttpTTS段落开始停顿: $interval 毫秒")
                        paragraphIntervalJob?.cancel()
                        // 定时器直接挂在主线程：这一格只有 delay 一次，
                        // 绕到别的线程再起播要多付一次线程派发，而那正是被算进「段落间隔」里的
                        paragraphIntervalJob = execute(context = Main) {
                            delay(interval)
                            if (!pause) {
                                playNextParagraph()
                                AppLog.putDebug("HttpTTS段落停顿结束，恢复播放")
                            }
                        }
                    }
                } else {
                    updateNextPos(naturalCompletion = true)
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                }
            }
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        when (reason) {
            Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED -> {
                if (!timeline.isEmpty && exoPlayer.playbackState == Player.STATE_IDLE) {
                    exoPlayer.prepare()
                }
            }

            else -> {}
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
            // 首条不走 AUTO 分支，也要在开播时套上角色的变声
            applyCueVoiceEffect(nowSpeak)
            scheduleCueSounds(nowSpeak)
            return
        }
        val auto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
        if (auto) {
            playErrorNo = 0
        }
        updateNextPos(naturalCompletion = auto)
        applyCueVoiceEffect(nowSpeak)
        // 音效按「刚开始播的这一格」排：nowSpeak 要等 updateNextPos 才是这一格。
        // 排在它前面用的是刚播完那一格的索引 + 新一格的时间轴，听感就是音效晚了一整句。
        scheduleCueSounds(nowSpeak)
        upPlayPos()
        upMediaMetadata(showContent = true)
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        if (synthesisNeedsRestart) return
        val mediaItem = exoPlayer.currentMediaItem ?: return
        AppLog.put("朗读错误\n${contentList.getOrNull(nowSpeak).orEmpty()}", error)
        deleteCachedSpeakFile(mediaItem)
        playErrorNo++
        if (playErrorNo >= 5) {
            toastOnUi("朗读连续5次错误, 最后一次错误代码(${error.localizedMessage})")
            AppLog.put("朗读连续5次错误, 最后一次错误代码(${error.localizedMessage})", error)
        }
        val position = mediaItem.localConfiguration?.tag as? HttpReadAloudSpeechPosition
        // 转场会先发布段首加一的进度；未出声的媒体应从本次合成的起点重试。
        val retryOffset = position?.let {
            val positionMs = exoPlayer.currentPosition
            val durationMs = exoPlayer.duration
            if (positionMs == 0L || durationMs > 0) {
                it.storedOffset(positionMs, durationMs)
            } else null
        }
        failSynthesis(playbackGeneration, error, retryOffset)
    }

    private fun deleteCachedSpeakFile(mediaItem: MediaItem) {
        val uri = mediaItem.localConfiguration?.uri ?: return
        if (uri.scheme != "file") return
        val filePath = uri.path ?: return
        runCatching {
            val file = File(filePath).canonicalFile
            // 通用播放错误只淘汰临时合成缓存，下载区文件继续按下载记录管理。
            if (file.parentFile == File(ttsFolderPath).canonicalFile && file.isFile) {
                file.delete()
            }
        }
    }

    override fun aloudServicePendingIntent(actionStr: String): PendingIntent? {
        return servicePendingIntent<HttpReadAloudService>(actionStr)
    }

    class CustomLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(0) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            return C.TIME_UNSET
        }
    }

}

/** 音频仅合成定位点后的文字，其时间轴须映射到裁剪后的段落范围。 */
internal fun httpReadAloudParagraphOffset(
    paragraphLength: Int,
    startOffset: Int,
    positionMs: Long,
    durationMs: Long,
): Int {
    val offset = startOffset.coerceIn(0, paragraphLength.coerceAtLeast(0))
    if (durationMs <= 0) return offset
    val remaining = (paragraphLength - offset).coerceAtLeast(0)
    return offset + (remaining * (positionMs.coerceIn(0, durationMs).toDouble() / durationMs)).toInt()
}

/** 源级语速默认值, 对应 1 倍速, 与全局语速共用 0..80 的刻度 */
private const val DEFAULT_TTS_SPEED = 5

/**
 * 会话级效果（混响/带通）提前换句的量：这一层挂在**输出音频会话**上，设下去就作用在
 * 正在出声的那段信号上，所以提前量只能盖过一帧设置耗时。给大了等于把上一句尾巴上的
 * 金属感/混响提前摘掉（听感：句尾突然变声）。
 */
private const val EFFECT_SESSION_LEAD_MS = 150L

/**
 * 音高/语速提前换句的量：这一层是 Sonic 在**解码链**上生效，比出声位置提前一整段
 * AudioTrack 缓冲（几百毫秒到一秒），所以必须给足，否则上一句的音高会拖进下一句开头。
 * 调参方向：大了串到上一句，小了串到下一句。
 */


/** 只是转发给自家 Target 的标记，播放器不解释它。 */
private const val PITCH_MESSAGE_TYPE = 0x4C470001

/** 音效排期消息：由媒体时钟在单元里真正播到那个位置时投递。 */
private const val SOUND_MESSAGE_TYPE = 0x4C470002

/** 段落间隔续播时查一次缓存文件的间隔。 */
private const val SPEAK_FILE_POLL_MILLIS = 20L

/**
 * 听书下载里单句合成的上限。
 *
 * 正常情况下 TTS 一句是秒级，这里给到两分钟是给「慢服务器 + 长句」留余量；
 * 真正要防的是引擎不回调、连接卡在读取上——那种情况没有上限就会让整章
 * （乃至整本）的下载永远停在这一句。
 */
private const val AUDIO_DOWNLOAD_SENTENCE_TIMEOUT_MS = 120_000L

/**
 * 段落间隔续播最多等这一句合成完。超过它就是合成任务已经不在这一句上了，
 * 回退到 [HttpReadAloudService.play] 完整重播，不能让朗读停死在这里。
 */
private const val SPEAK_FILE_WAIT_MILLIS = 60_000L

internal fun needsFileSynthesis(engineTypes: Iterable<String>): Boolean = engineTypes.any {
    it == ReadAloudVoice.ENGINE_SYSTEM || it == ReadAloudVoice.ENGINE_CLOUD
}
