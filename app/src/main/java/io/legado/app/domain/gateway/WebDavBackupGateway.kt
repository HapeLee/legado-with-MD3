package io.legado.app.domain.gateway

import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import io.legado.app.domain.model.WebDavBackup

interface WebDavBackupGateway {
    val isJianGuoYun: Boolean

    suspend fun syncConfig()
    suspend fun test(): Boolean
    suspend fun backup(operationId: String? = null): BackupOperationResult
    suspend fun getBackupNames(): List<String>
    suspend fun getLatestBackup(): WebDavBackup?
    suspend fun restore(name: String): RestoreOperationResult
    suspend fun restore(
        name: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
        operationId: String? = null,
    ): RestoreOperationResult
    suspend fun preview(name: String, operationId: String? = null): RestorePreview
}
