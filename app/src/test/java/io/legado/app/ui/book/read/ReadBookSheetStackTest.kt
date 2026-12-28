package io.legado.app.ui.book.read

import io.legado.app.model.webBook.ChapterContentResult
import io.legado.app.ui.book.changesource.ChangeChapterSourceEffect
import io.legado.app.ui.book.changesource.ChapterSourceTarget
import io.legado.app.ui.book.changesource.selectionEffect
import io.legado.app.ui.book.read.sheet.ReaderBookSheetTab
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadBookSheetStackTest {
    private val chapter = ChapterSourceTarget("book", 3, "chapter", "original-url", "A")

    @Test
    fun `switching menu tabs replaces the top and back returns to main`() {
        val state = ReadBookUiState().withMenuRoute(ReadBookMenuRoute.ReadStyle)
            .withMenuRoute(ReadBookMenuRoute.ThemeList, replaceTop = true)

        assertEquals(listOf(ReadBookMenuRoute.Main, ReadBookMenuRoute.ThemeList), state.menuState.routeStack)
        assertEquals(ReadBookMenuRoute.Main, state.withMenuBack().menuState.currentRoute)
        assertEquals(true, state.withMenuBack().menuVisible)
        assertEquals(false, state.withMenuBack().withMenuBack().menuVisible)
        assertEquals(
            state.menuState.routeStack,
            ReadBookUiState().withMenuRoute(ReadBookMenuRoute.ThemeList, replaceTop = true).menuState.routeStack,
        )
    }

    @Test
    fun `opening menu routes pushes once and root navigation resets older routes`() {
        val state = ReadBookUiState().withMenuRoute(ReadBookMenuRoute.ReadStyle)
            .withMenuRoute(ReadBookMenuRoute.ThemeList)

        assertEquals(3, state.menuState.routeStack.size)
        assertEquals(state, state.withMenuRoute(ReadBookMenuRoute.ThemeList))
        assertEquals(ReadBookMenuRoute.ReadStyle, state.withMenuBack().menuState.currentRoute)
        assertEquals(
            listOf(ReadBookMenuRoute.Main, ReadBookMenuRoute.ReadAloud),
            state.withMenuRoute(ReadBookMenuRoute.ReadAloud, resetStack = true).menuState.routeStack,
        )
    }

    @Test
    fun `dismissing theme editing restores its menu and keeps parent sheets`() {
        val state = ReadBookUiState().withMenuRoute(ReadBookMenuRoute.ThemeList)
            .withSheet(ReadBookSheet.MoreConfig).withSheet(ReadBookSheet.BgTextConfig)
            .let { it.copy(menuState = it.menuState.copy(visible = false), menuHiddenBySheet = true) }
        val dismissed = state.withDismissedSheet()

        assertEquals(ReadBookSheet.MoreConfig, dismissed.activeSheet)
        assertEquals(ReadBookMenuRoute.ThemeList, dismissed.menuState.currentRoute)
        assertEquals(true, dismissed.menuVisible)
        assertEquals(false, dismissed.menuHiddenBySheet)
        assertEquals(false, state.withMenuRoute(ReadBookMenuRoute.ReadStyle).menuHiddenBySheet)
        assertEquals(true, state.withMenuRoute(ReadBookMenuRoute.ReadStyle).menuVisible)
    }

    @Test
    fun `ordinary sheet dismissal preserves a hidden menu`() {
        val state = ReadBookUiState().withSheet(ReadBookSheet.BgTextConfig).withDismissedSheet()

        assertNull(state.activeSheet)
        assertEquals(false, state.menuVisible)
        assertEquals(false, state.menuHiddenBySheet)
    }

    @Test
    fun `nested settings retain their parents and dismiss one layer at a time`() {
        val parent = ReadBookSheet.MoreConfig
        val child = ReadBookSheet.ClickActionConfig
        val state = ReadBookUiState().withSheet(parent).withSheet(child)

        assertEquals(listOf(parent, child), state.sheetStack)
        assertEquals(child, state.activeSheet)
        assertEquals(parent, state.findSheet<ReadBookSheet.MoreConfig>())
        assertEquals(listOf(parent), state.withSheet(null).sheetStack)
        assertNull(state.withSheet(null).withSheet(null).activeSheet)
        assertNull(ReadBookUiState().withSheet(null).activeSheet)
    }

    @Test
    fun `only the top sheet layer is shown above its parent`() {
        val parent = ReaderSheetLayer(1L, ReadBookSheet.MoreConfig, present = true)
        val child = ReaderSheetLayer(2L, ReadBookSheet.ClickActionConfig, present = true)
        val exiting = ReaderSheetLayer(3L, ReadBookSheet.PageAnim, present = false)

        // 「更多」里打开点击区域：点击区域独占屏幕，下层的「更多」窗口必须收起
        assertEquals(
            2L,
            topReaderSheetLayerId(
                listOf(parent, child, exiting),
                listOf(ReadBookSheet.MoreConfig, ReadBookSheet.ClickActionConfig),
            ),
        )
        // 关掉点击区域后「更多」重新成为栈顶
        assertEquals(
            1L,
            topReaderSheetLayerId(listOf(parent, child), listOf(ReadBookSheet.MoreConfig)),
        )
        // 正在退场的层不算栈顶；栈空了就没有可见层
        assertEquals(1L, topReaderSheetLayerId(listOf(parent, exiting), listOf(ReadBookSheet.MoreConfig)))
        assertNull(topReaderSheetLayerId(listOf(parent), emptyList()))
    }

    @Test
    fun `editing a marking retains the book navigation layer`() {
        val parent = ReadBookSheet.BookNavigation(ReaderBookSheetTab.Information)
        val state = ReadBookUiState().withSheet(parent).withSheet(ReadBookSheet.Marking)

        assertEquals(parent, state.findSheet<ReadBookSheet.BookNavigation>())
        assertEquals(parent, state.withSheet(null).activeSheet)
    }

    @Test
    fun `returning to an existing sheet reuses it without duplicating windows`() {
        val parent = ReadBookSheet.ReadAloudConfig
        val state = ReadBookUiState().withSheet(parent)
            .withSheet(ReadBookSheet.PreDownloadConfig)

        assertEquals(true, state.isReadAloudConfigOpen)
        assertEquals(listOf(parent), state.withSheet(parent).sheetStack)
        assertEquals(state.sheetStack, state.withSheet(ReadBookSheet.PreDownloadConfig).sheetStack)
        assertNull(state.clearSheets().activeSheet)
    }

    @Test
    fun `closing change source does not leave an edit result for a later session`() {
        val state = ReadBookUiState().withSheet(ReadBookSheet.ChangeBookSource)
            .copy(pendingEditedSource = "source")

        assertNull(state.withSheet(null).pendingEditedSource)
        assertNull(state.clearSheets().pendingEditedSource)
    }

    @Test
    fun `reopening chapter source while the old layer exits shows only the new layer`() {
        val target = ReadBookSheet.ChangeChapterSource(chapter)
        val opened = ReadBookUiState().withSheet(target)
        val reopened = opened.withDismissedSheet().withSheet(target).withSheet(target)
        val layers = listOf(
            ReaderSheetLayer(1L, target, present = false),
            ReaderSheetLayer(2L, target, present = true),
        )

        assertEquals(listOf(target), reopened.sheetStack)
        assertEquals(2L, topReaderSheetLayerId(layers, reopened.sheetStack))
        assertNull(topReaderSheetLayerId(layers, reopened.withDismissedSheet().sheetStack))
    }

    @Test
    fun `late chapter replacement cannot match another book or chapter on top`() {
        val target = ReadBookSheet.ChangeChapterSource(chapter)
        val opened = ReadBookUiState().withSheet(target)
        val otherBook = target.copy(target = chapter.copy(bookUrl = "other"))
        val nextChapter = target.copy(target = chapter.copy(chapterIndex = 4))
        val refreshed = target.copy(target = chapter.copy(chapterUrl = "replacement-url"))

        assertEquals(false, opened.withSheet(otherBook).activeSheet == target)
        assertEquals(false, opened.withSheet(nextChapter).activeSheet == target)
        assertEquals(false, opened.withSheet(refreshed).activeSheet == target)
    }

    @Test
    fun `default source always restores without fetching replacement content`() = runTest {
        val effect = chapter.selectionEffect("A", "renamed source") {
            error("恢复默认源不能走替换正文路径")
        }
        assertEquals(ChangeChapterSourceEffect.RestoreDefault(chapter), effect)
    }

    @Test
    fun `replacement keeps destination URL and fetched theme fingerprint`() = runTest {
        val effect = chapter.selectionEffect("B", "other source") {
            ChapterContentResult("new content", "night")
        }
        assertEquals(
            ChangeChapterSourceEffect.ReplaceContent(chapter, "new content", "B", "other source", "night"),
            effect,
        )
    }
}
