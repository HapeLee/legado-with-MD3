package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.WebDavBackupGateway
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestorePreview
import io.legado.app.domain.model.WebDavBackup

class WebDavBackupUseCase(
    private val webDavBackupGateway: WebDavBackupGateway
) {

    val isJianGuoYun: Boolean
        get() = webDavBackupGateway.isJianGuoYun

    suspend fun refreshConfig() {
        webDavBackupGateway.syncConfig()
    }

    suspend fun test(): Boolean {
        return webDavBackupGateway.test()
    }

    suspend fun backup(operationId: String? = null): BackupOperationResult {
        return webDavBackupGateway.backup(operationId)
    }

    suspend fun getBackupNames(): List<String> {
        return webDavBackupGateway.getBackupNames()
    }

    suspend fun getLatestBackup(): WebDavBackup? {
        return webDavBackupGateway.getLatestBackup()
    }

    suspend fun restore(name: String): RestoreOperationResult {
        return webDavBackupGateway.restore(name)
    }

    suspend fun restore(
        name: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
        operationId: String? = null,
    ): RestoreOperationResult {
        return webDavBackupGateway.restore(name, mode, selectedCategories, categoryModes, operationId)
    }

    suspend fun preview(name: String, operationId: String? = null): RestorePreview {
        return webDavBackupGateway.preview(name, operationId)
    }
}
