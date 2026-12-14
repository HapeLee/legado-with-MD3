package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.ReadAloudVoiceDao
import io.legado.app.data.entities.BookVoiceBindingEntity
import io.legado.app.data.entities.CloudTtsEngineEntity
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.domain.gateway.ReadAloudVoiceGateway
import io.legado.app.domain.model.readaloud.BookVoiceBinding
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.help.readaloud.playback.ReadAloudVoiceAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class ReadAloudVoiceRepository(
    private val dao: ReadAloudVoiceDao,
    private val database: AppDatabase,
    /** 系统 TTS 引擎包是否仍装在本机；默认视为可用，便于测试与无引擎场景。 */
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

    override suspend fun getVoices(): List<ReadAloudVoice> = withContext(Dispatchers.IO) {
        filterAvailable(dao.getVoices(), database.cloudTtsEngineDao.getAll(), database.httpTTSDao.all)
    }

    override suspend fun getEnabledVoices(): List<ReadAloudVoice> = withContext(Dispatchers.IO) {
        filterAvailable(
            dao.getEnabledVoices(),
            database.cloudTtsEngineDao.getAll(),
            database.httpTTSDao.all,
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

    override suspend fun getVoice(id: String): ReadAloudVoice? = withContext(Dispatchers.IO) {
        dao.getVoice(id)?.toDomain()
    }

    override suspend fun upsertVoice(voice: ReadAloudVoice) = withContext(Dispatchers.IO) {
        database.withTransaction {
            // 目录可能在删除引擎之前已生成草稿；删除之后的迟到同步不能重建孤儿。
            if (voice.engineType == ReadAloudVoice.ENGINE_HTTP &&
                voice.engineId.toLongOrNull()?.let(database.httpTTSDao::get) == null) {
                return@withTransaction
            }
            dao.upsertVoice(voice.toEntity())
        }
    }

    override suspend fun deleteVoice(voice: ReadAloudVoice) = withContext(Dispatchers.IO) {
        dao.deleteVoice(voice.toEntity())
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
