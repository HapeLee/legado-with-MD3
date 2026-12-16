package io.legado.app.data.repository

import io.legado.app.data.AppDatabase
import io.legado.app.domain.gateway.AppStartupGateway

class AppStartupRepository(
    private val appDatabase: AppDatabase
) : AppStartupGateway {

    override suspend fun deleteNotShelfBooks() {
        // 临时书同样按书粒度清理：书架行、章节、派生表与下载目录一起删
        deleteBooksCompletely(appDatabase.bookDao.getNotShelfBooks(), appDatabase)
    }
}
