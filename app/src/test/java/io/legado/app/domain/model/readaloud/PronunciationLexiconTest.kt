package io.legado.app.domain.model.readaloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纠音表：解析、长词优先、单趟替换、读法为空即略过。
 */
class PronunciationLexiconTest {

    private fun rule(from: String, to: String) =
        PronunciationLexicon.Rule.encode(from, to)

    @Test
    fun `replaceIsNoOpWithoutRules`() {
        PronunciationLexicon.update(emptySet())
        assertEquals("重播一遍", PronunciationLexicon.replace("重播一遍"))
    }

    @Test
    fun `replaceAppliesConfiguredReading`() {
        PronunciationLexicon.update(setOf(rule("重播", "chóng bō")))
        assertEquals(
            "请chóng bō这一段",
            PronunciationLexicon.replace("请重播这一段"),
        )
    }

    @Test
    fun `longerKeyWinsWhenOverlapping`() {
        PronunciationLexicon.update(setOf(rule("重", "zhòng"), rule("重播", "chóng bō")))
        // 「重播」必须整体命中，不能被更短的「重」先吃掉
        assertEquals("chóng bō与zhòng量", PronunciationLexicon.replace("重播与重量"))
    }

    @Test
    fun `replacementIsNotRescanned`() {
        // 读法里含原词时不能递归替换，否则会无限套娃
        PronunciationLexicon.update(setOf(rule("甲", "甲乙")))
        assertEquals("甲乙乙", PronunciationLexicon.replace("甲乙"))
    }

    @Test
    fun `emptyReadingDropsTheWord`() {
        PronunciationLexicon.update(setOf(rule("某某", "")))
        assertEquals("这一段", PronunciationLexicon.replace("某某这一段"))
    }

    @Test
    fun `malformedEntriesAreIgnored`() {
        val parsed = PronunciationLexicon.compile(
            setOf("", "\t读法", "没有分隔符", rule("甲", "jiǎ")),
        )
        assertEquals(1, parsed.size)
        assertEquals("甲", parsed.first().from)
        assertEquals("jiǎ", parsed.first().to)
    }

    @Test
    fun `compileSortsByDescendingKeyLength`() {
        val compiled = PronunciationLexicon.compile(
            setOf(rule("重", "zhòng"), rule("重播", "chóng bō"), rule("播", "bō")),
        )
        assertEquals(listOf("重播", "播", "重"), compiled.map { it.from })
    }

    @Test
    fun `updateSkipsRecompileForSameSignature`() {
        PronunciationLexicon.update(setOf(rule("甲", "jiǎ")))
        assertEquals(1, PronunciationLexicon.ruleCount)
        PronunciationLexicon.update(setOf(rule("甲", "jiǎ")))
        assertEquals(1, PronunciationLexicon.ruleCount)
    }

    @Test
    fun `fingerprintIsEmptyWithoutRulesAndChangesWithContent`() {
        PronunciationLexicon.update(emptySet())
        assertEquals("", PronunciationLexicon.fingerprint)
        PronunciationLexicon.update(setOf(rule("重", "zhòng")))
        val first = PronunciationLexicon.fingerprint
        assertTrue(first.isNotEmpty())
        // 同内容重复装载指纹不变
        PronunciationLexicon.update(setOf(rule("重", "zhòng")))
        assertEquals(first, PronunciationLexicon.fingerprint)
        // 改读法必须换指纹，否则音频缓存会命中旧读音
        PronunciationLexicon.update(setOf(rule("重", "chóng")))
        assertTrue(first != PronunciationLexicon.fingerprint)
        PronunciationLexicon.update(emptySet())
        assertEquals("", PronunciationLexicon.fingerprint)
    }

    @Test
    fun `replaceKeepsTextUntouchedWhenNoRuleMatches`() {
        PronunciationLexicon.update(setOf(rule("乙", "yǐ")))
        val text = "甲说：今天不下雨。"
        assertTrue(PronunciationLexicon.replace(text) == text)
    }
}
