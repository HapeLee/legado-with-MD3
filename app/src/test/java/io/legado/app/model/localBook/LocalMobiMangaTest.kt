package io.legado.app.model.localBook

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.isLocalManga
import io.legado.app.help.book.isLocalMobiManga
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMobiMangaTest {

    @Test
    fun `recindex refs keep document order and repeated page refs`() {
        val html = """
            <div><img recindex="00003"/><img recindex="00001"/><img src="x" recindex="00003"/></div>
            <p><img recindex="00002"/></p>
        """.trimIndent()
        // recindex 从 1 开始，转换成 0-based 资源下标；重复引用按出现次数成页
        assertEquals(listOf(2, 0, 2, 1), LocalMobiManga.parseImageRefs(html))
    }

    @Test
    fun `unreferenced image resources append after referenced pages`() {
        // 引用页 [1, 0, 1] 在前，未引用的封面/EXTH/CSS 图片 2 追加在末尾
        assertEquals(listOf(1, 0, 1, 2), LocalMobiManga.mergeImageIndices(listOf(1, 0, 1), listOf(0, 1, 2)))
        assertEquals(listOf(0, 1, 2), LocalMobiManga.mergeImageIndices(emptyList(), listOf(0, 1, 2)))
    }

    @Test
    fun `stale local manga toc detects chapters outside local manga protocol`() {
        fun chapter(url: String) = BookChapter(url = url, title = "c", bookUrl = "/books/a.mobi", index = 0)
        assertTrue(hasStaleLocalMangaToc(listOf(chapter("txt-chapter-1"))))
        assertTrue(hasStaleLocalMangaToc(listOf(chapter("local-manga://chapter/v2/0"), chapter("old-text"))))
        assertFalse(hasStaleLocalMangaToc(listOf(chapter("local-manga://chapter/v2/0"))))
        assertFalse(hasStaleLocalMangaToc(listOf(chapter(LEGACY_FLAT_MANGA_CHAPTER_URL))))
        assertFalse(hasStaleLocalMangaToc(emptyList()))
    }

    @Test
    fun `kindle embed refs in img and svg image tags use base32 resource ids`() {
        val html = """
            <svg><image xlink:href="kindle:embed:0002?mime=image/jpeg"/></svg>
            <img src="kindle:embed:000A"/>
        """.trimIndent()
        // base32: 0002 -> 2 -> 下标 1；000A -> 10 -> 下标 9
        assertEquals(listOf(1, 9), LocalMobiManga.parseImageRefs(html))
    }

    @Test
    fun `non image tags and css urls are ignored`() {
        val html = """
            <style>.page { background-image: url("kindle:embed:0001"); }</style>
            <a href="kindle:embed:0002">link</a>
            <p>recindex="00003"</p>
        """.trimIndent()
        assertTrue(LocalMobiManga.parseImageRefs(html).isEmpty())
    }

    @Test
    fun `image magic detection`() {
        assertEquals(
            "jpg",
            LocalMobiManga.imageExtension(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())),
        )
        assertEquals(
            "png",
            LocalMobiManga.imageExtension(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00),
            ),
        )
        assertEquals("gif", LocalMobiManga.imageExtension("GIF89a".toByteArray(Charsets.ISO_8859_1)))
        assertEquals(
            "webp",
            LocalMobiManga.imageExtension("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1)),
        )
        assertEquals("bmp", LocalMobiManga.imageExtension("BM\u0000\u0000".toByteArray(Charsets.ISO_8859_1)))
        assertNull(LocalMobiManga.imageExtension("not an image".toByteArray(Charsets.ISO_8859_1)))
        assertNull(LocalMobiManga.imageExtension(ByteArray(0)))
    }

    @Test
    fun `mobi only counts as local manga when its type is image`() {
        val mobiImage = Book(
            type = BookType.local or BookType.image,
            bookUrl = "/books/a.mobi",
            originName = "a.mobi",
        )
        assertTrue(mobiImage.isLocalMobiManga)
        assertTrue(mobiImage.isLocalManga)
        assertFalse(mobiImage.copy(type = BookType.local or BookType.text).isLocalMobiManga)
        assertFalse(mobiImage.copy(type = BookType.text).isLocalMobiManga)
        assertFalse(mobiImage.copy(originName = "a.epub").isLocalMobiManga)
        assertTrue(
            mobiImage.copy(originName = "a.azw3").isLocalMobiManga,
        )
    }
}
