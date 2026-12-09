package io.legado.app.help.config

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException

/**
 * 排版配置兼容反序列化入口：
 * 1. 先与当前版本 [ReadBookConfig.Config] 默认字段合并，避免旧版/原版配置缺字段
 *    或 R8/反射绕过默认构造时出现 0/false/null 零值污染；
 * 2. 跳过显式 `null`（可空的 `titleSizeRelative` 除外），避免把非空 Kotlin 字段写空；
 * 3. 兼容迁移原版 `tipColor` 到 `tipHeaderColor` / `tipFooterColor`（不覆盖显式配置）；
 * 4. 归一化关键数值与非空引用字段（幂等）。
 */
fun parseReadStyleConfig(gson: Gson, json: String?): Result<ReadBookConfig.Config> {
    return runCatching {
        if (json.isNullOrBlank()) {
            throw JsonSyntaxException("解析排版配置字符串为空")
        }
        val element = JsonParser.parseString(json)
        if (!element.isJsonObject) {
            throw JsonSyntaxException("排版配置 JSON 根节点不是对象")
        }
        parseReadStyleConfigObject(gson, element.asJsonObject)
    }
}

fun parseReadStyleConfigList(gson: Gson, json: String?): Result<List<ReadBookConfig.Config>> {
    return runCatching {
        if (json.isNullOrBlank()) {
            throw JsonSyntaxException("解析排版配置列表字符串为空")
        }
        val element = JsonParser.parseString(json)
        if (!element.isJsonArray) {
            throw JsonSyntaxException("排版配置列表 JSON 根节点不是数组")
        }
        val result = ArrayList<ReadBookConfig.Config>()
        for (item in element.asJsonArray) {
            if (item == null || item.isJsonNull) continue
            if (!item.isJsonObject) {
                throw JsonSyntaxException("排版配置列表包含非对象元素")
            }
            result.add(parseReadStyleConfigObject(gson, item.asJsonObject))
        }
        result
    }
}

internal fun parseReadStyleConfigObject(
    gson: Gson,
    rawObject: JsonObject,
): ReadBookConfig.Config {
    val defaults = ReadBookConfig.Config()
    val merged = gson.toJsonTree(defaults).asJsonObject
    for ((key, value) in rawObject.entrySet()) {
        if (value == null || value.isJsonNull) {
            if (key == KEY_TITLE_SIZE_RELATIVE) {
                merged.add(key, value)
            }
        } else {
            merged.add(key, value)
        }
    }

    val parsed = gson.fromJson(merged, ReadBookConfig.Config::class.java)
        ?: throw JsonSyntaxException("排版配置反序列化返回空对象")

    val legacyTipColor = extractLegacyTipColor(rawObject)
    return parsed.normalized(
        legacyTipColor = legacyTipColor,
        hasExplicitTipHeaderColor = hasNonNullKey(rawObject, KEY_TIP_HEADER_COLOR),
        hasExplicitTipFooterColor = hasNonNullKey(rawObject, KEY_TIP_FOOTER_COLOR),
    )
}

private fun hasNonNullKey(rawObject: JsonObject, key: String): Boolean {
    val value = rawObject.get(key) ?: return false
    return !value.isJsonNull
}

private fun extractLegacyTipColor(rawObject: JsonObject): Int? {
    val element = rawObject.get(KEY_LEGACY_TIP_COLOR) ?: return null
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    return when {
        primitive.isNumber -> runCatching { primitive.asNumber.toInt() }.getOrNull()
        primitive.isString -> primitive.asString.trim().toIntOrNull()
        else -> null
    }
}

private const val KEY_LEGACY_TIP_COLOR = "tipColor"
private const val KEY_TIP_HEADER_COLOR = "tipHeaderColor"
private const val KEY_TIP_FOOTER_COLOR = "tipFooterColor"
private const val KEY_TITLE_SIZE_RELATIVE = "titleSizeRelative"
