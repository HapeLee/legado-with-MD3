package io.legado.app.help.storage

import java.io.File

/**
 * 清空恢复的纯载荷门禁。
 *
 * 只有完整的载荷组全部存在且可解析时才允许清空本机数据。
 * 明确为空是有效备份状态，已选择时应清空为对应空结果；缺失或损坏不得触发删除。
 */
internal object BackupRestorePayloadPolicy {

    fun hasCompleteRestorablePayloadGroup(category: String, root: File): Boolean {
        val expectedFiles = BackupRestoreCategoryCatalog.payloadFiles(root, category)
            .map { File(root, it) }
        if (expectedFiles.isEmpty()) return false
        if (expectedFiles.any { !it.isFile }) return false
        return expectedFiles.all { file ->
            if (file.name in BackupConfigPayloadCodec.preferenceFileByCategory.values) {
                runCatching {
                    BackupConfigPayloadCodec.readCategoryPayload(root, file.name)
                }.getOrNull() != null
            } else if (file.name in BackupConfigPayloadCodec.legacyPreferenceFileByCategory.values) {
                runCatching {
                    BackupConfigPayloadCodec.readValues(root, file.name)
                }.getOrNull() != null
            } else {
                BackupManifestScanner.countPayloadItems(file) != null ||
                    (category == "server" && file.length() > 0)
            }
        }
    }
}
