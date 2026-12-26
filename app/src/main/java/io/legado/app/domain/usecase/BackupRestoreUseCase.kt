package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.BackupRestoreGateway
import io.legado.app.domain.model.BackupIgnoreConfigSnapshot
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import kotlinx.coroutines.flow.Flow

class BackupRestoreUseCase(
    private val gateway: BackupRestoreGateway,
) {
    val progressEvents: Flow<BackupRestoreProgress>
        get() = gateway.progressEvents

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

    suspend fun backup(
        path: String?,
        mode: String,
        operationId: String? = null,
    ): BackupOperationResult {
        return gateway.backup(path, mode, operationId)
    }

    suspend fun restoreLocal(uri: String): RestoreOperationResult {
        return gateway.restoreLocal(uri)
    }

    suspend fun restoreLocal(
        uri: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
        operationId: String? = null,
    ): RestoreOperationResult {
        return gateway.restoreLocal(uri, mode, selectedCategories, categoryModes, operationId)
    }

    suspend fun previewLocal(uri: String, operationId: String? = null): RestorePreview {
        return gateway.previewLocal(uri, operationId)
    }

    suspend fun importOldData(uri: String) {
        gateway.importOldData(uri)
    }
}
