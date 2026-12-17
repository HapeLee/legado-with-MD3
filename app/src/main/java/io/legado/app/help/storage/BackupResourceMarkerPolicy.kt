package io.legado.app.help.storage

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.io.File

/** 备份资源标记、阅读资源和高亮规则外部资源的映射规则。 */
internal object BackupResourceMarkerPolicy {

    private const val MAX_RELATIVE_PATH_LENGTH = 512

    private val markerPattern = Regex("""backup-resource:([^"'\\\n\r<>]+)""")

    private val nestedJsonIconFields = setOf("readMenuCustomIcons", "titleBarCustomIcons")

    /**
     * 校验 `backup-resource:` 标记后的相对路径是否安全：
     * 拒绝空串、空白、控制字符、反斜杠、冒号/盘符、绝对路径、`.`/`..` 及超长路径。
     */
    fun isSafeRelativeResourcePath(relativePath: String): Boolean {
        if (relativePath.isBlank() || relativePath.length > MAX_RELATIVE_PATH_LENGTH) return false
        if (relativePath.any { it.code < 0x20 || it.code == 0x7F }) return false
        if ('\\' in relativePath || ':' in relativePath || '<' in relativePath || '>' in relativePath) return false
        if (relativePath.startsWith('/') || relativePath.endsWith('/')) return false
        val segments = relativePath.split('/')
        return segments.all { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** 将受限相对路径解析为 [rootDir] 内的规范文件；越界或非法路径返回 `null`。 */
    fun resolveSafeResourceFile(rootDir: File, relativePath: String): File? {
        if (!isSafeRelativeResourcePath(relativePath)) return null
        val canonicalRoot = runCatching { rootDir.canonicalFile }.getOrNull() ?: return null
        val candidate = runCatching { File(canonicalRoot, relativePath).canonicalFile }.getOrNull()
            ?: return null
        val rootPath = canonicalRoot.path
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
        return candidate.takeIf { it.path.startsWith(prefix) }
    }

    /** 清洗单段备份资源文件名，阻断路径分隔符及 `.`/`..` 等非法文件名。 */
    fun sanitizeResourceFileName(rawName: String?): String? {
        val trimmed = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val sanitized = trimmed.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return sanitized.takeIf { it.isNotBlank() && it != "." && it != ".." }
    }

    /** 校验并保留阅读背景图原始单段文件名（允许中文与空格，仅阻断路径分隔符与非法相对段）。 */
    fun sanitizeBackgroundFileName(rawName: String?): String? {
        val trimmed = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if ('/' in trimmed || '\\' in trimmed || trimmed == "." || trimmed == "..") return null
        return trimmed.takeIf(::isSafeRelativeResourcePath)
    }

    /** 提取备份载荷中实际引用的安全资源相对路径。 */
    fun resourceMarkerPaths(json: String): Set<String> =
        markerPattern.findAll(json)
            .map { it.groupValues[1] }
            .filter(::isSafeRelativeResourcePath)
            .toSet()

    private val highlightResourceFields = setOf("fontPath", "bgImage")

    fun resolveMarkers(json: String, resolvePath: (String) -> String): String =
        markerPattern.replace(json) { match ->
            resolvePath(match.groupValues[1]).replace("\\", "\\\\")
        }

    /**
     * 按 JSON 字段语义把已复制的阅读设置资源写入 `backup-resource:` 标记，
     * 消除裸字符串替换导致的前缀碰撞与嵌套 JSON 转义破坏。
     */
    fun rewriteReadSettingsResources(
        json: String,
        readMenuIconMarkers: Map<String, String>,
        titleBarIconMarkers: Map<String, String>,
        bookmarkBadgeMarker: String?,
    ): String {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return json
        val settingsObj = root.get("settings")?.takeIf { it.isJsonObject }?.asJsonObject ?: root

        fun rewriteIconMap(fieldName: String, markers: Map<String, String>) {
            if (markers.isEmpty()) return
            val raw = settingsObj.get(fieldName)
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString ?: return
            val iconMap = GSON.fromJsonObject<Map<String, String>>(raw).getOrNull() ?: return
            val updated = iconMap.mapValues { (key, value) ->
                markers[key]?.let { "backup-resource:$it" } ?: value
            }
            settingsObj.addProperty(fieldName, GSON.toJson(updated))
        }

        rewriteIconMap("readMenuCustomIcons", readMenuIconMarkers)
        rewriteIconMap("titleBarCustomIcons", titleBarIconMarkers)
        if (bookmarkBadgeMarker != null) {
            settingsObj.addProperty("bookmarkBadgeImage", "backup-resource:$bookmarkBadgeMarker")
        }
        return root.toString()
    }

    /**
     * 按 JSON 字段语义解析阅读设置中的资源标记，避免嵌套 JSON 字符串（如自定义图标映射）
     * 中的转义反斜杠在纯正则替换中被误匹配或破坏 JSON 语法。
     */
    fun resolveReadSettingsMarkers(json: String, resolvePath: (String) -> String): String {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return resolveMarkers(json, resolvePath)
        root.entrySet().toList().forEach { (key, element) ->
            if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return@forEach
            val value = element.asString
            if (!value.contains("backup-resource:")) return@forEach
            if (key in nestedJsonIconFields) {
                val innerMap = GSON.fromJsonObject<Map<String, String>>(value).getOrNull()
                if (innerMap != null) {
                    val resolvedMap = innerMap.mapValues { (_, iconPath) ->
                        if (iconPath.startsWith("backup-resource:")) {
                            resolvePath(iconPath.removePrefix("backup-resource:"))
                        } else {
                            iconPath
                        }
                    }
                    root.addProperty(key, GSON.toJson(resolvedMap))
                    return@forEach
                }
            }
            val resolvedValue = if (value.startsWith("backup-resource:")) {
                resolvePath(value.removePrefix("backup-resource:"))
            } else {
                markerPattern.replace(value) { match -> resolvePath(match.groupValues[1]) }
            }
            root.addProperty(key, resolvedValue)
        }
        return root.toString()
    }

    fun mergeLocalMarkers(backupJson: String, currentJson: String): String {
        val backupMap = GSON.fromJsonObject<Map<String, String>>(backupJson).getOrNull()
            ?: return backupJson
        val currentMap = GSON.fromJsonObject<Map<String, String>>(currentJson).getOrNull()
            .orEmpty()
        val merged = backupMap.mapValues { (key, value) ->
            if (value.startsWith("backup-resource:")) currentMap[key].orEmpty() else value
        }
        return GSON.toJson(merged)
    }

    /**
     * 备份高亮规则时只复制规则实际引用的字体和图片文件，并把字段改写为稳定资源标记。
     * 这里刻意不递归复制整个 fontFolder：大目录会显著拖慢备份并撑大 ZIP，
     * 而规则未引用的文件恢复后也不会被读取。缺失资源在恢复时产生结构化警告。
     * [copy] 返回备份内相对路径；返回空表示复制失败，原字段保持不变。
     */
    fun rewriteHighlightRuleResources(
        json: String,
        copy: (field: String, sourcePath: String, index: Int, ruleId: String) -> String?,
    ): String = transformHighlightRuleResources(json) { _, field, value, index, ruleId ->
        if (value.startsWith("backup-resource:")) {
            value
        } else {
            copy(field, value, index, ruleId)?.let { "backup-resource:$it" } ?: value
        }
    }

    /** 恢复高亮规则时把资源标记解析到应用管理目录。 */
    fun resolveHighlightRuleResources(
        json: String,
        resolvePath: (String) -> String,
    ): String = transformHighlightRuleResources(json) { _, _, value, _, _ ->
        if (value.startsWith("backup-resource:")) {
            resolvePath(value.removePrefix("backup-resource:"))
        } else {
            value
        }
    }

    private val readStyleBackgroundFields = listOf(
        "bgType" to "bgStr",
        "bgTypeNight" to "bgStrNight",
        "bgTypeEInk" to "bgStrEInk",
    )

    /**
     * 将阅读排版样式（数组或单对象）中 `bgType* == 2` 的背景图路径按文件名重映射到本机已恢复目录，
     * 修复跨包（如 debug/release）或换机恢复时旧绝对路径失效的问题。
     */
    fun rewriteReadStyleBackgroundPaths(
        json: String,
        resolveRestoredPath: (fileName: String) -> String?,
    ): String {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return json
        fun rewriteStyleObject(obj: JsonObject) {
            readStyleBackgroundFields.forEach { (typeField, strField) ->
                val bgType = obj.get(typeField)
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asInt
                if (bgType != 2) return@forEach
                val rawValue = obj.get(strField)
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                    ?.takeIf { it.isNotBlank() }
                    ?: return@forEach
                val candidateName = rawValue.substringAfterLast('/').substringAfterLast('\\')
                val safeName = sanitizeBackgroundFileName(candidateName) ?: return@forEach
                val resolved = resolveRestoredPath(safeName) ?: return@forEach
                obj.addProperty(strField, resolved)
            }
        }
        when {
            root.isJsonArray -> root.asJsonArray.forEach { el ->
                if (el.isJsonObject) rewriteStyleObject(el.asJsonObject)
            }
            root.isJsonObject -> rewriteStyleObject(root.asJsonObject)
            else -> return json
        }
        return root.toString()
    }

    private inline fun transformHighlightRuleResources(
        json: String,
        transform: (rule: JsonObject, field: String, value: String, index: Int, ruleId: String) -> String,
    ): String {
        val root = JsonParser.parseString(json)
        val rules = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject -> com.google.gson.JsonArray().apply { add(root.asJsonObject) }
            else -> error("高亮规则载荷不是 JSON 对象或数组")
        }
        rules.forEachIndexed { index, element ->
            val rule = element as? JsonObject ?: return@forEachIndexed
            val ruleId = rule.get("id")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            highlightResourceFields.forEach { field ->
                val value = rule.get(field)?.takeIf { it.isJsonPrimitive }?.asString
                    ?.takeIf { it.isNotBlank() } ?: return@forEach
                rule.addProperty(field, transform(rule, field, value, index, ruleId))
            }
        }
        return root.toString()
    }
}
