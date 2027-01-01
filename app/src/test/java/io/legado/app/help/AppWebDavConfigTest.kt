package io.legado.app.help

import io.legado.app.help.AppWebDav.AppliedWebDavConfig
import io.legado.app.lib.webdav.isWebDavCollection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWebDavConfigTest {

    @Test
    fun `空地址使用坚果云且空目录不多加斜杠`() {
        val config = AppliedWebDavConfig("  ", "reader", "secret", " /// ")
        assertEquals("https://dav.jianguoyun.com/dav/", config.rootUrl)
        assertEquals("https://dav.jianguoyun.com/dav/legado/", config.copy(dir = "/legado/").rootUrl)
    }

    @Test
    fun `自定义地址和子目录只清理边界并保留层级`() {
        val config = AppliedWebDavConfig(" https://example.org/dav/// ", "reader", "secret", " //a/b// ")
        assertEquals("https://example.org/dav/a/b/", config.rootUrl)
        val noDir = config.copy(url = "https://example.org/dav", dir = "")
        assertEquals("https://example.org/dav/", noDir.rootUrl)
    }

    @Test
    fun `初始化和读写使用相同的书籍进度和背景目录`() {
        val config = AppliedWebDavConfig("https://example.org", "reader", "secret", "legado")
        val root = "https://example.org/legado/"
        assertEquals(root, config.root().path)
        assertEquals(root + "books/", config.books().path)
        assertEquals(root + "bookProgress/", config.progress().path)
        assertEquals(root + "background/", config.background().path)
        assertEquals(config.books().path + "book.txt", config.books("book.txt").path)
        assertEquals(config.progress().path + "book.json", config.progress("book.json").path)
        assertEquals(config.background().path + "bg.jpg", config.background("bg.jpg").path)
    }

    @Test
    fun `编辑配置后同批请求仍按原地址和原授权构造`() {
        val original = AppliedWebDavConfig("https://a.example.org", "first", "one", "old")
        val first = original.background()
        val edited = original.copy(
            url = "https://b.example.org", account = "second", password = "two", dir = "new"
        )
        val next = edited.root("backup.zip")
        assertEquals("https://b.example.org/new/backup.zip", next.path)
        assertEquals("second", next.authorization.username)
        assertEquals("two", next.authorization.password)

        val backup = original.root("backup.zip")
        assertEquals("https://a.example.org/old/backup.zip", backup.path)
        assertEquals("first", backup.authorization.username)
        assertSame(first.authorization, backup.authorization)
        assertSame(first.authorization, original.progress("book.json").authorization)
        assertSame(first.authorization, original.books("book.txt").authorization)
    }

    @Test
    fun `仅更换密码也会使旧配置失效且日志不包含登录信息`() {
        val source = AppliedWebDavConfig("https://example.org/", "reader", "secret", "legado")
        assertNotEquals(source, source.copy(password = "changed"))
        assertFalse(source.toString().contains("reader"))
        assertFalse(source.toString().contains("secret"))
    }

    @Test
    fun `规范化后等价的地址和目录视为相同配置`() {
        val defaultEmpty = AppliedWebDavConfig("", "reader", "secret", " /// ")
        val defaultExplicit = AppliedWebDavConfig(" https://dav.jianguoyun.com/dav/// ", "reader", "secret", "")
        assertEquals(defaultEmpty, defaultExplicit)
        assertEquals(defaultEmpty.hashCode(), defaultExplicit.hashCode())

        val trimmed = AppliedWebDavConfig(" https://example.org/dav/// ", "reader", "secret", " /legado/ ")
        val canonical = AppliedWebDavConfig("https://example.org/dav", "reader", "secret", "legado")
        assertEquals(trimmed, canonical)
        assertEquals(trimmed.hashCode(), canonical.hashCode())

        assertNotEquals(canonical, canonical.copy(dir = "other"))
        assertNotEquals(canonical, canonical.copy(account = "other"))
        assertNotEquals(canonical, canonical.copy(url = "not-a-url"))
    }

    @Test
    fun `空白账号或空密码不能初始化`() {
        val config = AppliedWebDavConfig("", "reader", "secret", "")
        assertFalse(config.copy(account = "   ").isConfigured)
        assertFalse(config.copy(password = "").isConfigured)
    }

    @Test
    fun `目录探测兼容前缀和默认命名空间`() {
        assertTrue(isWebDavCollection(directoryResponse))
        val unprefixed = directoryResponse.replace("xmlns:d", "xmlns").replace("d:", "")
        assertTrue(isWebDavCollection(unprefixed))
    }

    @Test
    fun `目录探测兼容同一响应内混用的命名空间前缀`() {
        val mixed = directoryResponse.replace(
            """<d:multistatus xmlns:d="DAV:">""",
            """<multistatus xmlns="DAV:" xmlns:D="DAV:" xmlns:d="DAV:">""",
        ).replace("</d:multistatus>", "</multistatus>")
        assertTrue(isWebDavCollection(mixed))
        val mixedPrefix = directoryResponse.replace(
            """<d:multistatus xmlns:d="DAV:">""",
            """<D:multistatus xmlns:D="DAV:" xmlns:d="DAV:">""",
        ).replace("</d:multistatus>", "</D:multistatus>")
        assertTrue(isWebDavCollection(mixedPrefix))
    }

    @Test
    fun `目录探测跳过非目录条目并兼容状态码空白`() {
        val fileResponse = """
            <d:response>
              <d:href>/legado/a.txt</d:href>
              <d:propstat>
                <d:prop><d:resourcetype/></d:prop>
                <d:status>HTTP/1.1 200 OK</d:status>
              </d:propstat>
            </d:response>
        """.trimIndent()
        val withSibling = directoryResponse
            .replace("<d:response>", "$fileResponse\n<d:response>")
            .replace("HTTP/1.1 200 OK", "HTTP/1.1  200 OK")
        assertTrue(isWebDavCollection(withSibling))
    }

    @Test
    fun `登录页和空响应不能当作有效目录`() {
        assertFalse(isWebDavCollection(""))
        assertFalse(isWebDavCollection("<html><body>Login</body></html>"))
        assertFalse(isWebDavCollection(directoryResponse.replace("DAV:", "other")))
        assertFalse(isWebDavCollection(directoryResponse.replace("<d:collection/>", "")))
    }

    @Test
    fun `多状态响应必须在成功的属性组内返回目录类型`() {
        val denied = directoryResponse.replace("200 OK", "403 Forbidden")
        assertFalse(isWebDavCollection(denied))
        val unrelated = "<d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status></d:propstat>"
        assertFalse(isWebDavCollection(denied.replace("</d:response>", unrelated + "</d:response>")))
    }

    private val directoryResponse = """
        <d:multistatus xmlns:d="DAV:">
          <d:response>
            <d:href>/legado/</d:href>
            <d:propstat>
              <d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
              <d:status>HTTP/1.1 200 OK</d:status>
            </d:propstat>
          </d:response>
        </d:multistatus>
    """.trimIndent()
}
