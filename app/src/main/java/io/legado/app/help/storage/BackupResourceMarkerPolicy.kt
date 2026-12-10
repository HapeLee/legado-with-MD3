package io.legado.app.help.storage

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/** 备份资源标记、阅读资源和高亮规则外部资源的映射规则。 */
internal object BackupResourceMarkerPolicy {

    private val markerPattern = Regex("""backup-resource:([^"'\\\n\r]+)""")

    private val nestedJsonIconFields = setOf("readMenuCustomIcons", "titleBarCustomIcons")

    /** 提取备份载荷中实际引用的资源相对路径。 */
    fun resourceMarkerPaths(json: String): Set<String> =
        markerPattern.findAll(json)
            .map { it.groupValues[1] }
            .toSet()
    private val highlightResourceFields = setOf("fontPath", "bgImage")

    fun resolveMarkers(json: String, resolvePath: (String) -> String): String =
        markerPattern.replace(json) { match ->
            resolvePath(match.groupValues[1]).replace("\\", "\\\\")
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
