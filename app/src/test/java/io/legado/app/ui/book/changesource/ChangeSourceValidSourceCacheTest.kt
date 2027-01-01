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
            bookKey = "book:A",
            successfulOrigins = listOf("b", "a", "a"),
        )

        assertTrue(file.isFile)
        val reloaded = newCache(file, clock)
        assertEquals(listOf("b", "a"), reloaded.getSearchHistory("book:A").foundOrigins)
        assertTrue(reloaded.getSearchHistory("book:a").foundOrigins.isEmpty())
        reloaded.reassign("book:A", "book:B")
        assertEquals(listOf("b", "a"), newCache(file).getSearchHistory("book:B").foundOrigins)
        assertTrue(newCache(file).getSearchHistory("book:A").foundOrigins.isEmpty())
    }

    @Test
    fun completedScan_keepsUnknownSourcesUntilConfirmedNotFound() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        cache.recordScanResult(
            bookKey = "书",
            successfulOrigins = listOf("a", "b"),
        )

        cache.recordScanResult("书", listOf("b"))
        assertEquals(listOf("b", "a"), cache.getSearchHistory("书").foundOrigins)
        cache.recordScanResult("书", listOf("b"), listOf("a"))
        assertEquals(listOf("b"), cache.getSearchHistory("书").foundOrigins)
    }

    @Test
    fun cancelledScanWithoutResults_doesNotRewriteOrRenewOldOrigins() {
        val file = File(tempFolder.root, "valid.json")
        var now = 1_000_000L
        val cache = newCache(file) { now }
        cache.recordScanResult("book", listOf("a"))
        val saved = file.readText()

        now += ChangeSourceValidSourceCache.TTL_MILLIS
        cache.recordScanResult("book", emptyList())
        assertEquals(saved, file.readText())
        now++
        assertTrue(cache.getSearchHistory("book").foundOrigins.isEmpty())
    }

    @Test
    fun recordAndReload_roundTripsFoundAndNotFoundOrigins() {
        val file = File(tempFolder.root, "history.json")
        val clock = { 1_000_000L }
        val cache = newCache(file, clock)
        cache.recordScanResult(
            bookKey = "星海归途",
            successfulOrigins = listOf("b", "a", "a"),
            notFoundOrigins = listOf("c", "b", "c"),
        )

        val reloaded = newCache(file, clock)
        assertEquals(listOf("b", "a"), reloaded.getSearchHistory("星海归途").foundOrigins)
        assertEquals(listOf("c"), reloaded.getSearchHistory("星海归途").notFoundOrigins)
        // 同一书源以“找到过”为准，不重复出现在未找到名单。
        assertFalse(reloaded.getSearchHistory("星海归途").notFoundOrigins.contains("b"))
    }

    @Test
    fun completedScan_movesSourcesBetweenFoundNotFoundAndUnknown() {
        val file = File(tempFolder.root, "history.json")
        val cache = newCache(file)
        cache.recordScanResult(
            "书",
            successfulOrigins = listOf("a"),
            notFoundOrigins = listOf("b"),
        )
        assertEquals(listOf("a"), cache.getSearchHistory("书").foundOrigins)
        assertEquals(listOf("b"), cache.getSearchHistory("书").notFoundOrigins)

        // a/c 本次确认未找到、b 本次找到。
        cache.recordScanResult(
            "书",
            successfulOrigins = listOf("b"),
            notFoundOrigins = listOf("a", "c"),
        )
        assertEquals(ChangeSourceSearchHistory(listOf("b"), listOf("a", "c")), cache.getSearchHistory("书"))

        // 再扫一次 c 超时、a/b 未扫（如局部范围），未知不算未找到，原有结论保留。
        cache.recordScanResult(
            "书",
            successfulOrigins = emptyList(),
            notFoundOrigins = emptyList(),
        )
        assertEquals(ChangeSourceSearchHistory(listOf("b"), listOf("a", "c")), cache.getSearchHistory("书"))

        // 只有未找到名单的书也能独立持久化。
        cache.recordScanResult(
            "未找到书",
            successfulOrigins = emptyList(),
            notFoundOrigins = listOf("x"),
        )
        val reloaded = newCache(file)
        assertTrue(reloaded.getSearchHistory("未找到书").foundOrigins.isEmpty())
        assertEquals(listOf("x"), reloaded.getSearchHistory("未找到书").notFoundOrigins)
    }

    @Test
    fun cancelledOrPartialScan_keepsAndMergesHistoryWithoutDroppingOldResults() {
        val file = File(tempFolder.root, "history.json")
        val cache = newCache(file)
        cache.recordScanResult(
            "书",
            successfulOrigins = listOf("a"),
            notFoundOrigins = listOf("b", "c"),
        )

        // 取消的局部扫描只有 d 找到、b 确认未找到，不清除未扫描的 a/c，也不因扫到 c 为空而丢 c。
        cache.recordScanResult(
            "书",
            successfulOrigins = listOf("d"),
            notFoundOrigins = listOf("b"),
        )
        assertEquals(ChangeSourceSearchHistory(listOf("d", "a"), listOf("b", "c")), cache.getSearchHistory("书"))
    }

    @Test
    fun ambiguousLegacyCacheIsNotAppliedToShelfCopies() {
        val file = File(tempFolder.root, "v1.json")
        file.writeText(
            """{"version":1,"entries":[{"key":"book|","bookName":"book","author":"","validOrigins":["a","b"],"updatedAt":1000000}]}"""
        )
        val cache = newCache(file, clock = { 1_000_000L })
        assertEquals(ChangeSourceSearchHistory(), cache.getSearchHistory("book|"))
    }

    @Test
    fun cacheWithMissingEntries_isTreatedAsEmpty() {
        val file = File(tempFolder.root, "missing-entries.json")
        file.writeText("""{"version":3}""")
        val cache = newCache(file)
        assertEquals(ChangeSourceSearchHistory(), cache.getSearchHistory("book"))
    }

    @Test
    fun completedScan_keepsUnscannedOriginsAfterNewSuccesses() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        val old = listOf("a", "b", "c", "d")
        cache.recordScanResult("book", old)
        cache.recordScanResult(
            "book",
            successfulOrigins = listOf("e", " e ", "c"),
            notFoundOrigins = listOf(" b "),
        )
        assertEquals(listOf("e", "c", "a", "d"), newCache(file).getSearchHistory("book").foundOrigins)
    }

    @Test
    fun lruCache_evictsOldestBookBeyondLimit() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        repeat(ChangeSourceValidSourceCache.MAX_BOOKS + 2) { index ->
            cache.recordScanResult(
                bookKey = "书$index",
                successfulOrigins = listOf("origin-$index"),
            )
        }

        assertTrue(cache.getSearchHistory("书0").foundOrigins.isEmpty())
        assertTrue(cache.getSearchHistory("书1").foundOrigins.isEmpty())
        assertEquals(listOf("origin-2"), cache.getSearchHistory("书2").foundOrigins)

        // 访问旧书会刷新其 LRU 位置，下一次写入应淘汰真正的冷门项。
        cache.getSearchHistory("书2")
        cache.recordScanResult(
            bookKey = "新书",
            successfulOrigins = listOf("new"),
        )
        assertEquals(listOf("origin-2"), cache.getSearchHistory("书2").foundOrigins)
        assertTrue(cache.getSearchHistory("书3").foundOrigins.isEmpty())
    }

    @Test
    fun expiredEntries_areDroppedAndInvalidFileIsIgnored() {
        val file = File(tempFolder.root, "valid.json")
        var now = 1_000_000L
        val cache = newCache(file) { now }
        cache.recordScanResult(
            bookKey = "书",
            successfulOrigins = listOf("a"),
        )
        assertEquals(listOf("a"), cache.getSearchHistory("书").foundOrigins)

        now += ChangeSourceValidSourceCache.TTL_MILLIS + 1
        assertTrue(cache.getSearchHistory("书").foundOrigins.isEmpty())

        file.writeText("{broken json")
        assertTrue(newCache(file, clock = { now }).getSearchHistory("书").foundOrigins.isEmpty())
    }

    @Test
    fun oversizedBook_keepsHighestPriorityOriginsWithinDiskBudget() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        val origins = List(100) { "source-$it/" + "长".repeat(1000) }
        cache.recordScanResult("book", origins)
        assertTrue(file.length() in 1L..ChangeSourceValidSourceCache.MAX_FILE_BYTES.toLong())
        val stored = newCache(file).getSearchHistory("book").foundOrigins
        assertTrue(stored.isNotEmpty())
        assertEquals(origins.take(stored.size), stored)
        assertEquals(stored, cache.getSearchHistory("book").foundOrigins)
    }

    @Test
    fun deduplicatesAndCapsOriginsPerBook() {
        val file = File(tempFolder.root, "valid.json")
        val cache = newCache(file)
        val origins = (0 until ChangeSourceValidSourceCache.MAX_ORIGINS_PER_BOOK + 5)
            .map { "origin-$it" }
        cache.recordScanResult(
            bookKey = "书",
            successfulOrigins = origins + origins.first(),
        )

        val stored = cache.getSearchHistory("书").foundOrigins
        assertEquals(ChangeSourceValidSourceCache.MAX_ORIGINS_PER_BOOK, stored.size)
        assertEquals(stored.size, stored.distinct().size)
        assertFalse(stored.contains("origin-${ChangeSourceValidSourceCache.MAX_ORIGINS_PER_BOOK}"))
    }
}
