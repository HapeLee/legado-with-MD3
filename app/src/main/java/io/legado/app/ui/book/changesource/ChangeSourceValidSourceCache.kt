package io.legado.app.ui.book.changesource

import android.content.Context
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** 某本书在换源历史中的书源分组，用于按“找到过 → 未知 → 确认未找到”排序。 */
data class ChangeSourceSearchHistory(
    val foundOrigins: List<String> = emptyList(),
    val notFoundOrigins: List<String> = emptyList(),
)

/**
 * 当前书籍最近一次扫描得到的有效换源书源名单与确认未找到的书源名单。
 *
 * 目标很轻量：
 * - 只记录书源 URL 与成功/未找到分类，不存正文、目录或搜索结果；
 * - 最多 [MAX_BOOKS] 本书，每本最多 [MAX_ORIGINS_PER_BOOK] 个成功源、
 *   [MAX_NOT_FOUND_ORIGINS_PER_BOOK] 个确认未找到源，文件硬上限 [MAX_FILE_BYTES]；
 * - 14 天未更新自动过期，按最近使用淘汰；
 * - 扫描结束/取消时一次性原子写盘，避免逐源频繁 IO。
 */
class ChangeSourceValidSourceCache internal constructor(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    // 这些字段通过 Gson 落盘，必须显式保留 JSON 名，避免 R8 混淆后 release 版读回 null。
    private data class Entry(
        @SerializedName("key") val key: String = "",
        @SerializedName("bookName") val bookName: String = "",
        @SerializedName("author") val author: String = "",
        @SerializedName("validOrigins") val validOrigins: List<String>? = null,
        // 可空以兼容旧版（v1）缓存文件缺省该字段的情况。
        @SerializedName("notFoundOrigins") val notFoundOrigins: List<String>? = null,
        @SerializedName("updatedAt") val updatedAt: Long = 0L,
    )

    private data class Snapshot(
        @SerializedName("version") val version: Int = VERSION,
        @SerializedName("entries") val entries: List<Entry>? = null,
    )

    private val lock = Any()
    private var loaded = false
    private val entries = LinkedHashMap<String, Entry>()

    fun getSearchHistory(bookName: String, author: String): ChangeSourceSearchHistory {
        val bookKey = keyOf(bookName, author)
        synchronized(lock) {
            ensureLoadedLocked()
            val entry = entries[bookKey] ?: return ChangeSourceSearchHistory()
            if (isExpired(entry)) {
                entries.remove(bookKey)
                return ChangeSourceSearchHistory()
            }
            // 访问顺序即 LRU 顺序。
            entries.remove(bookKey)
            entries[bookKey] = entry
            val found = entry.validOrigins.orEmpty().take(MAX_ORIGINS_PER_BOOK)
            val foundSet = found.toHashSet()
            val notFound = entry.notFoundOrigins.orEmpty()
                .asSequence()
                .filter { it !in foundSet }
                .take(MAX_NOT_FOUND_ORIGINS_PER_BOOK)
                .toList()
            return ChangeSourceSearchHistory(found, notFound)
        }
    }

    fun getValidOrigins(bookName: String, author: String): List<String> {
        return getSearchHistory(bookName, author).foundOrigins
    }

    fun getNotFoundOrigins(bookName: String, author: String): List<String> {
        return getSearchHistory(bookName, author).notFoundOrigins
    }

    /**
     * 记录一次扫描结果。
     *
     * @param scannedOrigins 本次实际处理过的书源；取消时可能只包含已完成部分。
     * @param successfulOrigins 本次成功返回过结果的书源。
     * @param notFoundOrigins 本次确认搜索成功但结果为空的书源；超时/失败/取消不算确认未找到。
     * @param removeMissing 仅全量扫描正常完成时为 true：会把本次扫过且结果为未知的源
     *   从旧的“成功/未找到”名单中移除，归入未知；取消、失败或局部刷新时为 false，保留未扫描/旧的记录。
     */
    fun recordScanResult(
        bookName: String,
        author: String,
        scannedOrigins: Collection<String>,
        successfulOrigins: Collection<String>,
        notFoundOrigins: Collection<String> = emptyList(),
        removeMissing: Boolean,
    ) {
        val found = normalizeOrigins(successfulOrigins, MAX_ORIGINS_PER_BOOK)
        val foundSet = found.toHashSet()
        val notFound = normalizeOrigins(notFoundOrigins, MAX_NOT_FOUND_ORIGINS_PER_BOOK)
            .filterNot { it in foundSet }
        val notFoundSet = notFound.toHashSet()
        val scanned = scannedOrigins.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toHashSet()
        // 取消/失败且没有任何新结论时不写盘，也不延长旧名单的寿命。
        if (found.isEmpty() && notFound.isEmpty() && (!removeMissing || scanned.isEmpty())) return

        val bookKey = keyOf(bookName, author)
        synchronized(lock) {
            ensureLoadedLocked()
            val existing = entries[bookKey]?.takeIf { !isExpired(it) }
            val existingFound = existing?.validOrigins.orEmpty()
            val existingNotFound = existing?.notFoundOrigins.orEmpty()

            val mergedFound = LinkedHashSet<String>(MAX_ORIGINS_PER_BOOK)
            for (origin in found) {
                mergedFound.add(origin)
                if (mergedFound.size == MAX_ORIGINS_PER_BOOK) break
            }
            if (mergedFound.size < MAX_ORIGINS_PER_BOOK) {
                for (origin in existingFound) {
                    if (origin in mergedFound || origin in notFoundSet) continue
                    if (removeMissing && origin in scanned) continue
                    mergedFound.add(origin)
                    if (mergedFound.size == MAX_ORIGINS_PER_BOOK) break
                }
            }

            val mergedNotFound = LinkedHashSet<String>(MAX_NOT_FOUND_ORIGINS_PER_BOOK)
            for (origin in notFound) {
                if (origin in mergedFound) continue
                mergedNotFound.add(origin)
                if (mergedNotFound.size == MAX_NOT_FOUND_ORIGINS_PER_BOOK) break
            }
            if (mergedNotFound.size < MAX_NOT_FOUND_ORIGINS_PER_BOOK) {
                for (origin in existingNotFound) {
                    if (origin in mergedFound || origin in mergedNotFound || origin in notFoundSet) continue
                    if (removeMissing && origin in scanned) continue
                    mergedNotFound.add(origin)
                    if (mergedNotFound.size == MAX_NOT_FOUND_ORIGINS_PER_BOOK) break
                }
            }

            if (mergedFound.isEmpty() && mergedNotFound.isEmpty() && existing == null) return

            entries.remove(bookKey)
            if (mergedFound.isNotEmpty() || mergedNotFound.isNotEmpty()) {
                entries[bookKey] = Entry(
                    key = bookKey,
                    bookName = bookName.trim(),
                    author = author.trim(),
                    validOrigins = mergedFound.toList(),
                    notFoundOrigins = mergedNotFound.toList(),
                    updatedAt = clock(),
                )
            }
            while (entries.size > MAX_BOOKS) {
                entries.remove(entries.keys.first())
            }
            saveLocked()
        }
    }

    private fun normalizeOrigins(origins: Collection<String>, cap: Int): List<String> {
        val result = LinkedHashSet<String>(cap)
        for (origin in origins) {
            val url = origin.trim()
            if (url.isNotEmpty()) result.add(url)
            if (result.size == cap) break
        }
        return result.toList()
    }

    private fun isExpired(entry: Entry): Boolean {
        val age = clock() - entry.updatedAt
        return age > TTL_MILLIS || entry.updatedAt <= 0L
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!file.isFile || file.length() !in 1L..MAX_FILE_BYTES.toLong()) return
        try {
            val text = file.readText(Charsets.UTF_8)
            val snapshot = GSON.fromJson(text, Snapshot::class.java) ?: return
            // v1 只有成功源名单，读取时直接沿用成功源作为初始历史。
            if (snapshot.version !in 1..VERSION) return
            snapshot.entries.orEmpty().forEach { entry ->
                if (entry.key.isBlank() || isExpired(entry)) return@forEach
                val found = normalizeOrigins(entry.validOrigins.orEmpty(), MAX_ORIGINS_PER_BOOK)
                val foundSet = found.toHashSet()
                val notFound = normalizeOrigins(
                    entry.notFoundOrigins.orEmpty(), MAX_NOT_FOUND_ORIGINS_PER_BOOK,
                ).filterNot { it in foundSet }
                if (found.isEmpty() && notFound.isEmpty()) return@forEach
                entries[entry.key] = entry.copy(
                    validOrigins = found,
                    notFoundOrigins = notFound,
                )
            }
            while (entries.size > MAX_BOOKS) {
                entries.remove(entries.keys.first())
            }
        } catch (error: JsonParseException) {
            LogUtils.e("ChangeSourceValidSourceCache", "Invalid cache: ${error.javaClass.simpleName}")
        } catch (error: IOException) {
            LogUtils.e("ChangeSourceValidSourceCache", "Read failed: ${error.javaClass.simpleName}")
        }
    }

    private fun saveLocked() {
        try {
            var bytes: ByteArray
            while (true) {
                if (entries.isEmpty()) {
                    Files.deleteIfExists(file.toPath())
                    return
                }
                val snapshotEntries = entries.values.map {
                    it.copy(notFoundOrigins = it.notFoundOrigins.orEmpty())
                }
                bytes = GSON.toJson(Snapshot(VERSION, snapshotEntries)).toByteArray(Charsets.UTF_8)
                if (bytes.size <= MAX_FILE_BYTES) break
                // 先淘汰冷门书。单本仍超限时仅缩短优先名单，内存与落盘保持一致。
                val oldest = entries.values.first()
                if (entries.size > 1) {
                    entries.remove(oldest.key)
                    continue
                }
                val oldValid = oldest.validOrigins.orEmpty()
                val oldNotFound = oldest.notFoundOrigins.orEmpty()
                val nextValid = if (oldValid.size > 1) oldValid.take(oldValid.size / 2) else oldValid
                val nextNotFound =
                    if (oldNotFound.size > 1) oldNotFound.take(oldNotFound.size / 2) else oldNotFound
                if (nextValid.size == oldValid.size && nextNotFound.size == oldNotFound.size) {
                    // 已缩到每类最多 1 条仍超限：先丢弃“未找到”历史，再丢弃成功记录。
                    if (oldNotFound.isNotEmpty()) {
                        entries[oldest.key] = oldest.copy(notFoundOrigins = emptyList())
                    } else {
                        entries.remove(oldest.key)
                    }
                } else {
                    entries[oldest.key] = oldest.copy(
                        validOrigins = nextValid,
                        notFoundOrigins = nextNotFound,
                    )
                }
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            try {
                tmp.writeBytes(bytes)
                Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(tmp.toPath())
            }
        } catch (error: IOException) {
            LogUtils.e("ChangeSourceValidSourceCache", "Write failed: ${error.javaClass.simpleName}")
        }
    }

    companion object {
        const val FILE_NAME = "change_source_valid_sources.json"
        const val MAX_BOOKS = 16
        const val MAX_ORIGINS_PER_BOOK = 100
        const val MAX_NOT_FOUND_ORIGINS_PER_BOOK = 200
        const val MAX_FILE_BYTES = 256 * 1024
        const val TTL_MILLIS = 14L * 24 * 60 * 60 * 1000
        private const val VERSION = 2

        internal fun keyOf(bookName: String, author: String): String {
            return bookName.trim().lowercase() + "|" + author.trim().lowercase()
        }
    }
}