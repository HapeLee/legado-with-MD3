package io.legado.app.ui.book.read

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderThemeRefreshTest {
    @Test fun sameModeColorChangesRefreshOnceAfterTheLastChange() = runTest {
        val refresh = ReaderThemeRefresh(this)
        val published = mutableListOf<String>()
        fun submit(color: String, force: Boolean = false) =
            refresh.schedule("book", color, "day:red", force) { published.add(color) }

        assertFalse(submit("day:red"))
        assertTrue(submit("day:green"))
        advanceTimeBy(200)
        assertTrue(submit("day:blue"))
        advanceTimeBy(249)
        assertTrue(submit("day:blue"))
        assertTrue(published.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("day:blue"), published)
        assertTrue(submit("day:red", force = true))
        advanceTimeBy(250)
        runCurrent()
        assertEquals(listOf("day:blue", "day:red"), published)
    }

    @Test fun supersededAndDetachedWindowsDoNotPublish() = runTest {
        val refresh = ReaderThemeRefresh(this)
        val published = mutableListOf<String>()
        refresh.schedule("old book", "blue", "red", false) {
            delay(1000)
            published.add("old book")
        }
        advanceTimeBy(300)
        refresh.schedule("new book", "blue", "red", false) { published.add("new book") }
        advanceTimeBy(300)
        refresh.schedule("new book", "green", "blue", false) { published.add("detached") }
        refresh.cancel()
        advanceTimeBy(1000)
        assertEquals(listOf("new book"), published)
    }
}
