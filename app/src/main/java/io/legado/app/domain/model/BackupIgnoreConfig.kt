package io.legado.app.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** 备份/恢复忽略配置的一条可选项。 */
@Immutable
data class BackupIgnoreEntry(
    val key: String,
    val title: String,
    val checked: Boolean,
)

/** 忽略配置快照：通过 Gateway/UseCase 在 IO 线程加载与写回。 */
@Immutable
data class BackupIgnoreConfigSnapshot(
    val restoreConfigItems: ImmutableList<BackupIgnoreEntry> = persistentListOf(),
    val backupConfigItems: ImmutableList<BackupIgnoreEntry> = persistentListOf(),
    val restoreDbItems: ImmutableList<BackupIgnoreEntry> = persistentListOf(),
    val backupDbItems: ImmutableList<BackupIgnoreEntry> = persistentListOf(),
)
