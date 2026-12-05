package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.WebDavBackupGateway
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
        webDavBackupGateway.syncConfig()
        return webDavBackupGateway.test()
    }

    suspend fun backup() {
        webDavBackupGateway.syncConfig()
        webDavBackupGateway.backup()
    }

    suspend fun getBackupNames(): List<String> {
        webDavBackupGateway.syncConfig()
        return webDavBackupGateway.getBackupNames()
    }

    suspend fun getLatestBackup(): WebDavBackup? {
        webDavBackupGateway.syncConfig()
        return webDavBackupGateway.getLatestBackup()
    }

    suspend fun restore(name: String): RestoreOperationResult {
        webDavBackupGateway.syncConfig()
        return webDavBackupGateway.restore(name)
    }

    suspend fun restore(
        name: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
    ): RestoreOperationResult {
        webDavBackupGateway.syncConfig()
        return webDavBackupGateway.restore(name, mode, selectedCategories, categoryModes)
    }

    suspend fun preview(name: String): RestorePreview {
        webDavBackupGateway.syncConfig()
        return webDavBackupGateway.preview(name)
    }
}
