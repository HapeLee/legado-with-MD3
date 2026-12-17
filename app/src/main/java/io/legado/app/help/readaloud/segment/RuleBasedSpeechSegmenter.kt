package io.legado.app.help.readaloud.segment

import io.legado.app.constant.AppLog
import io.legado.app.domain.model.readaloud.CanonicalSpeechParagraph
import io.legado.app.domain.model.readaloud.ContentSplitPolicy
import io.legado.app.domain.model.readaloud.SpeechEmotion
import io.legado.app.domain.model.readaloud.SpeechRoleType
import io.legado.app.domain.model.readaloud.SpeechRuleReason
import io.legado.app.domain.model.readaloud.SpeechSegmentDraft

/**
 * Performs deterministic, pagination-independent speech segmentation.
 *
 * Every non-empty input paragraph is fully covered by ordered, non-overlapping output ranges.
 * Character identity resolution is intentionally left to a later stage.
 *
 * 输入段落已经是「内容划分方式」切好的朗读单元；[ContentSplitPolicy.allowRoleSplits] 为 false 时
 * （整段/整页划分）不再在单元内按引号与冒号拆出角色片段，保证一个单元就是一个播放片段。
 */
object RuleBasedSpeechSegmenter {

    const val VERSION = "rule-segmenter-v4-window-emotion"

    /**
     * 判定依据的汇总出口，默认写 [AppLog]。
     *
     * 分段逻辑本身不碰 Android 组件：纯 JVM 单测里 `android.util.Log` 未实现，
     * 写日志会直接抛，所以测试把这里置 null（见 `RuleBasedSpeechSegmenterTest`）。
     */
    internal var reasonSink: ((String) -> Unit)? = { AppLog.put(it) }

    /**
     * 归属判据的上下文窗口。
     *
     * 中文小说的「xxx深吸一口气，缓缓说道：」经常落在 24 字符以外，窗口过窄会把台词判成旁白；
     * 取 40 是「一句话内」的量级，再长会把上一段的动作描写算进来。
     */
    private const val ATTRIBUTION_WINDOW = 40

    private val quotePairs = mapOf(
        '“' to '”',
        '‘' to '’',
        '「' to '」',
        '『' to '』',
        '"' to '"',
        '\'' to '\'',
    )
    private val sentencePunctuation = setOf('。', '！', '？', '…', '!', '?')
    private val thoughtCueRegex = Regex("(?:心想|心道|暗道|想道)[，,：:\\s]*$")
    private val speechCueRegex = Regex(
        "(?:说|说道|问|问道|答|答道|喊|喊道|叫|叫道|喝道|笑道|低声道|沉声道|怒道|开口道)$"
    )

    fun segment(paragraphs: List<CanonicalSpeechParagraph>): List<SpeechSegmentDraft> =
        segment(paragraphs, ContentSplitPolicy.SentenceLevel)

    fun segment(
        paragraphs: List<CanonicalSpeechParagraph>,
        policy: ContentSplitPolicy?,
    ): List<SpeechSegmentDraft> {
        if (paragraphs.isEmpty()) return emptyList()
        if (policy != null && !policy.allowRoleSplits) {
            return paragraphs.mapNotNull { paragraph ->
                if (paragraph.text.isEmpty()) null
                else paragraph.segment(
                    0,
                    paragraph.text.length,
                    SpeechRoleType.Narrator,
                    0.95f,
                )
            }
        }
        val result = mutableListOf<SpeechSegmentDraft>()
        var openQuote: OpenQuote? = null

        paragraphs.forEach { paragraph ->
            val text = paragraph.text
            if (text.isEmpty()) return@forEach
            var cursor = 0

            openQuote?.let { quote ->
                val close = text.indexOf(quote.close)
                if (close < 0) {
                    result += paragraph.segment(
                        0,
                        text.length,
                        quote.roleType,
                        0.68f,
                        quote.emotion,
                    )
                    return@forEach
                }
                result += paragraph.segment(0, close + 1, quote.roleType, 0.68f, quote.emotion)
                cursor = close + 1
                openQuote = null
            }

            while (cursor < text.length) {
                val openIndex = text.indexOfNextQuote(cursor)
                if (openIndex < 0) {
                    addPlainSegments(result, paragraph, cursor, text.length)
                    break
                }
                addPlainSegments(result, paragraph, cursor, openIndex)
                val open = text[openIndex]
                val closeChar = quotePairs.getValue(open)
                val closeIndex = text.indexOf(closeChar, openIndex + 1)
                val (roleType, roleReason) = quoteRole(text, openIndex, closeIndex)
                val context = text.substring((openIndex - ATTRIBUTION_WINDOW).coerceAtLeast(0), openIndex)
                val spokenText = text.substring(
                    openIndex + 1,
                    if (closeIndex < 0) text.length else closeIndex,
                )
                val emotion = if (roleType == SpeechRoleType.Narrator) {
                    ""
                } else {
                    SpeechEmotionDetector.detect(spokenText, context).storageValue
                }
                if (closeIndex < 0) {
                    result += paragraph.segment(
                        openIndex,
                        text.length,
                        roleType,
                        0.68f,
                        emotion,
                        roleReason,
                    )
                    openQuote = OpenQuote(closeChar, roleType, emotion)
                    break
                }
                result += paragraph.segment(
                    openIndex,
                    closeIndex + 1,
                    roleType,
                    0.72f,
                    emotion,
                    roleReason,
                )
                cursor = closeIndex + 1
            }
        }

        return mergeAdjacent(carryCharacterEmotion(result)).also(::logRuleReasons)
    }

    /**
     * 把本章的判定依据汇总成一条日志（文本-4 的「判据可查」）。
     *
     * 每章一条、按依据聚合，不逐句写：逐句会在朗读界面刷屏，而聚合后足以回答
     * 「这章的角色/情绪是靠什么判出来的、有没有大面积落兜底」。
     */
    private fun logRuleReasons(segments: List<SpeechSegmentDraft>) {
        if (segments.isEmpty()) return
        val sink = reasonSink ?: return
        val counts = segments.groupingBy { it.ruleReason.ifBlank { SpeechRuleReason.FALLBACK } }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .joinToString("，") { "${it.key}×${it.value}" }
        sink("朗读角色判定依据（共 ${segments.size} 段）：$counts")
    }

    private fun addPlainSegments(
        output: MutableList<SpeechSegmentDraft>,
        paragraph: CanonicalSpeechParagraph,
        start: Int,
        end: Int,
    ) {
        if (start >= end) return
        val text = paragraph.text
        val colon = (start until end).firstOrNull { text[it] == '：' || text[it] == ':' }
        if (colon != null) {
            val cue = text.substring((colon - ATTRIBUTION_WINDOW).coerceAtLeast(start), colon).trimEnd()
            if (cue.length in 1..ATTRIBUTION_WINDOW && speechCueRegex.containsMatchIn(cue)) {
                output += paragraph.segment(
                    start, colon + 1, SpeechRoleType.Narrator, 0.9f,
                    ruleReason = SpeechRuleReason.COLON_CUE,
                )
                if (colon + 1 < end) {
                    val emotion = SpeechEmotionDetector.detect(
                        text.substring(colon + 1, end),
                        cue,
                    ).storageValue
                    output += paragraph.segment(
                        colon + 1,
                        end,
                        SpeechRoleType.Character,
                        0.58f,
                        emotion,
                        SpeechRuleReason.COLON_CUE,
                    )
                }
                return
            }
        }
        output += paragraph.segment(start, end, SpeechRoleType.Narrator, 0.95f)
    }

    /** 引号段的角色判定，同时给出依据（文本-4 的「判据可查」）。 */
    private fun quoteRole(
        text: String,
        openIndex: Int,
        closeIndex: Int,
    ): Pair<SpeechRoleType, String> {
        val contextBefore = text.substring((openIndex - ATTRIBUTION_WINDOW).coerceAtLeast(0), openIndex)
        if (thoughtCueRegex.containsMatchIn(contextBefore)) {
            return SpeechRoleType.Thought to SpeechRuleReason.QUOTE_THOUGHT_CUE
        }
        if (closeIndex < 0) {
            return SpeechRoleType.Character to SpeechRuleReason.QUOTE_UNCLOSED
        }
        val inner = text.substring(openIndex + 1, closeIndex).trim()
        return if (inner.length >= 6 || inner.any(sentencePunctuation::contains)) {
            SpeechRoleType.Character to SpeechRuleReason.QUOTE_LONG
        } else {
            SpeechRoleType.Narrator to SpeechRuleReason.QUOTE_SHORT
        }
    }

    private fun String.indexOfNextQuote(start: Int): Int {
        var index = start
        while (index < length) {
            val value = this[index]
            if (value in quotePairs && !isWordApostrophe(index)) return index
            index++
        }
        return -1
    }

    private fun String.isWordApostrophe(index: Int): Boolean {
        if (this[index] != '\'') return false
        return getOrNull(index - 1)?.isLetterOrDigit() == true &&
            getOrNull(index + 1)?.isLetterOrDigit() == true
    }

    private fun CanonicalSpeechParagraph.segment(
        start: Int,
        end: Int,
        roleType: SpeechRoleType,
        confidence: Float,
        emotion: String = "",
        ruleReason: String = SpeechRuleReason.FALLBACK,
    ) = SpeechSegmentDraft(
        paragraphIndex = index,
        start = start,
        end = end,
        chapterPosition = chapterPosition + start,
        text = text.substring(start, end),
        roleType = roleType,
        confidence = confidence,
        emotion = emotion,
        ruleReason = ruleReason,
    )

    /**
     * 同段内的角色情绪延续。
     *
     * 朗读的听觉连续性是按「谁在说」组织的：同一段里前一句判成「愤怒」，紧接着一句没命中任何
     * 情绪线索就掉回中性，听感上像换了个人。所以未命中的角色片段沿用本段最近一个已识别的角色
     * 情绪；段落边界清空，情绪不跨段传染。
     */
    private fun carryCharacterEmotion(
        segments: List<SpeechSegmentDraft>,
    ): List<SpeechSegmentDraft> {
        var currentParagraph = Int.MIN_VALUE
        var carried = ""
        return segments.map { segment ->
            if (segment.paragraphIndex != currentParagraph) {
                currentParagraph = segment.paragraphIndex
                carried = ""
            }
            if (segment.roleType == SpeechRoleType.Narrator) return@map segment
            val emotion = segment.emotion
            if (emotion.isNotBlank() && emotion != SpeechEmotion.Neutral.storageValue) {
                carried = emotion
                segment
            } else if (carried.isEmpty()) {
                segment
            } else {
                segment.copy(emotion = carried, ruleReason = SpeechRuleReason.EMOTION_CARRY)
            }
        }
    }

    private fun mergeAdjacent(segments: List<SpeechSegmentDraft>): List<SpeechSegmentDraft> {
        if (segments.size < 2) return segments
        val result = mutableListOf<SpeechSegmentDraft>()
        segments.forEach { segment ->
            val previous = result.lastOrNull()
            if (
                previous != null &&
                previous.paragraphIndex == segment.paragraphIndex &&
                previous.end == segment.start &&
                previous.roleType == segment.roleType &&
                previous.source == segment.source &&
                previous.emotion == segment.emotion
            ) {
                result[result.lastIndex] = previous.copy(
                    end = segment.end,
                    text = previous.text + segment.text,
                    confidence = minOf(previous.confidence, segment.confidence),
                    // 合并后留「有信息的那一条」：两句都兜底才记兜底，否则说明其中一句判过。
                    ruleReason = pickReason(previous.ruleReason, segment.ruleReason),
                )
            } else {
                result += segment
            }
        }
        return result
    }

    /**
     * 合并相邻同角色段时挑依据：兜底最没信息量，优先留真正触发判定的那条。
     *
     * 短引号「王」字被判成旁白后会和前后旁白连成一段，这里若留兜底，
     * 事后就看不出这句其实是被引号规则否掉的。
     */
    private fun pickReason(left: String, right: String): String {
        val l = left.ifBlank { SpeechRuleReason.FALLBACK }
        val r = right.ifBlank { SpeechRuleReason.FALLBACK }
        return when {
            l == SpeechRuleReason.FALLBACK -> r
            r == SpeechRuleReason.FALLBACK -> l
            else -> l
        }
    }

    private data class OpenQuote(
        val close: Char,
        val roleType: SpeechRoleType,
        val emotion: String,
    )
}
