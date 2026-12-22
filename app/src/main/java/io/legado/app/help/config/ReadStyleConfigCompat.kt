package io.legado.app.help.config

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import io.legado.app.data.entities.HighlightRule
import java.lang.reflect.Modifier
import java.math.BigDecimal

/**
 * 排版配置兼容反序列化入口：
 * 1. 先与当前版本 [ReadBookConfig.Config] 默认字段合并，避免旧版/原版配置缺字段
 *    或 R8/反射绕过默认构造时出现 0/false/null 零值污染；
 * 2. 逐字段按当前模型类型校验：未知/过时字段（如原版 `tipColor`）、非空字段的显式 `null`
 *    以及类型不兼容的字段值一律丢弃并保留默认值，不拖垮整份配置；
 * 3. `highlightRules` 同步清洗非对象条目及条目内的不兼容子字段；
 * 4. 归一化关键数值、枚举范围与非空/非空白字段（幂等）。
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

/**
 * 校验备份中的 `readConfig.json` 是否可安全恢复：
 * 必须能成功解析且至少包含一条配置，避免损坏文件或空数组覆盖本地已有排版配置。
 */
fun validateReadStyleConfigListForRestore(
    gson: Gson,
    json: String?,
): Result<List<ReadBookConfig.Config>> {
    return parseReadStyleConfigList(gson, json).mapCatching { list ->
        if (list.isEmpty()) {
            throw JsonSyntaxException("排版配置列表为空，保留本地配置")
        }
        list
    }
}

internal fun parseReadStyleConfigObject(
    gson: Gson,
    rawObject: JsonObject,
): ReadBookConfig.Config {
    val defaults = ReadBookConfig.Config()
    val merged = gson.toJsonTree(defaults).asJsonObject
    for ((key, value) in rawObject.entrySet()) {
        val spec = CONFIG_FIELD_SPECS[key] ?: continue
        applySanitizedField(gson, merged, key, value, spec)
    }

    val parsed = gson.fromJson(merged, ReadBookConfig.Config::class.java)
        ?: throw JsonSyntaxException("排版配置反序列化返回空对象")

    return parsed.normalized()
}

private enum class JsonFieldKind {
    BOOLEAN,
    INT,
    FLOAT,
    STRING,
    HIGHLIGHT_RULES,
}

private data class JsonFieldSpec(
    val kind: JsonFieldKind,
    val nullable: Boolean,
)

private val CONFIG_FIELD_SPECS: Map<String, JsonFieldSpec> by lazy {
    buildFieldSpecs(ReadBookConfig.Config::class.java, ReadBookConfig.Config())
}

private val HIGHLIGHT_RULE_FIELD_SPECS: Map<String, JsonFieldSpec> by lazy {
    buildFieldSpecs(HighlightRule::class.java, HighlightRule())
}

private fun buildFieldSpecs(clazz: Class<*>, defaults: Any): Map<String, JsonFieldSpec> {
    val result = HashMap<String, JsonFieldSpec>()
    for (field in clazz.declaredFields) {
        val modifiers = field.modifiers
        if (field.isSynthetic || Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers)) {
            continue
        }
        val spec = when (field.type) {
            Boolean::class.javaPrimitiveType ->
                JsonFieldSpec(JsonFieldKind.BOOLEAN, nullable = false)

            Boolean::class.javaObjectType ->
                JsonFieldSpec(JsonFieldKind.BOOLEAN, nullable = true)

            Int::class.javaPrimitiveType ->
                JsonFieldSpec(JsonFieldKind.INT, nullable = false)

            Int::class.javaObjectType ->
                JsonFieldSpec(JsonFieldKind.INT, nullable = true)

            Float::class.javaPrimitiveType ->
                JsonFieldSpec(JsonFieldKind.FLOAT, nullable = false)

            Float::class.javaObjectType ->
                JsonFieldSpec(JsonFieldKind.FLOAT, nullable = true)

            String::class.java -> {
                field.isAccessible = true
                val defaultValue = field.get(defaults)
                JsonFieldSpec(JsonFieldKind.STRING, nullable = defaultValue == null)
            }

            ArrayList::class.java -> {
                if (field.name == KEY_HIGHLIGHT_RULES) {
                    JsonFieldSpec(JsonFieldKind.HIGHLIGHT_RULES, nullable = false)
                } else {
                    null
                }
            }

            else -> null
        } ?: continue
        result[field.name] = spec
    }
    return result
}

private fun applySanitizedField(
    gson: Gson,
    target: JsonObject,
    key: String,
    value: JsonElement?,
    spec: JsonFieldSpec,
) {
    if (value == null || value.isJsonNull) {
        if (spec.nullable) {
            target.add(key, JsonNull.INSTANCE)
        }
        return
    }
    when (spec.kind) {
        JsonFieldKind.BOOLEAN -> {
            if (value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) {
                target.addProperty(key, value.asJsonPrimitive.asBoolean)
            }
        }

        JsonFieldKind.INT -> {
            parseExactInt(value)?.let { target.addProperty(key, it) }
        }

        JsonFieldKind.FLOAT -> {
            parseFiniteFloat(value)?.let { target.addProperty(key, it) }
        }

        JsonFieldKind.STRING -> {
            if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                target.addProperty(key, value.asJsonPrimitive.asString)
            }
        }

        JsonFieldKind.HIGHLIGHT_RULES -> {
            sanitizeHighlightRules(gson, value)?.let { target.add(key, it) }
        }
    }
}

private fun sanitizeHighlightRules(gson: Gson, rawElement: JsonElement): JsonArray? {
    if (!rawElement.isJsonArray) return null
    val sanitized = JsonArray()
    for (item in rawElement.asJsonArray) {
        if (item == null || !item.isJsonObject) continue
        sanitized.add(sanitizeHighlightRuleObject(gson, item.asJsonObject))
    }
    return sanitized
}

private fun sanitizeHighlightRuleObject(gson: Gson, rawRule: JsonObject): JsonObject {
    val defaults = HighlightRule()
    val merged = gson.toJsonTree(defaults).asJsonObject
    for ((key, value) in rawRule.entrySet()) {
        val spec = HIGHLIGHT_RULE_FIELD_SPECS[key] ?: continue
        if (
            key == KEY_ID &&
            value != null &&
            value.isJsonPrimitive &&
            value.asJsonPrimitive.isString &&
            value.asString.isBlank()
        ) {
            continue
        }
        applySanitizedField(gson, merged, key, value, spec)
    }
    return merged
}

private fun parseExactInt(element: JsonElement): Int? {
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber) return null
    val raw = primitive.asString
    val asDouble = raw.toDoubleOrNull() ?: return null
    if (!asDouble.isFinite() || asDouble < Int.MIN_VALUE.toDouble() || asDouble > Int.MAX_VALUE.toDouble()) {
        return null
    }
    return runCatching { BigDecimal(raw).intValueExact() }.getOrNull()
}

private fun parseFiniteFloat(element: JsonElement): Float? {
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber) return null
    val asDouble = runCatching { primitive.asDouble }.getOrNull() ?: return null
    val asFloat = asDouble.toFloat()
    return asFloat.takeIf { it.isFinite() }
}

private const val KEY_HIGHLIGHT_RULES = "highlightRules"
private const val KEY_ID = "id"
