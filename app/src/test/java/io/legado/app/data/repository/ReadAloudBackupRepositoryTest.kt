package io.legado.app.data.repository

import android.app.Application
import io.legado.app.data.entities.BookVoiceBindingEntity
import io.legado.app.data.entities.CastCharacter
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 备份快照往返：写出的每张表必须能被读回来，否则换机后就是"备份里有、恢复后没有"。
 *
 * 这里覆盖朗读链路里最容易被换机丢掉、且无法再生的四类数据：音色、书籍绑定、配音角色、
 * 已下载记录。其余表的查询同样由 Room 在编译期校验，且共用同一套 snapshot/restore 路径。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadAloudBackupRepositoryTest {

    private lateinit var fixture: InMemoryAppDatabaseFixture
    private val db get() = fixture.database
    private val bookUrl = "https://example.com/book/1"

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        fixture = InMemoryAppDatabaseFixture(app)
    }

    @After fun tearDown() {
        fixture.close()
    }

    private suspend fun seed(repository: ReadAloudBackupRepository) {
        val database = db
        database.readAloudVoiceDao.upsertVoice(
            ReadAloudVoiceEntity(
                id = "voice-1", engineType = "cloud", engineId = "mimo",
                speakerId = "s1", displayName = "音色一",
            ),
        )
        database.readAloudVoiceDao.upsertBinding(
            BookVoiceBindingEntity(
                bookUrl = bookUrl, subjectType = "book", subjectId = "default", voiceId = "voice-1",
            ),
        )
        database.castCharacterDao.insertIgnore(
            CastCharacter(id = "cast-1", bookUrl = bookUrl, name = "甲", poolLabel = "默认", voiceId = "voice-1"),
        )
        database.readAloudAudioDownloadDao.upsert(
            ReadAloudAudioDownload(bookUrl = bookUrl, chapterIndex = 3, title = "第三章"),
        )
        repository.snapshot()
    }

    @Test fun `快照往返后四张表逐条一致`() = runBlocking {
        val first = ReadAloudBackupRepository(db)
        seed(first)

        val snapshot = first.snapshot()
        assertEquals(1, snapshot.voices.size)
        assertEquals(1, snapshot.bindings.size)
        assertEquals(1, snapshot.castCharacters.size)
        assertEquals(1, snapshot.downloads.size)

        // 换机：关掉当前库，在全新库里恢复这份快照。
        fixture.close()
        fixture = InMemoryAppDatabaseFixture(RuntimeEnvironment.getApplication())
        val second = ReadAloudBackupRepository(db)
        second.restore(snapshot)

        val restored = second.snapshot()
        assertEquals(snapshot.voices, restored.voices)
        assertEquals(snapshot.bindings, restored.bindings)
        assertEquals(snapshot.castCharacters, restored.castCharacters)
        assertEquals(snapshot.downloads, restored.downloads)
    }

    @Test fun `同一份快照恢复两次不产生重复行`() = runBlocking {
        val repository = ReadAloudBackupRepository(db)
        seed(repository)
        val snapshot = repository.snapshot()

        repository.restore(snapshot)
        repository.restore(snapshot)

        val after = repository.snapshot()
        assertEquals(1, after.voices.size)
        assertEquals(1, after.bindings.size)
        assertEquals(1, after.castCharacters.size)
        assertEquals(1, after.downloads.size)
    }
}
