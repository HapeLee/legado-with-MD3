package io.legado.app.ui.book.changesource

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.legado.app.R
import io.legado.app.data.entities.SearchBook
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.book.read.sheet.ChangeChapterSourceSheet
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.widget.components.changeSource.ChangeSourceResultList
import io.legado.app.ui.widget.components.changeSource.formatRespondTime
import io.legado.app.ui.widget.components.changeSource.isCurrentBookSource
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w320dp-h640dp")
class ChangeSourceResultListTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w320dp-h640dp")
    fun chapterTitleFitsBetweenActionsAndChangesToTheSelectedSource() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val state = MutableStateFlow(ChangeChapterSourceUiState(isSearching = true))
        val actions = mutableListOf<ChangeChapterSourceIntent>()
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                ChangeChapterSourceSheet(
                    uiState = state, onIntent = { actions.add(it) }, onDismissRequest = {},
                    bookScoreFlow = { MutableStateFlow(0) }, onBookScoreClick = {}, onEditSource = {},
                )
            }
        }
        val title = compose.onNodeWithText(app.getString(R.string.chapter_change_source))
        val bounds = title.assertIsDisplayed().getUnclippedBoundsInRoot()
        val menu = compose.onNodeWithContentDescription(app.getString(R.string.more_menu))
        val pause = compose.onNodeWithContentDescription(app.getString(R.string.pause))
        val stop = compose.onNodeWithContentDescription(app.getString(R.string.stop))
        assertTrue("$bounds", bounds.width >= 48.dp)
        assertTrue(menu.getUnclippedBoundsInRoot().right < bounds.left)
        assertTrue("$bounds vs ${pause.getUnclippedBoundsInRoot()}", bounds.right < pause.getUnclippedBoundsInRoot().left)
        pause.assertHasClickAction().performClick()
        state.value = state.value.copy(isPaused = true)
        compose.onNodeWithContentDescription(app.getString(R.string.resume)).performClick()
        stop.performClick()
        assertEquals(listOf(
            ChangeChapterSourceIntent.PauseSearch,
            ChangeChapterSourceIntent.ResumeSearch,
            ChangeChapterSourceIntent.CancelSearch,
        ), actions)
        state.value = state.value.copy(showToc = true, selectedSourceName = "Selected source")
        compose.onNodeWithText("Selected source").assertIsDisplayed()
        title.assertDoesNotExist()
    }

    @Test
    fun chapterSheetKeepsScrolledResultWhileSourceEditorCoversIt() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        val visible = mutableStateOf(true)
        val rows = List(40) {
            ChangeSourceRow(SearchBook(origin = "source-$it", originName = "Source $it"))
        }.toImmutableList()
        val state = MutableStateFlow(ChangeChapterSourceUiState(searchResults = rows))
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                ChangeChapterSourceSheet(
                    uiState = state, show = visible.value, onIntent = {}, onDismissRequest = {},
                    bookScoreFlow = { MutableStateFlow(0) }, onBookScoreClick = {}, onEditSource = {},
                )
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        compose.onNodeWithText("Source 30").assertIsDisplayed()
        compose.runOnIdle { visible.value = false }
        compose.onNodeWithText("Source 30").assertDoesNotExist()
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithText("Source 30").assertIsDisplayed()
    }

    @Test
    fun chapterSheetTocAndWordCountCanBeHiddenIndependently() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        val location = "[4] 归途 · 共12章"
        val book = SearchBook(
            originName = "Source",
            chapterWordCountText = "$location\n字数：987",
            respondTime = 321,
        )
        val state = MutableStateFlow(
            ChangeChapterSourceUiState(
                searchResults = persistentListOf(ChangeSourceRow(book)), loadToc = true, loadWordCount = true,
            )
        )
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                ChangeChapterSourceSheet(
                    uiState = state, onIntent = {}, onDismissRequest = {},
                    bookScoreFlow = { MutableStateFlow(0) }, onBookScoreClick = {}, onEditSource = {},
                )
            }
        }
        compose.onNodeWithText(location).assertIsDisplayed()
        state.value = state.value.copy(loadToc = false)
        compose.onNodeWithText(location).assertDoesNotExist()
        compose.onNodeWithText("字数：987").assertIsDisplayed()
        compose.onNodeWithText("321ms").assertIsDisplayed()
        state.value = state.value.copy(loadToc = true, loadWordCount = false)
        compose.onNodeWithText(location).assertIsDisplayed()
        compose.onNodeWithText("字数：987").assertDoesNotExist()
        compose.onNodeWithText("321ms").assertDoesNotExist()
    }

    @Test
    fun hidingChapterMatchImmediatelyHidesExistingLocationText() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val showMatch = mutableStateOf(true)
        val location = "[4] 归途 · 共12章"
        val book = SearchBook(originName = "Source", chapterWordCountText = location)
        compose.setContent {
            AppTheme(
                AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material")),
                darkTheme = true,
            ) {
                ChangeSourceResultList(
                    rows = persistentListOf(ChangeSourceRow(book)), loading = false,
                    showWordCount = false, showChapterMatch = showMatch.value,
                    bookScoreFlow = { MutableStateFlow(0) }, onBookScoreClick = {},
                    onSelect = {}, onTop = {}, onBottom = {},
                    onEdit = {}, onDisable = {}, onDelete = {},
                )
            }
        }
        compose.onNodeWithText(location).assertIsDisplayed()
        compose.runOnIdle { showMatch.value = false }
        compose.onNodeWithText(location).assertDoesNotExist()
        compose.onNodeWithText("Source").assertIsDisplayed()
    }

    @Test
    fun hidingChapterLocationKeepsWordCountAndResponseTimeVisible() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val showMatch = mutableStateOf(true)
        val location = "[4] 归途 · 共12章"
        val book = SearchBook(
            originName = "Source",
            chapterWordCountText = "$location\n字数：987",
            respondTime = 321,
        )
        compose.setContent {
            AppTheme(
                AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material")),
                darkTheme = true,
            ) {
                ChangeSourceResultList(
                    rows = persistentListOf(ChangeSourceRow(book)), loading = false,
                    showWordCount = true, showChapterMatch = showMatch.value,
                    bookScoreFlow = { MutableStateFlow(0) }, onBookScoreClick = {},
                    onSelect = {}, onTop = {}, onBottom = {},
                    onEdit = {}, onDisable = {}, onDelete = {},
                )
            }
        }
        compose.onNodeWithText(location).assertIsDisplayed()
        compose.onNodeWithText("字数：987").assertIsDisplayed()
        compose.runOnIdle { showMatch.value = false }
        compose.onNodeWithText(location).assertDoesNotExist()
        compose.onNodeWithText("字数：987").assertIsDisplayed()
        compose.onNodeWithText("321ms").assertIsDisplayed()
    }

    @Test
    fun loadingIsNotEmptyAndTogglingWordCountKeepsLocationAndSelection() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val loading = mutableStateOf(true)
        val rows = mutableStateOf(persistentListOf<ChangeSourceRow>())
        val showCount = mutableStateOf(true)
        val location = "[4] 归途 · 共12章"
        val book = SearchBook(
            originName = "Source",
            chapterWordCountText = "$location\n字数：987",
            respondTime = 321,
        )
        var selected: SearchBook? = null
        compose.setContent {
            AppTheme(
                AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material")),
                darkTheme = true,
            ) {
                ChangeSourceResultList(
                    rows = rows.value, loading = loading.value, showWordCount = showCount.value,
                    bookScoreFlow = { MutableStateFlow(0) }, onBookScoreClick = {},
                    onSelect = { selected = it }, onTop = {}, onBottom = {},
                    onEdit = {}, onDisable = {}, onDelete = {},
                )
            }
        }
        val empty = compose.onNodeWithText(app.getString(R.string.search_empty))
        empty.assertDoesNotExist()
        compose.runOnIdle { loading.value = false }
        empty.assertIsDisplayed()
        compose.runOnIdle { rows.value = persistentListOf(ChangeSourceRow(book)) }
        compose.onNodeWithText(location).assertIsDisplayed()
        compose.onNodeWithText("字数：987").assertIsDisplayed()
        compose.onNodeWithText("321ms").assertIsDisplayed()
        compose.runOnIdle { showCount.value = false }
        compose.onNodeWithText(location).assertIsDisplayed()
        compose.onNodeWithText("字数：987", substring = true).assertDoesNotExist()
        compose.onNodeWithText("321ms").assertDoesNotExist()
        compose.onNodeWithText("Source").performClick()
        compose.runOnIdle { assertSame(book, selected) }
    }

    @Test
    fun respondTimeShowsOnlyValueWithAdaptiveUnit() {
        assertEquals("0ms", formatRespondTime(0))
        assertEquals("321ms", formatRespondTime(321))
        assertEquals("1s", formatRespondTime(1000))
        assertEquals("1.2s", formatRespondTime(1234))
        assertEquals("12.3s", formatRespondTime(12345))
    }

    @Test
    fun sourceSelectionUsesOriginWhenDifferentSourcesShareBookUrl() {
        val sharedBookUrl = "https://reader.example/book/1"
        val current = SearchBook(
            bookUrl = sharedBookUrl,
            origin = "https://source-a.example",
            originName = "Source A",
        )
        val other = SearchBook(
            bookUrl = sharedBookUrl,
            origin = "https://source-b.example",
            originName = "Source B",
        )
        assertTrue(isCurrentBookSource(current, current.primaryStr()))
        assertFalse(isCurrentBookSource(other, current.primaryStr()))
        assertFalse(isCurrentBookSource(other, current.primaryStr().uppercase()))
        assertFalse(isCurrentBookSource(current, null))
        assertFalse(isCurrentBookSource(SearchBook(bookUrl = sharedBookUrl, origin = ""), ""))
        assertFalse(
            isCurrentBookSource(
                current.copy(bookUrl = "https://reader.example/book/2"),
                current.primaryStr(),
            )
        )
    }

    @Test
    fun differentSourcesSharingBookUrlRemainIndividuallyClickable() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val sharedBookUrl = "https://reader.example/book/1"
        val current = SearchBook(
            bookUrl = sharedBookUrl,
            origin = "https://source-a.example",
            originName = "Source A",
        )
        val other = SearchBook(
            bookUrl = sharedBookUrl,
            origin = "https://source-b.example",
            originName = "Source B",
        )
        var selected: SearchBook? = null
        compose.setContent {
            AppTheme(
                AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material")),
                darkTheme = true,
            ) {
                ChangeSourceResultList(
                    rows = persistentListOf(ChangeSourceRow(current), ChangeSourceRow(other)),
                    loading = false,
                    showWordCount = false,
                    showChapterMatch = false,
                    selectedBookKey = current.primaryStr(),
                    bookScoreFlow = { MutableStateFlow(0) }, onBookScoreClick = {},
                    onSelect = { selected = it }, onTop = {}, onBottom = {},
                    onEdit = {}, onDisable = {}, onDelete = {},
                )
            }
        }
        compose.onNodeWithText("Source B").assertIsDisplayed().performClick()
        compose.runOnIdle { assertSame(other, selected) }
        compose.onNodeWithText("Source A").assertIsDisplayed().performClick()
        compose.runOnIdle { assertSame(current, selected) }
    }
}
