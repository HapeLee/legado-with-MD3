package io.legado.app.help.book

import android.app.Application
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.model.ChapterMatchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BookHelpChapterProgressTest {
    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
    }

    @Test
    fun titleFallbackProjectsProgressInBothDirectionsAndKeepsUnknownSizeIndex() {
        val toc = List(100) { BookChapter(index = it, title = "新章节") }
        val match = BookHelp.getDurChapterMatch(25, "远方", toc, 50, ChapterMatchMode.TITLE)
        assertFalse(match.matchedByTitle)
        assertEquals(50, match.index)
        assertEquals(25, BookHelp.getDurChapter(50, null, toc, 200))
        assertEquals(35, BookHelp.getDurChapter(35, null, toc, 0))
        assertEquals(0, BookHelp.getDurChapter(0, null, toc, 50))
    }

    @Test
    fun progressModeBreaksTitleAndChapterNumberTiesByProjectedIndex() {
        val toc = List(100) { i ->
            BookChapter(index = i, title = if (i == 25 || i == 51) "第26章 归途" else "序")
        }
        assertEquals(51, BookHelp.getDurChapter(25, "归途", toc, 50))
        assertEquals(51, BookHelp.getDurChapter(25, "第26章 大雨", toc, 50))
    }
}
