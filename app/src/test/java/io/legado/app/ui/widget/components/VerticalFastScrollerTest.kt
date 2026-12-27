package io.legado.app.ui.widget.components

import android.app.Application
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.help.config.AppConfigStore
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.widget.components.lazylist.FastScrollLazyColumn
import io.legado.app.ui.widget.components.lazylist.FastScrollLazyVerticalGrid
import io.legado.app.ui.widget.components.lazylist.Scroller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VerticalFastScrollerTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        val application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
        AppConfigStore.init(application)
    }

    @Test
    fun listThumbVisibilityFollowsCanScroll() {
        val listState = LazyListState()
        var itemCount by mutableIntStateOf(2)

        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                FastScrollLazyColumn(
                    state = listState,
                    modifier = Modifier.size(320.dp, 300.dp).testTag("list"),
                ) {
                    items(itemCount) {
                        Box(Modifier.fillMaxWidth().height(40.dp))
                    }
                }
            }
        }

        compose.onNodeWithTag("fast-scroll-list-thumb").assertDoesNotExist()

        compose.runOnIdle { itemCount = 30 }
        compose.waitForIdle()
        compose.onNodeWithTag("fast-scroll-list-thumb").assertExists()

        compose.runOnIdle { itemCount = 2 }
        compose.waitForIdle()
        compose.onNodeWithTag("fast-scroll-list-thumb").assertDoesNotExist()
    }

    @Test
    fun listThumbTracksScrollAndDragsToBottomAndTop() {
        val listState = LazyListState(firstVisibleItemIndex = 15)

        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                FastScrollLazyColumn(
                    state = listState,
                    modifier = Modifier.size(320.dp, 260.dp).testTag("list"),
                ) {
                    items(60) {
                        Box(Modifier.fillMaxWidth().height(40.dp))
                    }
                }
            }
        }

        val list = compose.onNodeWithTag("list")
        val thumb = compose.onNodeWithTag("fast-scroll-list-thumb")
        thumb.assertExists()

        val listTopLeft = list.fetchSemanticsNode().boundsInRoot.topLeft
        val initialThumbCenter = thumb.fetchSemanticsNode().boundsInRoot.center
        assertTrue(
            "Thumb should start offset below top when list is pre-scrolled",
            initialThumbCenter.y - listTopLeft.y > 40f,
        )

        val start = initialThumbCenter - listTopLeft
        list.performTouchInput {
            down(start)
            moveBy(Offset(0f, 220f))
            up()
        }
        compose.runOnIdle {
            assertTrue(
                "Dragging thumb down must advance list significantly (index=${listState.firstVisibleItemIndex})",
                listState.firstVisibleItemIndex > 30,
            )
        }

        val afterDownStart = thumb.fetchSemanticsNode().boundsInRoot.center - listTopLeft
        list.performTouchInput {
            down(afterDownStart)
            moveBy(Offset(0f, -afterDownStart.y - 24f))
            up()
        }
        compose.runOnIdle {
            assertEquals(0, listState.firstVisibleItemIndex)
            assertEquals(0, listState.firstVisibleItemScrollOffset)
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun listThumbHandlesStickyHeadersAndContentPadding() {
        val listState = LazyListState()

        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                FastScrollLazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 24.dp, bottom = 16.dp),
                    modifier = Modifier.size(320.dp, 260.dp).testTag("sticky-list"),
                ) {
                    for (group in 0 until 5) {
                        stickyHeader(key = "${Scroller.STICKY_HEADER_KEY_PREFIX}group_$group") {
                            Box(Modifier.fillMaxWidth().height(32.dp))
                        }
                        items(10, key = { "g${group}_i$it" }) {
                            Box(Modifier.fillMaxWidth().height(40.dp))
                        }
                    }
                }
            }
        }

        val list = compose.onNodeWithTag("sticky-list")
        val thumb = compose.onNodeWithTag("fast-scroll-list-thumb")
        thumb.assertExists()

        val listTopLeft = list.fetchSemanticsNode().boundsInRoot.topLeft
        val start = thumb.fetchSemanticsNode().boundsInRoot.center - listTopLeft
        list.performTouchInput {
            down(start)
            moveBy(Offset(0f, 180f))
            up()
        }
        compose.runOnIdle {
            assertTrue(
                "Dragging sticky-header list must scroll forward (index=${listState.firstVisibleItemIndex})",
                listState.firstVisibleItemIndex > 15,
            )
        }

        val downStart = thumb.fetchSemanticsNode().boundsInRoot.center - listTopLeft
        list.performTouchInput {
            down(downStart)
            moveBy(Offset(0f, -downStart.y - 24f))
            up()
        }
        compose.runOnIdle {
            assertEquals(0, listState.firstVisibleItemIndex)
            assertEquals(0, listState.firstVisibleItemScrollOffset)
        }
    }

    @Test
    fun gridThumbHandlesColumnCountChangeAndDrag() {
        val gridState = LazyGridState()
        var columnCount by mutableIntStateOf(2)

        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                FastScrollLazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    state = gridState,
                    contentPadding = PaddingValues(top = 12.dp, bottom = 12.dp),
                    modifier = Modifier.size(320.dp, 240.dp).testTag("grid"),
                ) {
                    items(60) {
                        Box(Modifier.height(60.dp))
                    }
                }
            }
        }

        val grid = compose.onNodeWithTag("grid")
        val thumb = compose.onNodeWithTag("fast-scroll-grid-thumb")
        thumb.assertExists()

        val gridTopLeft = grid.fetchSemanticsNode().boundsInRoot.topLeft
        val start2Col = thumb.fetchSemanticsNode().boundsInRoot.center - gridTopLeft
        grid.performTouchInput {
            down(start2Col)
            moveBy(Offset(0f, 180f))
            up()
        }
        compose.runOnIdle {
            assertTrue(
                "2-column grid drag should advance past first rows (index=${gridState.firstVisibleItemIndex})",
                gridState.firstVisibleItemIndex > 10,
            )
        }

        // Switch column count dynamically and verify drag still scrubs cleanly back to top and bottom
        compose.runOnIdle { columnCount = 4 }
        compose.waitForIdle()
        thumb.assertExists()

        val start4Col = thumb.fetchSemanticsNode().boundsInRoot.center - gridTopLeft
        grid.performTouchInput {
            down(start4Col)
            moveBy(Offset(0f, -start4Col.y - 24f))
            up()
        }
        compose.runOnIdle {
            assertEquals(0, gridState.firstVisibleItemIndex)
            assertEquals(0, gridState.firstVisibleItemScrollOffset)
        }

        val top4Col = thumb.fetchSemanticsNode().boundsInRoot.center - gridTopLeft
        grid.performTouchInput {
            down(top4Col)
            moveBy(Offset(0f, 200f))
            up()
        }
        compose.runOnIdle {
            assertTrue(
                "4-column grid drag should still scrub near end (index=${gridState.firstVisibleItemIndex})",
                gridState.firstVisibleItemIndex > 16,
            )
        }
    }
}
