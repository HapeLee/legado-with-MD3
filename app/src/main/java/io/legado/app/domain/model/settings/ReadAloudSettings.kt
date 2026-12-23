package io.legado.app.domain.model.settings

import io.legado.app.domain.model.AiReasoningLevel

/**
 * 听书内容划分方式：决定一段正文被切成多少个朗读单元。
 *
 * [Default] 就是「整段」：划分方式与多角色朗读是两个独立设置，开了多角色也不会把句子切碎。
 * 段内的台词边界由 `CastSpeechOverlay` 在整段之上切开——音色照样逐句换，但不制造句末停顿。
 * 其余取值是显式的固定粒度，不受多角色开关影响。
 *
 * 与实现的对齐点：`ContentSplitPolicies.forMode` 把 [Default] 解析成 [Paragraph] 且
 * `allowRoleSplits = false`，两处必须同口径，否则章节切分与播放单元粒度会不一致。
 */
enum class ReadAloudContentSplitMode(val storageValue: String) {
    Default("default"),
    Paragraph("paragraph"),
    Page("page"),
    Symbols("symbols");

    companion object {
        fun fromStorage(value: String): ReadAloudContentSplitMode =
            entries.firstOrNull { it.storageValue == value } ?: Default
    }
}

/**
 * 朗读定时模式。两者互斥：同时只有一个倒计时在跑。
 *
 * [Minute] 到点即停（或按 [ReadAloudSettings.ttsTimer] 归零收尾）；
 * [Chapter] 读满 [ReadAloudSettings.timerChapters] 章后停在章末。
 */
enum class ReadAloudTimerMode(val storageValue: String) {
    Minute("minute"),
    Chapter("chapter");

    companion object {
        fun fromStorage(value: String): ReadAloudTimerMode =
            entries.firstOrNull { it.storageValue == value } ?: Minute
    }
}

data class ReadAloudSettings(
    val ttsEngine: String? = null,
    /** 试听用的文本；null = 用内置默认。音色行长按试听按钮可改。 */
    val voicePreviewText: String? = null,
    val ttsParagraphInterval: Int = 0,
    val audioCacheCleanTime: Int = 10,
    val ignoreAudioFocus: Boolean = false,
    val mediaButtonOnExit: Boolean = true,
    val readAloudByMediaButton: Boolean = false,
    val pauseReadAloudWhilePhoneCalls: Boolean = false,
    val readAloudWakeLock: Boolean = false,
    /** 退出阅读界面时不停朗读，继续在后台/胶囊里播放。 */
    val keepReadAloudOnExit: Boolean = false,
    val showReadAloudCapsule: Boolean = true,
    val capsuleAutoCollapse: Boolean = true,
    /** 相对屏幕底部中央默认中心的 dp 偏移；应用内外共用，尺寸/系统栏不参与。 */
    val capsuleOffsetX: Float = 0f,
    val capsuleOffsetY: Float = 0f,
    val mediaButtonPerNext: Boolean = false,
    val readAloudByPage: Boolean = false,
    val contentSplitMode: String = ReadAloudContentSplitMode.Default.storageValue,
    /** 「按符号」划分方式选中的标点；空集合表示使用默认句末标点。 */
    val contentSplitSymbols: Set<String> = emptySet(),
    /**
     * 纠音表：每条为「原词\t读法」，送引擎前按原词做等长替换（读法长度不受限，
     * 替换只发生在送读副本上，不碰正文坐标）。
     */
    val pronunciations: Set<String> = emptySet(),
    /**
     * 播放倍速上限（倍率）。0 表示不额外限制，直接用链路上限
     * （ExoPlayer 8.0× / 系统 TTS 8.5×）。
     */
    val playbackSpeedCap: Float = 0f,
    /** 音效（音高、混响）切换的提前量，毫秒。 */
    val effectLeadMs: Int = 900,
    /**
     * 是否让云引擎在合成端承担一部分倍速（播放-5）。
     *
     * 默认关闭：开启后换倍率要重新合成，且音色自然度会变，得由用户听过再决定。
     */
    val synthesisSpeedSplit: Boolean = false,
    /**
     * 缓存文字索引保留多少条（缓存-5）。
     *
     * 索引只服务缓存管理界面显示「这段音频对应哪句话」，条数越多占盘越多
     * （单条约 200 字上限，一万条约 2 MB 文本）。给用户一个旋钮，而不是写死常量：
     * 空间紧的人调小，想回溯更早句子的调大。
     */
    val cacheTextIndexEntries: Int = 10_000,
    val androidMediaControlEnabled: Boolean = false,
    val systemMediaControlCompatibilityChange: Boolean = true,
    /** 渐进起播：整章 cue 全为流式 HTTP 源时边下载边播。默认开启。 */
    val streamReadAloudAudio: Boolean = false,
    val ttsTimer: Int = 0,
    /**
     * 分钟定时到点后不立刻停，读完当前章再停。
     *
     * 只对 [ReadAloudTimerMode.Minute] 有意义：章节模式本身就是「读满 N 章后在章末停」，
     * 不需要这个修饰。
     */
    val finishCurrentChapterAfterTimer: Boolean = false,
    val timerMode: String = ReadAloudTimerMode.Minute.storageValue,
    /** 章节定时：还剩几章；0 表示未开启。 */
    val timerChapters: Int = 0,
    val ttsFollowSys: Boolean = true,
    val ttsSpeechRate: Int = 5,
    val speechAnalysisMode: String = "rule",
    /**
     * Reasoning level for AI speech analysis (dialogue attribution / AI understanding).
     * OFF by default: models that think by default (Zhipu GLM, …) return the JSON only in
     * `reasoning_content` and the analysis fails, so thinking must be opted into explicitly.
     */
    val speechAnalysisReasoningLevel: String = AiReasoningLevel.OFF.storageValue,
    val useMultiSpeaker: Boolean = true,
    /**
     * 多角色分配：与 [useMultiSpeaker] 独立。开启后阅读器在对话开引号后渲染角色胶囊，
     * 点击可手动分配角色；分配结果以 `<<角色名（声音池）>>` 标记写回章节正文。
     */
    val multiRoleCast: Boolean = false,
    /**
     * 背景音乐分配：阅读器在正文段首渲染配乐胶囊，朗读时按场景换 BGM。
     * 胶囊只是视觉 span——不向 semanticContent 注入任何字符，所以 TTS 念不到它。
     */
    val bgmAssign: Boolean = false,
    /**
     * 每章开头是否把章节标题也念出来。
     *
     * 与阅读器的 `TitleMode == 隐藏` 完全独立：正文要不要显示标题管的是渲染，这里管的是
     * 送进引擎的队列里有没有标题这一 cue。只有卷名没有正文的章节不受它影响（标题是唯一内容）。
     * 修改后从下一次章节准备开始生效，不会打断正在读的这一章。
     */
    val readChapterTitle: Boolean = true,
    val defaultInterface: String = "classic",
    val contentSelectSpeakMode: Int = 0,
    val audioPreDownloadNum: Int = 10,
    val ttsPreSynthesisConcurrency: Int = 3,
)
