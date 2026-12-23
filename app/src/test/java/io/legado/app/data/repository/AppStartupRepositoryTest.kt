package io.legado.app.data.repository

import android.app.Application
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 启动维护不只清临时书，也要对账下载记录：音频被系统清理或换机恢复缺文件时，
 * 没打开过下载面板的书也应在启动后被修正，而不是一直显示“已下载”。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class AppStartupRepositoryTest {

    @Test
    fun `startup maintenance reconciles dangling audio download records`() {
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        InMemoryAppDatabaseFixture(app).use { fixture ->
            val bookUrl = "local:startup-reconcile"
            runBlocking {
                fixture.database.readAloudAudioDownloadDao.upsert(
                    ReadAloudAudioDownload(
                        bookUrl = bookUrl,
                        chapterIndex = 0,
                        title = "第1章",
                        files = "missing",
                        expectedSentenceCount = 1,
                    )
                )
                assertTrue(fixture.database.readAloudAudioDownloadDao.all().isNotEmpty())

                AppStartupRepository(fixture.database).deleteNotShelfBooks()

                assertTrue(fixture.database.readAloudAudioDownloadDao.all().isEmpty())
            }
        }
    }
}