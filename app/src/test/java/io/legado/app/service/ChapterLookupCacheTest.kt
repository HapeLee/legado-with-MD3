package io.legado.app.service

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterLookupCacheTest {

    @Test
    fun `同一章只加载一次换章与失效后重查`() = runBlocking {
        var calls = 0
        val cache = ChapterLookupCache<String?> { bookUrl, chapterIndex ->
            calls++
            "$bookUrl:$chapterIndex"
        }

        assertEquals("b1:0", cache.get("b1", 0))
        assertEquals("b1:0", cache.get("b1", 0))
        assertEquals(1, calls)

        assertEquals("b1:1", cache.get("b1", 1))
        assertEquals("b2:1", cache.get("b2", 1))
        assertEquals(3, calls)

        cache.invalidate()
        assertEquals("b2:1", cache.get("b2", 1))
        assertEquals(4, calls)
    }
}