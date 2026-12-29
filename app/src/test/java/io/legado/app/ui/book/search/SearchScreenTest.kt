package io.legado.app.ui.book.search

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.legado.app.R
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.domain.gateway.PrivateAccessGateway
import io.legado.app.domain.gateway.PrivateContentGateway
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.book.EmptyCoverAlbumRule
import io.legado.app.ui.theme.AppTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp")
class SearchScreenTest {
    @get:Rule val covers = EmptyCoverAlbumRule()
    @get:Rule val compose = createComposeRule()

    @Test
    fun selectingHistoryReleasesSearchFieldFocus() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        // The suggestion panel observes privacy settings even with no bookshelf hints.
        loadKoinModules(module {
            single {
                val type = PrivateContentGateway::class.java
                Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                    error("Unexpected book lookup: $method")
                } as PrivateContentGateway
            }
            single {
                val type = PrivateAccessGateway::class.java
                Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                    when (method.name) {
                        "getState", "getSettings" -> emptyFlow<Nothing>()
                        else -> error("Unexpected access operation: $method")
                    }
                } as PrivateAccessGateway
            }
        })
        val actions = mutableListOf<SearchIntent>()
        val state = SearchUiState(showSuggestions = true, history = persistentListOf(SearchKeyword("star")))
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                SearchScreen(state, { actions.add(it) }, {})
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performClick().assertIsFocused()
        compose.onNodeWithText("star").performClick()
        field.assertIsNotFocused()
        assertEquals(SearchIntent.UseHistoryKeyword("star"), actions.first())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rtlLargeTextKeepsSummaryAndLongSourceActionsReachable() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val actions = mutableListOf<SearchIntent>()
        val name = "Long source name ".repeat(10)
        val book = SearchBook(bookUrl = "book", origin = "source", originName = name, name = "Book")
        val state = SearchUiState(
            query = "book", committedQuery = "book", showSuggestions = false, layoutMode = 1,
            results = persistentListOf(SearchResultItemUi(book)), isSearching = true,
            processedSources = 12345, totalSources = 67890,
        )
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, 1.5f),
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                ) {
                    SearchScreen(state, { actions.add(it) }, {})
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.search_result_count, 1)).assertIsDisplayed()
        compose.onNodeWithText(
            app.getString(R.string.search_source_progress, 12345, 67890).trim(),
            substring = true,
        ).assertIsDisplayed()
        compose.onNodeWithContentDescription(app.getString(R.string.stop)).assertHasClickAction()
        assertEquals(
            1,
            compose.onAllNodes(hasContentDescription(app.getString(R.string.stop)))
                .fetchSemanticsNodes().size,
        )
        val all = compose.onNodeWithContentDescription(app.getString(R.string.show_all))
        assertEquals(32.dp, all.assertHasClickAction().assertIsDisplayed().getUnclippedBoundsInRoot().width)
        all.performClick()
        assertEquals(SearchIntent.ExpandSource("source", name), actions.last())
    }

    @Test
    fun failedPageWaitsForManualRetryAtEndOfList() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val actions = mutableListOf<SearchIntent>()
        val state = SearchUiState(
            query = "book", committedQuery = "book", showSuggestions = false, searchFailed = true,
            results = List(12) { SearchResultItemUi(SearchBook(bookUrl = "url$it", name = "Book $it")) }
                .toImmutableList(),
        )
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                SearchScreen(state, { actions.add(it) }, {})
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(state.results.lastIndex)
        compose.runOnIdle { assertTrue(actions.isEmpty()) }
        compose.onNodeWithContentDescription(app.getString(R.string.retry)).performClick()
        compose.runOnIdle { assertEquals(listOf(SearchIntent.LoadMore), actions) }
    }

    @Test
    fun singleFabSupportsPauseResumeAndStopWithoutExtraButtons() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val actions = mutableListOf<SearchIntent>()
        val paused = mutableStateOf(false)
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                    SearchScreen(
                        state = SearchUiState(
                            query = "book", committedQuery = "book", showSuggestions = false,
                            isSearching = true, isPaused = paused.value, processedSources = 12, totalSources = 300,
                        ),
                        onIntent = {
                            actions.add(it)
                            paused.value = it == SearchIntent.PauseEngine
                        },
                        onBack = {},
                    )
                }
            }
        }
        compose.onNodeWithText(app.getString(R.string.search_result_count, 0)).assertIsDisplayed()
        compose.onNodeWithText(
            app.getString(R.string.search_source_progress, 12, 300).trim(),
            substring = true,
        ).assertIsDisplayed()
        val stops = compose.onAllNodes(hasContentDescription(app.getString(R.string.stop)))
            .fetchSemanticsNodes()
        assertEquals(1, stops.size)
        val fab = compose.onNodeWithContentDescription(app.getString(R.string.stop))
        fab.performTouchInput { longClick() }
        compose.onNodeWithText(app.getString(R.string.search_paused)).assertIsDisplayed()
        fab.performSemanticsAction(SemanticsActions.OnLongClick)
        fab.performClick()
        assertEquals(listOf(SearchIntent.PauseEngine, SearchIntent.ResumeEngine, SearchIntent.StopSearch), actions)
    }

    @Test
    fun shortListAutoFillsAfterSearchButNotOnReentryOrManualStop() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val actions = mutableListOf<SearchIntent>()
        val state = mutableStateOf(SearchUiState(
            query = "book", committedQuery = "book", showSuggestions = false,
            results = persistentListOf(SearchResultItemUi(SearchBook(bookUrl = "url", name = "Book"))),
        ))
        compose.setContent {
            AppTheme(AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))) {
                SearchScreen(state.value, { actions.add(it) }, {})
            }
        }
        compose.runOnIdle {
            assertTrue(actions.isEmpty())
            state.value = state.value.copy(isSearching = true)
        }
        compose.runOnIdle { state.value = state.value.copy(isSearching = false, isManualStop = true) }
        compose.onNodeWithText(app.getString(R.string.search_stopped)).assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(actions.isEmpty())
            state.value = state.value.copy(isSearching = true, isManualStop = false)
        }
        compose.runOnIdle { state.value = state.value.copy(isSearching = false) }
        compose.runOnIdle { assertEquals(listOf(SearchIntent.LoadMore), actions) }
    }
}
