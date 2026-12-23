package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.ReadAloudVoiceDao
import io.legado.app.data.entities.BookVoiceBindingEntity
import io.legado.app.data.entities.CloudTtsEngineEntity
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.domain.gateway.ReadAloudVoiceGateway
import io.legado.app.domain.model.readaloud.BookVoiceBinding
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import io.legado.app.help.readaloud.playback.ReadAloudVoiceAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class ReadAloudVoiceRepository(
    private val dao: ReadAloudVoiceDao,
    private val database: AppDatabase,
    /** 系统 TTS 引擎包是否仍可用（装着且未停用）；默认视为可用，便于测试与无引擎场景。 */
    private val systemEngineAvailable: (String) -> Boolean = { true },
) : ReadAloudVoiceGateway {

    override suspend fun <T> withTransaction(block: suspend () -> T): T = database.withTransaction(block)

    override suspend fun countExcludedVoices(): Int = dao.countExcludedVoices()

    override fun observeVoices(): Flow<List<ReadAloudVoice>> =
        combine(
            dao.observeVoices(),
            database.cloudTtsEngineDao.observeAll(),
            database.httpTTSDao.flowAll(),
        ) { voices, engines, sources ->
            filterAvailable(voices, engines, sources)
        }

    /**
     * 全部已保存的音色，**不做可用性过滤**。
     *
     * 这里是持久态的读取口：同步对账要拿它跟目录做 diff、初始化要判表里是否已有行、
     * 统计排除数也要看到停用/卸载引擎的音色。若在这里过滤，不在列表里的既有行会被
     * 同步当成新音色重新插入，把 `excluded/enabled/revision` 冲回默认值。
     * 展示与选用请走 [observeVoices] / [getEnabledVoices]。
     */
    override suspend fun getVoices(): List<ReadAloudVoice> = withContext(Dispatchers.IO) {
        dao.getVoices().map(ReadAloudVoiceEntity::toDomain)
    }

    override suspend fun getEnabledVoices(): List<ReadAloudVoice> = withContext(Dispatchers.IO) {
        filterAvailable(
            dao.getEnabledVoices(),
            database.cloudTtsEngineDao.getAll(),
            database.httpTTSDao.getAllSourcesSuspend(),
        )
    }

    /**
     * 剔除引擎已不可用的音色。只过滤展示与选用，不删库：引擎重装后音色应恢复可用。
     */
    private fun filterAvailable(
        voices: List<ReadAloudVoiceEntity>,
        cloudEngines: List<CloudTtsEngineEntity>,
        httpSources: List<HttpTTS>,
    ): List<ReadAloudVoice> = ReadAloudVoiceAvailability.filter(
        voices = voices.map(ReadAloudVoiceEntity::toDomain),
        cloudEngineIds = cloudEngines.filter { it.enabled }.map { it.id }.toSet(),
        httpSourceIds = httpSources.map { it.id.toString() }.toSet(),
        systemEngineAvailable = systemEngineAvailable,
    )

    /**
     * 按 id 取单条音色，**不做可用性过滤**：列表/选用入口（[getVoices]/[getEnabledVoices]）
     * 已把不可用引擎的音色剔除，走到这里的都是显式指名——试听取需要拿到音色才能把
     * 「引擎不可用」作为可见错误报出来，绑定恢复需要保留选择等引擎重装后自动恢复。
     * 真到合成时引擎仍不可用，由重试/回落链承接，不在这里静默吞成 null。
     */
    override suspend fun getVoice(id: String): ReadAloudVoice? = withContext(Dispatchers.IO) {
        dao.getVoice(id)?.toDomain()
    }

    override suspend fun upsertVoice(voice: ReadAloudVoice) = withContext(Dispatchers.IO) {
        database.withTransaction {
            // 目录可能在删除引擎之前已生成草稿；删除之后的迟到同步不能重建孤儿。
            if (voice.engineType == ReadAloudVoice.ENGINE_HTTP &&
                voice.engineId.toLongOrNull()?.let { database.httpTTSDao.getSuspend(it) } == null) {
                return@withTransaction
            }
            dao.upsertVoice(voice.toEntity())
        }
    }

    /**
     * 删音色连同它被引用的三处一起清。
     *
     * 只删 `read_aloud_voices` 会留下三类悬空引用：池成员抽到不存在的音色、角色 `voiceId`
     * 指向已删音色、书籍绑定绑着已删音色。三者都在同一事务里处理，避免删一半。
     * 角色本身保留（用户建的），只把音色置空。
     *
     * 下载区音频按音色键落盘且文件名是内容哈希，无法单篇反查属于哪个音色；被删音色直接绑定过
     * （书籍绑定/配音角色）的书，其旧下载记录和目录一并清掉，避免继续显示“已下载”却只能重合成。
     * 正在下载的书跳过文件清理，避免删掉活跃下载正在写入的文件。
     */
    override suspend fun deleteVoice(voice: ReadAloudVoice) = withContext(Dispatchers.IO) {
        val affectedBookUrls = database.withTransaction {
            val books = collectAndClearVoiceReferences(database, listOf(voice.id))
            dao.deleteVoice(voice.toEntity())
            books
        }
        cleanupVoiceDownloadBooks(affectedBookUrls)
    }

    override fun observeBindings(bookUrl: String): Flow<List<BookVoiceBinding>> =
        dao.observeBindings(bookUrl).map { bindings ->
            bindings.map(BookVoiceBindingEntity::toDomain)
        }

    override suspend fun getBindings(bookUrl: String): List<BookVoiceBinding> =
        withContext(Dispatchers.IO) {
            dao.getBindings(bookUrl).map(BookVoiceBindingEntity::toDomain)
        }

    override suspend fun getBinding(
        bookUrl: String,
        subjectType: String,
        subjectId: String,
    ): BookVoiceBinding? = withContext(Dispatchers.IO) {
        dao.getBinding(bookUrl, subjectType, subjectId)?.toDomain()
    }

    override suspend fun upsertBinding(binding: BookVoiceBinding) = withContext(Dispatchers.IO) {
        dao.upsertBinding(binding.toEntity())
    }

    override suspend fun deleteBinding(binding: BookVoiceBinding) = withContext(Dispatchers.IO) {
        dao.deleteBinding(binding.toEntity())
    }
}

internal suspend fun collectAndClearVoiceReferences(
    database: AppDatabase,
    voiceIds: Collection<String>,
): Set<String> {
    if (voiceIds.isEmpty()) return emptySet()
    val books = linkedSetOf<String>()
    val dao = database.readAloudVoiceDao
    voiceIds.forEach { voiceId ->
        books += dao.getBoundBookUrlsByVoiceId(voiceId)
        books += database.castCharacterDao.getBookUrlsByVoiceId(voiceId)
        database.voicePoolDao.deleteMembersByVoiceId(voiceId)
        database.castCharacterDao.clearVoiceId(voiceId)
        database.regexCastRuleDao.clearRoleVoiceReferences(voiceId)
        dao.deleteBindingsByVoiceId(voiceId)
    }
    return books
}

internal suspend fun cleanupVoiceDownloadBooks(bookUrls: Collection<String>) {
    if (bookUrls.isEmpty()) return
    val progress = ReadAloudAudioStore.progress.value
    bookUrls.forEach { bookUrl ->
        val activeDownload = progress.running &&
            (progress.bookUrl.isBlank() || progress.bookUrl == bookUrl)
        if (activeDownload) return@forEach
        runCatching {
            ReadAloudAudioStore.deleteBook(bookUrl)
            ReadAloudAudioStore.deleteAudioDir(bookUrl)
        }.onFailure { error ->
            AppLog.put("删音色后清理听书下载失败：$bookUrl", error)
        }
    }
}

internal fun ReadAloudVoiceEntity.toDomain() = ReadAloudVoice(
    id = id,
    engineType = engineType,
    engineId = engineId,
    speakerId = speakerId,
    displayName = displayName,
    traitsJson = traitsJson,
    emotionCatalogJson = emotionCatalogJson,
    managedBy = managedBy,
    enabled = enabled,
    available = available,
    excluded = excluded,
    revision = revision,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun ReadAloudVoice.toEntity() = ReadAloudVoiceEntity(
    id = id,
    engineType = engineType,
    engineId = engineId,
    speakerId = speakerId,
    displayName = displayName,
    traitsJson = traitsJson,
    emotionCatalogJson = emotionCatalogJson,
    managedBy = managedBy,
    enabled = enabled,
    available = available,
    excluded = excluded,
    revision = revision,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun BookVoiceBindingEntity.toDomain() = BookVoiceBinding(
    bookUrl = bookUrl,
    subjectType = subjectType,
    subjectId = subjectId,
    voiceId = voiceId,
    locked = locked,
    source = source,
    confidence = confidence,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun BookVoiceBinding.toEntity() = BookVoiceBindingEntity(
    bookUrl = bookUrl,
    subjectType = subjectType,
    subjectId = subjectId,
    voiceId = voiceId,
    locked = locked,
    source = source,
    confidence = confidence,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
