package io.legado.app.domain.gateway

import io.legado.app.domain.model.BackupIgnoreConfigSnapshot
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview

interface BackupRestoreGateway {
    suspend fun loadIgnoreConfig(): BackupIgnoreConfigSnapshot
    suspend fun saveRestoreIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    )
    suspend fun saveBackupIgnoreConfig(
        configIgnored: Map<String, Boolean>,
        dbIgnored: Map<String, Boolean>,
    )
    suspend fun backup(path: String?, mode: String): BackupOperationResult
    suspend fun restoreLocal(uri: String): RestoreOperationResult
    suspend fun restoreLocal(
        uri: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
    ): RestoreOperationResult
    suspend fun previewLocal(uri: String): RestorePreview
}
