package io.legado.app.domain.model.settings

import androidx.compose.runtime.Immutable

@Immutable
data class BackupSettings(
    val webDavUrl: String = "",
    val webDavAccount: String = "",
    val webDavPassword: String = "",
    val webDavDir: String = "legado",
    val webDavDeviceName: String = "",
    /** WebDAV 备份保留数量；0 表示不限制。 */
    val webDavBackupLimit: Int = 0,
    val syncBookProgress: Boolean = true,
    val syncBookProgressPlus: Boolean = false,
    val autoCheckNewBackup: Boolean = true,
    val onlyLatestBackup: Boolean = true,
    val backupSyncMode: String = "both",
    val backupPath: String? = null,
)

/** 留空或非法输入均视为不限制；负数按不限制处理。 */
fun parseWebDavBackupLimitInput(input: String): Int =
    input.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
