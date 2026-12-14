package io.legado.app.domain.model.readaloud

import io.legado.app.domain.model.readaloud.ContentSplitPolicies.resolve
import io.legado.app.domain.model.settings.ReadAloudContentSplitMode

/**
 * 一个朗读划分单元：在章节语义文本中的绝对位置 + 该位置的原始文本。
 *
 * [chapterPosition] 是模型侧唯一的坐标来源，调用方不得用累加偏移推算，
 * 因为按页切分不引入换行符，累加会漂移。
 */
data class ReadAloudSplitUnit(
    val text: String,
    val chapterPosition: Int,
)

/**
 * 内容划分策略：把使用者选择的划分方式固化成切分所需的最小输入。
 *
 * [allowRoleSplits] 为 false 时表示「一个划分单元内不再按引号/冒号拆成多个片段」，
 * 即整段/整页模式下段落本身就是一个播放单元，多角色朗读也不会在段内产生停顿。
 */
data class ContentSplitPolicy(
    val mode: ReadAloudContentSplitMode,
    val symbols: Set<Char>,
    val allowRoleSplits: Boolean,
) {
    /** 设置或缓存失效用的稳定标识，不参与切分计算。 */
    val identifier: String = buildString {
        append(mode.storageValue)
        append(':')
        append(if (allowRoleSplits) '1' else '0')
        append(':')
        append(symbols.sorted().joinToString(""))
    }

    companion object {
        /**
         * 不指定划分方式时的默认策略：按句末标点划分并允许段内角色切分。
         *
         * 这是「默认」划分方式的原语义，供不经过设置读取的调用方（单测、脚本）沿用；
         * 整段/整页划分必须由调用方显式传入对应策略，否则会退化成句级切分。
         */
        val SentenceLevel = ContentSplitPolicy(
            mode = ReadAloudContentSplitMode.Default,
            symbols = ReadAloudSplitSymbol.sentenceEnds,
            allowRoleSplits = true,
        )
    }
}

/**
 * 把使用者选择的划分方式与标点集合解析成实际切分策略。
 *
 * [ReadAloudContentSplitMode.Default] 就是「整段」：划分方式与多角色朗读是两个独立设置，
 * 开了多角色不该偷偷把句子切碎（用户口径：默认就是整段）。段内的台词边界由
 * `CastSpeechOverlay` 在整段之上切开，音色照样逐句换，但不制造句末停顿。
 */
object ContentSplitPolicies {

    /** 整段划分：段落即单元，段内不再切分。 */
    val Paragraph = forMode(ReadAloudContentSplitMode.Paragraph)

    /**
     * 把「默认」定成具体划分方式。
     *
     * 建章节（`ReaderReadAloudChapter.create`）与取播放单元（`paragraphs(policy)`）必须用
     * 同一个结果：只在一侧解析会让章节切分与播放单元粒度不一致。
     */
    fun resolve(
        mode: ReadAloudContentSplitMode,
        useMultiSpeaker: Boolean,
    ): ReadAloudContentSplitMode =
        if (mode == ReadAloudContentSplitMode.Default) {
            ReadAloudContentSplitMode.Paragraph
        } else {
            mode
        }

    fun forMode(
        mode: ReadAloudContentSplitMode,
        storedSymbols: Collection<String> = emptySet(),
    ): ContentSplitPolicy = when (mode) {
        ReadAloudContentSplitMode.Default -> ContentSplitPolicy(
            mode = ReadAloudContentSplitMode.Paragraph,
            symbols = emptySet(),
            allowRoleSplits = false,
        )

        ReadAloudContentSplitMode.Symbols -> ContentSplitPolicy(
            mode = mode,
            symbols = ReadAloudSplitSymbol.resolveSymbols(storedSymbols),
            allowRoleSplits = true,
        )

        ReadAloudContentSplitMode.Paragraph,
        ReadAloudContentSplitMode.Page,
            -> ContentSplitPolicy(mode = mode, symbols = emptySet(), allowRoleSplits = false)
    }
}

/**
 * 「内容划分方式」设置值与其配套标点集合的编解码。
 *
 * 两者同属一个设置项：划分方式决定是否展示标点多选，标点集合只对「按符号」有意义。
 * 由于 UI 只经单一意图通道回传，这里用 `方式|标点` 的紧凑编码把两者一起带上，
 * 避免为一个下拉框再增加一套意图。
 */
object ReadAloudContentSplitSetting {

    private const val SEPARATOR = '|'

    fun encode(mode: ReadAloudContentSplitMode, symbols: Collection<Char>): String =
        mode.storageValue +
                SEPARATOR +
                symbols.sorted().joinToString("")

    fun decode(value: String): Pair<ReadAloudContentSplitMode, Set<Char>> {
        val modePart = value.substringBefore(SEPARATOR)
        val symbolPart = value.substringAfter(SEPARATOR, "")
        return ReadAloudContentSplitMode.fromStorage(modePart) to
                symbolPart.toCharArray().toSet()
    }
}

/**
 * 「按符号」划分方式可选的标点。展示顺序与设置页顺序一致。
 */
enum class ReadAloudSplitSymbol(val symbol: Char, val labelKey: String) {
    FullStop('。', "symbol_period"),
    Exclamation('！', "symbol_exclamation"),
    Question('？', "symbol_question"),
    Ellipsis('…', "symbol_ellipsis"),
    Semicolon('；', "symbol_semicolon"),
    Comma('，', "symbol_comma"),
    EnumerationComma('、', "symbol_enumeration_comma"),
    Colon('：', "symbol_colon"),
    Dot('.', "symbol_halfwidth_period"),
    Bang('!', "symbol_halfwidth_exclamation"),
    QuestionMark('?', "symbol_halfwidth_question"),
    HalfSemicolon(';', "symbol_halfwidth_semicolon"),
    HalfComma(',', "symbol_halfwidth_comma"),
    HalfColon(':', "symbol_halfwidth_colon"),
    ;

    companion object {
        /** 「默认」与「按符号」在未另行选择时的句末标点集合。 */
        val sentenceEnds: Set<Char> = setOf('。', '！', '？', '…')

        private val bySymbol: Map<Char, ReadAloudSplitSymbol> = entries.associateBy { it.symbol }

        fun fromSymbol(symbol: Char): ReadAloudSplitSymbol? = bySymbol[symbol]

        /** 把存储值过滤成合法标点集合；空集合回退到句末标点，避免「按符号」退化成整段。 */
        fun resolveSymbols(stored: Collection<String>): Set<Char> {
            val resolved = stored
                .mapNotNull { it.toCharArray().firstOrNull() }
                .filter { it in bySymbol }
                .toSet()
            return resolved.ifEmpty { sentenceEnds }
        }

        fun storageValues(symbols: Collection<Char>): Set<String> =
            symbols.map { it.toString() }.toSet()
    }
}

/**
 * 按 [policy] 把章节语义文本切成朗读划分单元。
 *
 * 「按符号」与「默认」把选中的标点切在单元末尾（标点本身保留在单元里，不丢字）；
 * 「整段/整页」由调用方提供已经切好的行段落，这里只负责透明返回。
 */
object ReadAloudContentSplitter {

    /**
     * 单个朗读单元的字符上限。
     *
     * 现有引擎单请求上限最低的一档在 300–500 字符区间，取 320 留出标点余量，又不至于把
     * 正常长句切碎。超过上限的单元会被二次切分（次级标点优先，最后才硬切）。
     */
    const val MAX_UNIT_CHARS = 320

    /** 二次切分用的次级标点：句内停顿，切在这里比硬切自然。 */
    private val secondarySymbols: Set<Char> = setOf('，', '、', '；', '：', ',', ';', ':')

    /** 引号配对表：开引号到闭引号。同一张表也用于「收尾引号归前一个单元」。 */
    private val quotePairs: Map<Char, Char> = mapOf(
        '“' to '”',
        '‘' to '’',
        '「' to '」',
        '『' to '』',
        '（' to '）',
    )

    private val closingQuotes: Set<Char> =
        (quotePairs.values + setOf('"', '\'')).toSet()

    fun splitLines(
        semanticContent: String,
        policy: ContentSplitPolicy,
    ): List<ReadAloudSplitUnit> = splitParagraphs(lineParagraphs(semanticContent), policy)

    private fun ContentSplitPolicy.splitsAtSymbols(): Boolean =
        this.symbols.isNotEmpty() &&
                (mode == ReadAloudContentSplitMode.Symbols || mode == ReadAloudContentSplitMode.Default)

    fun splitParagraphs(
        paragraphs: List<ReadAloudSplitUnit>,
        policy: ContentSplitPolicy,
    ): List<ReadAloudSplitUnit> {
        // 上限对两个出口都生效：不加符号（整段/无标点集）时同样要切长段，
        // 否则「一个没有句末标点的整章」会整段送进引擎，正是切片 14 要修的原始 bug
        val units = if (!policy.splitsAtSymbols()) {
            paragraphs
        } else {
            paragraphs.flatMap { paragraph -> splitAtSymbols(paragraph, policy.symbols) }
        }
        return units.flatMap { splitTooLong(it) }
    }

    /** 章节语义文本按换行切段，不引入额外字符位置。 */
    fun lineParagraphs(semanticContent: String): List<ReadAloudSplitUnit> = buildList {
        var start = 0
        semanticContent.forEachIndexed { index, character ->
            if (character == '\n') {
                if (index > start) add(
                    ReadAloudSplitUnit(
                        semanticContent.substring(start, index),
                        start
                    )
                )
                start = index + 1
            }
        }
        if (start < semanticContent.length) {
            add(ReadAloudSplitUnit(semanticContent.substring(start), start))
        }
    }

    private fun splitAtSymbols(
        paragraph: ReadAloudSplitUnit,
        symbols: Set<Char>,
    ): List<ReadAloudSplitUnit> {
        val text = paragraph.text
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<ReadAloudSplitUnit>()
        var start = 0
        var index = 0
        // 引号深度：>0 表示当前在引号内，句末标点属于台词内部停顿，不能切。
        var depth = 0
        while (index < text.length) {
            val character = text[index]
            if (quotePairs.containsKey(character)) {
                depth++
                index++
                continue
            }
            if (quotePairs.containsValue(character)) {
                if (depth > 0) depth--
                index++
                continue
            }
            if (character !in symbols || depth > 0) {
                index++
                continue
            }
            // 连续标点视为一个整体，切在同一单元末尾
            var end = index + 1
            while (end < text.length && text[end] in symbols) end++
            // 收尾引号与随后的空白一并归前，避免把 」 甩到下一个单元开头
            while (end < text.length && text[end] in closingQuotes) end++
            while (end < text.length && text[end].isWhitespace()) end++
            result += ReadAloudSplitUnit(
                text = text.substring(start, end),
                chapterPosition = paragraph.chapterPosition + start,
            )
            start = end
            index = end
        }
        if (start < text.length) {
            result += ReadAloudSplitUnit(
                text = text.substring(start),
                chapterPosition = paragraph.chapterPosition + start,
            )
        }
        return result
    }

    /**
     * 超过 [MAX_UNIT_CHARS] 的单元二次切分。
     *
     * 先在窗口内最后一个次级标点处切（切点落在停顿上，听感自然），窗口内没有次级标点才硬切。
     * 硬切不切断代理对，否则会切出半个 emoji 让引擎报错。
     *
     * internal 是为了让「按符号」「整段」之外的两条独立切分路径
     * （`CastSpeechOverlay.piecesOf`、`RegexCastSplitter.split`）也能复用同一把上限。
     */
    internal fun splitTooLong(unit: ReadAloudSplitUnit): List<ReadAloudSplitUnit> {
        val text = unit.text
        if (text.length <= MAX_UNIT_CHARS) return listOf(unit)
        val result = mutableListOf<ReadAloudSplitUnit>()
        var start = 0
        while (start < text.length) {
            val end = if (text.length - start <= MAX_UNIT_CHARS) {
                text.length
            } else {
                val limit = start + MAX_UNIT_CHARS
                lastSecondaryCut(text, start, limit) ?: safeHardCut(text, start, limit)
            }
            result += ReadAloudSplitUnit(
                text = text.substring(start, end),
                chapterPosition = unit.chapterPosition + start,
            )
            start = end
        }
        return result
    }

    /** 窗口内最后一个次级标点之后的位置；没有则 null。 */
    private fun lastSecondaryCut(text: String, start: Int, limit: Int): Int? {
        for (index in limit - 1 downTo start) {
            if (text[index] in secondarySymbols) return index + 1
        }
        return null
    }

    private fun safeHardCut(text: String, start: Int, limit: Int): Int {
        var cut = limit
        if (cut < text.length && cut - 1 > start && Character.isLowSurrogate(text[cut])) {
            cut -= 1
        }
        return cut
    }
}
