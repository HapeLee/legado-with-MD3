package io.legado.app.data.repository

import androidx.core.net.toUri
import io.legado.app.domain.gateway.BackupRestoreGateway
import io.legado.app.domain.model.BackupIgnoreConfigSnapshot
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupConfig
import io.legado.app.help.storage.Restore
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx

class BackupRestoreRepository : BackupRestoreGateway {

    override suspend fun loadIgnoreConfig(): BackupIgnoreConfigSnapshot = withContext(IO) {
        BackupConfig.snapshotIgnoreConfig()
    }

    override suspend fun saveRestoreIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    ) {
        withContext(IO) {
            BackupConfig.updateRestoreIgnoreConfig(configIgnored, dbIgnored)
        }
    }

    override suspend fun saveBackupIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    ) {
        withContext(IO) {
            BackupConfig.updateBackupIgnoreConfig(configIgnored, dbIgnored)
        }
    }

    override suspend fun backup(path: String?, mode: String): BackupOperationResult = withContext(IO) {
        Backup.backupLocked(appCtx, path, mode)
    }

    override suspend fun restoreLocal(uri: String): RestoreOperationResult = withContext(IO) {
        Restore.restore(appCtx, uri.toUri())
    }

    override suspend fun restoreLocal(
        uri: String,
        mode: RestoreMode,
        selectedCategories: Set<String>,
        categoryModes: Map<String, RestoreMode>,
    ): RestoreOperationResult = withContext(IO) {
        Restore.restore(appCtx, uri.toUri(), mode, selectedCategories, categoryModes)
    }

    override suspend fun previewLocal(uri: String): RestorePreview = withContext(IO) {
        Restore.preview(appCtx, uri.toUri())
    }
}
