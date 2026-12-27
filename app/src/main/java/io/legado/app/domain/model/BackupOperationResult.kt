package io.legado.app.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf

/** 备份结果中类别的用户可见状态。 */
enum class BackupCategoryStatus {
    WRITTEN,
    EMPTY,
    CONFIGURED,
    FAILED,
}

enum class BackupConfigKeyStatus {
    WRITTEN,
    IGNORED,
    UNSUPPORTED,
    WRITE_FAILED,
    DEFAULT,
    NOT_SET,
}

@Immutable
data class BackupConfigKeyReport(
    val statuses: ImmutableMap<String, BackupConfigKeyStatus> = persistentMapOf(),
) {
    fun count(status: BackupConfigKeyStatus): Int = statuses.values.count { it == status }
}

@Immutable
data class BackupCategoryResult(
    val categoryId: String,
    val itemCount: Int,
    val status: BackupCategoryStatus = BackupCategoryStatus.WRITTEN,
)

@Immutable
data class BackupOperationResult(
    val success: Boolean,
    val categories: ImmutableList<BackupCategoryResult> = persistentListOf(),
    val message: String? = null,
    val webDavFailureKind: WebDavFailureKind? = null,
    val localBackupAttempted: Boolean = false,
    val localBackupCreated: Boolean = false,
    val webDavUploadAttempted: Boolean = false,
    val webDavUploadSucceeded: Boolean = false,
    val webDavName: String? = null,
    val localBackupError: String? = null,
    val webDavError: String? = null,
    val configKeys: BackupConfigKeyReport = BackupConfigKeyReport(),
)
