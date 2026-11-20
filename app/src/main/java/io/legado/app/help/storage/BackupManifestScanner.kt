package io.legado.app.help.storage

import com.google.gson.JsonParser
import io.legado.app.utils.GSON
import java.io.File

/** 扫描结果中的技术信息，不写回 manifest.json。 */
data class BackupScanCategory(
    val id: String,
    val status: String,
    val itemCount: Int? = null,
    val files: List<String> = emptyList(),
)

data class BackupScanResult(
    val manifest: BackupManifestDocument? = null,
    val categories: List<BackupScanCategory> = emptyList(),
) {
    val hasManifest: Boolean get() = manifest != null
}

/**
 * 读取新旧备份的用户类别。
 *
 * 新备份优先使用 manifest.json 的类别状态；旧备份没有清单时，只按 main 的类别目录扫描实际载荷。
 * 文件列表只存在于扫描结果，避免把技术字段重新塞入用户层清单模型。
 */
object BackupManifestScanner {

    fun scan(root: File): BackupScanResult {
        val manifest = readManifest(root)
        val categories = if (manifest != null) {
            manifest.categories.mapNotNull { category ->
                scanCategory(root, category.id, category.status)
            }
        } else {
            BackupRestoreCategoryCatalog.filesByCategory.keys.mapNotNull { category ->
                scanCategory(root, category, null)
            }
        }.toMutableList()

        val bubbleDir = File(root, Backup.bubblePackagesDirName)
        val legacyBubbleFile = File(root, Backup.legacyBubblePackagesFileName)
        if (bubbleDir.isDirectory || legacyBubbleFile.isFile) {
            categories += BackupScanCategory(
                id = "bubblePackages",
                status = BACKUP_MANIFEST_STATUS_DATA,
                itemCount = if (bubbleDir.isDirectory) {
                    bubbleDir.listFiles()?.count { it.isDirectory } ?: 0
                } else {
                    1
                },
                files = listOfNotNull(
                    Backup.bubblePackagesDirName.takeIf { bubbleDir.isDirectory },
                    Backup.legacyBubblePackagesFileName.takeIf { legacyBubbleFile.isFile },
                ),
            )
        }
        if (File(root, Backup.backgroundDirName).isDirectory) {
            categories += BackupScanCategory(
                id = "backgroundResources",
                status = BACKUP_MANIFEST_STATUS_DATA,
                files = listOf(Backup.backgroundDirName),
            )
        }
        if (File(root, Backup.configResourceDirName).isDirectory) {
            categories += BackupScanCategory(
                id = "configResources",
                status = BACKUP_MANIFEST_STATUS_DATA,
                files = listOf(Backup.configResourceDirName),
            )
        }
        return BackupScanResult(manifest = manifest, categories = categories)
    }

    private fun readManifest(root: File): BackupManifestDocument? {
        val file = File(root, BACKUP_MANIFEST_FILE_NAME)
        if (!file.isFile) return null
        return runCatching {
            GSON.fromJson(file.readText(), BackupManifestDocument::class.java)
        }.getOrNull()
    }

    private fun scanCategory(root: File, id: String, manifestStatus: String?): BackupScanCategory? {
        val files = BackupRestoreCategoryCatalog.filesByCategory[id].orEmpty()
            .filter { File(root, it).isFile }
        if (files.isEmpty()) return null

        val counts = files.mapNotNull { countJsonArray(File(root, it)) }
        val itemCount = counts.takeIf { it.size == files.size }?.sum()
        val status = manifestStatus ?: if (itemCount == 0) {
            BACKUP_MANIFEST_STATUS_EMPTY
        } else {
            BACKUP_MANIFEST_STATUS_DATA
        }
        return BackupScanCategory(id = id, status = status, itemCount = itemCount, files = files)
    }

    private fun countJsonArray(file: File): Int? = runCatching {
        JsonParser.parseString(file.readText()).takeIf { it.isJsonArray }?.asJsonArray?.size()
    }.getOrNull()
}
