package io.legado.app.data.repository

import io.legado.app.data.entities.BookProgress
import io.legado.app.domain.gateway.ReadingProgressGateway
import io.legado.app.domain.model.ReadingProgress
import io.legado.app.help.AppWebDav
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class WebDavReadingProgressRepository : ReadingProgressGateway {

    /**
     * 菜单可见性只看「本地是否配了 WebDAV 账号」。
     *
     * 此前返回 `AppWebDav.isOk`（本次进程内网络初始化成功），会把「服务暂时连不上」
     * 和「没配置」混为一谈，导致进度同步入口在初始化失败时永久消失。
     */
    override val isConfigured: Boolean
        get() = AppWebDav.isConfigured

    override val isConfiguredFlow: Flow<Boolean> = AppWebDav.configState
        .map { AppWebDav.isConfigured }
        .distinctUntilChanged()

    override suspend fun ensureConfigured() {
        withContext(IO) {
            AppWebDav.ensureConfigured()
        }
    }

    override suspend fun getProgress(name: String, author: String): ReadingProgress? =
        withContext(IO) {
            AppWebDav.getBookProgress(name, author)?.toDomain()
        }

    override suspend fun pullProgress(name: String, author: String): Result<ReadingProgress?> =
        withContext(IO) {
            AppWebDav.getBookProgressResult(name, author).map { it?.toDomain() }
        }

    override suspend fun uploadProgress(progress: ReadingProgress): Long? =
        withContext(IO) {
            val uploadTime = System.currentTimeMillis()
            val uploaded = AppWebDav.uploadBookProgress(
                BookProgress(
                    name = progress.name,
                    author = progress.author,
                    durChapterIndex = progress.durChapterIndex,
                    durChapterPos = progress.durChapterPos,
                    durChapterTime = progress.durChapterTime,
                    durChapterTitle = progress.durChapterTitle
                )
            )
            if (uploaded) uploadTime else null
        }

    private fun BookProgress.toDomain(): ReadingProgress = ReadingProgress(
        name = name,
        author = author,
        durChapterIndex = durChapterIndex,
        durChapterPos = durChapterPos,
        durChapterTime = durChapterTime,
        durChapterTitle = durChapterTitle,
    )
}
