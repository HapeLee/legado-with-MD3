package io.legado.app.help.storage

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.legado.app.domain.model.RestoreChangeStats
import io.legado.app.utils.GSON
import java.io.StringReader
import java.security.MessageDigest

/**
 * 根据恢复前后快照计算真实变更数量。
 *
 * 有稳定身份字段时按身份比较；没有稳定身份时按规范化 SHA-256 指纹比较，
 * 通过流式解析与哈希摘要避免在大书源/大书架恢复时把整张表展开成巨大 DOM 或长字符串导致 OOM。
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

    private val singletonSnapshotKeys = setOf(
        "coverConfigExtras",
        "readSettingsShareStyle",
        "directLinkUploadRule",
    )

    private val hexChars = "0123456789abcdef".toCharArray()

    private fun normalizeListElement(
        category: String,
        snapshotKey: String,
        element: JsonElement,
    ): JsonElement {
        if (category == "readRecord" && snapshotKey == "readRecordSession" && element.isJsonObject) {
            return element.deepCopy().apply {
                asJsonObject.remove("id")
            }
        }
        return element
    }

    fun calculate(
        category: String,
        before: Map<String, String>,
        after: Map<String, String>,
    ): RestoreChangeStats = calculateFromFingerprints(
        beforeItems = collectFingerprints(category, before),
        afterItems = collectFingerprints(category, after),
    )

    fun calculateFromFingerprints(
        beforeItems: Map<String, String>,
        afterItems: Map<String, String>,
    ): RestoreChangeStats {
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

    fun collectFingerprints(
        category: String,
        snapshot: Map<String, String>,
    ): Map<String, String> {
        val result = linkedMapOf<String, String>()
        snapshotKeys(category).forEach { snapshotKey ->
            val text = snapshot[snapshotKey] ?: return@forEach
            collectJsonText(category, snapshotKey, text, result)
        }
        return result
    }

    /** 直接按条目流式生成指纹，避免先把大列表序列化成几十 MB 的 JSON 字符串。 */
    fun collectListFingerprints(
        category: String,
        snapshotKey: String,
        items: List<Any>,
        target: MutableMap<String, String>,
    ) {
        items.forEachIndexed { index, entity ->
            val element = normalizeListElement(category, snapshotKey, GSON.toJsonTree(entity))
            val id = identity(category, snapshotKey, element, index)
            target[id] = digestElement(element)
        }
    }

    fun collectMapFingerprints(
        snapshotKey: String,
        values: Map<String, Any?>,
        target: MutableMap<String, String>,
    ) {
        values.forEach { (key, value) ->
            target["$snapshotKey:$key"] = digestElement(GSON.toJsonTree(value))
        }
    }

    fun collectJsonText(
        category: String,
        snapshotKey: String,
        text: String,
        target: MutableMap<String, String>,
    ) {
        if (text.isBlank()) return
        runCatching {
            JsonReader(StringReader(text)).use { reader ->
                reader.isLenient = true
                when (reader.peek()) {
                    JsonToken.BEGIN_ARRAY -> {
                        reader.beginArray()
                        var index = 0
                        while (reader.hasNext()) {
                            val item = normalizeListElement(
                                category = category,
                                snapshotKey = snapshotKey,
                                element = JsonParser.parseReader(reader),
                            )
                            val id = identity(category, snapshotKey, item, index++)
                            target[id] = digestElement(item)
                        }
                        reader.endArray()
                    }
                    JsonToken.BEGIN_OBJECT -> {
                        if (snapshotKey in singletonSnapshotKeys) {
                            val element = JsonParser.parseReader(reader)
                            target["$snapshotKey:singleton"] = digestElement(element)
                        } else if (category in mapCategories) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val key = reader.nextName()
                                val value = JsonParser.parseReader(reader)
                                target["$snapshotKey:$key"] = digestElement(value)
                            }
                            reader.endObject()
                        } else {
                            val element = JsonParser.parseReader(reader)
                            target[identity(category, snapshotKey, element, 0)] =
                                digestElement(element)
                        }
                    }
                    else -> Unit
                }
            }
        }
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
        return "$snapshotKey:$index:${digestElement(item)}"
    }

    private fun digestElement(item: JsonElement): String {
        val digest = MessageDigest.getInstance("SHA-256")
        updateDigest(digest, item)
        val bytes = digest.digest()
        val chars = CharArray(bytes.size * 2)
        bytes.forEachIndexed { idx, byte ->
            val unsigned = byte.toInt() and 0xFF
            chars[idx * 2] = hexChars[unsigned ushr 4]
            chars[idx * 2 + 1] = hexChars[unsigned and 0x0F]
        }
        return String(chars)
    }

    private fun updateDigest(digest: MessageDigest, item: JsonElement) {
        when {
            item.isJsonNull -> digest.update(TAG_NULL)
            item.isJsonObject -> {
                digest.update(TAG_OBJECT_START)
                item.asJsonObject.entrySet()
                    .sortedBy { it.key }
                    .forEach { (key, value) ->
                        digest.update(key.toByteArray(Charsets.UTF_8))
                        digest.update(TAG_KV_SEP)
                        updateDigest(digest, value)
                        digest.update(TAG_ITEM_SEP)
                    }
                digest.update(TAG_OBJECT_END)
            }
            item.isJsonArray -> {
                digest.update(TAG_ARRAY_START)
                item.asJsonArray.forEach { child ->
                    updateDigest(digest, child)
                    digest.update(TAG_ITEM_SEP)
                }
                digest.update(TAG_ARRAY_END)
            }
            item.isJsonPrimitive -> {
                val primitive = item.asJsonPrimitive
                when {
                    primitive.isBoolean -> {
                        digest.update(TAG_BOOL)
                        digest.update(if (primitive.asBoolean) 1 else 0)
                    }
                    primitive.isNumber -> {
                        digest.update(TAG_NUM)
                        digest.update(primitive.asString.toByteArray(Charsets.UTF_8))
                    }
                    else -> {
                        digest.update(TAG_STR)
                        digest.update(primitive.asString.toByteArray(Charsets.UTF_8))
                    }
                }
            }
        }
    }

    private val TAG_NULL = byteArrayOf(0)
    private val TAG_OBJECT_START = byteArrayOf(1)
    private val TAG_OBJECT_END = byteArrayOf(2)
    private val TAG_ARRAY_START = byteArrayOf(3)
    private val TAG_ARRAY_END = byteArrayOf(4)
    private val TAG_KV_SEP = byteArrayOf(5)
    private val TAG_ITEM_SEP = byteArrayOf(6)
    private val TAG_BOOL = byteArrayOf(7)
    private val TAG_NUM = byteArrayOf(8)
    private val TAG_STR = byteArrayOf(9)
}
