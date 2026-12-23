package io.legado.app.domain.usecase

import android.app.Application
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.utils.MD5Utils
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class ReadAloudAudioDownloadUseCaseTest {

    private val bookUrl = "local:audio-download-usecase"

    private fun recordOf(chapterIndex: Int = 0, files: String = "s1") = ReadAloudAudioDownload(
        bookUrl = bookUrl,
        chapterIndex = chapterIndex,
        title = "第${chapterIndex + 1}章",
        files = files,
        expectedSentenceCount = files.split(',').size,
        totalBytes = files.split(',').size * 500L,
    )

    @Test
    fun `load 对账后返回列表 delete 清掉记录和音频`() = runBlocking {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val dir = File(
                app.filesDir,
                "readAloudAudio" + File.separator + MD5Utils.md5Encode16(bookUrl),
            ).apply { mkdirs() }
            File(dir, "s1.mp3").writeBytes(ByteArray(500))
            fixture.database.readAloudAudioDownloadDao.upsert(recordOf())

            val useCase = ReadAloudAudioDownloadUseCase()

            assertEquals(1, useCase.load(bookUrl).size)
            assertEquals(1, useCase.delete(bookUrl, 0))
            assertTrue(useCase.load(bookUrl).isEmpty())
            assertFalse(File(dir, "s1.mp3").exists())
        }
    }

    @Test
    fun `下载进行中 load 跳过对账`() = runBlocking {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            // 记录指向不存在的文件：若执行对账记录会被剔除，跳过对账则应原样返回
            fixture.database.readAloudAudioDownloadDao.upsert(recordOf())

            ReadAloudAudioStore.updateProgress { it.copy(running = true) }
            try {
                val rows = ReadAloudAudioDownloadUseCase().load(bookUrl)

                assertEquals(1, rows.size)
            } finally {
                ReadAloudAudioStore.finishProgress()
            }
        }
    }
}