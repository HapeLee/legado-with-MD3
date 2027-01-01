package io.legado.app.ui.main.homepage.modules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 这些断言覆盖的是「注入位置 / 内联脚本转义」这类只在 WebView 里才会暴露的错误，
 * 出问题时手机上看不到任何报错，只能靠这里锁住。
 */
class HtmlTemplatePageTest {

    private val doctype = "<!DOCTYPE html>"

    @Test
    fun `adapter and payload are inserted right after the doctype`() {
        val page = HtmlTemplatePage.build(
            "$doctype\n<html><body><div>hi</div></body></html>",
            """{"a":1}""",
        )

        val insertedAt = page.indexOf(doctype) + doctype.length
        assertTrue(
            page.substring(insertedAt).startsWith("<meta http-equiv=\"Content-Security-Policy\""),
        )
        assertTrue(page.contains("window.__REEDEN_SHARE_PAYLOAD__ = {\"a\":1};"))
        assertEquals(1, page.split(doctype).size - 1)
        assertTrue(page.endsWith("<html><body><div>hi</div></body></html>"))
    }

    @Test
    fun `leading comments before doctype are preserved in place`() {
        val page = HtmlTemplatePage.build(
            "<!-- header -->\n$doctype<html><body></body></html>",
            "{}",
        )

        assertTrue(page.startsWith("<!-- header -->"))
        assertTrue(page.indexOf(doctype) < page.indexOf("Content-Security-Policy"))
    }

    @Test
    fun `document without doctype keeps its content after the injected prefix`() {
        val page = HtmlTemplatePage.build("<html><body></body></html>", "{}")

        assertTrue(page.startsWith("<meta http-equiv=\"Content-Security-Policy\""))
        assertTrue(page.endsWith("<html><body></body></html>"))
    }

    @Test
    fun `byte order mark is dropped`() {
        val page = HtmlTemplatePage.build("\uFEFF<html><body></body></html>", "{}")

        assertFalse(page.startsWith("\uFEFF"))
    }

    @Test
    fun `empty payload injects no script at all`() {
        val page = HtmlTemplatePage.build("<html><body></body></html>", "{}")

        assertFalse(page.contains("__REEDEN_SHARE_PAYLOAD__"))
    }

    @Test
    fun `payload cannot close the injected script block`() {
        val json = """{"note":"</script><img src=x onerror=alert(1)>"}"""

        val page = HtmlTemplatePage.build("<html><body></body></html>", json)

        assertFalse(page.contains("</script><img"))
        assertTrue(page.contains("\\u003c/script>"))
        // 只有注入脚本自己的开始/结束标签
        assertEquals(2, Regex("</?script").findAll(page).count())
    }

    @Test
    fun `line and paragraph separators are escaped`() {
        assertEquals(
            "a\\u2028b\\u2029c",
            HtmlTemplatePage.escapeInlineScript("a\u2028b\u2029c"),
        )
    }

    @Test
    fun `sandbox keeps network and navigation surfaces closed`() {
        val page = HtmlTemplatePage.build("<html><body></body></html>", "{}")

        assertTrue(page.contains("default-src 'none'"))
        assertTrue(page.contains("img-src data: blob:"))
        assertTrue(page.contains("max-width: 100% !important"))
    }
}
