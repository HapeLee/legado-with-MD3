package io.legado.app.help.storage

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 备份 ZIP 中面向用户的清单文件名。
 *
 * 清单只描述用户类别及其内容状态，不保存 ZIP 文件归属、恢复索引、配置键名或敏感配置原文。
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
 * [id] 是内部稳定类别标识，写出 manifest.json 时转换为规范中文名称，读入时通过固定映射表反查；
 * [status] 用于区分有内容、已配置和明确为空，避免页面把“未备份”误认为“空类别”。
 */
data class BackupManifestCategory(
    val id: String,
    val status: String,
    /** 按类别定义统计的用户数据数量，无法解析或为空时可省略。 */
    val itemCount: Int? = null,
)

const val BACKUP_MANIFEST_STATUS_DATA = "data"
const val BACKUP_MANIFEST_STATUS_EMPTY = "empty"
const val BACKUP_MANIFEST_STATUS_CONFIGURED = "configured"
const val BACKUP_MANIFEST_STATUS_MISSING = "missing"

/**
 * 负责 manifest.json 的中文可读格式写出与中英文兼容读取。
 *
 * 写出时使用纯中文字段并省略空值与 0 数量，不输出内部 ID 或配置键名；
 * 读取时通过固定的“规范中文名称 ↔ 类别 ID”映射表还原稳定 ID，确保跨系统语言一致。
 */
object BackupManifestCodec {

    private const val KEY_BACKUP_INFO = "备份信息"
    private const val KEY_FORMAT_VERSION = "备份格式版本"
    private const val KEY_LEGACY_FORMAT_VERSION = "清单格式版本"
    private const val KEY_APP_VERSION = "应用版本"
    private const val KEY_LEGACY_APP_VERSION = "生成应用版本"
    private const val KEY_CREATED_AT = "创建时间"
    private const val KEY_LEGACY_CREATED_AT = "备份时间"
    private const val KEY_CATEGORIES = "数据类别列表"
    private const val KEY_CATEGORY_NAME = "名称"
    private const val KEY_CATEGORY_STATUS = "状态"
    private const val KEY_CATEGORY_COUNT = "数量"

    private const val STATUS_LABEL_DATA = "已备份"
    private const val STATUS_LABEL_CONFIGURED = "已配置"
    private const val STATUS_LABEL_EMPTY = "空"
    private const val STATUS_LABEL_MISSING = "缺失"

    private const val CREATED_AT_PATTERN = "yyyy-MM-dd HH:mm:ss"

    private val prettyGson = GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create()

    private val categoryDisplayNameById: Map<String, String> = linkedMapOf(
        "bookshelf" to "书架",
        "bookmark" to "书签与划线",
        "bookGroup" to "书架分组",
        "bookSource" to "书源",
        "rssSource" to "订阅源",
        "rssStar" to "RSS 收藏",
        "replaceRule" to "替换规则",
        "readRecord" to "阅读记录",
        "searchHistory" to "搜索历史",
        "sourceSub" to "书源订阅",
        "txtTocRule" to "TXT 目录规则",
        "httpTTS" to "HTTP 朗读源与音色",
        "keyboardAssists" to "键盘辅助",
        "dictRule" to "字典规则",
        "homepageModules" to "首页书源模块",
        "homepageCustomSets" to "首页自定义合集",
        "highlightRule" to "高亮规则",
        "highlightTagRule" to "标签规则",
        "tagGroupRule" to "标签分组规则",
        "server" to "服务器配置",
        "directLinkUploadRule" to "直链上传配置",
        "readSettings" to "阅读界面、菜单与操作设置",
        "themeConfig" to "主题与外观设置",
        "coverConfig" to "封面生成与显示设置",
        "mainNavigation" to "主界面导航与底栏设置",
        "homepageSettings" to "首页仪表盘与显示设置",
        "bookshelfSettings" to "书架布局与显示设置",
        "mangaSettings" to "漫画阅读与显示设置",
        "settings" to "应用通用设置",
        "bubblePackages" to "段评气泡包",
        "backgroundResources" to "阅读背景图",
        "configResources" to "主题与界面资源",
    )

    private val categoryIdByDisplayName: Map<String, String> =
        categoryDisplayNameById.entries.associate { (id, name) -> name to id } + mapOf(
            "首页模块" to "homepageModules",
            "首页自定义" to "homepageCustomSets",
            "首页组件与布局设置" to "homepageSettings",
        )

    fun displayNameForCategory(categoryId: String): String {
        val normalizedId = if (categoryId == "readConfig") "readSettings" else categoryId
        return categoryDisplayNameById[normalizedId] ?: normalizedId
    }

    fun categoryIdForDisplayName(displayName: String): String {
        val trimmed = displayName.trim()
        val resolved = categoryIdByDisplayName[trimmed] ?: trimmed
        return if (resolved == "readConfig") "readSettings" else resolved
    }

    fun toJson(document: BackupManifestDocument): String {
        val root = JsonObject()
        val info = JsonObject().apply {
            addProperty(KEY_FORMAT_VERSION, document.formatVersion)
            if (document.appVersion.isNotBlank()) {
                addProperty(KEY_APP_VERSION, document.appVersion)
            }
            if (document.createdAt > 0L) {
                addProperty(KEY_CREATED_AT, formatCreatedAt(document.createdAt))
            }
        }
        root.add(KEY_BACKUP_INFO, info)

        if (document.categories.isNotEmpty()) {
            val categoryArray = JsonArray()
            document.categories.forEach { category ->
                val item = JsonObject().apply {
                    addProperty(KEY_CATEGORY_NAME, displayNameForCategory(category.id))
                    addProperty(KEY_CATEGORY_STATUS, statusLabelFor(category.status))
                    val count = category.itemCount
                    if (count != null && count > 0) {
                        addProperty(KEY_CATEGORY_COUNT, count)
                    }
                }
                categoryArray.add(item)
            }
            root.add(KEY_CATEGORIES, categoryArray)
        }
        return prettyGson.toJson(root)
    }

    fun fromJson(json: String): BackupManifestDocument? = runCatching {
        val element = JsonParser.parseString(json)
        if (!element.isJsonObject) return@runCatching null
        val root = element.asJsonObject
        if (root.has(KEY_BACKUP_INFO) || root.has(KEY_CATEGORIES)) {
            parseChineseManifest(root)
        } else {
            parseEnglishManifest(root)
        }
    }.getOrNull()

    private fun parseChineseManifest(root: JsonObject): BackupManifestDocument {
        val info = root.get(KEY_BACKUP_INFO)?.takeIf { it.isJsonObject }?.asJsonObject
        val formatVersion = info?.intOrNull(KEY_FORMAT_VERSION)
            ?: info?.intOrNull(KEY_LEGACY_FORMAT_VERSION)
            ?: BACKUP_MANIFEST_FORMAT_VERSION
        val appVersion = info?.stringOrNull(KEY_APP_VERSION)
            ?: info?.stringOrNull(KEY_LEGACY_APP_VERSION)
            ?: ""
        val createdAt = info?.createdAtOrNull(KEY_CREATED_AT)
            ?: info?.createdAtOrNull(KEY_LEGACY_CREATED_AT)
            ?: 0L
        val categories = root.get(KEY_CATEGORIES)
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { entry ->
                val obj = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val rawName = obj.stringOrNull(KEY_CATEGORY_NAME)?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val status = statusCodeFor(obj.stringOrNull(KEY_CATEGORY_STATUS))
                val itemCount = obj.intOrNull(KEY_CATEGORY_COUNT)
                    ?: if (status == BACKUP_MANIFEST_STATUS_EMPTY) 0 else null
                BackupManifestCategory(
                    id = categoryIdForDisplayName(rawName),
                    status = status,
                    itemCount = itemCount,
                )
            }
            .orEmpty()
        return BackupManifestDocument(
            formatVersion = formatVersion,
            appVersion = appVersion,
            createdAt = createdAt,
            categories = categories,
        )
    }

    private fun parseEnglishManifest(root: JsonObject): BackupManifestDocument? {
        if (!root.has("formatVersion") && !root.has("createdAt") && !root.has("categories")) {
            return null
        }
        val formatVersion = root.intOrNull("formatVersion") ?: BACKUP_MANIFEST_FORMAT_VERSION
        val appVersion = root.stringOrNull("appVersion").orEmpty()
        val createdAt = root.createdAtOrNull("createdAt") ?: 0L
        val categories = root.get("categories")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { entry ->
                val obj = entry.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val rawId = obj.stringOrNull("id")?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val status = statusCodeFor(obj.stringOrNull("status"))
                val itemCount = obj.intOrNull("itemCount")
                    ?: if (status == BACKUP_MANIFEST_STATUS_EMPTY) 0 else null
                BackupManifestCategory(
                    id = if (rawId == "readConfig") "readSettings" else rawId,
                    status = status,
                    itemCount = itemCount,
                )
            }
            .orEmpty()
        return BackupManifestDocument(
            formatVersion = formatVersion,
            appVersion = appVersion,
            createdAt = createdAt,
            categories = categories,
        )
    }

    private fun statusLabelFor(status: String): String = when (status) {
        BACKUP_MANIFEST_STATUS_DATA -> STATUS_LABEL_DATA
        BACKUP_MANIFEST_STATUS_CONFIGURED -> STATUS_LABEL_CONFIGURED
        BACKUP_MANIFEST_STATUS_EMPTY -> STATUS_LABEL_EMPTY
        BACKUP_MANIFEST_STATUS_MISSING -> STATUS_LABEL_MISSING
        else -> status
    }

    private fun statusCodeFor(raw: String?): String = when (raw?.trim()) {
        STATUS_LABEL_DATA, BACKUP_MANIFEST_STATUS_DATA -> BACKUP_MANIFEST_STATUS_DATA
        STATUS_LABEL_CONFIGURED, BACKUP_MANIFEST_STATUS_CONFIGURED -> BACKUP_MANIFEST_STATUS_CONFIGURED
        STATUS_LABEL_EMPTY, "无内容", BACKUP_MANIFEST_STATUS_EMPTY -> BACKUP_MANIFEST_STATUS_EMPTY
        STATUS_LABEL_MISSING, BACKUP_MANIFEST_STATUS_MISSING -> BACKUP_MANIFEST_STATUS_MISSING
        null, "" -> BACKUP_MANIFEST_STATUS_DATA
        else -> raw.trim()
    }

    private fun formatCreatedAt(timestamp: Long): String =
        SimpleDateFormat(CREATED_AT_PATTERN, Locale.ROOT).format(Date(timestamp))

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.intOrNull(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

    private fun JsonObject.createdAtOrNull(key: String): Long? {
        val primitive = get(key)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
        if (primitive.isNumber) return primitive.asLong
        val text = primitive.asString.trim()
        if (text.isEmpty()) return null
        return text.toLongOrNull() ?: runCatching {
            SimpleDateFormat(CREATED_AT_PATTERN, Locale.ROOT).parse(text)?.time
        }.getOrNull()
    }
}
