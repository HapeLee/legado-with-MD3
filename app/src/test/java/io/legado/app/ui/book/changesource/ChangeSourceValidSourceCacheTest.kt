package io.legado.app.ui.book.changesource

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChangeSourceValidSourceCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newCache(file: File, clock: () -> Long = { 1_000_000L }): ChangeSourceValidSourceCache {
        return ChangeSourceValidSourceCache(file, clock)
    }

    @Test
    fun recordAndReload_roundTripsValidOrigins() {
        val file = File(tempFolder.root, "valid.json")
        val clock = { 1_000_000L }
        val cache = newCache(file, clock)
        cache.recordScanResult(
            bookName = " 星海归途 ",
            author = "测试作者",
            scannedOrigins = listOf("a", "b", "c"),
            successfulOrigins = listOf("b", "a", "a"),
            removeMissing = true,
        )

        assertTrue(file.isFile)
        val reloaded = newCache(file, clock)
        assertEquals(listOf("b", "a"), reloaded.getValidOrigins("星海归途", "测试作者"))
        // 大小写/首尾空白不影响查询键。
        assertEquals(listOf("b", "a"), reloaded.getValidOrigins(" 星海归途 ", "测试作者 "))
    }

    @Test
    fun completedScan_removesFailedSources_butCancelledKeepsThem() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        cache.recordScanResult(
            bookName = "书",
            author = "作者",
            scannedOrigins = listOf("a", "b"),
            successfulOrigins = listOf("a", "b"),
            removeMissing = true,
        )

        // 取消的扫描只合并成功项，不丢弃老的有效书源。
        cache.recordScanResult(
            bookName = "书",
            author = "作者",
            scannedOrigins = listOf("b"),
            successfulOrigins = emptyList(),
            removeMissing = false,
        )
        assertEquals(listOf("a", "b"), cache.getValidOrigins("书", "作者"))

        // 完整扫描正常完成后，本次扫过且失败的源会被移除。
        cache.recordScanResult(
            bookName = "书",
            author = "作者",
            scannedOrigins = listOf("a", "b"),
            successfulOrigins = listOf("b"),
            removeMissing = true,
        )
        assertEquals(listOf("b"), cache.getValidOrigins("书", "作者"))
    }

    @Test
    fun cancelledScanWithoutResults_doesNotRewriteOrRenewOldOrigins() {
        val file = File(tempFolder.root, "valid.json")
        var now = 1_000_000L
        val cache = newCache(file) { now }
        cache.recordScanResult("book", "", listOf("a"), listOf("a"), removeMissing = true)
        val saved = file.readText()

        now += ChangeSourceValidSourceCache.TTL_MILLIS
        cache.recordScanResult("book", "", listOf("a"), emptyList(), removeMissing = false)
        assertEquals(saved, file.readText())
        now++
        assertTrue(cache.getValidOrigins("book", "").isEmpty())
    }

    @Test
    fun recordAndReload_roundTripsFoundAndNotFoundOrigins() {
        val file = File(tempFolder.root, "history.json")
        val clock = { 1_000_000L }
        val cache = newCache(file, clock)
        cache.recordScanResult(
            bookName = "星海归途",
            author = "测试作者",
            scannedOrigins = listOf("a", "b", "c"),
            successfulOrigins = listOf("b", "a", "a"),
            notFoundOrigins = listOf("c", "b", "c"),
            removeMissing = true,
        )

        val reloaded = newCache(file, clock)
        assertEquals(listOf("b", "a"), reloaded.getSearchHistory("星海归途", "测试作者").foundOrigins)
        assertEquals(listOf("c"), reloaded.getSearchHistory("星海归途", "测试作者").notFoundOrigins)
        // 同一书源以“找到过”为准，不重复出现在未找到名单。
        assertFalse(reloaded.getNotFoundOrigins("星海归途", "测试作者").contains("b"))
    }

    @Test
    fun completedScan_movesSourcesBetweenFoundNotFoundAndUnknown() {
        val file = File(tempFolder.root, "history.json")
        val cache = newCache(file)
        cache.recordScanResult(
            "书", "作者",
            scannedOrigins = listOf("a", "b", "c"),
            successfulOrigins = listOf("a"),
            notFoundOrigins = listOf("b"),
            removeMissing = true,
        )
        assertEquals(listOf("a"), cache.getValidOrigins("书", "作者"))
        assertEquals(listOf("b"), cache.getNotFoundOrigins("书", "作者"))

        // a 本次确认未找到、b 本次找到、c 本次超时/失败（未知）；三者状态都应更新。
        cache.recordScanResult(
            "书", "作者",
            scannedOrigins = listOf("a", "b", "c"),
            successfulOrigins = listOf("b"),
            notFoundOrigins = listOf("a", "c"),
            removeMissing = true,
        )
        assertEquals(ChangeSourceSearchHistory(listOf("b"), listOf("a", "c")), cache.getSearchHistory("书", "作者"))

        // 再扫一次 c 超时、a/b 未扫（如局部范围），未知不算未找到，原有结论保留。
        cache.recordScanResult(
            "书", "作者",
            scannedOrigins = listOf("c"),
            successfulOrigins = emptyList(),
            notFoundOrigins = emptyList(),
            removeMissing = true,
        )
        assertEquals(ChangeSourceSearchHistory(listOf("b"), listOf("a")), cache.getSearchHistory("书", "作者"))

        // 只有未找到名单的书也能独立持久化。
        cache.recordScanResult(
            "未找到书", "",
            scannedOrigins = listOf("x"),
            successfulOrigins = emptyList(),
            notFoundOrigins = listOf("x"),
            removeMissing = true,
        )
        val reloaded = newCache(file)
        assertTrue(reloaded.getValidOrigins("未找到书", "").isEmpty())
        assertEquals(listOf("x"), reloaded.getNotFoundOrigins("未找到书", ""))
    }

    @Test
    fun cancelledOrPartialScan_keepsAndMergesHistoryWithoutDroppingOldResults() {
        val file = File(tempFolder.root, "history.json")
        val cache = newCache(file)
        cache.recordScanResult(
            "书", "作者",
            scannedOrigins = listOf("a", "b", "c"),
            successfulOrigins = listOf("a"),
            notFoundOrigins = listOf("b", "c"),
            removeMissing = true,
        )

        // 取消的局部扫描只有 d 找到、b 确认未找到，不清除未扫描的 a/c，也不因扫到 c 为空而丢 c。
        cache.recordScanResult(
            "书", "作者",
            scannedOrigins = listOf("b", "c", "d"),
            successfulOrigins = listOf("d"),
            notFoundOrigins = listOf("b"),
            removeMissing = false,
        )
        assertEquals(ChangeSourceSearchHistory(listOf("d", "a"), listOf("b", "c")), cache.getSearchHistory("书", "作者"))
    }

    @Test
    fun legacyV1CacheWithoutNotFoundField_isStillReadable() {
        val file = File(tempFolder.root, "v1.json")
        file.writeText(
            """{"version":1,"entries":[{"key":"book|","bookName":"book","author":"","validOrigins":["a","b"],"updatedAt":1000000}]}"""
        )
        val cache = newCache(file, clock = { 1_000_000L })
        assertEquals(listOf("a", "b"), cache.getValidOrigins("book", ""))
        assertEquals(emptyList<String>(), cache.getNotFoundOrigins("book", ""))
    }

    @Test
    fun cacheWithMissingEntries_isTreatedAsEmpty() {
        val file = File(tempFolder.root, "missing-entries.json")
        file.writeText("""{"version":2}""")
        val cache = newCache(file)
        assertTrue(cache.getValidOrigins("book", "").isEmpty())
        assertTrue(cache.getNotFoundOrigins("book", "").isEmpty())
    }

    @Test
    fun completedScan_keepsUnscannedOriginsAfterNewSuccesses() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        val old = listOf("a", "b", "c", "d")
        cache.recordScanResult("book", "", old, old, removeMissing = true)
        cache.recordScanResult(
            "book", "",
            scannedOrigins = listOf(" b ", "c", "e"),
            successfulOrigins = listOf("e", " e ", "c"),
            removeMissing = true,
        )
        assertEquals(listOf("e", "c", "a", "d"), newCache(file).getValidOrigins("book", ""))
    }

    @Test
    fun lruCache_evictsOldestBookBeyondLimit() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        repeat(ChangeSourceValidSourceCache.MAX_BOOKS + 2) { index ->
            cache.recordScanResult(
                bookName = "书$index",
                author = "作者",
                scannedOrigins = listOf("origin-$index"),
                successfulOrigins = listOf("origin-$index"),
                removeMissing = true,
            )
        }

        assertTrue(cache.getValidOrigins("书0", "作者").isEmpty())
        assertTrue(cache.getValidOrigins("书1", "作者").isEmpty())
        assertEquals(listOf("origin-2"), cache.getValidOrigins("书2", "作者"))

        // 访问旧书会刷新其 LRU 位置，下一次写入应淘汰真正的冷门项。
        cache.getValidOrigins("书2", "作者")
        cache.recordScanResult(
            bookName = "新书",
            author = "作者",
            scannedOrigins = listOf("new"),
            successfulOrigins = listOf("new"),
            removeMissing = true,
        )
        assertEquals(listOf("origin-2"), cache.getValidOrigins("书2", "作者"))
        assertTrue(cache.getValidOrigins("书3", "作者").isEmpty())
    }

    @Test
    fun expiredEntries_areDroppedAndInvalidFileIsIgnored() {
        val file = File(tempFolder.root, "valid.json")
        var now = 1_000_000L
        val cache = newCache(file) { now }
        cache.recordScanResult(
            bookName = "书",
            author = "作者",
            scannedOrigins = listOf("a"),
            successfulOrigins = listOf("a"),
            removeMissing = true,
        )
        assertEquals(listOf("a"), cache.getValidOrigins("书", "作者"))

        now += ChangeSourceValidSourceCache.TTL_MILLIS + 1
        assertTrue(cache.getValidOrigins("书", "作者").isEmpty())

        file.writeText("{broken json")
        assertTrue(newCache(file, clock = { now }).getValidOrigins("书", "作者").isEmpty())
    }

    @Test
    fun oversizedBook_keepsHighestPriorityOriginsWithinDiskBudget() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        val origins = List(100) { "source-$it/" + "长".repeat(1000) }
        cache.recordScanResult("book", "", origins, origins, removeMissing = true)
        assertTrue(file.length() in 1L..ChangeSourceValidSourceCache.MAX_FILE_BYTES.toLong())
        val stored = newCache(file).getValidOrigins("book", "")
        assertTrue(stored.isNotEmpty())
        assertEquals(origins.take(stored.size), stored)
        assertEquals(stored, cache.getValidOrigins("book", ""))
    }

    @Test
    fun deduplicatesAndCapsOriginsPerBook() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        val origins = (0 until ChangeSourceValidSourceCache.MAX_ORIGINS_PER_BOOK + 5)
            .map { "origin-$it" }
        cache.recordScanResult(
            bookName = "书",
            author = "作者",
            scannedOrigins = origins,
            successfulOrigins = origins + origins.first(),
            removeMissing = true,
        )

        val stored = cache.getValidOrigins("书", "作者")
        assertEquals(ChangeSourceValidSourceCache.MAX_ORIGINS_PER_BOOK, stored.size)
        assertEquals(stored.size, stored.distinct().size)
        assertFalse(stored.contains("origin-${ChangeSourceValidSourceCache.MAX_ORIGINS_PER_BOOK}"))
    }
}
