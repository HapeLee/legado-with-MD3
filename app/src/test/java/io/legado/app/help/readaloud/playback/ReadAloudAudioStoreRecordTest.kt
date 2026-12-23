package io.legado.app.help.readaloud.playback

import android.app.Application
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.utils.MD5Utils
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 下载记录落库时要把总字节与总时长一起写进去。
 *
 * 时长探测换成确定性桩：Robolectric 不解码音频，真探测只会得到 0，验不出写入链路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class ReadAloudAudioStoreRecordTest {

    @Test
    fun `record 把总字节与总时长写进记录`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val bookUrl = "local:record-totals"
            val dir = File(
                app.filesDir,
                "readAloudAudio" + File.separator + MD5Utils.md5Encode16(bookUrl),
            ).apply { mkdirs() }
            File(dir, "s1.mp3").writeBytes(ByteArray(900))
            File(dir, "s2.mp3").writeBytes(ByteArray(1100))
            // 清单里点名但盘上没有的句子按 0 计
            File(dir, "s3.mp3").delete()

            val previousProbe = ReadAloudAudioStore.durationProbe
            ReadAloudAudioStore.durationProbe = { file -> if (file.isFile) 2500L else 0L }
            try {
                runBlocking {
                    ReadAloudAudioStore.record(
                        bookUrl = bookUrl,
                        chapterIndex = 0,
                        title = "第一章",
                        files = listOf("s1", "s2", "s3"),
                        totalSentences = 3,
                    )
                }

                val row = runBlocking {
                    fixture.database.readAloudAudioDownloadDao.getOne(bookUrl, 0)
                }
                assertNotNull(row)
                assertEquals(2000L, row!!.totalBytes)
                assertEquals(5000L, row.totalDurationMs)
            } finally {
                ReadAloudAudioStore.durationProbe = previousProbe
            }
        }
    }
}
