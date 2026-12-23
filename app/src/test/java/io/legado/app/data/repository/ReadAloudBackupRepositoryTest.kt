package io.legado.app.data.repository

import android.app.Application
import io.legado.app.data.entities.BgmPoolEntity
import io.legado.app.data.entities.BgmPoolGroupEntity
import io.legado.app.data.entities.BgmPoolMember
import io.legado.app.data.entities.BgmTrackEntity
import io.legado.app.data.entities.BookVoiceBindingEntity
import io.legado.app.data.entities.CastCharacter
import io.legado.app.data.entities.CloudTtsEngineEntity
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.data.entities.RegexCastGroup
import io.legado.app.data.entities.RegexCastRule
import io.legado.app.data.entities.VoiceEffectPreset
import io.legado.app.data.entities.VoicePoolEntity
import io.legado.app.data.entities.VoicePoolGroupEntity
import io.legado.app.data.entities.VoicePoolMember
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 备份快照往返：写出的每张表必须能被读回来，否则换机后就是"备份里有、恢复后没有"。
 *
 * 按 [ReadAloudBackupRepository.snapshot] 的表清单逐表种子、逐表断言（15 张全覆盖）。
 * 云引擎凭据不进入快照：写出时 `apiKey`/`secretKey` 置空，避免设备绑定的 `enc:v1:` 密文
 * 随备份外泄或跨设备恢复后变成无法解密的死值。恢复时保留本机同 id 引擎已有的凭据，
 * 本机没有该引擎则凭据为空、需要重新填写。
 * 下载记录只含元数据不含音频字节，换机后由下载区对账清除失效记录。
 * 恢复是混合语义：角色/声音池/音效预设等 IGNORE 表保留目标端已有行，
 * 引擎/音色/正则/BGM 主体等 REPLACE 表以备份为准——第三个用例把这个口径钉住。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadAloudBackupRepositoryTest {

    private lateinit var fixture: InMemoryAppDatabaseFixture
    private val db get() = fixture.database
    private val bookUrl = "https://example.com/book/1"

    @get:Rule val tempFolder = TemporaryFolder()
    private lateinit var bgmFile: File

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        fixture = InMemoryAppDatabaseFixture(app)
        bgmFile = tempFolder.newFile("night-rain.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
    }

    @After fun tearDown() {
        fixture.close()
    }

    private suspend fun seed(repository: ReadAloudBackupRepository) {
        val database = db
        database.cloudTtsEngineDao.upsert(
            CloudTtsEngineEntity(
                id = "eng-1", name = "引擎一", provider = "mimo",
                baseUrl = "https://api.example.com", apiKey = "enc:v1:opaque-cipher-text",
                secretKey = "enc:v1:opaque-secret", model = "tts-model",
                maxConcurrency = 4, createdAt = 100L, updatedAt = 200L,
            ),
        )
        database.readAloudVoiceDao.upsertVoice(
            ReadAloudVoiceEntity(
                id = "voice-1", engineType = "cloud", engineId = "eng-1",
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

        database.voicePoolDao.insertGroupIgnore(
            VoicePoolGroupEntity(id = "vg-1", name = "角色分组", createdAt = 1L, updatedAt = 2L),
        )
        database.voicePoolDao.insertIgnore(
            VoicePoolEntity(
                id = "vp-1", name = "男童池", groupId = "vg-1", groupName = "角色分组",
                createdAt = 1L, updatedAt = 2L,
            ),
        )
        database.voicePoolDao.insertMembers(listOf(VoicePoolMember(poolId = "vp-1", voiceId = "voice-1")))

        database.bgmPoolDao.insertGroup(
            BgmPoolGroupEntity(id = "bg-1", name = "配乐分组", createdAt = 1L, updatedAt = 2L),
        )
        database.bgmPoolDao.insertPool(
            BgmPoolEntity(id = "bp-1", name = "战斗池", groupId = "bg-1", createdAt = 1L, updatedAt = 2L),
        )
        database.bgmPoolDao.insert(
            BgmTrackEntity(
                id = "bt-1", name = "夜雨", path = bgmFile.absolutePath,
                durationMs = 61_000L, sizeBytes = 1_024L, volume = 0.8f,
                createdAt = 1L, updatedAt = 2L,
            ),
        )
        database.bgmPoolDao.insertMembers(listOf(BgmPoolMember(poolId = "bp-1", trackId = "bt-1")))

        database.regexCastRuleDao.insertGroup(
            RegexCastGroup(id = "rg-1", name = "正则分组", createdAt = 1L, updatedAt = 2L),
        )
        database.regexCastRuleDao.insert(
            RegexCastRule(
                id = 7L, name = "旁白规则", pattern = "「([^」]+)」", groupId = "rg-1",
                poolId = "vp-1", itemId = "voice-1", voiceEffect = "机器人",
                scope = "书名", excludeScope = "排除", createdAt = 1L, updatedAt = 2L,
            ),
        )

        database.voiceEffectDao.insertIgnore(
            VoiceEffectPreset(
                name = "机器人", pitch = 0.8f, speed = 1.2f, reverbPreset = 3,
                metal = true, order = 2, createdAt = 1L, updatedAt = 2L,
            ),
        )

        database.readAloudAudioDownloadDao.upsert(
            ReadAloudAudioDownload(
                bookUrl = bookUrl, chapterIndex = 3, title = "第三章",
                files = "a.mp3,b.mp3", createTime = 123L, expectedSentenceCount = 2,
                totalBytes = 2048L, totalDurationMs = 9_000L,
            ),
        )
        repository.snapshot()
    }

    private fun assertAllTables(snapshot: ReadAloudBackup, restored: ReadAloudBackup) {
        assertEquals(snapshot.engines, restored.engines)
        assertEquals(snapshot.voices, restored.voices)
        assertEquals(snapshot.bindings, restored.bindings)
        assertEquals(snapshot.castCharacters, restored.castCharacters)
        assertEquals(snapshot.voicePools, restored.voicePools)
        assertEquals(snapshot.voicePoolGroups, restored.voicePoolGroups)
        assertEquals(snapshot.voicePoolMembers, restored.voicePoolMembers)
        assertEquals(snapshot.bgmTracks, restored.bgmTracks)
        assertEquals(snapshot.bgmPools, restored.bgmPools)
        assertEquals(snapshot.bgmPoolGroups, restored.bgmPoolGroups)
        assertEquals(snapshot.bgmPoolMembers, restored.bgmPoolMembers)
        assertEquals(snapshot.regexRules, restored.regexRules)
        assertEquals(snapshot.regexGroups, restored.regexGroups)
        assertEquals(snapshot.voiceEffects, restored.voiceEffects)
        assertEquals(snapshot.downloads, restored.downloads)
    }

    @Test fun `快照往返后十五张表逐条一致`() = runBlocking {
        val first = ReadAloudBackupRepository(db)
        seed(first)

        val snapshot = first.snapshot()
        assertEquals(1, snapshot.engines.size)
        assertEquals(1, snapshot.voices.size)
        assertEquals(1, snapshot.bindings.size)
        assertEquals(1, snapshot.castCharacters.size)
        assertEquals(1, snapshot.voicePools.size)
        assertEquals(1, snapshot.voicePoolGroups.size)
        assertEquals(1, snapshot.voicePoolMembers.size)
        assertEquals(1, snapshot.bgmTracks.size)
        assertEquals(1, snapshot.bgmPools.size)
        assertEquals(1, snapshot.bgmPoolGroups.size)
        assertEquals(1, snapshot.bgmPoolMembers.size)
        assertEquals(1, snapshot.regexRules.size)
        assertEquals(1, snapshot.regexGroups.size)
        assertEquals(1, snapshot.voiceEffects.size)
        assertEquals(1, snapshot.downloads.size)
        // 凭据不进入快照：非机密列原样带走，apiKey/secretKey 置空
        assertEquals("", snapshot.engines.single().apiKey)
        assertEquals("", snapshot.engines.single().secretKey)
        assertEquals("enc:v1:opaque-cipher-text", db.cloudTtsEngineDao.get("eng-1")?.apiKey)

        // 换机：关掉当前库，在全新库里恢复这份快照。
        fixture.close()
        fixture = InMemoryAppDatabaseFixture(RuntimeEnvironment.getApplication())
        val second = ReadAloudBackupRepository(db)
        second.restore(snapshot)

        assertAllTables(snapshot, second.snapshot())
    }

    @Test fun `同一份快照恢复两次不产生重复行`() = runBlocking {
        val repository = ReadAloudBackupRepository(db)
        seed(repository)
        val snapshot = repository.snapshot()

        repository.restore(snapshot)
        repository.restore(snapshot)

        val after = repository.snapshot()
        assertAllTables(snapshot, after)
    }

    @Test fun `恢复快照时保留本机同 id 引擎已有凭据`() = runBlocking {
        val repository = ReadAloudBackupRepository(db)
        seed(repository)
        val snapshot = repository.snapshot()

        repository.restore(snapshot)

        val local = db.cloudTtsEngineDao.get("eng-1")!!
        assertEquals("enc:v1:opaque-cipher-text", local.apiKey)
        assertEquals("enc:v1:opaque-secret", local.secretKey)
    }

    @Test fun `恢复语义按表区分：音效预设保留目标端，引擎以备份为准`() = runBlocking {
        val repository = ReadAloudBackupRepository(db)
        seed(repository)
        val snapshot = repository.snapshot()

        // 目标端已有同主键但不同值的记录：IGNORE 的表保留目标端，REPLACE 的表以备份为准
        db.voiceEffectDao.insert(snapshot.voiceEffects.single().copy(pitch = 2f))
        db.cloudTtsEngineDao.upsert(snapshot.engines.single().copy(name = "本机改名后的引擎"))
        repository.restore(snapshot)

        val after = repository.snapshot()
        assertEquals(2f, after.voiceEffects.single().pitch, 0f)
        assertEquals(snapshot.engines.single().name, after.engines.single().name)
    }

    @Test fun `目标设备不存在的配乐文件不恢复也不保留悬空池成员`() = runBlocking {
        val repository = ReadAloudBackupRepository(db)
        seed(repository)
        val snapshot = repository.snapshot()
        // 模拟目标设备：没有这条配乐记录，文件也不存在。
        db.bgmPoolDao.clearTrackMembership("bt-1")
        db.bgmPoolDao.delete(db.bgmPoolDao.getTrack("bt-1")!!)
        assertTrue(bgmFile.delete())

        repository.restore(snapshot)

        val after = repository.snapshot()
        assertEquals(0, after.bgmTracks.size)
        assertEquals(0, after.bgmPoolMembers.size)
        assertEquals(1, after.bgmPools.size)
    }
}