package io.legado.app.utils

import io.legado.app.constant.AppLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class HtmlFormatterTest {

    @Test
    fun formatDisplayText_removesScriptAndStyleContents() {
        val result = HtmlFormatter.formatDisplayText(
            """
                <style>.intro { color: red; }</style>
                <p>第一段</p>
                <script>window.alert('bad')</script>
                <div>第二段</div>
            """.trimIndent()
        )

        assertEquals("　　第一段\n　　第二段", result)
        assertTrue(result.contains("第一段"))
        assertTrue(result.contains("第二段"))
        assertFalse(result.contains("color: red"))
        assertFalse(result.contains("window.alert"))
    }

    @Test
    fun formatDisplayText_keepsPlainText() {
        assertEquals("　　普通简介", HtmlFormatter.formatDisplayText("普通简介"))
    }

    @Test
    fun formatDisplayText_dropsBookMetaLines() {
        val result = HtmlFormatter.formatDisplayText(
            "书名：某某传<br>作者：张三<br>【分类】玄幻<br>最新章节：第一千章 大结局<br>简介：这是正文第一段<br>这是正文第二段"
        )

        assertEquals("　　这是正文第一段\n　　这是正文第二段", result)
    }

    @Test
    fun formatDisplayText_keepsContentStartingWithMetaWord() {
        assertEquals(
            "　　作者的话：这本书写了三年",
            HtmlFormatter.formatDisplayText("作者的话：这本书写了三年")
        )
    }

    @Test
    fun formatDisplayText_keepsPlainTextLineBreaks() {
        assertEquals(
            "　　第一段\n　　第二段",
            HtmlFormatter.formatDisplayText("第一段\n第二段")
        )
    }

    @Test
    fun formatDisplayText_doesNotDoubleEscapePlainText() {
        assertEquals(
            "　　【头部大厂&连续创业者写的书】",
            HtmlFormatter.formatDisplayText("【头部大厂&连续创业者写的书】")
        )
    }

    @Test
    fun formatDisplayText_unescapesEntitiesFromSource() {
        assertEquals("　　A&B", HtmlFormatter.formatDisplayText("A&amp;B"))
        assertEquals("　　版权©所有", HtmlFormatter.formatDisplayText("版权&copy;所有"))
    }

    @Test
    fun decodeEntities_decodesNumericHexAndNamed() {
        // #2837: &#10084; 应显示为 ❤
        assertEquals("她笑了❤", HtmlFormatter.decodeEntities("她笑了&#10084;"))
        assertEquals("她笑了❤", HtmlFormatter.decodeEntities("她笑了&#x2764;"))
        assertEquals("她笑了❤", HtmlFormatter.decodeEntities("她笑了&#X2764;"))
        assertEquals("她笑了♥", HtmlFormatter.decodeEntities("她笑了&hearts;"))
        assertEquals("版权©所有", HtmlFormatter.decodeEntities("版权&copy;所有"))
        assertEquals("A&B", HtmlFormatter.decodeEntities("A&amp;B"))
        assertEquals("😀", HtmlFormatter.decodeEntities("&#128512;"))
    }

    @Test
    fun decodeEntities_decodesDoubleEscapedOnce() {
        // 书源双重转义: &amp;#10084; 一趟解到 ❤, 不连环解码
        assertEquals("她笑了❤", HtmlFormatter.decodeEntities("她笑了&amp;#10084;"))
        assertEquals("她笑了♥", HtmlFormatter.decodeEntities("她笑了&amp;hearts;"))
        assertEquals("A&B", HtmlFormatter.decodeEntities("A&amp;B"))
    }

    @Test
    fun decodeEntities_keepsAngleBracketEntitiesAndInvalid() {
        // 解成 < > 会让纯文本拼出标签, 保持原样
        assertEquals("&lt;img&gt;", HtmlFormatter.decodeEntities("&lt;img&gt;"))
        assertEquals("&#60;img&#62;", HtmlFormatter.decodeEntities("&#60;img&#62;"))
        assertEquals("&amp;lt;", HtmlFormatter.decodeEntities("&amp;lt;"))
        // 未知命名实体、非法码点、无分号与裸 & 原样保留
        assertEquals("&foobar;", HtmlFormatter.decodeEntities("&foobar;"))
        assertEquals("&#0;", HtmlFormatter.decodeEntities("&#0;"))
        assertEquals("&#xD800;", HtmlFormatter.decodeEntities("&#xD800;"))
        assertEquals("&#1114112;", HtmlFormatter.decodeEntities("&#1114112;"))
        assertEquals("&#10084", HtmlFormatter.decodeEntities("&#10084"))
        assertEquals("A&B", HtmlFormatter.decodeEntities("A&B"))
        assertEquals("普通正文", HtmlFormatter.decodeEntities("普通正文"))
    }

    @Test
    fun formatDisplayText_keepsStrayAngleBracketsAsText() {
        assertEquals(
            "　　战力 1<2 且 3>2",
            HtmlFormatter.formatDisplayText("战力 1<2 且 3>2")
        )
    }

    @Test
    fun formatReadableText_doesNotDoubleEscapeEntities() {
        assertEquals("A&B", HtmlFormatter.formatReadableText("A&B"))
        assertEquals("A&B", HtmlFormatter.formatReadableText("<useweb>A&B</useweb>"))
    }

    @Test
    fun textForWordCount_excludesImageMarkupAndNonReadableElements() {
        val result = HtmlFormatter.textForWordCount(
            "<p>正文</p><img src=\"https://example.com/cover.jpg\" alt=\"封面\"><script>ignored()</script><style>.hidden {}</style>"
        )

        assertEquals("正文", result)
    }

    /**
     * #2593：气泡地址没有远程资源，格式化正文时不能拿它拼 URL。
     * 当前实现会进 `URL(base, "dp:4")` 抛 unknown protocol 并写一条 AppLog，
     * 段评越多的章节刷得越多；这里只要求原样保留、不抛异常。
     */
    @Test
    fun formatKeepImg_keepsNativeParagraphBubbleSrc() {
        val bubble = "dp:4,{\"click\":\"jjParaOpen(2416557,2,1,4)\"}"
        AppLog.clear()
        val result = HtmlFormatter.formatKeepImg(
            "正文<img src=\"$bubble\">",
            URL("https://example.com/chapter/1")
        )

        assertTrue(result.contains("正文"))
        assertTrue(result.contains(bubble))
        assertFalse(AppLog.logs.any { it.second.contains("网址拼接出错") })
    }

    @Test
    fun formatKeepImg_keepsBubbleSchemeSrc() {
        val bubble = "bubble://paragraph?num=3"
        val result = HtmlFormatter.formatKeepImg(
            "正文<img src=\"$bubble\">",
            URL("https://example.com/chapter/1")
        )

        assertTrue(result.contains(bubble))
    }

    @Test
    fun formatKeepImg_stillResolvesRegularImageSrc() {
        val result = HtmlFormatter.formatKeepImg(
            "正文<img src=\"/images/a.jpg\">",
            URL("https://example.com/chapter/1")
        )

        assertTrue(result.contains("src=\"https://example.com/images/a.jpg\""))
    }

    @Test
    fun formatSummaryText_dropsIndentAndLineBreaks() {
        assertEquals(
            "第一段 第二段",
            HtmlFormatter.formatSummaryText("<p>第一段</p><p>第二段</p>")
        )
    }

    @Test
    fun formatSummaryText_dropsLeadingIndentOfSingleParagraph() {
        assertEquals("普通简介", HtmlFormatter.formatSummaryText("　　普通简介"))
    }

    //聚合书源实际写进详情简介的状态面板
    private val aggregatedSourceIntro = """
        📡 当前服务：https://v1.example.cf
        🔑 账号状态：⚠️ 未登录 | 点击右上角 🔖 登录
        🏷 数据来源：百度
        ⚙️ 访问模式：服务器网络
        📖 阅读至：第一章 陨落的天才
        ❇️───────❇️───────❇️
        📚 最新章节： 《某某传》番外（下）
        ⏳ 更新时间： 2018-09-19 12:21:32
        📝 书籍字数： 532万
        🚩 书籍状态： 完结
        ‎
        📖 书籍简介：
        这里是属于斗气的世界，没有花俏艳丽的魔法。
        新书等级制度：斗者，斗师，大斗师，斗灵。
    """.trimIndent().replace("\n", "<br>")

    @Test
    fun formatIntroText_dropsSourceStatusPanel() {
        assertEquals(
            "　　这里是属于斗气的世界，没有花俏艳丽的魔法。\n　　新书等级制度：斗者，斗师，大斗师，斗灵。",
            HtmlFormatter.formatIntroText(aggregatedSourceIntro)
        )
    }

    @Test
    fun formatDisplayText_keepsSourceStatusPanel() {
        val result = HtmlFormatter.formatDisplayText(aggregatedSourceIntro)

        assertTrue(result.contains("当前服务"))
        assertTrue(result.contains("点击右上角"))
    }

    @Test
    fun formatIntroText_keepsIconLineWithoutLabel() {
        assertEquals(
            "　　🔥 这本书已经完结了, 放心入坑",
            HtmlFormatter.formatIntroText("🔥 这本书已经完结了, 放心入坑")
        )
    }

    @Test
    fun formatIntroText_keepsLongTextAfterIconLabel() {
        val long = "本书讲述了一个少年从家族没落到重回巅峰的故事, 其中有热血也有温情, 值得一读再读。"
        assertTrue(HtmlFormatter.formatIntroText("📖 简介：$long").contains(long))
    }
}
