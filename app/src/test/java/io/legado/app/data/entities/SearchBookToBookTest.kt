package io.legado.app.data.entities

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchBookToBookTest {

    @Test
    fun toBook_keepsListIntroSeparateFromIntro() {
        val searchBook = SearchBook(
            bookUrl = "http://example.com/book/1",
            origin = "http://example.com",
            name = "某某传",
            author = "张三",
            intro = "列表规则给的简介"
        )

        val book = searchBook.toBook()

        //详情规则随后会覆盖 intro, listIntro 必须留住列表规则那一份
        assertEquals("列表规则给的简介", book.intro)
        assertEquals("列表规则给的简介", book.listIntro)

        book.intro = "📡 当前服务：https://example.cf"
        assertEquals("列表规则给的简介", book.listIntro)
    }

    @Test
    fun normalizeLegacyChapterText_keepsEitherFailureSpellingOnItsOwnLine() {
        for (failure in listOf("获取字数失败", "字数获取失败")) {
            val book = SearchBook(chapterWordCountText = "[3] 归途 · 共9章\n匹配：章节标题 · $failure")
            book.normalizeLegacyChapterText()
            assertEquals("[3] 归途 · 共9章\n字数获取失败", book.chapterWordCountText)
        }
    }

    @Test
    fun normalizeLegacyChapterText_keepsWordCountOnItsOwnLine() {
        val legacy = SearchBook(
            bookUrl = "http://example.com/book/1",
            origin = "http://example.com",
            chapterWordCountText = "[11] 第111章 归途 · 共12章\n匹配：章节标题 · 字数：96"
        )
        legacy.normalizeLegacyChapterText()
        assertEquals("[11] 第111章 归途 · 共12章\n字数：96", legacy.chapterWordCountText)

        val singleLine = SearchBook(
            bookUrl = "http://example.com/book/2",
            origin = "http://example.com",
            chapterWordCountText = "[11] 第111章 归途 · 共12章 · 字数：96"
        )
        singleLine.normalizeLegacyChapterText()
        assertEquals("[11] 第111章 归途 · 共12章\n字数：96", singleLine.chapterWordCountText)

        val fallback = SearchBook(
            bookUrl = "http://example.com/book/3",
            origin = "http://example.com",
            chapterWordCountText = "[10] 卷十 远山 · 共10章 · 回退目录进度 · 字数获取失败"
        )
        fallback.normalizeLegacyChapterText()
        assertEquals(
            "[10] 卷十 远山 · 共10章 · 回退目录进度\n字数获取失败",
            fallback.chapterWordCountText
        )
    }
}
