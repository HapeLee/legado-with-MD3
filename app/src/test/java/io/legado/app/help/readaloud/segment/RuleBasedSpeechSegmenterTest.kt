package io.legado.app.help.readaloud.segment

import io.legado.app.domain.model.readaloud.CanonicalSpeechParagraph
import io.legado.app.domain.model.readaloud.ContentSplitPolicies
import io.legado.app.domain.model.readaloud.SpeechEmotion
import io.legado.app.domain.model.readaloud.SpeechRoleType
import io.legado.app.domain.model.readaloud.SpeechRuleReason
import io.legado.app.domain.model.readaloud.SpeechSegmentDraft
import io.legado.app.domain.model.settings.ReadAloudContentSplitMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RuleBasedSpeechSegmenterTest {

    /** 纯 JVM 测试里没有 `android.util.Log`，判定依据的日志出口必须关掉。 */
    @Before
    fun muteReasonSink() {
        RuleBasedSpeechSegmenter.reasonSink = null
    }

    @After
    fun restoreReasonSink() {
        RuleBasedSpeechSegmenter.reasonSink = { io.legado.app.constant.AppLog.put(it) }
    }

    @Test
    fun `splits narration and dialogue without losing text`() {
        val paragraph = paragraph(0, "张三停下脚步。“你终于来了！”他看向门口。", 100)

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(
            listOf(SpeechRoleType.Narrator, SpeechRoleType.Character, SpeechRoleType.Narrator),
            result.map { it.roleType },
        )
        assertEquals("“你终于来了！”", result[1].text)
        assertEquals(107, result[1].chapterPosition)
        assertCoverage(listOf(paragraph), result)
    }

    @Test
    fun `keeps short quoted terms in narration`() {
        val paragraph = paragraph(0, "此物名为“青锋”，并非人名。")

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(listOf(SpeechRoleType.Narrator), result.map { it.roleType })
        assertCoverage(listOf(paragraph), result)
    }

    @Test
    fun `recognizes quoted thought from local cue`() {
        val paragraph = paragraph(0, "她心想：“这件事绝不能让他知道。”")

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(SpeechRoleType.Thought, result.last().roleType)
        assertCoverage(listOf(paragraph), result)
    }

    @Test
    fun `keeps cross paragraph quotes as character speech`() {
        val paragraphs = listOf(
            paragraph(0, "他说：“第一句话没有结束。"),
            paragraph(1, "第二句话现在结束。”随后众人散去。", 20),
        )

        val result = RuleBasedSpeechSegmenter.segment(paragraphs)

        assertEquals(
            SpeechRoleType.Character,
            result.first { it.paragraphIndex == 0 && it.text.startsWith("“") }.roleType,
        )
        assertEquals(
            SpeechRoleType.Character,
            result.first { it.paragraphIndex == 1 }.roleType,
        )
        assertEquals(SpeechRoleType.Narrator, result.last().roleType)
        assertCoverage(paragraphs, result)
    }

    @Test
    fun `splits colon speech cue from spoken text`() {
        val paragraph = paragraph(0, "张三低声道：不要回头。")

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(listOf("张三低声道：", "不要回头。"), result.map { it.text })
        assertEquals(
            listOf(SpeechRoleType.Narrator, SpeechRoleType.Character),
            result.map { it.roleType },
        )
        assertCoverage(listOf(paragraph), result)
    }

    @Test
    fun `detects explicit emotion cue for dialogue`() {
        val paragraph = paragraph(0, "张三怒吼：“你立刻给我滚出去！”")

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(
            SpeechEmotion.Angry.storageValue,
            result.first { it.roleType == SpeechRoleType.Character }.emotion,
        )
    }

    @Test
    fun `keeps dialogue neutral without explicit evidence`() {
        val paragraph = paragraph(0, "张三说道：“今天我们去城里看看。”")

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(
            SpeechEmotion.Neutral.storageValue,
            result.first { it.roleType == SpeechRoleType.Character }.emotion,
        )
    }

    @Test
    fun `returns no segment for empty paragraphs`() {
        val paragraphs = listOf(paragraph(0, ""), paragraph(1, "旁白", 1))

        val result = RuleBasedSpeechSegmenter.segment(paragraphs)

        assertEquals(1, result.size)
        assertEquals(1, result.single().paragraphIndex)
        assertCoverage(paragraphs, result)
    }

    @Test
    fun `does not treat apostrophe inside word as quote`() {
        val paragraph = paragraph(0, "He doesn't know the answer.")

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(listOf(SpeechRoleType.Narrator), result.map { it.roleType })
        assertCoverage(listOf(paragraph), result)
    }

    @Test
    fun `paragraph policy keeps a paragraph as one untouched unit`() {
        val paragraphs = listOf(
            paragraph(0, "张三停下脚步。“你终于来了！”他看向门口。"),
            paragraph(1, "李四说道：我先走了。", 20),
        )

        val result = RuleBasedSpeechSegmenter.segment(
            paragraphs,
            policy = ContentSplitPolicies.forMode(ReadAloudContentSplitMode.Paragraph),
        )

        assertEquals(
            listOf(SpeechRoleType.Narrator, SpeechRoleType.Narrator),
            result.map { it.roleType })
        assertEquals(paragraphs.map { it.text }, result.map { it.text })
        assertEquals(paragraphs.map { it.chapterPosition }, result.map { it.chapterPosition })
        assertCoverage(paragraphs, result)
    }

    @Test
    fun `attribution cue is recognized beyond the old 24 char window`() {
        // 「深吸一口气，缓缓说道：」落在 24 字符以外时，旧窗口会把台词判成旁白。
        val longCue = "他站在门口，手指在门框上敲了两下，才深吸一口气，缓缓说道："
        val paragraph = paragraph(0, "${longCue}我来了。")

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertTrue(longCue.length > 24)
        assertEquals(SpeechRoleType.Character, result.last().roleType)
        assertEquals("我来了。", result.last().text)
        assertCoverage(listOf(paragraph), result)
    }

    @Test
    fun `character emotion carries within a paragraph but not across paragraphs`() {
        val paragraphs = listOf(
            paragraph(0, "他怒道：“你走！”她低下头：“好吧。”"),
            paragraph(1, "“好吧。”", 20),
        )

        val result = RuleBasedSpeechSegmenter.segment(paragraphs)

        val inFirst = result.filter { it.paragraphIndex == 0 && it.roleType == SpeechRoleType.Character }
        assertEquals(listOf(SpeechEmotion.Angry.storageValue, SpeechEmotion.Angry.storageValue), inFirst.map { it.emotion })
        val inSecond = result.filter { it.paragraphIndex == 1 && it.roleType == SpeechRoleType.Character }
        assertEquals(listOf(SpeechEmotion.Neutral.storageValue), inSecond.map { it.emotion })
        assertCoverage(paragraphs, result)
    }

    /** 文本-4：每段都要带上判定依据，事后能说明「为什么这句是角色」。 */
    @Test
    fun `records the rule reason behind each decision`() {
        val paragraph = paragraph(0, "张三停下脚步。“你终于来了！”他看向门口。", 0)

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(
            listOf(
                SpeechRuleReason.FALLBACK,
                SpeechRuleReason.QUOTE_LONG,
                SpeechRuleReason.FALLBACK,
            ),
            result.map { it.ruleReason },
        )
    }

    @Test
    fun `records short quotes as narration with their own reason`() {
        val paragraph = paragraph(0, "牌子上写着“王”字。", 0)

        val quotes = RuleBasedSpeechSegmenter.segment(listOf(paragraph))
            .filter { it.text.contains("“") }

        assertEquals(listOf(SpeechRuleReason.QUOTE_SHORT), quotes.map { it.ruleReason })
        assertEquals(listOf(SpeechRoleType.Narrator), quotes.map { it.roleType })
    }

    @Test
    fun `records colon cue as its own reason`() {
        val paragraph = paragraph(0, "老人缓缓说道：路还长。", 0)

        val result = RuleBasedSpeechSegmenter.segment(listOf(paragraph))

        assertEquals(
            listOf(SpeechRuleReason.COLON_CUE, SpeechRuleReason.COLON_CUE),
            result.map { it.ruleReason },
        )
    }

    /** 汇总日志每章一条，按依据聚合，不逐句刷。 */
    @Test
    fun `emits one aggregated reason summary per chapter`() {
        val captured = mutableListOf<String>()
        RuleBasedSpeechSegmenter.reasonSink = { captured += it }

        RuleBasedSpeechSegmenter.segment(
            listOf(
                paragraph(0, "张三停下脚步。“你终于来了！”他看向门口。", 0),
                paragraph(1, "老人缓缓说道：路还长。", 40),
            )
        )

        assertEquals(1, captured.size)
        val line = captured.single()
        assertTrue(line, line.contains("共 5 段"))
        assertTrue(line, line.contains("${SpeechRuleReason.FALLBACK}×2"))
        assertTrue(line, line.contains("${SpeechRuleReason.QUOTE_LONG}×1"))
        assertTrue(line, line.contains("${SpeechRuleReason.COLON_CUE}×2"))
    }

    private fun paragraph(index: Int, text: String, chapterPosition: Int = 0) =
        CanonicalSpeechParagraph(index, text, chapterPosition)

    private fun assertCoverage(
        paragraphs: List<CanonicalSpeechParagraph>,
        segments: List<SpeechSegmentDraft>,
    ) {
        paragraphs.forEach { paragraph ->
            val paragraphSegments = segments.filter { it.paragraphIndex == paragraph.index }
            assertEquals(paragraph.text, paragraphSegments.joinToString("") { it.text })
            paragraphSegments.zipWithNext().forEach { (left, right) ->
                assertEquals(left.end, right.start)
            }
            paragraphSegments.forEach { segment ->
                assertTrue(segment.start in 0..paragraph.text.length)
                assertTrue(segment.end in segment.start..paragraph.text.length)
                assertEquals(paragraph.text.substring(segment.start, segment.end), segment.text)
            }
        }
    }
}
