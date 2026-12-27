package io.legado.app.domain.model

import androidx.compose.runtime.Immutable

/** 备份与恢复过程中的可观察进度，不包含敏感信息。 */
@Immutable
data class BackupRestoreProgress(
    val operationId: String,
    val stage: BackupRestoreStage,
    val current: Int = 0,
    val total: Int = 0,
    val warnings: Int = 0,
    val failures: Int = 0,
    val category: String? = null,
    val categoryCurrent: Int = 0,
    val categoryTotal: Int = 0,
)
