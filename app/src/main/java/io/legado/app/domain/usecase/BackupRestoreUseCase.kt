package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BackupRestoreGateway
import io.legado.app.domain.model.BackupIgnoreConfigSnapshot
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview

class BackupRestoreUseCase(
    private val gateway: BackupRestoreGateway,
) {
    suspend fun loadIgnoreConfig(): BackupIgnoreConfigSnapshot {
        return gateway.loadIgnoreConfig()
    }

    suspend fun saveRestoreIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    ) {
        gateway.saveRestoreIgnoreConfig(configIgnored, dbIgnored)
    }

    suspend fun saveBackupIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    ) {
        gateway.saveBackupIgnoreConfig(configIgnored, dbIgnored)
    }

    suspend fun backup(path: String?, mode: String): BackupOperationResult {
        return gateway.backup(path, mode)
    }

    suspend fun restoreLocal(uri: String): RestoreOperationResult {
        return gateway.restoreLocal(uri)
    }

    suspend fun restoreLocal(
        uri: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
    ): RestoreOperationResult {
        return gateway.restoreLocal(uri, mode, selectedCategories, categoryModes)
    }

    suspend fun previewLocal(uri: String): RestorePreview {
        return gateway.previewLocal(uri)
    }
}
