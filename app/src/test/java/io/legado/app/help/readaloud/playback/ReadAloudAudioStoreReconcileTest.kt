package io.legado.app.help.readaloud.playback

import android.app.Application
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.utils.MD5Utils
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 下载区与记录的四个对账方向。
 *
 * 判「还算不算下载好」的口径必须与 `downloadedFile` 一致：存在、非空、不是无声占位。
 * 只看记录不看盘，列表会显示一批其实已经没了的章；只看盘不看记录，删除漏下的文件永远不回收。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class ReadAloudAudioStoreReconcileTest {

    private val bookUrl = "local:reconcile"

    private fun dirOf(app: Application, url: String = bookUrl): File =
        File(app.filesDir, "readAloudAudio" + File.separator + MD5Utils.md5Encode16(url))
            .apply { mkdirs() }

    private fun recordOf(
        chapterIndex: Int,
        files: String,
        expected: Int,
        url: String = bookUrl,
    ) = ReadAloudAudioDownload(
        bookUrl = url,
        chapterIndex = chapterIndex,
        title = "第${chapterIndex + 1}章",
        files = files,
        expectedSentenceCount = expected,
        totalBytes = files.split(',').size * 500L,
    )

    @Test
    fun `记录点名但文件已经不在的句子被剔除`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val previousProbe = ReadAloudAudioStore.durationProbe
        ReadAloudAudioStore.durationProbe = { file -> if (file.isFile) 1200L else 0L }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            try {
                val dir = dirOf(app)
                File(dir, "s1.mp3").writeBytes(ByteArray(500))
                File(dir, "s2.mp3").writeBytes(ByteArray(500))
                runBlocking { fixture.database.readAloudAudioDownloadDao.upsert(recordOf(0, "s1,s2", 2)) }

                File(dir, "s2.mp3").delete()
                val result = runBlocking { ReadAloudAudioStore.reconcile(bookUrl) }

                assertEquals(1, result.missingFiles)
                assertEquals(1, result.repairedRecords)
                val row = runBlocking { fixture.database.readAloudAudioDownloadDao.getOne(bookUrl, 0) }
                assertEquals("s1", row!!.files)
                // 预期句数代表「本该几句」，缺句就该显示未下完
                assertEquals(2, row.expectedSentenceCount)
                assertFalse(row.isComplete)
                assertEquals(500L, row.totalBytes)
                assertEquals(1200L, row.totalDurationMs)
            } finally {
                ReadAloudAudioStore.durationProbe = previousProbe
            }
        }
    }

    @Test
    fun `盘上有但没有任何记录认领的音频被删掉`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val dir = dirOf(app)
            File(dir, "s1.mp3").writeBytes(ByteArray(500))
            File(dir, "orphan.mp3").writeBytes(ByteArray(700))
            runBlocking { fixture.database.readAloudAudioDownloadDao.upsert(recordOf(0, "s1", 1)) }

            val result = runBlocking { ReadAloudAudioStore.reconcile(bookUrl, orphanGraceMs = 0L) }

            assertEquals(1, result.orphanFiles)
            assertEquals(700L, result.removedBytes)
            assertFalse(File(dir, "orphan.mp3").exists())
            assertTrue(File(dir, "s1.mp3").isFile)
            val row = runBlocking { fixture.database.readAloudAudioDownloadDao.getOne(bookUrl, 0) }
            assertEquals(1, row!!.sentenceCount)
        }
    }

    @Test
    fun `下载进行中对账不删孤儿和半截文件`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val dir = dirOf(app)
            File(dir, "s1.mp3").writeBytes(ByteArray(500))
            File(dir, "orphan.mp3").writeBytes(ByteArray(700))
            File(dir, "half.part").writeBytes(ByteArray(120))
            runBlocking { fixture.database.readAloudAudioDownloadDao.upsert(recordOf(0, "s1", 1)) }

            ReadAloudAudioStore.updateProgress { it.copy(running = true) }
            try {
                val result = runBlocking { ReadAloudAudioStore.reconcile(bookUrl, orphanGraceMs = 0L) }

                assertEquals(0, result.orphanFiles)
                assertEquals(0, result.partFiles)
                assertTrue(File(dir, "orphan.mp3").isFile)
                assertTrue(File(dir, "half.part").isFile)
                assertTrue(File(dir, "s1.mp3").isFile)
            } finally {
                ReadAloudAudioStore.finishProgress()
            }
        }
    }

    @Test
    fun `半截文件一律删掉，不管保留期设置`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val dir = dirOf(app)
            File(dir, "s1.mp3").writeBytes(ByteArray(500))
            File(dir, "half.part").writeBytes(ByteArray(120))
            runBlocking { fixture.database.readAloudAudioDownloadDao.upsert(recordOf(0, "s1", 1)) }

            val result = runBlocking { ReadAloudAudioStore.reconcile(bookUrl) }

            assertEquals(1, result.partFiles)
            assertFalse(File(dir, "half.part").exists())
            assertTrue(File(dir, "s1.mp3").isFile)
        }
    }

    @Test
    fun `目录整个消失时记录作废`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            runBlocking { fixture.database.readAloudAudioDownloadDao.upsert(recordOf(0, "s1", 1)) }

            val result = runBlocking { ReadAloudAudioStore.reconcile(bookUrl) }

            assertEquals(1, result.droppedRecords)
            assertNull(runBlocking { fixture.database.readAloudAudioDownloadDao.getOne(bookUrl, 0) })
        }
    }

    @Test
    fun `全量对账逐个修正所有有记录的书，不只第一本`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        val otherUrl = "local:reconcile-other"
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val dir = dirOf(app)
            File(dir, "s1.mp3").writeBytes(ByteArray(500))
            runBlocking {
                fixture.database.readAloudAudioDownloadDao.upsert(recordOf(0, "s1", 1))
                // 第二本书目录整个缺失，记录悬空
                fixture.database.readAloudAudioDownloadDao.upsert(
                    recordOf(0, "missing", 1, url = otherUrl)
                )
            }

            val result = runBlocking { ReadAloudAudioStore.reconcileAll() }

            assertEquals(1, result.droppedRecords)
            assertTrue(File(dir, "s1.mp3").isFile)
            assertTrue(
                runBlocking {
                    fixture.database.readAloudAudioDownloadDao.getForBook(bookUrl).size
                } == 1
            )
            assertTrue(
                runBlocking {
                    fixture.database.readAloudAudioDownloadDao.getForBook(otherUrl).isEmpty()
                }
            )
        }
    }

    @Test
    fun `全都对得上时对账不改任何东西`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val dir = dirOf(app)
            File(dir, "s1.mp3").writeBytes(ByteArray(500))
            runBlocking { fixture.database.readAloudAudioDownloadDao.upsert(recordOf(0, "s1", 1)) }

            val result = runBlocking { ReadAloudAudioStore.reconcile(bookUrl) }

            assertFalse(result.changed)
            assertTrue(File(dir, "s1.mp3").isFile)
        }
    }
}
