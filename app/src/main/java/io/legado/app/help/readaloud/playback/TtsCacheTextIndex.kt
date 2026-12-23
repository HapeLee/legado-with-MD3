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
 *
 * 并发：预合成会并发追加，缓存管理页也会同时 remove/clear/读，全部公开入口用同一把锁串行化。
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

    /**
     * JSONL 单行：`{"key":"value"}`；value 里的引号/反斜杠已转义，用 `\\.` 吃掉转义对，
     * 不能用 `[^"]*`——那样遇到 `\"` 会在转义引号处截断。
     */
    private val LINE_REGEX = Regex("^\\{\"([^\"]+)\":\"((?:\\\\.|[^\"\\\\])*)\"\\}$")

    /** 旧 JSON 对象里的每个 `"key":"value"` 片段，同样正确处理转义。 */
    private val ENTRY_REGEX = Regex("\"([^\"]+)\":\"((?:\\\\.|[^\"\\\\])*)\"")

    /** 把设置里的条数夹进可用区间；非法值（越界、0、负数）落到默认。 */
    fun normalizeMaxEntries(value: Int): Int = when {
        value <= 0 -> DEFAULT_MAX_ENTRIES
        value < MIN_MAX_ENTRIES -> MIN_MAX_ENTRIES
        value > MAX_MAX_ENTRIES -> MAX_MAX_ENTRIES
        else -> value
    }

    /** 追加一条；同一文件名重复写以最后一次为准（读取时后者覆盖前者）。 */
    @Synchronized
    fun append(
        dir: File,
        fileName: String,
        text: String,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
    ): Boolean = runCatching {
        if (!dir.isDirectory && !dir.mkdirs()) return@runCatching false
        val file = File(dir, FILE_NAME_JSONL)
        file.appendText(buildLine(fileName, shorten(text)))
        val limit = normalizeMaxEntries(maxEntries)
        val overConfiguredLimit = limit < DEFAULT_MAX_ENTRIES &&
            runCatching { file.useLines { lines -> lines.count() } }.getOrDefault(0) > limit
        if (file.length() > COMPACT_BYTES || overConfiguredLimit) compact(file, limit)
        true
    }.getOrDefault(false)

    /** 设置里的条数上限调小后立即按新上限压缩一次，而不是等下一条写入或文件涨到 2 MB。 */
    @Synchronized
    fun enforceLimit(
        dir: File,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
    ): Boolean = runCatching {
        if (!dir.isDirectory) return@runCatching false
        val entries = read(dir)
        val limit = normalizeMaxEntries(maxEntries)
        if (entries.size <= limit) return@runCatching false
        rewrite(dir, entries, dropLegacy = true, maxEntries = limit)
        true
    }.getOrDefault(false)

    /** 读全部条目：先读追加文件，再叠旧 JSON，后者不覆盖前者（旧数据优先级低）。 */
    @Synchronized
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
    @Synchronized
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

    @Synchronized
    fun clear(dir: File) {
        File(dir, FILE_NAME_JSONL).delete()
        File(dir, FILE_NAME_JSON).delete()
    }

    internal fun shorten(text: String): String =
        if (text.length > MAX_TEXT_LENGTH) text.take(MAX_TEXT_LENGTH) + ELLIPSIS else text

    internal fun buildLine(fileName: String, text: String): String =
        "{\"$fileName\":\"${escape(text)}\"}\n"

    internal fun parseLine(line: String): Pair<String, String>? {
        val match = LINE_REGEX.matchEntire(line.trimEnd('\r', '\n')) ?: return null
        return match.groupValues[1] to unescape(match.groupValues[2])
    }

    @Synchronized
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

    private fun escape(text: String): String = buildString(text.length + 8) {
        for (c in text) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    internal fun unescape(text: String): String {
        if ('\\' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '\\' || i == text.length - 1) {
                out.append(c)
                i++
                continue
            }
            when (val next = text[i + 1]) {
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                '"' -> out.append('"')
                '\\' -> out.append('\\')
                '/' -> out.append('/')
                'u' -> {
                    val hex = if (i + 5 < text.length) {
                        text.substring(i + 2, i + 6).toIntOrNull(16)
                    } else null
                    if (hex != null) {
                        out.append(hex.toChar())
                        i += 6
                        continue
                    }
                    out.append(next)
                }
                else -> out.append(next)
            }
            i += 2
        }
        return out.toString()
    }
}