package io.legado.app.help.storage

import com.google.gson.JsonParser
import java.io.File
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** 扫描结果中的技术信息，不写回 manifest.json。 */
data class BackupScanCategory(
    val id: String,
    val status: String,
    val itemCount: Int? = null,
    val files: List<String> = emptyList(),
    val configKeys: List<String> = emptyList(),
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

    private val directoryCategories: Set<String>
        get() = BackupRestoreCategoryCatalog.resourceDirByCategoryId.keys

    fun scan(root: File): BackupScanResult {
        val manifest = readManifest(root)
        val hasReadSettings = File(root, BackupRestoreCategoryCatalog.readSettingsFileName).isFile
        val categories = if (manifest != null) {
            manifest.categories.filterNot { it.id in BackupConfig.configCategoryIds }.mapNotNull { category ->
                val id = category.id
                if (id in directoryCategories) {
                    scanDirectoryCategory(root, id, category.status)
                } else {
                    scanCategory(root, id, category.status, category.itemCount)
                }
            }.distinctBy { it.id }.toMutableList()
        } else {
            BackupRestoreCategoryCatalog.filesByCategory.keys
                .filterNot { it in BackupConfig.configCategoryIds }
                .filterNot { it == "readSettings" && !hasReadSettings }
                .mapNotNull { category ->
                    scanCategory(root, category, null, null)
                }.distinctBy { it.id }.toMutableList()
        }

        // 旧备份没有 manifest，或 manifest 名称微调/未记录已有载荷时，按实际目录和已知类别补充。
        if (manifest != null) {
            BackupRestoreCategoryCatalog.filesByCategory.keys
                .filterNot { it in BackupConfig.configCategoryIds }
                .filterNot { it == "readSettings" && !hasReadSettings }
                .forEach { category ->
                    if (categories.none { it.id == category }) {
                        scanCategory(root, category, null, null)?.let(categories::add)
                    }
                }
        }
        directoryCategories.forEach { category ->
            if (categories.none { it.id == category }) {
                scanDirectoryCategory(root, category, null)?.let(categories::add)
            }
        }
        scanConfigCategories(root, manifest).forEach { category ->
            if (categories.none { it.id == category.id }) categories += category
        }
        return BackupScanResult(manifest = manifest, categories = categories)
    }

    /** 配置清单和恢复使用同一解析入口；只有实际载荷可以参与清空判断。 */
    internal fun scanConfigCategories(
        root: File,
        manifest: BackupManifestDocument? = null,
    ): List<BackupScanCategory> {
        val configFile = File(root, "config.xml")
        val hasReadSettings = File(root, BackupRestoreCategoryCatalog.readSettingsFileName).isFile
        val xmlResult = configFile.takeIf(File::isFile)
            ?.let { runCatching { readBackupConfigXml(it) } }
        val legacyValues = xmlResult?.getOrNull().orEmpty()
        val declared = manifest?.categories.orEmpty().associateBy { it.id }
        val ids = BackupConfig.configCategoryIds + if (hasReadSettings) {
            emptySet()
        } else {
            setOf("readSettings")
        }
        return ids.mapNotNull { id ->
            val preferenceFileName = BackupConfigPayloadCodec.preferenceFileByCategory[id]
            val categoryPayloadResult = preferenceFileName
                ?.let { runCatching { BackupConfigPayloadCodec.readCategoryPayload(root, it) } }
            val independentValuesResult = categoryPayloadResult
            val independentValues = categoryPayloadResult?.getOrNull()?.values
            val categoryValues = when {
                id == "readSettings" -> legacyValues.filterKeys {
                    BackupConfig.configCategoryForKey(it, hasReadSettings = false) == id
                }
                independentValues != null -> independentValues.filterKeys {
                    BackupConfig.configCategoryForKey(it) == id
                }
                else -> legacyValues.filterKeys {
                    BackupConfig.configCategoryForKey(it) == id
                }
            }
            val keys = categoryValues.keys
            val source = declared[id].takeUnless { id == "readSettings" }
            val expectedFiles = BackupRestoreCategoryCatalog.payloadFiles(root, id)
            val independentFiles = expectedFiles
                .filterNot { it == "config.xml" }
                .filter { File(root, it).isFile }
            val declaredExpectedMissing = source != null &&
                source.status != BACKUP_MANIFEST_STATUS_EMPTY &&
                expectedFiles.any { !File(root, it).isFile }
            val legacyConfigUsed = id == BackupConfig.configCategorySettings ||
                (independentValues == null && keys.isNotEmpty())
            val files = independentFiles + if (legacyConfigUsed && configFile.isFile) {
                listOf("config.xml")
            } else {
                emptyList()
            }
            val extraCount = categoryPayloadResult?.getOrNull()?.extras?.values?.sumOf { element ->
                when {
                    element.isJsonArray -> element.asJsonArray.size()
                    element.isJsonObject -> if (element.asJsonObject.entrySet().isEmpty()) 0 else 1
                    element.isJsonPrimitive -> 1
                    else -> 0
                }
            } ?: 0
            val nonPreferenceCounts = independentFiles
                .filterNot { it == preferenceFileName }
                .map { countPayloadItems(File(root, it)) }
            val usesLegacyXml = id == BackupConfig.configCategorySettings || independentValues == null
            val invalidXml = xmlResult?.isFailure == true && usesLegacyXml &&
                (files.isNotEmpty() ||
                    (source != null && source.status != BACKUP_MANIFEST_STATUS_EMPTY) ||
                    (manifest == null && id == BackupConfig.configCategorySettings))
            val invalidPayload = independentValuesResult?.isFailure == true ||
                nonPreferenceCounts.any { it == null }
            val count = when {
                invalidPayload -> null
                else -> keys.size + extraCount + nonPreferenceCounts.filterNotNull().sum()
            }
            if (!invalidXml && source == null && files.isEmpty()) return@mapNotNull null
            val invalid = invalidXml || invalidPayload
            val missing = !invalid &&
                (declaredExpectedMissing ||
                    (source != null && source.status != BACKUP_MANIFEST_STATUS_EMPTY && files.isEmpty()))
            val status = when {
                invalid -> BACKUP_MANIFEST_STATUS_INVALID
                missing -> BACKUP_MANIFEST_STATUS_MISSING
                count == 0 -> BACKUP_MANIFEST_STATUS_EMPTY
                else -> BACKUP_MANIFEST_STATUS_CONFIGURED
            }
            BackupScanCategory(
                id = id,
                status = status,
                itemCount = if (invalid || missing) null else count,
                files = if (invalidXml) listOf("config.xml") else files,
                configKeys = keys.sorted(),
            )
        }
    }
    private fun readManifest(root: File): BackupManifestDocument? {
        val file = File(root, BACKUP_MANIFEST_FILE_NAME)
        if (!file.isFile) return null
        return BackupManifestCodec.fromJson(file.readText())
    }

    private fun scanCategory(
        root: File,
        id: String,
        manifestStatus: String?,
        manifestItemCount: Int? = null,
    ): BackupScanCategory? {
        val expectedFiles = BackupRestoreCategoryCatalog.payloadFiles(root, id)
        val files = expectedFiles.filter { File(root, it).isFile }
        if (files.isEmpty()) {
            if (expectedFiles.isEmpty() && !BackupManifestCodec.isKnownCategoryId(id)) {
                return null
            }
            // 新版清单明确记录为空的类别也要保留，避免预览和结果把“明确为空”误当成“未备份”。
            return if (manifestStatus == BACKUP_MANIFEST_STATUS_EMPTY) {
                BackupScanCategory(
                    id = id,
                    status = BACKUP_MANIFEST_STATUS_EMPTY,
                    itemCount = 0,
                    files = emptyList(),
                )
            } else if (manifestStatus != null) {
                // 只有新版 manifest 能声明“应该存在但实际缺失”的类别；旧备份没有该信息，
                // 仍按实际文件扫描，避免把历史备份误报为损坏。
                BackupScanCategory(
                    id = id,
                    status = BACKUP_MANIFEST_STATUS_MISSING,
                    itemCount = null,
                    files = expectedFiles,
                )
            } else {
                null
            }
        }

        // 新版清单声明了一个由多个文件组成的类别时，任一载荷缺失都应报告缺失，
        // 不能只按剩余文件数量继续恢复并显示为完整类别。
        val missingFile = manifestStatus != null &&
            manifestStatus != BACKUP_MANIFEST_STATUS_EMPTY &&
            files.size < expectedFiles.size
        if (missingFile) {
            return BackupScanCategory(
                id = id,
                status = BACKUP_MANIFEST_STATUS_MISSING,
                itemCount = null,
                files = files,
            )
        }

        val countsByFile = files.associateWith { fileName ->
            val file = File(root, fileName)
            if (fileName == BackupRestoreCategoryCatalog.readSettingsFileName) {
                countReaderSettingsItems(file)
            } else {
                countPayloadItems(file)
            }
        }
        val invalidPayload = countsByFile.any { (file, count) ->
            count == null && !(id == "server" && File(root, file).length() > 0)
        }
        if (invalidPayload) {
            return BackupScanCategory(
                id = id,
                status = BACKUP_MANIFEST_STATUS_INVALID,
                itemCount = null,
                files = files,
            )
        }
        val counts = countsByFile.values.filterNotNull()
        val itemCount = counts.takeIf { it.size == files.size }?.sum()
            ?: manifestItemCount
            ?: if (id == "server" && files.any { File(root, it).length() > 0 }) 1 else null
        val status = manifestStatus ?: if (itemCount == 0) {
            BACKUP_MANIFEST_STATUS_EMPTY
        } else {
            BACKUP_MANIFEST_STATUS_DATA
        }
        return BackupScanCategory(id = id, status = status, itemCount = itemCount, files = files)
    }

    private fun scanDirectoryCategory(
        root: File,
        id: String,
        manifestStatus: String?,
    ): BackupScanCategory? {
        val directory = when (id) {
            "bubblePackages" -> File(root, Backup.bubblePackagesDirName)
                .takeIf { it.isDirectory }
                ?: File(root, Backup.legacyBubblePackagesFileName).takeIf { it.isFile }
            "backgroundResources" -> File(root, Backup.backgroundDirName).takeIf { it.isDirectory }
            "configResources" -> File(root, Backup.configResourceDirName).takeIf { it.isDirectory }
            else -> null
        }
        if (directory == null) {
            return when {
                manifestStatus == BACKUP_MANIFEST_STATUS_EMPTY ->
                    BackupScanCategory(id, BACKUP_MANIFEST_STATUS_EMPTY, 0, emptyList())
                manifestStatus != null ->
                    BackupScanCategory(id, BACKUP_MANIFEST_STATUS_MISSING, null, emptyList())
                else -> null
            }
        }
        val itemCount = if (directory.isFile) {
            1
        } else {
            directory.walkTopDown().count { it.isFile }
        }
        val status = manifestStatus ?: if (itemCount == 0) {
            BACKUP_MANIFEST_STATUS_EMPTY
        } else {
            BACKUP_MANIFEST_STATUS_DATA
        }
        return BackupScanCategory(
            id = id,
            status = status,
            itemCount = itemCount,
            files = listOf(directory.relativeTo(root).path),
        )
    }

    internal fun countReaderSettingsItems(file: File): Int? = runCatching {
        val json = JsonParser.parseString(file.readText())
        if (!json.isJsonObject) return@runCatching null
        val obj = json.asJsonObject
        val settings = obj.get("settings")?.takeIf { it.isJsonObject }?.asJsonObject
        if (settings != null) {
            val stylesCount = obj.get("styles")
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.size()
                ?: 0
            val shareCount = obj.get("shareStyle")
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.entrySet()
                ?.isNotEmpty()
                ?.let { if (it) 1 else 0 }
                ?: 0
            settings.entrySet().size + stylesCount + shareCount
        } else {
            if (obj.entrySet().isEmpty()) 0 else obj.entrySet().size
        }
    }.getOrNull()

    internal fun countPayloadItems(file: File): Int? = runCatching {
        val text = file.readText()
        val json = JsonParser.parseString(text)
        when {
            json.isJsonArray -> json.asJsonArray.size()
            json.isJsonObject -> if (json.asJsonObject.entrySet().isEmpty()) 0 else 1
            else -> null
        }
    }.getOrNull()
}

internal fun readBackupConfigXml(file: File): Map<String, Any?> {
    val xmlText = file.readText()
    require(
        !xmlText.contains("<!DOCTYPE", ignoreCase = true) &&
            !xmlText.contains("<!ENTITY", ignoreCase = true)
    ) {
        "配置 XML 不允许 DOCTYPE 或实体声明"
    }
    val map = mutableMapOf<String, Any?>()
    val factory = XmlPullParserFactory.newInstance()
    runCatching { factory.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    val parser = factory.newPullParser()
    xmlText.reader().use { reader ->
        parser.setInput(reader)
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
                if (parser.depth == 1) {
                    if (parser.name != "map") {
                        skipXmlSubtree(parser)
                    }
                } else {
                    val tagName = parser.name
                    val name = parser.getAttributeValue(null, "name")
                    if (name == null) {
                        skipXmlSubtree(parser)
                    } else {
                        when (tagName) {
                            "string" -> map[name] = parser.nextText()
                            "int" -> {
                                map[name] = parser.getAttributeValue(null, "value")
                                    ?.toInt() ?: error("配置 $name 缺少有效 int 值")
                                skipXmlSubtree(parser)
                            }
                            "long" -> {
                                map[name] = parser.getAttributeValue(null, "value")
                                    ?.toLong() ?: error("配置 $name 缺少有效 long 值")
                                skipXmlSubtree(parser)
                            }
                            "float" -> {
                                map[name] = parser.getAttributeValue(null, "value")
                                    ?.toFloat() ?: error("配置 $name 缺少有效 float 值")
                                skipXmlSubtree(parser)
                            }
                            "boolean" -> {
                                val value = parser.getAttributeValue(null, "value")
                                    ?: error("配置 $name 缺少有效 boolean 值")
                                require(value == "true" || value == "false") {
                                    "配置 $name 的 boolean 值无效"
                                }
                                map[name] = value.toBoolean()
                                skipXmlSubtree(parser)
                            }
                            "set" -> {
                                val items = linkedSetOf<String>()
                                var innerEvent = parser.next()
                                while (!(innerEvent == XmlPullParser.END_TAG && parser.name == "set") &&
                                    innerEvent != XmlPullParser.END_DOCUMENT
                                ) {
                                    if (innerEvent == XmlPullParser.START_TAG) {
                                        if (parser.name == "string") {
                                            items += parser.nextText()
                                        } else {
                                            skipXmlSubtree(parser)
                                        }
                                    }
                                    innerEvent = parser.next()
                                }
                                map[name] = items
                            }
                            else -> skipXmlSubtree(parser)
                        }
                    }
                }
            }
            eventType = parser.next()
        }
    }
    return map
}

private fun skipXmlSubtree(parser: XmlPullParser) {
    var depth = 1
    while (depth > 0) {
        when (parser.next()) {
            XmlPullParser.START_TAG -> depth++
            XmlPullParser.END_TAG -> depth--
            XmlPullParser.END_DOCUMENT -> return
        }
    }
}
