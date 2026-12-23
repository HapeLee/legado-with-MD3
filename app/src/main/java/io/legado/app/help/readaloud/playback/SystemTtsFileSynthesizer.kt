package io.legado.app.help.readaloud.playback

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import io.legado.app.constant.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume
import kotlin.uuid.Uuid

/** 单次整句合成文件的等待上限：引擎不按约定回调时用它兜底。 */
private const val SYNTHESIZE_TIMEOUT_MS = 45_000L

/**
 * 引擎初始化的等待上限。
 *
 * `TextToSpeech.OnInitListener` 不保证一定回调：引擎没装、被系统杀掉、初始化崩溃时
 * 回调永远不来。这一段原来没有上限，于是它会一直握着 [SystemTtsFileSynthesizer] 的串行锁，
 * 后面每一句都堵在 `mutex.withLock` 上——听书下载的 `awaitAll` 永远不返回，
 * 进度停在第一句、界面表现为整章卡死。
 */
private const val ENGINE_INIT_TIMEOUT_MS = 10_000L

/** 引擎标记「该音色数据未安装」的 feature 名，见 `TextToSpeech.Engine` 的说明。 */
private const val FEATURE_NOT_INSTALLED = "notInstalled"

/**
 * 按引擎分槽的 Android TTS 文件合成器。
 *
 * 槽级锁取代原来的全局单锁：不同引擎可以并行合成，同一引擎内部仍然串行
 * （`setVoice` 是实例级状态，并发设置会互相覆盖音色，这一点与探针结论无关，是 API 语义）。
 */
class SystemTtsFileSynthesizer(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val slots = SystemTtsEngineSlots<EngineSlot>(SystemTtsEngineSlots.DEFAULT_MAX_SLOTS)
    private val slotGuard = Mutex()

    private class EngineSlot(val engine: String) {
        var tts: TextToSpeech? = null

        /**
         * 引擎音色表：一个引擎只枚举一次。
         *
         * `tts.voices` 是同步 binder 全量枚举，逐句合成时每一句都付一次就是句间停顿；
         * 槽重建才作废。空表不缓存，避免引擎未就绪时锁死在默认音色。
         */
        var voiceCatalog: Set<Voice>? = null

        val mutex = Mutex()

        /** 正在使用这个槽的调用方数量；只有 0 的槽才允许被淘汰/关闭。 */
        var users: Int = 0

        /** 已被淘汰或关闭：等待锁的调用方抢到后必须重取，不能在孤儿槽上重建引擎。 */
        var retired: Boolean = false
    }

    @Volatile
    private var closed = false

    suspend fun synthesize(
        engine: String,
        voiceName: String,
        text: String,
        output: File,
        speechRate: Float,
        pitch: Float = 1f,
    ): Boolean {
        while (true) {
            val acquired = acquireSlot(engine)
                ?: return fail(engine, voiceName, "合成器已关闭")
            val slot = acquired.first
            try {
                // 被淘汰的旧槽可能正被别的调用方用着：先等它空出来再关，不拆正在用的实例。
                // 取消也不能把旧槽留成没人关闭的半开状态，所以这一段不可取消。
                acquired.second?.let { old ->
                    withContext(NonCancellable) {
                        old.mutex.withLock { closeSlot(old) }
                    }
                }
                val result = slot.mutex.withLock {
                    // 等锁期间槽被淘汰/关闭：不要在已摘掉的槽上 ensureEngine 重建引擎
                    if (slot.retired) null else synthesizeInSlot(slot, voiceName, text, output, speechRate, pitch)
                }
                if (result != null) return result
            } finally {
                withContext(NonCancellable) { releaseSlot(slot) }
            }
        }
    }

    private suspend fun synthesizeInSlot(
        slot: EngineSlot,
        voiceName: String,
        text: String,
        output: File,
        speechRate: Float,
        pitch: Float,
    ): Boolean {
        val engine = slot.engine
        val instance = ensureEngine(slot)
            ?: return fail(engine, voiceName, "引擎起不来（初始化失败）")
        if (voiceName.isNotBlank()) {
            val voices = catalog(slot, instance)
            val voice = voices.firstOrNull { it.name == voiceName } ?: return fail(
                engine, voiceName, "这个音色不在引擎的音色表里（枚举到 ${voices.size} 个）",
            )
            // 音色表里有、数据没下载的引擎会把 `notInstalled` 放进 features，此时
            // setVoice 返回成功，合成却要等一次网络超时（实测约 2s）再 onError(-7)。
            // 逐句付这个代价等于每句静音两秒，直接在这里判失败，提示也更具体。
            if (voice.features.contains(FEATURE_NOT_INSTALLED)) {
                return fail(engine, voiceName, "音色数据未安装（引擎标记 notInstalled）")
            }
            if (instance.setVoice(voice) == TextToSpeech.ERROR) {
                return fail(engine, voiceName, "引擎拒绝切到这个音色")
            }
        }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()
        val utteranceId = "legado-file-${Uuid.random()}"
        // 引擎不按约定回调时（合成请求发出去就再无 onStart/onDone/onError）这一句会一直占着
        // 槽锁，整段朗读停在这儿不动。给一次合成设上限，到点按合成失败处理：这一句换成
        // 无声音频，下一句照旧。
        return withTimeoutOrNull(SYNTHESIZE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                instance.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(completedId: String?) {
                        if (completedId == utteranceId && continuation.isActive) {
                            val written = output.exists() && output.length() > 0
                            if (!written) {
                                fail(engine, voiceName, "引擎说合成完了，但没写出文件")
                            }
                            continuation.resume(written)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(failedId: String?) {
                        if (failedId == utteranceId && continuation.isActive) {
                            fail(engine, voiceName, "引擎回调 onError（未带错误码）")
                            continuation.resume(false)
                        }
                    }

                    @Suppress("DEPRECATION")
                    override fun onError(failedId: String?, errorCode: Int) {
                        if (failedId == utteranceId) {
                            fail(engine, voiceName, "引擎报错 errorCode=$errorCode")
                            if (continuation.isActive) continuation.resume(false)
                        }
                    }
                })
                // 系统引擎只接受约 4× 以内的语速与 0.5–2.0 的音高，超出部分会被静默夹断；
                // 先夹住再下发，让缓存键与实际出声的语速/音高一致。
                val clampedPitch = SystemTtsPitchRange.clamp(pitch)
                if (SystemTtsPitchRange.isClamped(pitch)) {
                    AppLog.put(
                        "合成路径的音高 ${"%.2f".format(pitch)} 超出引擎区间，" +
                                "实际按 ${"%.2f".format(clampedPitch)} 合成",
                    )
                }
                if (instance.setSpeechRate(SystemTtsRateCeiling.clamp(speechRate)) == TextToSpeech.ERROR ||
                    instance.setPitch(clampedPitch) == TextToSpeech.ERROR
                ) {
                    fail(engine, voiceName, "引擎拒绝设置语速/音高")
                    continuation.resume(false)
                    return@suspendCancellableCoroutine
                }
                val result = instance.synthesizeToFile(text, null, output, utteranceId)
                if (result == TextToSpeech.ERROR && continuation.isActive) {
                    fail(engine, voiceName, "synthesizeToFile 直接返回 ERROR")
                    continuation.resume(false)
                }
                continuation.invokeOnCancellation { instance.stop() }
            }
        } ?: fail(engine, voiceName, "引擎 ${SYNTHESIZE_TIMEOUT_MS / 1000} 秒没有回调")
    }

    /**
     * 合成失败要说得出为什么失败。
     *
     * 失败的那一句会被换成无声占位音频，用户听到的只是「这一句没读」，除此之外没有任何
     * 线索；不写清原因就只能靠猜。日志不挑引擎：猜错引擎比猜错代码更浪费时间。
     */
    private fun fail(engine: String, voiceName: String, reason: String): Boolean {
        AppLog.put(
            "系统引擎文件合成失败：$reason\n引擎：$engine 音色：${voiceName.ifBlank { "(默认)" }}"
        )
        return false
    }

    suspend fun close() {
        val all = slotGuard.withLock {
            closed = true
            slots.clear().also { list -> list.forEach { it.retired = true } }
        }
        all.forEach { slot ->
            withContext(NonCancellable) {
                slot.mutex.withLock { closeSlot(slot) }
            }
        }
    }

    /**
     * 取一个已标为占用（`users++`）的槽；已关闭或槽全忙且已达上限时返回 null。
     *
     * 淘汰只挑 `users == 0` 的槽，全在用时宁可临时多开一槽也不摘别人手上的；
     * 被淘汰的槽带 `retired` 标记，挂在它上面的调用方从锁里醒来后会看到标记并重取新槽。
     */
    private suspend fun acquireSlot(engine: String): Pair<EngineSlot, EngineSlot?>? {
        var evicted: EngineSlot? = null
        val slot = slotGuard.withLock {
            if (closed) return@withLock null
            val existing = slots.get(engine)
            if (existing != null) {
                existing.users++
                return@withLock existing
            }
            if (slots.size() >= SystemTtsEngineSlots.DEFAULT_MAX_SLOTS) {
                evicted = slots.evictFirst { it.users == 0 }?.also { it.retired = true }
            }
            EngineSlot(engine).also { created ->
                created.users = 1
                slots.putNoEvict(engine, created)
            }
        }
        return slot?.let { it to evicted }
    }

    private suspend fun releaseSlot(slot: EngineSlot) {
        slotGuard.withLock {
            if (slot.users > 0) slot.users--
        }
    }

    private suspend fun closeSlot(slot: EngineSlot) = withContext(Dispatchers.Main.immediate) {
        slot.tts?.stop()
        slot.tts?.shutdown()
        slot.tts = null
        slot.voiceCatalog = null
    }

    /** 当前引擎的音色表，只在该槽重建后重新枚举。 */
    private fun catalog(slot: EngineSlot, instance: TextToSpeech): Set<Voice> {
        slot.voiceCatalog?.let { return it }
        val loaded = runCatching { instance.voices }.getOrNull().orEmpty()
        if (loaded.isEmpty()) return emptySet()
        slot.voiceCatalog = loaded
        return loaded
    }

    private suspend fun ensureEngine(slot: EngineSlot): TextToSpeech? {
        slot.tts?.let { return it }
        val engine = slot.engine
        // 超时按「引擎起不来」处理：这一句记失败，下一句还会再试一次，
        // 但不能因为一次没有回调就把整章（乃至整个下载任务）挂在这里。
        val instance = withTimeoutOrNull(ENGINE_INIT_TIMEOUT_MS) {
            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine { continuation ->
                    lateinit var creating: TextToSpeech
                    val listener = TextToSpeech.OnInitListener { status ->
                        if (!continuation.isActive) return@OnInitListener
                        if (status == TextToSpeech.SUCCESS) {
                            slot.tts = creating
                            slot.voiceCatalog = null
                            continuation.resume(creating)
                        } else {
                            creating.shutdown()
                            continuation.resume(null)
                        }
                    }
                    creating = if (engine.isBlank()) {
                        TextToSpeech(appContext, listener)
                    } else {
                        TextToSpeech(appContext, listener, engine)
                    }
                    continuation.invokeOnCancellation { creating.shutdown() }
                }
            }
        }
        if (instance == null) {
            fail(engine, "", "引擎 ${ENGINE_INIT_TIMEOUT_MS / 1000} 秒没有初始化回调")
        }
        return instance
    }
}
