package io.legado.app.data.repository

import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.domain.gateway.AppStartupGateway
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore

class AppStartupRepository(
    private val appDatabase: AppDatabase
) : AppStartupGateway {

    override suspend fun deleteNotShelfBooks() {
        // 临时书同样按书粒度清理：书架行、章节、派生表与下载目录一起删
        deleteBooksCompletely(appDatabase.bookDao.getNotShelfBooks(), appDatabase)
        // 启动时对账一遍下载记录：磁盘音频可能被系统或清理软件删掉，只在打开下载面板时
        // 对账会让没点开的书长期显示“已下载”。播放进行中不打扰。
        if (!ReadAloudAudioStore.progress.value.running) {
            runCatching { ReadAloudAudioStore.reconcileAll() }
                .onFailure { e -> AppLog.put("启动对账朗读音频记录失败", e) }
        }
    }
}
