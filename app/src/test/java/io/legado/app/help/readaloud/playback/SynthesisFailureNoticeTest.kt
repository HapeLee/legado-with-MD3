package io.legado.app.help.readaloud.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class SynthesisFailureNoticeTest {
    private val messages = mutableListOf<String>()
    private val notice = SynthesisFailureNotice({ messages += it })

    @Test
    fun `前两句逐句提示，之后不再逐句刷屏`() {
        notice.onSentenceFailure(1, "合成失败")
        notice.onSentenceFailure(2, "合成失败")
        notice.onSentenceFailure(3, "合成失败")
        assertEquals(2, messages.size)
        assertEquals("第 1 句朗读失败，已跳过：合成失败", messages[0])
    }

    @Test
    fun `章末汇总未提示过的失败句数`() {
        repeat(4) { notice.onSentenceFailure(it + 1, "合成失败") }
        notice.onChapterFinished("第一章", 12)
        assertEquals(3, messages.size)
        assertEquals("《第一章》共 4 句朗读失败（全章 12 句），已静音跳过", messages[2])
    }

    @Test
    fun `不足三句时章末不再重复汇总`() {
        notice.onSentenceFailure(1, "合成失败")
        notice.onSentenceFailure(2, "超时")
        notice.onChapterFinished("第二章", 8)
        assertEquals(2, messages.size)
    }

    @Test
    fun `本章无失败时不发任何提示`() {
        notice.onChapterFinished("第三章", 10)
        assertEquals(0, messages.size)
    }

    @Test
    fun `章末汇总后计数清零，下一章重新逐句提示`() {
        repeat(5) { notice.onSentenceFailure(it + 1, "合成失败") }
        notice.onChapterFinished("第四章", 20)
        messages.clear()
        notice.onSentenceFailure(1, "合成失败")
        assertEquals(listOf("第 1 句朗读失败，已跳过：合成失败"), messages)
    }
}
