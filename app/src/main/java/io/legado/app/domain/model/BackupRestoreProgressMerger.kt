package io.legado.app.domain.model

/** 合并同一次备份/恢复的阶段进度，拒绝混入旧操作事件。 */
object BackupRestoreProgressMerger {
    fun merge(
        previous: BackupRestoreProgress?,
        incoming: BackupRestoreProgress,
    ): BackupRestoreProgress {
        if (previous == null || previous.operationId != incoming.operationId) return incoming
        return if (incoming.total == 0 && previous.total > 0) {
            incoming.copy(
                current = previous.current,
                total = previous.total,
                warnings = maxOf(incoming.warnings, previous.warnings),
                failures = maxOf(incoming.failures, previous.failures),
            )
        } else {
            incoming.copy(
                warnings = maxOf(incoming.warnings, previous.warnings),
                failures = maxOf(incoming.failures, previous.failures),
            )
        }
    }
}
