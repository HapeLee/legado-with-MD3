package io.legado.app.help.storage

import io.legado.app.domain.model.BackupConfigKeyReport
import io.legado.app.domain.model.BackupConfigKeyStatus
import kotlinx.collections.immutable.toImmutableMap

/**
 * 只计算配置键状态
 */
object BackupConfigIntegrityChecker {

    fun check(
        snapshotKeys: Set<String>,
        written: Set<String>,
        ignored: Set<String>,
        unsupported: Set<String>,
        failed: Set<String> = emptySet(),
        requiredKeys: Set<String> = emptySet(),
        defaultKeys: Set<String> = emptySet(),
    ): BackupConfigKeyReport {
        val normalizedFailed = failed.intersect(snapshotKeys)
        val normalizedUnsupported = unsupported
            .subtract(normalizedFailed)
            .intersect(snapshotKeys)
        val normalizedIgnored = ignored
            .subtract(normalizedFailed)
            .subtract(normalizedUnsupported)
            .intersect(snapshotKeys)
        val normalizedWritten = written
            .subtract(normalizedFailed)
            .subtract(normalizedUnsupported)
            .subtract(normalizedIgnored)
            .intersect(snapshotKeys)
        val statuses = linkedMapOf<String, BackupConfigKeyStatus>()
        snapshotKeys.sorted().forEach { key ->
            statuses[key] = when {
                key in normalizedFailed -> BackupConfigKeyStatus.WRITE_FAILED
                key in normalizedUnsupported -> BackupConfigKeyStatus.UNSUPPORTED
                key in normalizedIgnored -> BackupConfigKeyStatus.IGNORED
                key in normalizedWritten -> BackupConfigKeyStatus.WRITTEN
                else -> BackupConfigKeyStatus.WRITE_FAILED
            }
        }
        val missingKeys = requiredKeys - snapshotKeys
        missingKeys.sorted().forEach { key ->
            statuses[key] = if (key in defaultKeys) {
                BackupConfigKeyStatus.DEFAULT
            } else {
                BackupConfigKeyStatus.NOT_SET
            }
        }
        return BackupConfigKeyReport(statuses.toImmutableMap())
    }
}
