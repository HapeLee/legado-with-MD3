package io.legado.app.ui.book.read.sheet

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.legado.app.R
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.ui.book.EmptyCoverAlbumRule
import io.legado.app.ui.book.manga.MangaReaderIntent
import io.legado.app.ui.book.manga.MangaReaderSourceActionsSheet
import io.legado.app.ui.book.manga.MangaReaderUiState
import io.legado.app.ui.book.read.ReadBookButtonConfigItem
import io.legado.app.ui.book.read.ReadBookIntent
import io.legado.app.ui.book.read.ReadBookUiState
import io.legado.app.ui.book.read.ReadMenuConfig
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.widget.components.reader.ReaderMenuActionSquare
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "zh-rCN-w840dp-h320dp-land")
class ReaderMoreActionsSheetTest {
    @get:Rule val covers = EmptyCoverAlbumRule()
    @get:Rule val compose = createComposeRule()
    private val config = AppUiConfiguration(appShell = AppShellSettings(composeEngine = "material"))

    @Test
    @Config(qualifiers = "zh-rCN-w800dp-h1280dp")
    fun mangaSourceMoreBarOpensCustomActionMenu() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val actions = mutableListOf<MangaReaderIntent>()
        compose.setContent {
            AppTheme(config) {
                MangaReaderSourceActionsSheet(
                    state = MangaReaderUiState(sourceCustomButtonAvailable = true),
                    onIntent = { actions.add(it) },
                )
            }
        }
        val bar = compose.onNode(hasContentDescription(app.getString(R.string.more_actions)))
            .assertIsDisplayed().assertHasClickAction()
        val bounds = bar.getUnclippedBoundsInRoot()
        assertEquals(bounds.width.value * 16f / 76f, bounds.height.value, 1f)
        bar.performClick()
        compose.onNodeWithText(app.getString(R.string.source_custom_button_long_action))
            .assertIsDisplayed().performClick()
        assertEquals(listOf(MangaReaderIntent.DismissSheet, MangaReaderIntent.SourceCustomButton(true)), actions)
    }

    @Test
    fun moreBarsFollowCardWidthAndDispatchIndependentlyAtLargeFontScale() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val clicks = mutableListOf<Int>()
        compose.setContent {
            AppTheme(config) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Column {
                        for (side in listOf(76, 152)) {
                            ReaderMenuActionSquare(
                                Icons.Default.Refresh, "refresh $side", Modifier.width(side.dp),
                                hasMore = true, onClick = { clicks.add(0) }, onMoreClick = { clicks.add(side) },
                            )
                        }
                    }
                }
            }
        }
        val bars = compose.onAllNodes(hasContentDescription(app.getString(R.string.more_actions)))
        assertEquals(16.dp, bars[0].assertHasClickAction().getUnclippedBoundsInRoot().height)
        assertEquals(32.dp, bars[1].assertHasClickAction().getUnclippedBoundsInRoot().height)
        bars[0].performClick()
        bars[1].performClick()
        compose.onNodeWithText("refresh 152").performClick()
        assertEquals(listOf(76, 152, 0), clicks)
    }

    @Test
    fun cardsWithMoreBarKeepLabelHeightSameAsPlainCards() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        compose.setContent {
            AppTheme(config) {
                Row(Modifier.width(420.dp)) {
                    ReaderMenuActionSquare(
                        Icons.Default.Refresh, "plain", Modifier.weight(1f), onClick = {},
                    )
                    ReaderMenuActionSquare(
                        Icons.Default.Refresh, "more", Modifier.weight(1f),
                        hasMore = true, onClick = {}, onMoreClick = {},
                    )
                }
            }
        }
        val plain = compose.onNodeWithText("plain").assertIsDisplayed().getUnclippedBoundsInRoot()
        val more = compose.onNodeWithText("more").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals("$plain vs $more", plain.top.value, more.top.value, 0.5f)
        assertEquals("$plain vs $more", plain.bottom.value, more.bottom.value, 0.5f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun shortLandscapeWindowCanReachSecondRow() {
        val app = RuntimeEnvironment.getApplication().apply { injectAsAppCtx() }
        val items = listOf("change_source", "refresh", "download", "edit_content", "add_bookmark")
            .map { ReadBookButtonConfigItem(it, true) }.toImmutableList()
        val state = ReadBookUiState(isLocalBook = false, menuConfig = ReadMenuConfig(moreActionItems = items))
        val actions = mutableListOf<ReadBookIntent>()
        compose.setContent {
            AppTheme(config) {
                ReaderMoreActionsSheet(true, state, { actions.add(it) }, {})
            }
        }
        val bookmark = compose.onNodeWithText(app.getString(R.string.bookmark_add))
            .performScrollTo().assertIsDisplayed().assertHasClickAction()
        val bounds = bookmark.getUnclippedBoundsInRoot()
        assertEquals("$bounds", bounds.width.value, bounds.height.value, 1f)
        bookmark.performClick()
        assertEquals(listOf(ReadBookIntent.AddBookmark), actions)
    }
}
