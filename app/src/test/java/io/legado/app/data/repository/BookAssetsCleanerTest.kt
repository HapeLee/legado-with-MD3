package io.legado.app.data.repository

import android.app.Application
import io.legado.app.data.entities.AiArtifact
import io.legado.app.data.entities.BgmSceneMark
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCastMemory
import io.legado.app.data.entities.BookCharacterEvent
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterRelation
import io.legado.app.data.entities.BookContentProcess
import io.legado.app.data.entities.BookKnowledgeEntry
import io.legado.app.data.entities.BookMarking
import io.legado.app.data.entities.BookOutlineNode
import io.legado.app.data.entities.BookVoiceBindingEntity
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.CastCharacter
import io.legado.app.data.entities.ChapterRoleAssignment
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 删书级联：同一个 `bookUrl` 重新导入后，不得继承上一本书的任何派生数据。
 *
 * 派生表的关联键全是 `bookUrl`，漏一张就是一类「新书里出现旧书的东西」：
 * 角色配错音、书签停在旧位置、语音分段命中错误章节。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BookAssetsCleanerTest {

    private lateinit var fixture: InMemoryAppDatabaseFixture
    private val db get() = fixture.database
    private val cleaner get() = BookAssetsCleaner(db)

    /** 删书入口：books 行与派生表由同一个事务负责，测试按真实调用链走这一层。 */
    private val repository get() = BookDomainRepositoryImpl(
        db.bookDao, db.bookChapterDao, db.bookSeriesDao, db, cleaner,
    )
    private val bookUrl = "https://example.com/book/1"
    private val otherBookUrl = "https://example.com/book/2"

    /** 带 bookUrl 的全部书级派生表，断言时逐张点名，避免漏表无声通过。 */
    private val bookScopedTables = listOf(
        "ai_artifacts",
        "bgm_scene_marks",
        "book_cast_memory",
        "book_content_processes",
        "book_character_profiles",
        "book_character_events",
        "book_character_relations",
        "book_knowledge_entries",
        "book_outline_nodes",
        "bookmarks",
        "book_marks",
        "cast_characters",
        "chapter_role_assignments",
        "chapter_speech_segments",
        "chapter_speech_analysis",
        "read_aloud_audio_downloads",
        "book_voice_bindings",
        "chapters",
    )

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        fixture = InMemoryAppDatabaseFixture(app)
    }

    @After fun tearDown() {
        fixture.close()
    }

    /** 用 SQL 数行：断言点与表名一一对应，不受各 DAO 查询签名变化影响。 */
    private fun rows(table: String, url: String): Int =
        db.query("select count(*) from $table where bookUrl = ?", arrayOf<Any>(url)).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private suspend fun seed(url: String, tag: String) {
        db.bookDao.insert(Book(bookUrl = url, name = "书名$tag"))
        db.bookChapterDao.insert(
            io.legado.app.data.entities.BookChapter(
                url = "$url/chapter-1",
                title = "第1章",
                bookUrl = url,
                index = 0,
            ),
        )
        db.bookKnowledgeDao.upsertCharacterProfile(
            BookCharacterProfile(id = "p-$tag", bookUrl = url, name = "角色$tag"),
        )
        db.bookKnowledgeDao.upsertCharacterEvent(
            BookCharacterEvent(id = "e-$tag", bookUrl = url, characterId = "p-$tag", content = "事件"),
        )
        db.bookKnowledgeDao.upsertCharacterRelation(
            BookCharacterRelation(
                id = "r-$tag", bookUrl = url, fromCharacterId = "p-$tag",
                toCharacterId = "p2-$tag", relationType = "friend",
            ),
        )
        db.bookKnowledgeDao.upsertKnowledgeEntry(
            BookKnowledgeEntry(id = "k-$tag", bookUrl = url, type = "rule", title = "设定", content = "内容"),
        )
        db.bookKnowledgeDao.upsertOutlineNode(
            BookOutlineNode(id = "o-$tag", bookUrl = url, nodeType = "arc", title = "卷", summary = "概要"),
        )
        db.bookmarkDao.insert(Bookmark(bookUrl = url, bookName = "书名$tag"))
        db.bookMarkingDao.upsert(BookMarking(id = "m-$tag", bookUrl = url, anchorJson = "{}"))
        db.bookContentProcessDao.upsert(
            BookContentProcess(
                id = "c-$tag", bookUrl = url, kind = "replace",
                anchorJson = "{}", actionJson = "{}",
            ),
        )
        db.aiArtifactDao.upsert(
            AiArtifact(
                id = "a-$tag", taskType = "summary", bookUrl = url,
                contentHash = "ch-$tag", promptHash = "ph-$tag", modelProfileId = "profile",
            ),
        )
        db.readAloudAudioDownloadDao.upsert(
            ReadAloudAudioDownload(bookUrl = url, chapterIndex = 1, title = "第1章"),
        )
        db.castCharacterDao.insertIgnore(
            CastCharacter(id = "cast-$tag", bookUrl = url, name = "角色$tag", poolLabel = "默认"),
        )
        db.chapterRoleAssignmentDao.upsert(
            ChapterRoleAssignment(
                bookUrl = url, chapterIndex = 1, quoteOrdinal = 0, characterId = "cast-$tag",
            ),
        )
        db.readAloudVoiceDao.upsertBinding(
            BookVoiceBindingEntity(
                bookUrl = url, subjectType = "book", subjectId = "default", voiceId = "voice-1",
            ),
        )
        db.bookCastMemoryDao.upsert(BookCastMemory(bookUrl = url, memory = "已配音色"))
        db.bgmSceneDao.put(
            BgmSceneMark(bookUrl = url, chapterIndex = 1, paragraphOrdinal = 0, poolName = "默认"),
        )
        db.chapterSpeechDao.upsertAnalysis(
            io.legado.app.data.entities.ChapterSpeechAnalysisEntity(
                id = "sa-$tag", bookUrl = url, chapterIndex = 1,
                contentHash = "h-$tag", resolverVersion = "v1",
            ),
        )
        db.chapterSpeechDao.upsertSegments(
            listOf(
                io.legado.app.data.entities.ChapterSpeechSegmentEntity(
                    id = "ss-$tag", analysisId = "sa-$tag", bookUrl = url, chapterIndex = 1,
                    paragraphIndex = 0, start = 0, end = 4, chapterPosition = 0,
                    text = "台词", roleType = "narrator", source = "rule",
                ),
            ),
        )
    }

    @Test fun `删书后书级派生表不留任何一行，且不碰其他书`() = runBlocking {
        seed(bookUrl, "1")
        seed(otherBookUrl, "2")

        repository.deleteBooks(setOf(bookUrl))

        assertNull(db.bookDao.getBook(bookUrl))
        bookScopedTables.forEach { table ->
            assertEquals("$table 仍有 $bookUrl 的残留", 0, rows(table, bookUrl))
        }

        assertNotNull(db.bookDao.getBook(otherBookUrl))
        bookScopedTables.forEach { table ->
            assertEquals("$table 被误删（$otherBookUrl）", 1, rows(table, otherBookUrl))
        }
    }

    @Test fun `中途失败整体回滚，不留半截删除`() = runBlocking {
        seed(bookUrl, "1")
        db.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_cast_delete BEFORE DELETE ON cast_characters
            BEGIN SELECT RAISE(ABORT, 'forced failure'); END
            """.trimIndent(),
        )

        val failed = runCatching { repository.deleteBooks(setOf(bookUrl)) }.isFailure

        assertEquals(true, failed)
        assertNotNull(db.bookDao.getBook(bookUrl))
        // 排在 cast_characters 之前的表也要一起回滚，不能留半截。
        assertEquals(1, rows("ai_artifacts", bookUrl))
        assertEquals(1, rows("book_character_profiles", bookUrl))
        assertEquals(1, rows("chapter_role_assignments", bookUrl))
    }

    @Test fun `删音色连带清池成员、角色音色与书籍绑定`() = runBlocking {
        val repository = ReadAloudVoiceRepository(db.readAloudVoiceDao, db)
        db.readAloudVoiceDao.upsertVoice(
            ReadAloudVoiceEntity(
                id = "voice-1", engineType = "system", engineId = "sys",
                speakerId = "s1", displayName = "音色一",
            ),
        )
        db.voicePoolDao.saveSlots(emptyList(), emptyList(), now = 1L)
        db.castCharacterDao.insertIgnore(
            CastCharacter(
                id = "cast-1", bookUrl = bookUrl, name = "甲",
                poolLabel = "默认", voiceId = "voice-1",
            ),
        )
        db.readAloudVoiceDao.upsertBinding(
            BookVoiceBindingEntity(
                bookUrl = bookUrl, subjectType = "book", subjectId = "default", voiceId = "voice-1",
            ),
        )

        repository.deleteVoice(
            ReadAloudVoice(
                id = "voice-1", displayName = "音色一", engineType = "system",
                engineId = "sys", speakerId = "s1",
            ),
        )

        assertNull(db.readAloudVoiceDao.getVoice("voice-1"))
        assertEquals(0, db.readAloudVoiceDao.getBindings(bookUrl).size)
        assertEquals("", db.castCharacterDao.getByBook(bookUrl).single().voiceId)
    }
}
