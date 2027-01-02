package io.legado.app.ui.book.source.manage

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * 导入解析的行为基线：大书源包必须逐元素读取，不能退回到「整串读入 + 整棵树」。
 */
class BookSourceImportParseTest {

    @Test
    fun `array document is parsed element by element`() {
        val document = parse(
            """[
              {"bookSourceUrl":"https://a.example","bookSourceName":"A","ruleSearch":{"bookList":"//a"}},
              {"bookSourceUrl":"https://b.example","bookSourceName":"B"}
            ]"""
        )
        val sources = (document as BookSourceImportDocument.Sources).sources
        assertEquals(2, sources.size)
        assertEquals("https://a.example", sources[0].bookSourceUrl)
        assertEquals("A", sources[0].bookSourceName)
        assertEquals("//a", sources[0].ruleSearch?.bookList)
        assertEquals("https://b.example", sources[1].bookSourceUrl)
    }

    @Test
    fun `null element is skipped`() {
        val sources = parse("""[null,{"bookSourceUrl":"https://a.example"}]""")
        assertEquals(
            listOf("https://a.example"),
            (sources as BookSourceImportDocument.Sources).sources.map { it.bookSourceUrl }
        )
    }

    @Test
    fun `blank bookSourceUrl entry is skipped without rejecting valid sources`() {
        // 复现 legado.aoaostar.com/sources/b778fe6b.json 第 2148 项空书源条目
        val document = parse(
            """[
              {"bookSourceUrl":"https://a.example","bookSourceName":"A"},
              {"bookSourceComment":"","bookSourceGroup":"搜索链接规则为空,天龙","bookSourceName":"","bookSourceType":0,"bookSourceUrl":"","customOrder":188,"enabled":true,"enabledCookieJar":false,"enabledExplore":false,"lastUpdateTime":0,"respondTime":0,"ruleBookInfo":{},"ruleContent":{"content":""},"ruleExplore":{},"ruleSearch":{},"ruleToc":{},"weight":0},
              {"bookSourceUrl":"   ","bookSourceName":"Blank URL"},
              {"bookSourceUrl":null,"bookSourceName":"Null URL"},
              {"bookSourceUrl":"https://b.example","bookSourceName":"B"}
            ]"""
        ) as BookSourceImportDocument.Sources
        assertEquals(
            listOf("https://a.example", "https://b.example"),
            document.sources.map { it.bookSourceUrl }
        )
    }

    @Test
    fun `non-object and malformed entries in array are skipped`() {
        val document = parse(
            """[
              "not-an-object",
              123,
              {"bookSourceUrl":"https://broken.example","weight":"not-an-int"},
              {"bookSourceUrl":"https://valid.example","bookSourceName":"Valid"}
            ]"""
        ) as BookSourceImportDocument.Sources
        assertEquals(
            listOf("https://valid.example"),
            document.sources.map { it.bookSourceUrl }
        )
    }

    @Test
    fun `array containing only invalid entries yields empty list`() {
        val document = parse(
            """[
              null,
              {"bookSourceUrl":"","bookSourceName":""},
              {"bookSourceUrl":"   "}
            ]"""
        ) as BookSourceImportDocument.Sources
        assertEquals(emptyList<String>(), document.sources.map { it.bookSourceUrl })
    }

    @Test
    fun `single source object with blank bookSourceUrl yields empty list`() {
        val document = parse(
            """{"bookSourceUrl":"","bookSourceName":""}"""
        ) as BookSourceImportDocument.Sources
        assertEquals(emptyList<String>(), document.sources.map { it.bookSourceUrl })
    }

    @Test
    fun `single source object is supported`() {
        val sources = parse(
            """{"bookSourceUrl":"https://a.example","bookSourceName":"A"}"""
        ) as BookSourceImportDocument.Sources
        assertEquals(1, sources.sources.size)
        assertEquals("A", sources.sources[0].bookSourceName)
    }

    @Test
    fun `sourceUrls object yields remote urls`() {
        val document = parse(
            """{"sourceUrls":["https://a.example/s.json","https://b.example/s.json"]}"""
        ) as BookSourceImportDocument.RemoteUrls
        assertEquals(
            listOf("https://a.example/s.json", "https://b.example/s.json"),
            document.urls
        )
    }

    @Test
    fun `empty sourceUrls yields no remote urls`() {
        val document = parse("""{"sourceUrls":[]}""") as BookSourceImportDocument.RemoteUrls
        assertEquals(emptyList<String>(), document.urls)
    }

    @Test
    fun `sourceUrls that is not an array is a format error`() {
        assertFormatError("""{"sourceUrls":"https://a.example/s.json"}""")
    }

    @Test
    fun `blank document is a format error`() {
        assertFormatError("  \n\t ")
    }

    @Test
    fun `truncated array is a format error`() {
        assertFormatError("""[{"bookSourceUrl":"https://a.example"}""")
    }

    @Test
    fun `non json text is a format error`() {
        assertFormatError("not a book source")
    }

    private fun parse(json: String): BookSourceImportDocument =
        StringReader(json).use { parseBookSourceImport(it) }

    private fun assertFormatError(json: String) {
        try {
            parse(json)
            fail("expected BookSourceImportFormatException")
        } catch (expected: BookSourceImportFormatException) {
            // 期望：调用方据此提示 invalid_format
        }
    }
}
