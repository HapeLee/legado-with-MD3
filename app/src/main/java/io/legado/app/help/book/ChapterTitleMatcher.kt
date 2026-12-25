package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.StringUtils
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ChapterMatchResult(
    val index: Int,
    val score: Double,
    val matchedByTitle: Boolean,
    val chapterNumber: Int?,
    val matchedTitle: String?,
)

/**
 * 章节标题对齐器。
 *
 * 目标书源目录的章节号可能整体偏移、合并或拆分，所以这里不局限在旧进度前后几章，
 * 而是在整本目录中寻找标题最相近的章节：
 * 1. 去掉「第 N 章 / 第 N 回 / N. / N、」等章节号前缀，拿到真正的标题正文；
 * 2. 正文优先做归一化编辑距离 + 二元组 Dice 相似度模糊匹配；
 * 3. 章节号（阿拉伯数字与中文数字都支持）相同作为强辅助证据；
 * 4. 相似度接近时优先离旧进度更近的章节，避免同名章节乱跳。
 */
object ChapterTitleMatcher {

    private const val ACCEPT_SCORE = 0.62
    private const val SAME_NUMBER_FLOOR = 0.78
    private const val SAME_NUMBER_WITH_BODY_BONUS = 0.55
    private const val SAME_NUMBER_RANK_BONUS = 0.14
    private const val SAME_SPECIAL_NUMBER_RANK_BONUS = 0.10
    private const val PROGRESS_RANK_BONUS = 0.06

    private const val NUM_CHARS =
        "0-9零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟"

    private val chapterPrefixRegex =
        Regex("第\\s*([$NUM_CHARS]+)\\s*[章节篇回集话卷部]")
    private val leadingSeparatorRegex =
        Regex("^\\s*([$NUM_CHARS]+)\\s*[.、,:：\\-]\\s*")
    private val leadingSpaceRegex =
        Regex("^\\s*([$NUM_CHARS]+)\\s+")
    private val bareNumberRegex =
        Regex("^\\s*([$NUM_CHARS]+)\\s*$")
    private val specialPrefixRegex =
        Regex("^\\s*(序章|楔子|引子|序言|前言)\\s*")
    private val bracketContentRegex =
        Regex("[（(【\\[][^）)】\\]]*[）)】\\]]")
    private val nonTextRegex = Regex("[^\\p{L}\\p{N}]")

    /**
     * 解析章节标题中的章节序号，支持阿拉伯数字与中文数字（含大写）。
     * 解析不到时返回 null；解析结果为 0（序章等）也合法。
     */
    fun parseChapterNumber(title: String?): Int? {
        if (title.isNullOrBlank()) return null
        val normalized = StringUtils.fullToHalf(title).trim()
        if (specialPrefixRegex.containsMatchIn(normalized)) return 0
        chapterPrefixRegex.find(normalized)?.groupValues?.getOrNull(1)?.let { raw ->
            return StringUtils.stringToInt(raw).takeIf { it >= 0 }
        }
        listOf(leadingSeparatorRegex, leadingSpaceRegex, bareNumberRegex).forEach { regex ->
            regex.find(normalized)?.groupValues?.getOrNull(1)?.let { raw ->
                return StringUtils.stringToInt(raw).takeIf { it >= 0 }
            }
        }
        return null
    }

    /**
     * 去掉章节号前缀、括号注释与标点后的「正式标题正文」。
     * 例如「正文 第123章：风起云涌（求月票）」→「风起云涌」。
     */
    fun extractTitleBody(title: String?): String = extractTitleBody(title, stripBrackets = true)

    private fun extractTitleBody(title: String?, stripBrackets: Boolean): String {
        if (title.isNullOrBlank()) return ""
        var text = StringUtils.fullToHalf(title).trim()
        if (stripBrackets) {
            text = bracketContentRegex.replace(text, "")
        }
        text = specialPrefixRegex.replaceFirst(text, " ")
        chapterPrefixRegex.find(text)?.let { match ->
            // 丢掉「正文 / VIP」等卷前缀，从章节号之后开始取正式标题。
            text = text.substring(match.range.last + 1)
        }
        text = leadingSeparatorRegex.replaceFirst(text, "")
        text = leadingSpaceRegex.replaceFirst(text, "")
        text = bareNumberRegex.replace(text, "")
        val body = normalizeText(text)
        if (body.isNotEmpty()) return body
        // 标题只有「第 N 章」或只有章节号时，正文为空，交给章节号匹配。
        return ""
    }

    fun normalizeText(text: String?): String {
        if (text.isNullOrBlank()) return ""
        return nonTextRegex.replace(StringUtils.fullToHalf(text).lowercase(), "")
    }

    /**
     * 按标题对齐；没有足够可信的匹配时返回 null，由调用方回退到目录进度规则。
     *
     * 标题相似度只负责「候选准入」（[ACCEPT_SCORE]）。出现重名章节时，再综合：
     * - 章节号一致：强辅助证据；
     * - 目录进度：按 [oldChapterListSize] 与新旧目录章节数计算期望位置，
     *   越靠近期望位置排名越高；
     * - 原始标题相似度与位置距离做最终平手判定。
     *
     * 返回值里的 [ChapterMatchResult.score] 仍是纯标题相似度，便于沿用既有门槛与测试口径。
     */
    fun matchByTitle(
        oldChapterIndex: Int,
        oldChapterTitle: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0,
    ): ChapterMatchResult? {
        val oldTitle = oldChapterTitle?.trim().orEmpty()
        if (oldTitle.isEmpty() || newChapterList.isEmpty()) return null

        val oldNumber = parseChapterNumber(oldTitle)
        val oldBody = extractTitleBody(oldTitle)
        val oldRawBody = extractTitleBody(oldTitle, stripBrackets = false)
        val oldFull = normalizeText(oldTitle)
        if (oldBody.isEmpty() && oldNumber == null) return null

        val newSize = newChapterList.size
        val safeOldIndex = oldChapterIndex.coerceAtLeast(0)
        val expectedIndex = if (oldChapterListSize > 0) {
            safeOldIndex.toDouble() * newSize / oldChapterListSize
        } else {
            safeOldIndex.toDouble()
        }
        val maxProgressDistance = max(1.0, newSize.toDouble())

        var bestIndex = -1
        var bestScore = 0.0
        var bestRankScore = Double.NEGATIVE_INFINITY
        var bestRawScore = 0.0
        var bestNumber: Int? = null
        var bestDistance = Int.MAX_VALUE

        newChapterList.forEachIndexed { index, chapter ->
            val title = chapter.title
            val candidateNumber = parseChapterNumber(title)
            val candidateBody = extractTitleBody(title)
            val candidateFull = normalizeText(title)

            val score = if (oldFull.isNotEmpty() && oldFull == candidateFull) {
                1.0
            } else {
                val bodySimilarity =
                    if (oldBody.isNotEmpty() && candidateBody.isNotEmpty()) {
                        similarity(oldBody, candidateBody)
                    } else {
                        0.0
                    }
                var value = bodySimilarity
                if (oldNumber != null && oldNumber > 0 && candidateNumber == oldNumber) {
                    value = max(
                        value,
                        if (bodySimilarity >= 0.25) {
                            bodySimilarity + (1.0 - bodySimilarity) * SAME_NUMBER_WITH_BODY_BONUS
                        } else {
                            SAME_NUMBER_FLOOR
                        },
                    )
                }
                value
            }

            if (score < ACCEPT_SCORE) return@forEachIndexed

            val sameNumberBonus = when {
                oldNumber != null && oldNumber > 0 && candidateNumber == oldNumber ->
                    SAME_NUMBER_RANK_BONUS
                oldNumber == 0 && candidateNumber == 0 -> SAME_SPECIAL_NUMBER_RANK_BONUS
                else -> 0.0
            }
            val progressDistance = abs(index - expectedIndex)
            val progressBonus = PROGRESS_RANK_BONUS * (1.0 - (progressDistance / maxProgressDistance).coerceIn(0.0, 1.0))
            val rankScore = score + sameNumberBonus + progressBonus
            // 原始标题只参与平手判定，不为已淘汰的目录项重复归一化和计算编辑距离。
            if (rankScore < bestRankScore - 1e-6) return@forEachIndexed
            val rawScore = if (oldRawBody.isNotEmpty()) {
                similarity(oldRawBody, extractTitleBody(title, stripBrackets = false))
            } else {
                0.0
            }
            val distance = abs(index - safeOldIndex)

            val better = rankScore > bestRankScore + 1e-6 ||
                (abs(rankScore - bestRankScore) <= 1e-6 && rawScore > bestRawScore + 1e-6) ||
                (abs(rankScore - bestRankScore) <= 1e-6 &&
                    abs(rawScore - bestRawScore) <= 1e-6 &&
                    distance < bestDistance)
            if (better) {
                bestIndex = index
                bestScore = score
                bestRankScore = rankScore
                bestRawScore = rawScore
                bestNumber = candidateNumber
                bestDistance = distance
            }
        }

        if (bestIndex < 0) return null
        return ChapterMatchResult(
            index = bestIndex,
            score = bestScore,
            matchedByTitle = true,
            chapterNumber = bestNumber ?: oldNumber,
            matchedTitle = newChapterList[bestIndex].title,
        )
    }

    fun similarity(left: String, right: String): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        if (left == right) return 1.0
        val shorter = if (left.length <= right.length) left else right
        val longer = if (left.length <= right.length) right else left
        if (shorter.length >= 2 && longer.indexOf(shorter) >= 0) {
            return 0.8 + 0.2 * shorter.length.toDouble() / longer.length
        }
        val editSimilarity = 1.0 - levenshtein(left, right).toDouble() / longer.length
        val dice = bigramDice(left, right)
        return max(editSimilarity, dice)
    }

    private fun bigramDice(left: String, right: String): Double {
        if (left.length < 2 || right.length < 2) return 0.0
        val leftBigrams = HashMap<String, Int>()
        for (i in 0 until left.length - 1) {
            val gram = left.substring(i, i + 2)
            leftBigrams[gram] = (leftBigrams[gram] ?: 0) + 1
        }
        var overlap = 0
        for (i in 0 until right.length - 1) {
            val gram = right.substring(i, i + 2)
            val count = leftBigrams[gram] ?: 0
            if (count > 0) {
                overlap++
                if (count == 1) leftBigrams.remove(gram) else leftBigrams[gram] = count - 1
            }
        }
        return 2.0 * overlap / ((left.length - 1) + (right.length - 1))
    }

    private fun levenshtein(left: String, right: String): Int {
        if (left == right) return 0
        if (left.isEmpty()) return right.length
        if (right.isEmpty()) return left.length
        var previous = IntArray(right.length + 1) { it }
        var current = IntArray(right.length + 1)
        for (i in 1..left.length) {
            current[0] = i
            for (j in 1..right.length) {
                val cost = if (left[i - 1] == right[j - 1]) 0 else 1
                current[j] = minOf(
                    current[j - 1] + 1,
                    previous[j] + 1,
                    previous[j - 1] + cost,
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[right.length]
    }
}
