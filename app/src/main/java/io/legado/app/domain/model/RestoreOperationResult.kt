package io.legado.app.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class RestoreChangeStats(
    val addedCount: Int = 0,
    val updatedCount: Int = 0,
    val deletedCount: Int = 0,
)

/** 恢复失败只暴露用户可理解的大类，原始异常只进入日志。 */
/** 非致命恢复提示；只允许用户可理解的有限类别。 */
enum class RestoreWarningReason {
    MISSING_RESOURCE,
}

enum class RestoreFailureReason {
    INVALID_BACKUP,
    INVALID_CATEGORY_DATA,
    DECRYPTION,
    MISSING_PAYLOAD,
    FILE_ACCESS,
    STORAGE,
    DATABASE,
    CONFIG,
    RESOURCE,
    WEBDAV_NOT_CONFIGURED,
    WEBDAV_INVALID_ADDRESS,
    WEBDAV_AUTHENTICATION,
    NETWORK,
    REMOTE_SERVICE,
    WEBDAV_CONFIG_CHANGED,
    WEBDAV_UNKNOWN,
    UNKNOWN,
}

@Immutable
data class RestoreCategoryResult(
    val categoryId: String,
    val backupCount: Int = 0,
    val beforeCount: Int = 0,
    val afterCount: Int = 0,
    val status: RestoreCategoryStatus,
    val failureReason: RestoreFailureReason? = null,
    val warnings: ImmutableList<RestoreWarningReason> = persistentListOf(),
    val changes: RestoreChangeStats = RestoreChangeStats(),
)

enum class RestoreCategoryStatus {
    RESTORED,
    UNCHANGED,
    EMPTY,
    NOT_SELECTED,
    IGNORED,
    FAILED,
}

@Immutable
data class RestoreOperationResult(
    val success: Boolean,
    val categories: ImmutableList<RestoreCategoryResult> = persistentListOf(),
    val failureReason: RestoreFailureReason? = null,
    val configKeys: BackupConfigKeyReport = BackupConfigKeyReport(),
)
