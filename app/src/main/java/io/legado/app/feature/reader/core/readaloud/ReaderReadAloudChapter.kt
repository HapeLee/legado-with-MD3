package io.legado.app.feature.reader.core.readaloud

import io.legado.app.constant.AppPattern
import io.legado.app.domain.model.readaloud.CanonicalSpeechParagraph
import io.legado.app.domain.model.readaloud.PronunciationLexicon
import io.legado.app.domain.model.readaloud.ContentSplitPolicies
import io.legado.app.domain.model.readaloud.ContentSplitPolicy
import io.legado.app.domain.model.readaloud.ReadAloudContentSplitter
import io.legado.app.domain.model.readaloud.ReadAloudSplitUnit
import io.legado.app.domain.model.settings.ReadAloudContentSplitMode
import io.legado.app.feature.reader.core.cast.CastMarkers

data class ReaderReadAloudParagraph(
    val text: String,
    val chapterPosition: Int,
    val isParagraphEnd: Boolean,
) {
    val endPosition: Int get() = chapterPosition + text.length
}

data class ReaderReadAloudChapter(
    val chapterIndex: Int,
    val title: String,
    val pageStarts: List<Int>,
    val paragraphs: List<ReaderReadAloudParagraph>,
    val pageParagraphs: List<ReaderReadAloudParagraph>,
    val chapterLength: Int,
    /** 生成 [paragraphs] 所用的划分方式，朗读服务据此保持段落与播放队列同粒度。 */
    val contentSplitMode: ReadAloudContentSplitMode = ReadAloudContentSplitMode.Default,
) {
    val pageCount: Int get() = pageStarts.size

    fun pageStart(index: Int): Int = pageStarts.getOrElse(index) { pageStarts.lastOrNull() ?: 0 }

    fun pageIndexAt(position: Int): Int = pageStarts
        .indexOfLast { it <= position }
        .coerceAtLeast(0)
        .coerceAtMost((pageStarts.size - 1).coerceAtLeast(0))

    /**
     * 朗读单元集合。
     *
     * [splitByPage] 决定用整页切分视图还是段落视图；[policy] 在其上再做一次划分方式覆盖
     * （「按符号」需要重切，整段/整页本身已是目标粒度，重切是恒等操作）。
     */
    fun paragraphs(
        splitByPage: Boolean,
        policy: ContentSplitPolicy? = null,
    ): List<ReaderReadAloudParagraph> {
        val source = if (splitByPage) pageParagraphs else paragraphs
        return if (policy == null) source else policy.applyTo(source)
    }

    /**
     * 朗读单元的**可念**视图：没有可发音字符的段（空行、只剩角色标记、整段纯标点/符号）
     * 不进朗读单元集合。
     *
     * 把它们留在集合里，游标会落在不会出声的段上：高亮停在那儿不动，「上一句/下一句」也会
     * 选中一个念不出东西的单元，而引擎入队时又跳过它，回调下标与游标整条错开
     * （见 [isBlankReadAloudUnit]）。
     * 整章都没有可念单元（空白页、纯符号页、图片页）时退回原始列表：由「读完本章」那一套
     * 收尾，而不是卡在定位不到段落上；这一路的送引擎文本仍由 [readAloudSpeechText] 判空。
     */
    fun readAloudParagraphs(
        splitByPage: Boolean,
        policy: ContentSplitPolicy? = null,
    ): List<ReaderReadAloudParagraph> {
        val source = paragraphs(splitByPage, policy)
        return source.filterNot { it.text.isBlankReadAloudUnit() }.ifEmpty { source }
    }

    /** 定位朗读游标：落在不发声段（无可发音字符）上时交给它后面的第一个可念单元。 */
    fun paragraphIndexAtOrAfter(
        position: Int,
        splitByPage: Boolean,
        policy: ContentSplitPolicy? = null,
    ): Int = readAloudParagraphs(splitByPage, policy).indexOfFirst { it.endPosition >= position }

    fun canonicalSpeechParagraphs(
        splitByPage: Boolean,
        policy: ContentSplitPolicy? = null,
    ): List<CanonicalSpeechParagraph> =
        paragraphs(splitByPage, policy).mapIndexed { index, paragraph ->
            CanonicalSpeechParagraph(
                index,
                paragraph.text.sanitizeForSpeech(),
                paragraph.chapterPosition
            )
        }

    companion object {
        fun create(
            chapterIndex: Int,
            title: String,
            semanticContent: String,
            pageStarts: List<Int>,
            contentSplitMode: ReadAloudContentSplitMode = ReadAloudContentSplitMode.Paragraph,
            contentSplitSymbols: Collection<String> = emptySet(),
        ): ReaderReadAloudChapter {
            val normalizedStarts = pageStarts
                .asSequence()
                .filter { it >= 0 }
                .distinct()
                .sorted()
                .toList()
                .ifEmpty { listOf(0) }
            val policy = ContentSplitPolicies.forMode(contentSplitMode, contentSplitSymbols)
            val units = ReadAloudContentSplitter.splitLines(semanticContent, policy)
            val paragraphs = units.map { it.toParagraph(isParagraphEnd = true) }
            // 页边界用整段单元切分，保证 pageParagraphs 与 paragraphs 粒度一致：
            // 按页朗读时「整页」划分应由调用方另外选择 Page 划分方式。
            val pageParagraphs = paragraphs.flatMap { paragraph ->
                val cuts = normalizedStarts.filter {
                    it > paragraph.chapterPosition && it < paragraph.endPosition
                }
                buildList {
                    var start = paragraph.chapterPosition
                    (cuts + paragraph.endPosition).forEach { end ->
                        if (end > start) {
                            add(
                                ReaderReadAloudParagraph(
                                    text = semanticContent.substring(start, end),
                                    chapterPosition = start,
                                    isParagraphEnd = end == paragraph.endPosition,
                                )
                            )
                        }
                        start = end
                    }
                }
            }
            return ReaderReadAloudChapter(
                chapterIndex = chapterIndex,
                title = title,
                pageStarts = normalizedStarts,
                paragraphs = paragraphs,
                pageParagraphs = pageParagraphs,
                chapterLength = paragraphs.lastOrNull()?.endPosition ?: 0,
                contentSplitMode = contentSplitMode,
            )
        }
    }
}

/**
 * 用 [policy] 重切已有的朗读单元，保留每个单元的绝对位置。
 * 整页单元可能横跨多个原始段落，因此按绝对位置反查所属单元。
 */
internal fun ContentSplitPolicy.applyTo(
    units: List<ReaderReadAloudParagraph>,
): List<ReaderReadAloudParagraph> {
    if (symbols.isEmpty()) return units
    val splitUnits = ReadAloudContentSplitter.splitParagraphs(
        paragraphs = units.map { ReadAloudSplitUnit(it.text, it.chapterPosition) },
        policy = this,
    )
    return splitUnits.map { split ->
        val owner = units.lastOrNull { it.chapterPosition <= split.chapterPosition }
        ReaderReadAloudParagraph(
            text = split.text,
            chapterPosition = split.chapterPosition,
            // 只有切到所属单元末尾才算段末；中间切出的子单元仍属同一段
            isParagraphEnd = owner != null &&
                    split.chapterPosition + split.text.length >= owner.endPosition,
        )
    }
}

private fun ReadAloudSplitUnit.toParagraph(isParagraphEnd: Boolean): ReaderReadAloudParagraph =
    ReaderReadAloudParagraph(
        text = text,
        chapterPosition = chapterPosition,
        isParagraphEnd = isParagraphEnd,
    )

/**
 * 送读文本规范化：**只做等长替换**，一个字符换一个字符。
 *
 * 等长是硬约束：`chapterPosition` 是朗读游标、高亮与角色片段的唯一坐标来源，任何缩短字符串的
 * 处理（去空白、合并标点）都会让高亮跳字、续听错位。所以这里不删字符，只把「会被逐字念出
 * 或不发声」的字符换成空格，把异体字换成正字。
 *
 * 分类依据 `Character.getType`：控制符、格式符（零宽）、私用区、代理项、未分配一律换空格。
 */
private fun String.sanitizeForSpeech(): String {
    if (isEmpty()) return this
    var changed = false
    val builder = StringBuilder(length)
    forEach { character ->
        val replacement = character.sanitizeReplacement()
        if (replacement != character) changed = true
        builder.append(replacement)
    }
    return if (changed) builder.toString() else this
}

private fun Char.sanitizeReplacement(): Char = when {
    // 异体字：读音与正字相同，引擎对异体字的支持不稳定，会读错或逐字念。
    this == '袮' || this == '祢' -> '你'
    // 装饰符、对象替换符、反斜杠（转义残留，云端引擎会念「反斜杠」）。
    this == '꧁' || this == '\uFFFC' || this == '\\' -> ' '
    // 全角空格与制表/换行统一成半角空格，引擎对前者的处理不一致。
    this == '\u3000' || this == '\t' || this == '\n' || this == '\r' -> ' '
    isSilentControl() -> ' '
    else -> this
}

private fun Char.isSilentControl(): Boolean {
    val type = Character.getType(this)
    return type == Character.CONTROL.toInt() ||
            type == Character.FORMAT.toInt() ||
            type == Character.PRIVATE_USE.toInt() ||
            type == Character.SURROGATE.toInt() ||
            type == Character.UNASSIGNED.toInt()
}

/**
 * 朗读单元是否**没有可发音字符**：去掉角色标记后只剩空白、控制符、标点或符号。
 *
 * 两个判据缺一不可：
 * - `isBlank()` 认「只剩角色标记」的段（strip 之后是空串，正则的 `+` 反而匹配不到），
 *   漏掉它会让游标与引擎回调错开；
 * - [AppPattern.notReadAloudRegex] 认 `——`、`……` 这类整段纯符号。它们送进 HTTP/云端
 *   引擎通常只得到 `TTS Generation Failed`：合成失败已改成显式报错并暂停，朗读会停在
 *   省略号上；留在集合里还会让「上一句/下一句」选中一个不会出声的单元。
 *
 * 跨文件依赖：服务侧送引擎前用 [readAloudSpeechText] 判空（见 `HttpReadAloudService.cueSynthesisFor`），
 * 两处必须同一个判据，否则「朗读单元留着、引擎却不发声」会把游标与回调错开。
 * 「①②③」这类序号字符属于数字，不在剔除之列。
 */
fun String.isBlankReadAloudUnit(): Boolean {
    val spoken = CastMarkers.strip(this)
    return spoken.isBlank() || spoken.matches(AppPattern.notReadAloudRegex)
}

/**
 * 送进引擎的文本：整段没有可发音字符时送空（由调用方换成无声占位），其余原样送。
 *
 * 跨文件依赖：调用方是 `HttpReadAloudService`（合成与流式两条循环、预合成）与 `TTSReadAloudService`；
 * 判空口径与本文件的 [isBlankReadAloudUnit] 同源，也就是与朗读单元集合的剔除口径同源。
 *
 * 此处也是纠音表的唯一生效点：把「原词」按用户配置替换成「读法」。替换只发生在这份送读副本上，
 * 朗读单元自身的文本与 `chapterPosition` 游标坐标不动，因此读法可以比原词长。
 *
 * 规范化同样挂在这里：默认设置（多角色关、无正则）下播放队列走的是 `lineParagraphs`，
 * 不经过 `canonicalSpeechParagraphs` 的清洗，整章送读就会把控制符、私用区字符原样交给引擎。
 * [sanitizeForSpeech] 是等长替换，重复调用幂等，挂在闸口上不会破坏坐标。
 */
fun String.readAloudSpeechText(): String =
    if (isBlankReadAloudUnit()) "" else PronunciationLexicon.replace(sanitizeForSpeech())
