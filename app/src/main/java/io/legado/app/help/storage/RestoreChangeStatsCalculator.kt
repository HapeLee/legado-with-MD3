package io.legado.app.help.storage

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import io.legado.app.domain.model.RestoreChangeStats

/**
 * 根据恢复前后快照计算真实变更数量。
 *
 * 有稳定身份字段时按身份比较；没有稳定身份时按完整 JSON 比较，避免用数量差伪装成真实统计。
 */
internal object RestoreChangeStatsCalculator {

    private val mapCategories = setOf(
        "settings",
        "themeConfig",
        "coverConfig",
        "readSettings",
        "mainNavigation",
        "homepageSettings",
        "bookshelfSettings",
        "mangaSettings",
        "backgroundResources",
        "configResources",
        "bubblePackages",
    )

    fun calculate(
        category: String,
        before: Map<String, String>,
        after: Map<String, String>,
    ): RestoreChangeStats {
        val beforeItems = collect(category, before)
        val afterItems = collect(category, after)
        val added = afterItems.keys.count { it !in beforeItems }
        val deleted = beforeItems.keys.count { it !in afterItems }
        val updated = beforeItems.keys.count { key ->
            key in afterItems && beforeItems[key] != afterItems[key]
        }
        return RestoreChangeStats(
            addedCount = added,
            updatedCount = updated,
            deletedCount = deleted,
        )
    }

    private fun collect(category: String, snapshot: Map<String, String>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        snapshotKeys(category).forEach { snapshotKey ->
            val text = snapshot[snapshotKey] ?: return@forEach
            val element = runCatching { JsonParser.parseString(text) }.getOrNull() ?: return@forEach
            when {
                element.isJsonArray -> element.asJsonArray.forEachIndexed { index, item ->
                    val identity = identity(category, snapshotKey, item, index)
                    result[identity] = canonical(item)
                }
                element.isJsonObject && category in mapCategories -> {
                    element.asJsonObject.entrySet().forEach { (key, value) ->
                        result["$snapshotKey:$key"] = canonical(value)
                    }
                }
                element.isJsonObject -> {
                    result[identity(category, snapshotKey, element, 0)] = canonical(element)
                }
            }
        }
        return result
    }

    private fun snapshotKeys(category: String): List<String> = when (category) {
        "bookmark" -> listOf("bookmark", "bookMarking")
        "readRecord" -> listOf("readRecord", "readRecordDetail", "readRecordSession")
        "httpTTS" -> listOf("httpTTS", "httpTtsVoices")
        "readSettings" -> listOf("readSettings", "readSettingsStyles", "readSettingsShareStyle")
        "themeConfig" -> listOf("themeConfig", "themeConfigExtras")
        "coverConfig" -> listOf("coverConfig", "coverConfigExtras")
        else -> listOf(category)
    }

    private fun identity(
        category: String,
        snapshotKey: String,
        item: JsonElement,
        index: Int,
    ): String {
        if (category == "directLinkUploadRule") return "$snapshotKey:singleton"
        val obj = item.takeIf { it.isJsonObject }?.asJsonObject
        if (obj != null) {
            if (snapshotKey == "themeConfigExtras" && obj.has("themeName")) {
                return "$snapshotKey:themeName:${obj.get("themeName")}"
            }
            if (snapshotKey == "readSettingsStyles" && obj.has("name")) {
                return "$snapshotKey:name:${obj.get("name")}"
            }
            if (category in mapCategories) return "$snapshotKey:$index"
            val composite = when {
                category == "readRecord" && snapshotKey == "readRecordDetail" ->
                    listOf("deviceId", "bookName", "bookAuthor", "date")
                category == "readRecord" && snapshotKey == "readRecordSession" ->
                    listOf("deviceId", "bookName", "bookAuthor", "startTime", "endTime")
                category == "readRecord" ->
                    listOf("deviceId", "bookName", "bookAuthor")
                category == "rssStar" ->
                    listOf("origin", "link")
                category == "keyboardAssists" ->
                    listOf("type", "key")
                else -> emptyList()
            }
            if (composite.isNotEmpty() && composite.all { obj.has(it) }) {
                return "$snapshotKey:" + composite.joinToString("\u0000") { obj.get(it).toString() }
            }
            val primaryKeyCandidates = when {
                category == "bookGroup" -> listOf("groupId")
                category == "bookmark" && snapshotKey == "bookmark" -> listOf("time")
                else -> listOf("id", "bookUrl", "bookSourceUrl", "sourceUrl", "word", "name")
            }
            primaryKeyCandidates
                .firstOrNull { obj.has(it) }
                ?.let { return "$snapshotKey:$it:${obj.get(it)}" }
            if (obj.has("name") && obj.has("pattern")) {
                return "$snapshotKey:name-pattern:${obj.get("name")}:${obj.get("pattern")}"
            }
        }
        if (category in mapCategories) return "$snapshotKey:$index"
        return "$snapshotKey:$index:${canonical(item)}"
    }

    private fun canonical(item: JsonElement): String = when {
        item.isJsonObject -> item.asJsonObject.entrySet()
            .sortedBy { it.key }
            .joinToString("\u0000") { "${it.key}=${it.value}" }
        item.isJsonArray -> item.asJsonArray.joinToString("\u0000") { canonical(it) }
        else -> item.toString()
    }
}
