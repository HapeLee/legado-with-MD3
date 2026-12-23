package io.legado.app.help.readaloud.playback

import io.legado.app.data.entities.ReadAloudAudioDownload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 下载记录的两个新列（总字节 / 总时长）。
 *
 * 旧记录读回来必须是 0 而不是崩，所以默认值要钉住；总字节按目录里真实存在的文件算，
 * 文件被外部删掉后差额要从这里体现出来，缺失的文件不能抛。
 */
class ReadAloudAudioStoreTotalsTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `旧记录的两个新列默认为零`() {
        val row = ReadAloudAudioDownload(
            bookUrl = "book",
            chapterIndex = 0,
            title = "第一章",
            files = "a,b",
            expectedSentenceCount = 2,
        )

        assertEquals(0L, row.totalBytes)
        assertEquals(0L, row.totalDurationMs)
        assertEquals(2, row.sentenceCount)
        assertTrue(row.isComplete)
    }

    @Test
    fun `总字节按真实文件累加`() {
        val first = folder.newFile("a.mp3").apply { writeBytes(ByteArray(1000)) }
        val second = folder.newFile("b.mp3").apply { writeBytes(ByteArray(2500)) }

        assertEquals(3500L, audioBytesOf(listOf(first, second)))
    }

    @Test
    fun `缺失文件按零计也不抛`() {
        val present = folder.newFile("c.mp3").apply { writeBytes(ByteArray(400)) }
        val missing = File(folder.root, "gone.mp3")

        assertEquals(400L, audioBytesOf(listOf(present, missing)))
        assertEquals(0L, audioBytesOf(listOf(missing)))
        assertEquals(0L, audioBytesOf(emptyList()))
    }

    @Test
    fun `空文件不被旧口径当成已下载`() {
        val empty = folder.newFile("d.mp3")
        val row = ReadAloudAudioDownload(
            bookUrl = "book",
            chapterIndex = 1,
            title = "第二章",
            files = "d",
            expectedSentenceCount = 1,
            totalBytes = audioBytesOf(listOf(empty)),
        )

        assertEquals(0L, row.totalBytes)
        assertEquals(1, row.sentenceCount)
        assertFalse(empty.length() > 0L)
    }
}
