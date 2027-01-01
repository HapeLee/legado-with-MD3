package io.legado.app.model.localBook

import android.app.Application
import android.os.ParcelFileDescriptor
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.exception.TocEmptyException
import io.legado.app.lib.mobi.MobiBook
import io.legado.app.lib.mobi.MobiReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files

/** 用自造的最小 KF6 MOBI 走真实 PDB/MobiReader 路径，验证页序、封面追加与章节分支。 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LocalMobiMangaExtractionTest {

    private val jpg0 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + "zero".toByteArray()
    private val png1 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + "one".toByteArray()
    private val jpg2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + "two".toByteArray()

    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
    }

    @Test
    fun `extract pages keeps references duplicates and appends unreferenced cover`() {
        val dir = Files.createTempDirectory("mobi-extract").toFile()
        try {
            val file = File(dir, "comic.mobi")
            // 正文引用顺序：resource1 -> resource0 -> resource1(重复)；resource2 是未引用的封面图
            file.writeBytes(buildMobi(resources = listOf(jpg0, png1, jpg2), includeExth = true, exthNumResources = 3))
            val book = mobiBook(file)
            val pages = LocalMobiManga.extractPages(book, File(dir, "pages"))
            assertEquals(listOf("0001.png", "0002.jpg", "0003.png", "0004.jpg"), pages.map { it.name })
            assertArrayEquals(png1, pages[0].readBytes())
            assertArrayEquals(jpg0, pages[1].readBytes())
            assertArrayEquals(png1, pages[2].readBytes())
            assertArrayEquals(jpg2, pages[3].readBytes())

            val chapters = LocalMangaFiles.chapters(book)
            assertEquals(1, chapters.size)
            assertEquals("local-manga://chapter/v2/0", chapters.single().url)
            assertEquals("Comic", chapters.single().title)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `empty mobi has no image chapters`() {
        val dir = Files.createTempDirectory("mobi-empty").toFile()
        try {
            val file = File(dir, "empty.mobi")
            file.writeBytes(buildMobi(resources = emptyList(), includeExth = false, exthNumResources = 0))
            val book = mobiBook(file)
            assertThrows(TocEmptyException::class.java) { LocalMangaFiles.chapters(book) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `resource count prefers exth and falls back to available records`() {
        val dir = Files.createTempDirectory("mobi-count").toFile()
        try {
            val extra = (3..4).map { i -> jpg0 + "extra$i".toByteArray() }
            val fiveResources = listOf(jpg0, png1, jpg2) + extra
            val withExth = File(dir, "exth.mobi")
            withExth.writeBytes(buildMobi(resources = fiveResources, includeExth = true, exthNumResources = 3))
            assertEquals(3, withBook(openBook(withExth)) { it.resourceCount() })

            val noExth = File(dir, "no-exth.mobi")
            noExth.writeBytes(buildMobi(resources = fiveResources, includeExth = false, exthNumResources = 0))
            assertEquals(5, withBook(openBook(noExth)) { it.resourceCount() })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun mobiBook(file: File) = Book(
        name = "Comic",
        type = BookType.local or BookType.image,
        bookUrl = file.absolutePath,
        originName = "comic.mobi",
    )

    private fun <T> withBook(book: MobiBook, block: (MobiBook) -> T): T = try {
        block(book)
    } finally {
        runCatching { book.close() }
    }

    private fun openBook(file: File): MobiBook {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return MobiReader().readMobi(pfd)
    }

    private fun buildMobi(
        resources: List<ByteArray>,
        includeExth: Boolean,
        exthNumResources: Int,
    ): ByteArray {
        val html = "<mbp:pagebreak/><html><body>" +
            "<img recindex=\"00002\"/><img recindex=\"00001\"/><img recindex=\"00002\"/>" +
            "</body></html>"
        val records = listOf(buildRecord0(includeExth, exthNumResources), html.toByteArray(Charsets.US_ASCII)) + resources
        val headerSize = 78 + records.size * 8
        val header = ByteArray(headerSize)
        val buffer = ByteBuffer.wrap(header)
        "test".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        "BOOK".toByteArray(Charsets.US_ASCII).copyInto(header, 60)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(header, 64)
        buffer.putShort(76, records.size.toShort())
        var offset = headerSize
        records.forEachIndexed { index, record ->
            buffer.putInt(78 + index * 8, offset)
            offset += record.size
        }
        val out = ByteArrayOutputStream()
        out.write(header)
        records.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun buildRecord0(includeExth: Boolean, exthNumResources: Int): ByteArray {
        val title = "Comic".toByteArray(Charsets.UTF_8)
        val titleOffset = 320
        val record = ByteArray(titleOffset + title.size + 8)
        val buffer = ByteBuffer.wrap(record)
        buffer.putShort(0, 1) // PalmDOC compression: plain
        buffer.putShort(8, 1) // text record count
        buffer.putShort(10, 4096)
        buffer.putShort(12, 0)
        "MOBI".toByteArray(Charsets.US_ASCII).copyInto(record, 16)
        buffer.putInt(20, 232) // MOBI header length
        buffer.putInt(24, 2)
        buffer.putInt(28, 65001)
        buffer.putInt(32, 123)
        buffer.putInt(36, 6) // KF6
        buffer.putInt(84, titleOffset)
        buffer.putInt(88, title.size)
        record[94] = 0
        record[95] = 9
        buffer.putInt(108, 2) // resourceStart: records 0/1 are header+text
        buffer.putInt(112, 0)
        buffer.putInt(116, 0)
        buffer.putInt(128, if (includeExth) 64 else 0)
        buffer.putInt(240, 0)
        buffer.putInt(244, -1) // no INDX
        title.copyInto(record, titleOffset)
        if (includeExth) {
            val start = 16 + 232
            "EXTH".toByteArray(Charsets.US_ASCII).copyInto(record, start)
            val records = listOf(125 to exthNumResources, 201 to 0)
            buffer.putInt(start + 4, 12 + records.size * 12)
            buffer.putInt(start + 8, records.size)
            var pos = start + 12
            records.forEach { (type, value) ->
                buffer.putInt(pos, type)
                buffer.putInt(pos + 4, 12)
                buffer.putInt(pos + 8, value)
                pos += 12
            }
        }
        return record
    }
}
