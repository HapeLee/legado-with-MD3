package io.legado.app.domain.usecase

import io.legado.app.domain.model.TextProcessAnchor
import kotlin.math.abs

/** Resolves a marking against content from the currently selected source. */
class RelocateMarkingTargetUseCase {

    data class Candidate(val chapterIndex: Int, val content: String)
    data class Target(val chapterIndex: Int, val chapterPosition: Int)

    /** Returns only a unique best match, leaving ambiguous targets for user confirmation. */
    fun locate(anchor: TextProcessAnchor, candidates: List<Candidate>): Target? {
        val matches = candidates.flatMap { candidate ->
            occurrences(candidate.content, anchor.selectedText).map { position ->
                Match(Target(candidate.chapterIndex, position), score(candidate, position, anchor))
            }
        }
        val best = matches.maxByOrNull { it.score } ?: return null
        return best.target.takeIf { target -> matches.count { it.score == best.score } == 1 }
    }

    /**
     * 书签定位（F17）：用书签原文在候选正文里找落点。
     *
     * 书签只有选中原文、没有上下文，[locate] 的上下文打分用不上——多处出现时分数全等、
     * 被「唯一最佳」规则判为歧义而放弃。书签语义不同：拿**距原位置最近**的命中消歧，
     * 原章内的命中优先于跨章命中。找不到返回 null（调用方回退到「仍跳转」确认框）。
     */
    fun locateBookmark(
        selectedText: String,
        preferredChapterIndex: Int,
        preferredPosition: Int,
        candidates: List<Candidate>,
    ): Target? {
        if (selectedText.isBlank()) return null
        val hits = candidates.flatMap { candidate ->
            occurrences(candidate.content, selectedText).map { position ->
                Target(candidate.chapterIndex, position)
            }
        }
        return hits.minWithOrNull(
            compareBy(
                { if (it.chapterIndex == preferredChapterIndex) 0 else 1 },
                { abs(it.chapterPosition - preferredPosition) },
            )
        )
    }

    private fun occurrences(content: String, text: String): List<Int> {
        if (text.isBlank()) return emptyList()
        val result = mutableListOf<Int>()
        var position = content.indexOf(text)
        while (position >= 0) {
            result += position
            position = content.indexOf(text, position + text.length)
        }
        return result
    }

    private fun score(candidate: Candidate, position: Int, anchor: TextProcessAnchor): Int {
        val end = position + anchor.selectedText.length
        var score = 0
        if (anchor.contextBefore.isNotBlank() &&
            candidate.content.substring(0, position).endsWith(anchor.contextBefore)
        ) score += 4
        if (anchor.contextAfter.isNotBlank() &&
            candidate.content.substring(end).startsWith(anchor.contextAfter)
        ) score += 4
        return score
    }

    private data class Match(val target: Target, val score: Int)
}
