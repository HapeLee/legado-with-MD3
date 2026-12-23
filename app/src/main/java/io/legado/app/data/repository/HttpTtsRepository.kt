package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.HttpTTSDao
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.domain.model.readaloud.HttpTtsCatalogDraft
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.usecase.SyncHttpTtsCatalogUseCase
import io.legado.app.help.readaloud.speech.HttpTtsCatalogExporter
import io.legado.app.data.entities.HttpTTS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class HttpTtsRepository(
    private val dao: HttpTTSDao,
    private val database: AppDatabase,
    private val syncCatalog: SyncHttpTtsCatalogUseCase,
) {

    suspend fun findById(id: Long): HttpTTS? = withContext(Dispatchers.IO) {
        dao.get(id)
    }

    suspend fun getAll(): List<HttpTTS> = withContext(Dispatchers.IO) {
        dao.all
    }

    fun getAllSync(): List<HttpTTS> = dao.all

    fun getNameSync(id: Long): String? = dao.getName(id)

    suspend fun getEmotionCatalog(engineId: String): String? = withContext(Dispatchers.IO) {
        database.readAloudVoiceDao.getHttpEmotionCatalog(engineId)
    }

    suspend fun insert(vararg sources: HttpTTS) = withContext(Dispatchers.IO) {
        dao.insert(*sources)
    }

    suspend fun deleteById(id: Long) = withContext(Dispatchers.IO) {
        val affectedBookUrls = database.withTransaction {
            val voiceIds = database.readAloudVoiceDao.getHttpVoiceIds(id.toString())
            val books = collectAndClearVoiceReferences(database, voiceIds)
            if (voiceIds.isNotEmpty()) database.readAloudVoiceDao.deleteVoicesByIds(voiceIds)
            dao.get(id)?.let { dao.delete(it) }
            books
        }
        cleanupVoiceDownloadBooks(affectedBookUrls)
    }

    suspend fun pruneOrphanedVoices() = withContext(Dispatchers.IO) {
        val affectedBookUrls = database.withTransaction {
            val voiceIds = database.readAloudVoiceDao.getOrphanedHttpVoiceIds()
            val books = collectAndClearVoiceReferences(database, voiceIds)
            if (voiceIds.isNotEmpty()) database.readAloudVoiceDao.deleteVoicesByIds(voiceIds)
            books
        }
        cleanupVoiceDownloadBooks(affectedBookUrls)
    }

    /** 源与目录同一事务提交，取消或写入失败时整体回滚。 */
    suspend fun importWithCatalogs(entries: List<Pair<HttpTTS, HttpTtsCatalogDraft>>) =
        withContext(Dispatchers.IO) {
            database.withTransaction {
                entries.forEach { (source, draft) ->
                    dao.insert(source)
                    syncCatalog(source.id.toString(), draft, source.lastUpdateTime)
                }
            }
        }

    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        database.withTransaction {
            HttpTtsCatalogExporter.export(dao.all, database.readAloudVoiceDao.getVoices().map { it.toDomain() })
        }
    }

    data class BackupSnapshot(val sources: List<HttpTTS>, val voices: List<ReadAloudVoiceEntity>)

    suspend fun backupSnapshot(): BackupSnapshot = withContext(Dispatchers.IO) {
        database.withTransaction {
            BackupSnapshot(dao.all, database.readAloudVoiceDao.getVoices().filter {
                it.engineType == ReadAloudVoice.ENGINE_HTTP
            })
        }
    }

    suspend fun restore(
        entries: List<Pair<HttpTTS, HttpTtsCatalogDraft>>,
        voices: List<ReadAloudVoiceEntity>?,
    ) = withContext(Dispatchers.IO) {
        val affectedBookUrls = database.withTransaction {
            val restoredIds = entries.mapTo(mutableSetOf()) { it.first.id.toString() }
            val oldVoiceIds = restoredIds.flatMap {
                database.readAloudVoiceDao.getHttpVoiceIds(it)
            }
            importWithCatalogs(entries)
            val books = linkedSetOf<String>()
            if (voices != null) {
                val restoredVoiceIds = voices.filter {
                    it.engineType == ReadAloudVoice.ENGINE_HTTP && it.engineId in restoredIds
                }.mapTo(mutableSetOf()) { it.id }
                val staleIds = oldVoiceIds.filter { it !in restoredVoiceIds }
                books += collectAndClearVoiceReferences(database, staleIds)
                if (staleIds.isNotEmpty()) database.readAloudVoiceDao.deleteVoicesByIds(staleIds)
                restoredIds.forEach { database.readAloudVoiceDao.deleteHttpVoices(it) }
                database.readAloudVoiceDao.upsertVoices(voices.filter {
                    it.engineType == ReadAloudVoice.ENGINE_HTTP && it.engineId in restoredIds
                })
            }
            val orphanIds = database.readAloudVoiceDao.getOrphanedHttpVoiceIds()
            books += collectAndClearVoiceReferences(database, orphanIds)
            if (orphanIds.isNotEmpty()) database.readAloudVoiceDao.deleteVoicesByIds(orphanIds)
            books
        }
        cleanupVoiceDownloadBooks(affectedBookUrls)
    }

    suspend fun delete(vararg sources: HttpTTS) = withContext(Dispatchers.IO) {
        val affectedBookUrls = database.withTransaction {
            val voiceIds = sources.flatMap {
                database.readAloudVoiceDao.getHttpVoiceIds(it.id.toString())
            }
            val books = collectAndClearVoiceReferences(database, voiceIds)
            if (voiceIds.isNotEmpty()) database.readAloudVoiceDao.deleteVoicesByIds(voiceIds)
            dao.delete(*sources)
            books
        }
        cleanupVoiceDownloadBooks(affectedBookUrls)
    }
}
