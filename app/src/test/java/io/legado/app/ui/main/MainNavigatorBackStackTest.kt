package io.legado.app.ui.main

import androidx.navigation3.runtime.NavKey
import io.legado.app.core.ui.morph.BookCoverMorphAnchors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainNavigatorBackStackTest {

    @Test
    fun `nested detail cover is independent of the reader source cover`() {
        val originalCover = bookInfoCoverSharedElementKey("book-url")
        val nestedCover = bookInfoCoverSharedElementKey("book-url", 1L)
        BookCoverMorphAnchors.setActiveMorph(originalCover, null)
        try {
            assertTrue(BookCoverMorphAnchors.isMorphing(originalCover))
            assertFalse(BookCoverMorphAnchors.isMorphing(nestedCover))
            assertFalse(BookCoverMorphAnchors.isOriginCoverHidden(nestedCover))
        } finally {
            BookCoverMorphAnchors.clearActiveMorph(originalCover)
        }
    }

    @Test
    fun `opening book info from reader preserves its parent and reader session`() {
        val parent = MainRouteBookInfo("Book", "Author", "book-url")
        val reader = MainRouteReadBook(bookUrl = "book-url", sharedCoverKey = "detail-cover")
        val detail = parent.copy(openRequestId = 1L)
        val backStack = mutableListOf<NavKey>(MainRouteHome, parent, reader)

        MainNavigator.navigateToRoute(backStack, detail)

        assertEquals(listOf(MainRouteHome, parent, reader, detail), backStack)
    }

    /**
     * 缓存维护是「设置 → 下载缓存设置」的子页。
     *
     * navigateToRouteInternal 的 when(route) 是白名单且没有 else：漏注册时不会报错、不会崩，
     * 只是 backStack 原封不动，用户点入口「什么都没发生」。这条用例把该静默失效钉死。
     */
    @Test
    fun `backup config opened from home returns to home instead of settings`() {
        val backStack = mutableListOf<NavKey>(MainRouteHome)

        MainNavigator.navigateToRoute(backStack, MainRouteSettingsBackup)

        assertEquals(listOf(MainRouteHome, MainRouteSettingsBackup), backStack)
    }

    @Test
    fun `backup config opened from settings keeps settings as parent`() {
        val backStack = mutableListOf<NavKey>(MainRouteHome, MainRouteSettings)

        MainNavigator.navigateToRoute(backStack, MainRouteSettingsBackup)

        assertEquals(
            listOf(MainRouteHome, MainRouteSettings, MainRouteSettingsBackup),
            backStack,
        )
    }

    @Test
    fun `selecting home closes the right pane without replacing the parent`() {
        listOf(MainRouteSettings, MainRouteSearch(key = null), MainRouteBookSourceEdit("source")).forEach { detail ->
            val backStack = mutableListOf<NavKey>(MainRouteHome, detail)
            assertTrue(selectMainPaneChild(backStack, MainRouteHome, MainRouteHome))
            assertEquals(listOf(MainRouteHome), backStack)
        }
        assertFalse(supportsMainPanes(MainRouteBookSourceEditOverlay::class))
    }

    @Test
    fun `source edit overlay opened from reader stays above reader`() {
        val reader = MainRouteReadBook(bookUrl = "book-url", sharedCoverKey = "shelf-cover")
        val editor = MainRouteBookSourceEditOverlay("https://example.com/source")
        val backStack = mutableListOf<NavKey>(MainRouteHome, reader)

        MainNavigator.navigateToRoute(backStack, editor)

        assertEquals(listOf(MainRouteHome, reader, editor), backStack)
    }

    @Test
    fun `cache maintenance is pushed on top of download cache settings`() {
        val backStack = mutableListOf<NavKey>(
            MainRouteHome,
            MainRouteSettings,
            MainRouteSettingsDownloadCache,
        )

        MainNavigator.navigateToRoute(backStack, MainRouteCacheMaintenance)

        assertEquals(
            listOf(
                MainRouteHome,
                MainRouteSettings,
                MainRouteSettingsDownloadCache,
                MainRouteCacheMaintenance,
            ),
            backStack,
        )
    }

    @Test
    fun `read action from detail returns to existing text reader`() {
        val reader = MainRouteReadBook(bookUrl = "book-url", sharedCoverKey = "shelf-cover")
        val detail = MainRouteBookInfo("Book", "Author", "book-url")
        val backStack = mutableListOf<NavKey>(MainRouteHome, reader, detail)

        MainNavigator.navigateToRoute(
            backStack,
            MainRouteReadBook(bookUrl = "book-url", sharedCoverKey = "detail-cover"),
        )

        assertEquals(listOf(MainRouteHome, reader), backStack)
    }

    @Test
    fun `book info results wait for their reader and are consumed once`() {
        val tracker = MainNavRouteTracker()
        val reader = MainRouteReadBook(bookUrl = "book-url")
        val otherReader = MainRouteReadBook(bookUrl = "other-book")
        tracker.reportBookInfoResult(reader, true)

        assertEquals(null, tracker.takeBookInfoResult(otherReader))
        assertEquals(true, tracker.takeBookInfoResult(reader))
        assertEquals(null, tracker.takeBookInfoResult(reader))

        tracker.reportBookInfoResult(reader, false)
        assertEquals(false, tracker.takeBookInfoResult(reader))

        tracker.reportBookInfoResult(reader, true)
        tracker.onBackStackChanged(listOf(MainRouteHome))
        assertEquals(null, tracker.takeBookInfoResult(reader))
    }

    @Test
    fun `chapter selection in detail replaces existing text reader request`() {
        val parent = MainRouteBookInfo("Book", "Author", "book-url")
        val reader = MainRouteReadBook(bookUrl = "book-url")
        val detail = parent.copy(openRequestId = 1L)
        val backStack = mutableListOf<NavKey>(MainRouteHome, parent, reader, detail)
        val changedReader = reader.copy(chapterChanged = true)

        MainNavigator.navigateToRoute(backStack, changedReader)

        assertEquals(listOf(MainRouteHome, parent, changedReader), backStack)
    }

    @Test
    fun `opening book info from bookshelf manage keeps manage in back stack`() {
        val manage = MainRouteCache(-1L)
        val bookInfo = MainRouteBookInfo("Book", "Author", "book-url")
        val backStack = mutableListOf<NavKey>(MainRouteHome, manage)

        MainNavigator.navigateToRoute(backStack, bookInfo)

        assertEquals(listOf(MainRouteHome, manage, bookInfo), backStack)
    }

    @Test
    fun `opening search from book source manage keeps manage in back stack`() {
        val manage = MainRouteBookSourceManage()
        val search = MainRouteSearch(key = null, scopeRaw = "scope")
        val backStack = mutableListOf<NavKey>(MainRouteHome, manage)

        MainNavigator.navigateToRoute(backStack, search)

        assertEquals(listOf(MainRouteHome, manage, search), backStack)
    }

    @Test
    fun `media reader replaces stale route with home parent`() {
        val bookInfo = MainRouteBookInfo("Book", "Author", "book-url")
        val reader = MainRouteReadBook(readAloud = true)
        val backStack = mutableListOf<NavKey>(MainRouteHome, bookInfo)

        MainNavigator.navigateToRoute(backStack, reader, resetToHome = true)

        assertEquals(listOf(MainRouteHome, reader), backStack)
    }

    @Test
    fun `regular reader keeps book info as parent`() {
        val bookInfo = MainRouteBookInfo("Book", "Author", "book-url")
        val reader = MainRouteReadBook(bookUrl = "book-url", chapterChanged = true)
        val backStack = mutableListOf<NavKey>(MainRouteHome, bookInfo)

        MainNavigator.navigateToRoute(backStack, reader)

        assertEquals(listOf(MainRouteHome, bookInfo, reader), backStack)
    }
}
