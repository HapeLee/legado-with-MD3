package io.legado.app.data.repository

import io.legado.app.domain.gateway.WebDavBackupGateway
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import io.legado.app.domain.model.WebDavBackup
import io.legado.app.help.AppWebDav
import io.legado.app.help.storage.Backup
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx

class WebDavBackupRepository : WebDavBackupGateway {

    override val isJianGuoYun: Boolean
        get() = AppWebDav.isJianGuoYun

    override suspend fun syncConfig() {
        withContext(IO) {
            AppWebDav.upConfig()
        }
    }

    override suspend fun test(): Boolean {
        return withContext(IO) {
            AppWebDav.testWebDav()
        }
    }

    override suspend fun backup(operationId: String?): BackupOperationResult = withContext(IO) {
        Backup.backupLocked(appCtx, path = null, mode = "webdav", operationId = operationId)
    }

    override suspend fun getBackupNames(): List<String> {
        return withContext(IO) {
            AppWebDav.getBackupNames()
        }
    }

    override suspend fun getLatestBackup(): WebDavBackup? {
        return withContext(IO) {
            AppWebDav.lastBackUp().getOrThrow()?.let {
                WebDavBackup(
                    name = it.displayName,
                    lastModify = it.lastModify
                )
            }
        }
    }

    override suspend fun restore(name: String): RestoreOperationResult = withContext(IO) {
        AppWebDav.restoreWebDav(name)
    }

    override suspend fun restore(
        name: String,
        mode: RestoreMode,
        selectedCategories: Set<String>,
        categoryModes: Map<String, RestoreMode>,
        operationId: String?,
    ): RestoreOperationResult = withContext(IO) {
        AppWebDav.restoreWebDav(name, mode, selectedCategories, categoryModes, operationId)
    }

    override suspend fun preview(name: String, operationId: String?): RestorePreview = withContext(IO) {
        AppWebDav.previewWebDav(name, operationId = operationId)
    }
}
