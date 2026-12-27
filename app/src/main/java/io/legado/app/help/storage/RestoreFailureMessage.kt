package io.legado.app.help.storage

import android.content.Context
import io.legado.app.R
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestoreFailureReason
import io.legado.app.domain.model.RestoreOperationResult

internal fun RestoreFailureReason?.messageRes(): Int = when (this) {
    RestoreFailureReason.INVALID_BACKUP -> R.string.restore_failure_invalid_backup
    RestoreFailureReason.INVALID_CATEGORY_DATA -> R.string.restore_failure_invalid_category_data
    RestoreFailureReason.DECRYPTION -> R.string.restore_failure_decryption
    RestoreFailureReason.MISSING_PAYLOAD -> R.string.restore_failure_missing_payload
    RestoreFailureReason.FILE_ACCESS -> R.string.restore_failure_file_access
    RestoreFailureReason.STORAGE -> R.string.restore_failure_storage
    RestoreFailureReason.DATABASE -> R.string.restore_failure_database
    RestoreFailureReason.CONFIG -> R.string.restore_failure_config
    RestoreFailureReason.RESOURCE -> R.string.restore_failure_resource
    RestoreFailureReason.WEBDAV_NOT_CONFIGURED -> R.string.webdav_restore_reason_not_configured
    RestoreFailureReason.WEBDAV_INVALID_ADDRESS -> R.string.webdav_restore_reason_invalid_url
    RestoreFailureReason.WEBDAV_AUTHENTICATION -> R.string.webdav_restore_reason_auth_failed
    RestoreFailureReason.NETWORK -> R.string.webdav_restore_reason_network
    RestoreFailureReason.REMOTE_SERVICE -> R.string.webdav_restore_reason_server
    RestoreFailureReason.WEBDAV_CONFIG_CHANGED -> R.string.webdav_config_changed
    RestoreFailureReason.WEBDAV_UNKNOWN -> R.string.webdav_restore_reason_unknown
    RestoreFailureReason.UNKNOWN,
    null -> R.string.restore_failure_unknown
}

/** 供引导页与启动自动恢复等无详情弹窗入口展示清晰的失败/部分恢复原因。 */
internal fun RestoreOperationResult.formatQuickRestoreToast(context: Context): String {
    if (success) return context.getString(R.string.restore_success)
    val hasSuccessful = categories.any {
        it.status == RestoreCategoryStatus.RESTORED || it.status == RestoreCategoryStatus.UNCHANGED
    }
    val reasonText = failureReason?.let { context.getString(it.messageRes()) }
    if (!reasonText.isNullOrBlank()) {
        return context.getString(
            if (hasSuccessful) R.string.restore_partial_reason else R.string.restore_fail_reason,
            reasonText,
        )
    }
    return context.getString(
        if (hasSuccessful) R.string.restore_result_partial else R.string.restore_fail
    )
}
