package io.legado.app.domain.gateway

import io.legado.app.domain.model.BackupIgnoreConfigSnapshot
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import kotlinx.coroutines.flow.Flow

interface BackupRestoreGateway {
    val progressEvents: Flow<BackupRestoreProgress>
    suspend fun loadIgnoreConfig(): BackupIgnoreConfigSnapshot
    suspend fun saveRestoreIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    )
    suspend fun saveBackupIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    )
    suspend fun backup(
        path: String?,
        mode: String,
        operationId: String? = null,
    ): BackupOperationResult
    suspend fun restoreLocal(uri: String): RestoreOperationResult
    suspend fun restoreLocal(
        uri: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
        operationId: String? = null,
    ): RestoreOperationResult
    suspend fun previewLocal(uri: String, operationId: String? = null): RestorePreview
    suspend fun importOldData(uri: String)
}
