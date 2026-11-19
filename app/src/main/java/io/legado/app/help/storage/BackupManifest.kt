package io.legado.app.help.storage

/**
 * 备份 ZIP 中面向用户的清单文件名。
 *
 * 清单只描述用户类别及其内容状态，不保存 ZIP 文件归属、恢复索引或敏感配置原文。
 */
const val BACKUP_MANIFEST_FILE_NAME = "manifest.json"
const val BACKUP_MANIFEST_FORMAT_VERSION = 1

/** manifest.json 的用户层模型。 */
data class BackupManifestDocument(
    val formatVersion: Int = BACKUP_MANIFEST_FORMAT_VERSION,
    val appVersion: String = "",
    val createdAt: Long,
    val categories: List<BackupManifestCategory> = emptyList(),
)

/**
 * 清单中的用户类别。
 *
 * [id] 是稳定类别标识，名称由当前应用根据类别目录本地化；[status] 用于区分
 * 有内容和明确为空，避免页面把“未备份”误认为“空类别”。
 */
data class BackupManifestCategory(
    val id: String,
    val status: String,
    val itemCount: Int? = null,
)

const val BACKUP_MANIFEST_STATUS_DATA = "data"
const val BACKUP_MANIFEST_STATUS_EMPTY = "empty"
const val BACKUP_MANIFEST_STATUS_CONFIGURED = "configured"
