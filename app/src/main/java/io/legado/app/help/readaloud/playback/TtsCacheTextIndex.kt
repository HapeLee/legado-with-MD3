package io.legado.app.help.readaloud.playback

import java.io.File

/**
 * 缓存音频的「文件名 → 分片文字」索引。
 *
 * 原来是单个 JSON 对象：[HttpReadAloudService] 每写入一句就整份读出来、改一项、再整份写回，
 * 2000 条时每次写盘约 400 KB，朗读时每句都写一次；上限一过就按插入顺序丢最旧的条目，
 * 缓存文件还在、文字却没了，缓存管理界面只能显示文件名。写入异常还被空 catch 吞掉，等于没有索引。
 *
 * 现在改成**追加一行**：常态写入是 O(1)，不再随索引增长；文件超过 [COMPACT_BYTES] 时压一次，
 * 压成最新 [maxEntries] 条。旧版本的 `tts_cache_index.json` 仍然读得出来，不需要迁移。
 */
object TtsCacheTextIndex {

    const val FILE_NAME_JSON = "tts_cache_index.json"
    const val FILE_NAME_JSONL = "tts_cache_index.jsonl"

    /**
     * 未指定时的条目上限。
     *
     * 调用方（朗读服务与缓存管理页）都会传设置里的值（缓存-5：上限可配）；
     * 这里的常量只作默认与下限参照，按 200 字/条估算约 2 MB 文本。
     */
    const val DEFAULT_MAX_ENTRIES = 10_000

    /** 允许配置的最小上限：再小就连一章的句子都留不全，索引失去意义。 */
    const val MIN_MAX_ENTRIES = 200

    /** 允许配置的最大上限：约 8 MB 文本，再往上收益不抵占盘。 */
    const val MAX_MAX_ENTRIES = 40_000

    /** 超过这个大小才压缩，避免每句都做一次全量重写。 */
    const val COMPACT_BYTES = 2L * 1024 * 1024

    const val MAX_TEXT_LENGTH = 200

    private const val ELLIPSIS = "…"

    private val ENTRY_REGEX = Regex("\"([^\"]+)\":\"([^\"]*)\"")

    /** 把设置里的条数夹进可用区间；非法值（越界、0、负数）落到默认。 */
    fun normalizeMaxEntries(value: Int): Int = when {
        value <= 0 -> DEFAULT_MAX_ENTRIES
        value < MIN_MAX_ENTRIES -> MIN_MAX_ENTRIES
        value > MAX_MAX_ENTRIES -> MAX_MAX_ENTRIES
        else -> value
    }

    /** 追加一条；同一文件名重复写以最后一次为准（读取时后者覆盖前者）。 */
    fun append(
        dir: File,
        fileName: String,
        text: String,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
    ): Boolean = runCatching {
        if (!dir.isDirectory && !dir.mkdirs()) return@runCatching false
        val file = File(dir, FILE_NAME_JSONL)
        file.appendText(buildLine(fileName, shorten(text)))
        if (file.length() > COMPACT_BYTES) compact(file, maxEntries)
        true
    }.getOrDefault(false)

    /** 读全部条目：先读追加文件，再叠旧 JSON，后者不覆盖前者（旧数据优先级低）。 */
    fun read(dir: File): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val jsonl = File(dir, FILE_NAME_JSONL)
        if (jsonl.isFile) {
            runCatching { jsonl.readLines() }.getOrDefault(emptyList()).forEach { line ->
                parseLine(line)?.let { (key, value) ->
                    result.remove(key)
                    result[key] = value
                }
            }
        }
        val legacy = File(dir, FILE_NAME_JSON)
        if (legacy.isFile) {
            runCatching { legacy.readText() }.getOrNull()?.let { json ->
                ENTRY_REGEX.findAll(json).forEach { match ->
                    val key = match.groupValues[1]
                    if (key !in result) result[key] = unescape(match.groupValues[2])
                }
            }
        }
        return result
    }

    /** 删一条：追加式文件没法原地删，重写一次（低频操作）。 */
    fun remove(
        dir: File,
        fileName: String,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
    ): Boolean = runCatching {
        val remaining = read(dir).toMutableMap()
        remaining.remove(fileName)
        rewrite(dir, remaining, dropLegacy = true, maxEntries = maxEntries)
        true
    }.getOrDefault(false)

    fun clear(dir: File) {
        File(dir, FILE_NAME_JSONL).delete()
        File(dir, FILE_NAME_JSON).delete()
    }

    internal fun shorten(text: String): String =
        if (text.length > MAX_TEXT_LENGTH) text.take(MAX_TEXT_LENGTH) + ELLIPSIS else text

    internal fun buildLine(fileName: String, text: String): String =
        "{\"$fileName\":\"${escape(text)}\"}\n"

    internal fun parseLine(line: String): Pair<String, String>? {
        val match = ENTRY_REGEX.find(line) ?: return null
        return match.groupValues[1] to unescape(match.groupValues[2])
    }

    internal fun compact(
        file: File,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
    ): Boolean = runCatching {
        val latest = LinkedHashMap<String, String>()
        file.readLines().forEach { line ->
            parseLine(line)?.let { (key, value) ->
                latest.remove(key)
                latest[key] = value
            }
        }
        val kept = latest.entries.toList().takeLast(normalizeMaxEntries(maxEntries))
            .associate { it.key to it.value }
        file.writeText(buildString { kept.forEach { (key, value) -> append(buildLine(key, value)) } })
        true
    }.getOrDefault(false)

    private fun rewrite(
        dir: File,
        entries: Map<String, String>,
        dropLegacy: Boolean,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
    ) {
        if (!dir.isDirectory) dir.mkdirs()
        val jsonl = File(dir, FILE_NAME_JSONL)
        val latest = entries.entries.toList().takeLast(normalizeMaxEntries(maxEntries))
        jsonl.writeText(buildString { latest.forEach { (key, value) -> append(buildLine(key, value)) } })
        if (dropLegacy) File(dir, FILE_NAME_JSON).delete()
    }

    private fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")

    private fun unescape(text: String): String = text
        .replace("\\n", "\n")
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
}
