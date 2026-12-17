package io.legado.app.domain.model.readaloud

data class ReadAloudVoice(
    val id: String,
    val engineType: String,
    val engineId: String,
    val speakerId: String,
    val displayName: String,
    val traitsJson: String = "[]",
    val emotionCatalogJson: String = "[]",
    val managedBy: String = MANAGED_BY_USER,
    val enabled: Boolean = true,
    val available: Boolean = true,
    /** 用户主动排除：不进候选、不参与选音，但行要留着，见实体上的说明。 */
    val excluded: Boolean = false,
    val revision: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val ENGINE_SYSTEM = "system"
        const val ENGINE_HTTP = "http"
        const val ENGINE_CLOUD = "cloud_tts"
        const val MANAGED_BY_USER = "user"
        const val MANAGED_BY_CONFIGURED_TTS = "configured_tts"

        /**
         * 源自带目录：从 httpTTS 源的 `speakersJson` / `emotionsJson` 导入的音色。
         *
         * 单独一个取值，是为了不和 [MANAGED_BY_CONFIGURED_TTS] 混在一次回收里——
         * 后者每次同步都以「当前引擎列表」为全集，会把源自带的目录行整批删掉。
         */
        const val MANAGED_BY_HTTP_SOURCE_CATALOG = "http_source_catalog"

        /**
         * 云引擎自定义预设音色清单同步（如 Breeze / Fish Audio 引擎编辑器里填写的预设 ID）。
         * 独立取值便于按引擎做增删对账，同时保留用户主动排除状态，且不与用户手工新建音色混淆。
         */
        const val MANAGED_BY_CLOUD_CUSTOM_VOICES = "cloud_custom_voices"
    }
}

data class ReadAloudEngineSelection(
    val engineType: String,
    val engineId: String,
    val speakerId: String = "",
    val displayName: String = "",
)

data class VoiceCatalogEntry(
    val engineType: String,
    val engineId: String,
    val speakerId: String = "",
    val displayName: String,
    val traitsJson: String = "[]",
    val emotionCatalogJson: String = "[]",
    val sourceRevision: Long = 0L,
    val managedBy: String = ReadAloudVoice.MANAGED_BY_CONFIGURED_TTS,
)

data class BookVoiceBinding(
    val bookUrl: String,
    val subjectType: String,
    val subjectId: String,
    val voiceId: String,
    val locked: Boolean = false,
    val source: String = SOURCE_USER,
    val confidence: Float = 1f,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val SUBJECT_CHARACTER = "character"
        const val SUBJECT_NARRATOR = "narrator"
        const val SUBJECT_UNKNOWN_MALE = "unknown_male"
        const val SUBJECT_UNKNOWN_FEMALE = "unknown_female"
        const val SUBJECT_MALE_LEAD = "male_lead"
        const val SUBJECT_FEMALE_LEAD = "female_lead"
        const val SUBJECT_MALE_SUPPORTING = "male_supporting"
        const val SUBJECT_FEMALE_SUPPORTING = "female_supporting"
        const val SUBJECT_UNKNOWN = "unknown"

        const val SOURCE_USER = "user"
        const val SOURCE_AUTO = "auto"
        const val SOURCE_IMPORT = "import"
    }
}

data class ChapterSpeechAnalysis(
    val id: String,
    val bookUrl: String,
    val chapterIndex: Int,
    val contentHash: String,
    val resolverVersion: String,
    val characterRevision: String,
    val status: SpeechAnalysisStatus,
    val error: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

data class ChapterSpeechSegment(
    val id: String,
    val analysisId: String,
    val bookUrl: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val start: Int,
    val end: Int,
    val chapterPosition: Int,
    val text: String,
    val roleType: SpeechRoleType,
    val characterId: String? = null,
    val characterName: String = "",
    val emotion: String = "",
    /**
     * 只作用于这一段的变声器预设名（正文胶囊那一栏设的），空 = 跟随角色全局。
     *
     * 由 `CastSpeechOverlay` 从分配表抄进播放单元：朗读侧只拿得到单元，
     * 让它带着名字下来就不用再去猜「这句是章内第几个引号」。
     */
    val voiceEffect: String = "",
    val confidence: Float = 0f,
    val source: SpeechResolutionSource,
    val userLocked: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

data class CanonicalSpeechParagraph(
    val index: Int,
    val text: String,
    val chapterPosition: Int,
)

data class SpeechSegmentDraft(
    val paragraphIndex: Int,
    val start: Int,
    val end: Int,
    val chapterPosition: Int,
    val text: String,
    val roleType: SpeechRoleType,
    val confidence: Float,
    val emotion: String = "",
    val source: SpeechResolutionSource = SpeechResolutionSource.Rule,
    /**
     * 这条判定的依据，供事后解释「为什么这句是角色/这个情绪」。
     *
     * 取值是稳定的短标识（见 [SpeechRuleReason]），不是给用户看的文案：
     * 落库与日志里按它聚合，改文案不会让历史记录失去意义。
     */
    val ruleReason: String = "",
)

/** 配置解析出的声线；不从正文正则覆盖后的片段反推旁白配置。 */
data class SpeechVoiceSelection(
    val voice: ReadAloudVoice? = null,
    val fallbackVoices: List<ReadAloudVoice> = emptyList(),
)

data class SpeechPlanItem(
    val segment: ChapterSpeechSegment,
    val voice: ReadAloudVoice?,
    val fallbackVoices: List<ReadAloudVoice>,
    val characterPerformance: CharacterPerformanceProfile? = null,
    /**
     * 正则角色「命中不念、改放音频」带下来的音效串，格式契约见
     * [io.legado.app.help.readaloud.cast.RegexCastSplitter] 底部（多条换行分隔、可带 `#千分位`）。
     * 生产方 CastSpeechOverlay，消费方 [ReadAloudPlaybackQueue.from] → BaseReadAloudService.takeCueSounds。
     * 空 = 不放。
     */
    val soundEffect: String = "",
)

data class ChapterSpeechAnalysisResult(
    val analysis: ChapterSpeechAnalysis,
    val segments: List<ChapterSpeechSegment>,
    val fromCache: Boolean,
    val characterPerformances: List<CharacterPerformanceProfile> = emptyList(),
)

data class CharacterPerformanceProfile(
    val characterId: String,
    val role: String = "",
    val voiceGender: String = "unknown",
    val voiceAgeBand: String = "unknown",
    val personality: String = "",
    val updatedAt: Long = 0L,
)

enum class SpeechAnalysisMode(val storageValue: String) {
    Rule("rule"),
    RuleWithAi("rule_with_ai"),
    AiUnderstanding("ai_understanding");

    companion object {
        fun fromStorage(value: String): SpeechAnalysisMode =
            entries.firstOrNull { it.storageValue == value } ?: Rule
    }
}

data class SpeakerCharacter(
    val id: String,
    val name: String,
    val aliases: List<String> = emptyList(),
    val role: String = "",
    val voiceGender: String = "unknown",
    val voiceAgeBand: String = "unknown",
    val updatedAt: Long = 0L,
)

enum class SpeechRoleType(val storageValue: String) {
    Narrator("narrator"),
    Character("character"),
    Thought("thought"),
    Unknown("unknown");

    companion object {
        fun fromStorage(value: String): SpeechRoleType =
            entries.firstOrNull { it.storageValue == value } ?: Unknown
    }
}

/**
 * 规则判定依据的稳定标识（文本-4 的「判据可查」）。
 *
 * 只记「哪条规则把这段判成了什么」，不记正文内容：日志与落库都能按它聚合，
 * 出问题时能回答「这句为什么是角色/这个情绪」，而规则文案改动不会让历史记录失效。
 */
object SpeechRuleReason {
    /** 引号前窗口命中思维动词。 */
    const val QUOTE_THOUGHT_CUE = "quote:thought-cue"

    /** 引号未闭合（章末截断），按角色处理。 */
    const val QUOTE_UNCLOSED = "quote:unclosed"

    /** 引号内够长或含句末标点，判为角色台词。 */
    const val QUOTE_LONG = "quote:long"

    /** 引号内太短且无句末标点，退回旁白。 */
    const val QUOTE_SHORT = "quote:short"

    /** 冒号前的说话人提示命中。 */
    const val COLON_CUE = "colon:cue"

    /** 本段内沿用上一个已识别的角色情绪。 */
    const val EMOTION_CARRY = "emotion:carry"

    /** 未命中任何线索，兜底旁白 / 中性。 */
    const val FALLBACK = "fallback"
}

enum class SpeechResolutionSource(val storageValue: String) {
    Rule("rule"),
    Local("local"),
    Ai("ai"),
    User("user"),
    Fallback("fallback");

    companion object {
        fun fromStorage(value: String): SpeechResolutionSource =
            entries.firstOrNull { it.storageValue == value } ?: Fallback
    }
}

enum class SpeechAnalysisStatus(val storageValue: String) {
    Pending("pending"),
    Running("running"),
    Success("success"),
    Partial("partial"),
    Failed("failed");

    companion object {
        fun fromStorage(value: String): SpeechAnalysisStatus =
            entries.firstOrNull { it.storageValue == value } ?: Failed
    }
}
