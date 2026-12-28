package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterTitleMatcherTest {

    private fun toc(vararg titles: String): List<BookChapter> {
        return titles.mapIndexed { index, title ->
            BookChapter(index = index, title = title, url = "chapter-$index")
        }
    }

    @Test
    fun parseChapterNumber_supportsArabicAndChinese() {
        assertEquals(123, ChapterTitleMatcher.parseChapterNumber("第123章 风起云涌"))
        assertEquals(12, ChapterTitleMatcher.parseChapterNumber("第十二章 风起云涌"))
        assertEquals(108, ChapterTitleMatcher.parseChapterNumber("第一百零八回 梁山聚义"))
        assertEquals(12, ChapterTitleMatcher.parseChapterNumber("12. 风起云涌"))
        assertEquals(12, ChapterTitleMatcher.parseChapterNumber("第12节：风起云涌"))
        assertEquals(0, ChapterTitleMatcher.parseChapterNumber("序章 风起云涌"))
        assertNull(ChapterTitleMatcher.parseChapterNumber("风起云涌"))
    }

    @Test
    fun extractTitleBody_stripsChapterPrefixAndPunctuation() {
        assertEquals("风起云涌", ChapterTitleMatcher.extractTitleBody("第123章：风起云涌（求月票）"))
        assertEquals("风起云涌", ChapterTitleMatcher.extractTitleBody("正文 第十二章 风起云涌"))
        assertEquals("thebeginning", ChapterTitleMatcher.extractTitleBody("12. The Beginning!"))
        assertEquals("", ChapterTitleMatcher.extractTitleBody("第123章"))
    }

    @Test
    fun matchByTitle_alignsAcrossRenumberedSources() {
        val oldTitle = "第1024章 风起云涌"
        val newToc = toc(
            "第1章 开端",
            "第2章 雨夜",
            "第3章 风起云涌",
            "第4章 落幕",
        )
        val result = ChapterTitleMatcher.matchByTitle(1024, oldTitle, newToc)
        assertNotNull(result)
        assertEquals(2, result!!.index)
        assertTrue(result.matchedByTitle)
        assertTrue(result.score >= 0.9)
    }

    @Test
    fun matchByTitle_matchesChineseNumberOfDifferentFormat() {
        val oldTitle = "第一百零八章 梁山聚义"
        val newToc = toc(
            "第一章 开始",
            "第108章 梁山聚义",
            "第109章 招安",
        )
        val result = ChapterTitleMatcher.matchByTitle(107, oldTitle, newToc)
        assertNotNull(result)
        assertEquals(1, result!!.index)
        assertTrue(result.matchedByTitle)
    }

    @Test
    fun matchByTitle_prefersTitleBodyWhenNumbersShift() {
        val oldTitle = "第50章 月下独酌"
        val newToc = toc(
            "第1章 月下独酌",
            "第2章 月下独酌（续）",
            "第3章 大结局",
        )
        val result = ChapterTitleMatcher.matchByTitle(49, oldTitle, newToc)
        assertNotNull(result)
        assertEquals(0, result!!.index)
        assertTrue(result.matchedByTitle)
    }

    @Test
    fun matchByTitle_returnsNullWhenNothingReliable() {
        val newToc = toc("第1章 完全不相干", "第2章 另一个故事")
        assertNull(ChapterTitleMatcher.matchByTitle(10, "第11章 风起云涌", newToc))
        assertNull(ChapterTitleMatcher.matchByTitle(0, "第一章 风起云涌", newToc))
        assertNull(ChapterTitleMatcher.matchByTitle(0, "第一章 风起云涌", toc("第1章")))
    }

    @Test
    fun matchByTitle_prefiltersUnrelatedEntriesButFindsRenumberedFuzzyMatchInLargeCatalog() {
        val chapters = List(10_000) { i ->
            BookChapter(title = if (i == 9899) "第9900章 春风吹过山岗" else "第${i + 1}章 无关内容")
        }
        val match = ChapterTitleMatcher.matchByTitle(1, "第二章 春风拂过山岗", chapters)
        assertEquals(9899, match?.index)
    }

    @Test
    fun matchByTitle_handlesNumberOnlyChapters() {
        val newToc = toc("第1章", "第2章", "第3章", "第4章")
        val result = ChapterTitleMatcher.matchByTitle(2, "第三章", newToc)
        assertNotNull(result)
        assertEquals(2, result!!.index)
    }

    @Test
    fun matchByTitle_usesCatalogProgressForDuplicateTitles() {
        val newToc = List(100) { index ->
            BookChapter(
                index = index,
                title = if (index == 9 || index == 49) "重逢" else "无关$index",
                url = "chapter-$index",
            )
        }
        val later = ChapterTitleMatcher.matchByTitle(49, "重逢", newToc, 100)
        assertNotNull(later)
        assertEquals(49, later!!.index)
        assertTrue(later.matchedByTitle)

        val earlier = ChapterTitleMatcher.matchByTitle(9, "重逢", newToc, 100)
        assertNotNull(earlier)
        assertEquals(9, earlier!!.index)
    }

    @Test
    fun matchByTitle_usesChapterCountRatioForDuplicateTitles() {
        val newToc = List(100) { index ->
            BookChapter(
                index = index,
                title = if (index == 10 || index == 50) "重逢" else "无关$index",
                url = "chapter-$index",
            )
        }
        // 旧书 50 章中的第 26 章（index 25）在新书 100 章中期望落在第 51 章（index 50）。
        val result = ChapterTitleMatcher.matchByTitle(25, "重逢", newToc, 50)
        assertNotNull(result)
        assertEquals(50, result!!.index)
    }

    @Test
    fun matchByTitle_usesChapterNumberToDisambiguateDuplicateBodies() {
        val newToc = List(100) { index ->
            val title = when (index) {
                5 -> "第11章 星辰"
                79 -> "第80章 星辰"
                else -> "第${index + 1}章 无关"
            }
            BookChapter(index = index, title = title, url = "chapter-$index")
        }
        // 目录进度更靠近 index 5，但章节号 80 是更强的综合证据。
        val result = ChapterTitleMatcher.matchByTitle(5, "第80章 星辰", newToc, 100)
        assertNotNull(result)
        assertEquals(79, result!!.index)
    }
}
