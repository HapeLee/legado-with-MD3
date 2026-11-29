package io.legado.app.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * F17 书签「尝试定位」：书签原文在候选正文里找落点。
 *
 * 与 [RelocateMarkingTargetUseCase.locate] 的差异：书签没有上下文，多处出现时
 * 用「距原位置最近」消歧（marking 侧是上下文打分 + 唯一最佳）。
 */
class RelocateBookmarkTargetTest {

    private val useCase = RelocateMarkingTargetUseCase()

    @Test
    fun `single hit jumps to the match`() {
        val candidates = listOf(
            RelocateMarkingTargetUseCase.Candidate(
                chapterIndex = 5,
                content = "前面一段。她轻声说：今晚就出发。后面一段。",
            ),
        )
        val content = "前面一段。她轻声说：今晚就出发。后面一段。"
        val target = useCase.locateBookmark(
            selectedText = "她轻声说：今晚就出发。",
            preferredChapterIndex = 5,
            preferredPosition = 0,
            candidates = candidates,
        )
        assertEquals(RelocateMarkingTargetUseCase.Target(5, content.indexOf("她轻声说")), target)
    }

    @Test
    fun `multiple hits prefer the one closest to the stored position`() {
        val content = "她轻声说：今晚就出发。中间隔了很多字。她轻声说：今晚就出发。"
        val candidates = listOf(
            RelocateMarkingTargetUseCase.Candidate(chapterIndex = 5, content = content),
        )
        // 原位置贴近第二处命中
        val target = useCase.locateBookmark(
            selectedText = "她轻声说：今晚就出发。",
            preferredChapterIndex = 5,
            preferredPosition = content.indexOf("她轻声说", 1),
            candidates = candidates,
        )
        assertEquals(
            RelocateMarkingTargetUseCase.Target(5, content.indexOf("她轻声说", 1)),
            target,
        )
    }

    @Test
    fun `hits in the original chapter win over other chapters`() {
        val candidates = listOf(
            RelocateMarkingTargetUseCase.Candidate(
                chapterIndex = 6,
                content = "她轻声说：今晚就出发。",
            ),
            RelocateMarkingTargetUseCase.Candidate(
                chapterIndex = 5,
                content = "她轻声说：今晚就出发。",
            ),
        )
        val target = useCase.locateBookmark(
            selectedText = "她轻声说：今晚就出发。",
            preferredChapterIndex = 5,
            preferredPosition = 0,
            candidates = candidates,
        )
        assertEquals(RelocateMarkingTargetUseCase.Target(5, 0), target)
    }

    @Test
    fun `no hit returns null so the caller falls back to the confirm dialog`() {
        val candidates = listOf(
            RelocateMarkingTargetUseCase.Candidate(chapterIndex = 5, content = "完全无关的内容。"),
        )
        assertNull(
            useCase.locateBookmark(
                selectedText = "她轻声说：今晚就出发。",
                preferredChapterIndex = 5,
                preferredPosition = 0,
                candidates = candidates,
            )
        )
    }

    @Test
    fun `blank selected text returns null`() {
        assertNull(
            useCase.locateBookmark(
                selectedText = "  ",
                preferredChapterIndex = 5,
                preferredPosition = 0,
                candidates = listOf(
                    RelocateMarkingTargetUseCase.Candidate(5, "任意内容"),
                ),
            )
        )
    }
}
