package io.legado.app.data.repository

import android.app.Application
import io.legado.app.data.entities.CastCharacter
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.domain.model.readaloud.BookVoiceBinding
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.usecase.SyncHttpTtsCatalogUseCase
import io.legado.app.domain.usecase.SyncReadAloudVoicesUseCase
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.utils.MD5Utils
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 删除音色后，直接引用它的书籍绑定/配音角色不仅清引用，也要回收按旧音色键落盘的下载区副本，
 * 避免界面继续显示“已下载”而播放时只能重新合成；其他书的下载不受影响。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class ReadAloudVoiceDeleteCleanupTest {

    private lateinit var app: Application
    private lateinit var fixture: InMemoryAppDatabaseFixture
    private lateinit var repository: ReadAloudVoiceRepository
    private var previousProbe: (File) -> Long = { 0L }

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        fixture = InMemoryAppDatabaseFixture(app)
        repository = ReadAloudVoiceRepository(fixture.database.readAloudVoiceDao, fixture.database)
        previousProbe = ReadAloudAudioStore.durationProbe
        ReadAloudAudioStore.durationProbe = { 0L }
        ReadAloudAudioStore.finishProgress()
    }

    @After
    fun tearDown() {
        ReadAloudAudioStore.durationProbe = previousProbe
        ReadAloudAudioStore.finishProgress()
        fixture.close()
    }

    @Test
    fun `删除音色时回收直接绑定书的下载副本与记录且不影响其他书`() = runBlocking {
        val db = fixture.database
        val voice = ReadAloudVoice(
            id = "v1", engineType = ReadAloudVoice.ENGINE_SYSTEM,
            engineId = "sys", speakerId = "s1", displayName = "待删音色",
        )
        val otherVoice = voice.copy(id = "v2", displayName = "其他音色")
        repository.upsertVoice(voice)
        repository.upsertVoice(otherVoice)

        repository.upsertBinding(
            BookVoiceBinding(
                bookUrl = "book-bound", subjectType = BookVoiceBinding.SUBJECT_NARRATOR,
                subjectId = BookVoiceBinding.SUBJECT_NARRATOR, voiceId = voice.id,
            )
        )
        repository.upsertBinding(
            BookVoiceBinding(
                bookUrl = "book-other", subjectType = BookVoiceBinding.SUBJECT_NARRATOR,
                subjectId = BookVoiceBinding.SUBJECT_NARRATOR, voiceId = otherVoice.id,
            )
        )
        db.castCharacterDao.insertIgnore(
            CastCharacter(
                id = "cast-1", bookUrl = "book-cast", name = "角色", poolLabel = "",
                voiceId = voice.id,
            )
        )

        seedDownload("book-bound")
        seedDownload("book-cast")
        seedDownload("book-other")

        repository.deleteVoice(voice)

        assertNull(db.readAloudVoiceDao.getVoice(voice.id))
        assertTrue(db.readAloudVoiceDao.getBindings("book-bound").isEmpty())
        assertEquals("", db.castCharacterDao.getById("cast-1")!!.voiceId)
        assertTrue("直接绑定书下载记录应清理", db.readAloudAudioDownloadDao.getForBook("book-bound").isEmpty())
        assertTrue("配音角色所属书下载记录应清理", db.readAloudAudioDownloadDao.getForBook("book-cast").isEmpty())
        assertFalse("直接绑定书下载目录应清理", dirOf("book-bound").exists())
        assertFalse("配音角色所属书下载目录应清理", dirOf("book-cast").exists())

        assertEquals(1, db.readAloudAudioDownloadDao.getForBook("book-other").size)
        assertTrue("未引用被删音色的书下载文件应保留", File(dirOf("book-other"), "s1.mp3").isFile)
        assertEquals("narrator", db.readAloudVoiceDao.getBindings("book-other").single().subjectType)
    }

    @Test
    fun `活跃下载中的书跳过音频目录清理`() = runBlocking {
        val db = fixture.database
        val voice = ReadAloudVoice(
            id = "v1", engineType = ReadAloudVoice.ENGINE_SYSTEM,
            engineId = "sys", speakerId = "s1", displayName = "待删音色",
        )
        repository.upsertVoice(voice)
        repository.upsertBinding(
            BookVoiceBinding(
                bookUrl = "book-active", subjectType = BookVoiceBinding.SUBJECT_NARRATOR,
                subjectId = BookVoiceBinding.SUBJECT_NARRATOR, voiceId = voice.id,
            )
        )
        seedDownload("book-active")
        ReadAloudAudioStore.beginDownload("book-active", 1)

        repository.deleteVoice(voice)

        assertNull(db.readAloudVoiceDao.getVoice(voice.id))
        assertTrue(db.readAloudVoiceDao.getBindings("book-active").isEmpty())
        assertEquals(1, db.readAloudAudioDownloadDao.getForBook("book-active").size)
        assertTrue(File(dirOf("book-active"), "s1.mp3").isFile)
    }

    @Test
    fun `删除没有任何音色的HTTP源不会触发空IN删除`() = runBlocking {
        val db = fixture.database
        val source = HttpTTS(id = 7, name = "空源", url = "http://127.0.0.1/empty")
        db.httpTTSDao.insert(source)
        val httpRepository = HttpTtsRepository(
            db.httpTTSDao,
            db,
            SyncHttpTtsCatalogUseCase(SyncReadAloudVoicesUseCase(repository)),
        )

        httpRepository.delete(source)

        assertNull(db.httpTTSDao.get(7))
    }

    private suspend fun seedDownload(bookUrl: String) {
        val dir = dirOf(bookUrl).apply { mkdirs() }
        File(dir, "s1.mp3").writeBytes(ByteArray(16))
        fixture.database.readAloudAudioDownloadDao.upsert(
            ReadAloudAudioDownload(
                bookUrl = bookUrl,
                chapterIndex = 0,
                title = "第1章",
                files = "s1",
                expectedSentenceCount = 1,
                totalBytes = 16,
            )
        )
    }

    private fun dirOf(bookUrl: String): File =
        File(app.filesDir, "readAloudAudio" + File.separator + MD5Utils.md5Encode16(bookUrl))
}