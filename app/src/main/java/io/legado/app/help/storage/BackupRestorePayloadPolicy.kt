package io.legado.app.help.storage

import com.google.gson.JsonParser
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
            when {
                file.name in BackupConfigPayloadCodec.preferenceFileByCategory.values -> {
                    runCatching {
                        BackupConfigPayloadCodec.readCategoryPayload(root, file.name)
                    }.getOrNull() != null
                }
                file.name == BackupRestoreCategoryCatalog.readSettingsFileName -> {
                    isValidReaderSettingsPayload(file)
                }
                file.name == BackupRestoreCategoryCatalog.legacyReadConfigFileName -> {
                    runCatching {
                        JsonParser.parseString(file.readText()).isJsonArray
                    }.getOrDefault(false)
                }
                file.name == BackupRestoreCategoryCatalog.legacyShareReadConfigFileName -> {
                    runCatching {
                        JsonParser.parseString(file.readText()).isJsonObject
                    }.getOrDefault(false)
                }
                category == "server" -> {
                    BackupManifestScanner.countPayloadItems(file) != null ||
                        runCatching {
                            file.length() > 0 && file.readText().isNotBlank()
                        }.getOrDefault(false)
                }
                else -> BackupManifestScanner.countPayloadItems(file) != null
            }
        }
    }

    private fun isValidReaderSettingsPayload(file: File): Boolean = runCatching {
        val root = JsonParser.parseString(file.readText())
            .takeIf { it.isJsonObject }?.asJsonObject ?: return@runCatching false
        val formatVersion = root.get("formatVersion")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asInt
        if (formatVersion != 1) return@runCatching false
        if (root.get("settings")?.isJsonObject != true) return@runCatching false
        val styles = root.get("styles")
        if (styles != null && !styles.isJsonNull && !styles.isJsonArray) return@runCatching false
        val shareStyle = root.get("shareStyle")
        if (shareStyle != null && !shareStyle.isJsonNull && !shareStyle.isJsonObject) return@runCatching false
        true
    }.getOrDefault(false)
}
