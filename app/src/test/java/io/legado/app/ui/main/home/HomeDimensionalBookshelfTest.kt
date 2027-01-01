package io.legado.app.ui.main.home

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import coil3.Image
import coil3.ImageLoader
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import io.legado.app.R
import io.legado.app.core.ui.bookshelf.diagonalBookshelfHeaderHeight
import io.legado.app.data.repository.CoverAlbumRepository
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.domain.model.CoverAlbumImageInput
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.BookshelfHeaderStyle
import io.legado.app.domain.usecase.CoverAlbumUseCase
import io.legado.app.help.config.AppConfigStore
import io.legado.app.ui.theme.AppTheme
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.LocalScaffoldBackgroundColor
import io.legado.app.ui.widget.components.image.cover.BookCoverImage
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w720dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeDimensionalBookshelfTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        val application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
        AppConfigStore.init(application)
        stopKoin()
        startKoin {
            modules(module {
                single { CoverAlbumUseCase(CoverAlbumRepository(application, SettingsRepository())) }
            })
        }
    }

    @After
    fun tearDown() = stopKoin()

    @Test
    fun diagonalHeaderStaggersColumnsAndMovesDownWithTheSwipe() {
        val books = (1..20).map { index ->
            HomeRecentBookUi("book:$index", "Volume $index", "", null, null, null, null)
        }.toImmutableList()
        var style by mutableStateOf(BookshelfHeaderStyle.Dimensional)
        var viewportWidth by mutableStateOf(400.dp)
        var opened: HomeIntent? = null
        var previewed: HomeRecentBookUi? = null
        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                Box(Modifier.width(viewportWidth)) {
                    HomeDashboardContent(
                        state = HomeUiState(
                            headerStyle = style,
                            headerBooks = books,
                            visibleSections = persistentSetOf(),
                        ),
                        onIntent = { opened = it },
                        onNavigateToReadRecord = {},
                        onNavigateToReadRecordOverview = {},
                        onBookDetails = { previewed = it },
                        diagonalHeaderHeight = 344.dp,
                    )
                }
            }
        }

        val application = RuntimeEnvironment.getApplication()
        val shelf = compose.onNodeWithContentDescription(application.getString(R.string.dimensional_bookshelf))
        val grid = compose.onNodeWithContentDescription(application.getString(R.string.bookshelf_header_diagonal))
        shelf.assertIsDisplayed()
        grid.assertDoesNotExist()
        compose.runOnIdle { style = BookshelfHeaderStyle.Diagonal }
        shelf.assertDoesNotExist()
        grid.assertIsDisplayed()

        val secondCover = compose.onNodeWithContentDescription("Volume 2")
        val thirdCover = compose.onNodeWithContentDescription("Volume 3")
        val fourthCover = compose.onNodeWithContentDescription("Volume 4")
        val secondPosition = secondCover.fetchSemanticsNode().positionInRoot
        val thirdPosition = thirdCover.fetchSemanticsNode().positionInRoot
        val fourthPosition = fourthCover.fetchSemanticsNode().positionInRoot
        assertTrue(secondPosition.x < thirdPosition.x && thirdPosition.x < fourthPosition.x)
        assertTrue(secondPosition.y - thirdPosition.y > 36f)
        assertTrue(fourthPosition.y - thirdPosition.y > 36f)
        secondCover.performTouchInput { click(center) }
        thirdCover.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.runOnIdle {
            assertEquals(HomeIntent.RecentHistoryBookClick("book:2"), opened)
            assertEquals(books[2], previewed)
        }

        grid.performTouchInput {
            swipe(
                start = Offset(width * .62f, height * .75f),
                end = Offset(width * .52f, height * .20f),
                durationMillis = 550,
            )
        }
        val middleCover = compose.onNodeWithContentDescription("Volume 10").assertIsDisplayed()
        val before = middleCover.fetchSemanticsNode().positionInRoot
        grid.performTouchInput {
            swipeDown(startY = height * .35f, endY = height * .60f, durationMillis = 500)
        }
        val after = middleCover.fetchSemanticsNode().positionInRoot
        assertTrue("The cover should follow a downward swipe", after.y - before.y > 48f)
        assertTrue("The tilted grid should move slightly sideways as well", after.x - before.x > 5f)
        compose.runOnIdle { viewportWidth = 700.dp }
        assertEquals(700f, grid.fetchSemanticsNode().boundsInRoot.width, 1f)
        compose.runOnIdle { style = BookshelfHeaderStyle.Hidden }
        grid.assertDoesNotExist()
        shelf.assertDoesNotExist()
    }

    @Test
    fun diagonalHeaderLoopsInBothDirectionsAndLeavesThePageScrollableBelow() {
        val books = (1..5).map { index ->
            HomeRecentBookUi("book:$index", "Volume $index", "", null, null, null, null)
        }.toImmutableList()
        val pageScroll = ScrollState(0)
        val inputModeManager = object : InputModeManager {
            override var inputMode by mutableStateOf(InputMode.Touch)
                private set

            override fun requestInputMode(inputMode: InputMode): Boolean {
                this.inputMode = inputMode
                return true
            }
        }
        var parentScrollEvents = 0
        var parentFlings = 0
        val topBarScroll = object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y != 0f) parentScrollEvents++
                return Offset(0f, available.y / 2)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (available.y != 0f) parentFlings++
                return Velocity.Zero
            }
        }
        var pageHeight by mutableStateOf(420.dp)
        var fadeBackground by mutableStateOf(Color.Magenta)
        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                CompositionLocalProvider(
                    LocalScaffoldBackgroundColor provides fadeBackground,
                    LocalInputModeManager provides inputModeManager,
                ) {
                    Column(
                        Modifier.size(400.dp, pageHeight)
                            .background(Color.Magenta)
                            .nestedScroll(topBarScroll)
                            .verticalScroll(pageScroll),
                    ) {
                        HomeDashboardContent(
                            state = HomeUiState(
                                headerStyle = BookshelfHeaderStyle.Diagonal,
                                headerBooks = books,
                                visibleSections = persistentSetOf(),
                            ),
                            onIntent = {},
                            onNavigateToReadRecord = {},
                            onNavigateToReadRecordOverview = {},
                            onBookDetails = {},
                            diagonalHeaderHeight = diagonalBookshelfHeaderHeight(pageHeight),
                        )
                        Spacer(Modifier.fillMaxWidth().height(600.dp).testTag("standard_content"))
                    }
                }
            }
        }

        val application = RuntimeEnvironment.getApplication()
        val label = application.getString(R.string.bookshelf_header_diagonal)
        val grid = compose.onNodeWithContentDescription(label)
        val scrollable = compose.onNode(
            hasAnyAncestor(hasContentDescription(label)) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex),
        )
        fun scrollPosition(): Float =
            scrollable.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertEquals(357f, grid.fetchSemanticsNode().boundsInRoot.height, 1f)
        fun assertTopAndBottomFade() {
            val pixels = grid.captureToImage().toPixelMap()
            fun distanceFromBackground(y: Int): Double =
                (60 until pixels.width - 60 step 5).map { x ->
                    val color = pixels[x, y]
                    abs(1f - color.red) + color.green + abs(1f - color.blue)
                }.average()

            fun assertFade(before: Int, inside: Int, edge: Int) {
                val beforeFade = distanceFromBackground(before)
                val insideFade = distanceFromBackground(inside)
                val atEdge = distanceFromBackground(edge)
                assertTrue("The covers should fade into the page", beforeFade > insideFade && insideFade > atEdge)
                assertTrue("The page background should show at the edge", atEdge < beforeFade * .15)
            }
            assertFade(before = 74, inside = 30, edge = 2)
            assertFade(before = pixels.height - 74, inside = pixels.height - 30, edge = pixels.height - 2)
        }
        assertTopAndBottomFade()
        compose.runOnIdle { fadeBackground = Color.Unspecified }
        assertTopAndBottomFade()

        val initialPageOffset = compose.runOnIdle {
            pageScroll.dispatchRawDelta(24f)
            pageScroll.value
        }
        val initialPosition = scrollPosition()
        grid.performTouchInput { swipeDown(durationMillis = 500) }
        compose.runOnIdle {
            assertEquals("A cover drag must not reach the top bar", 0, parentScrollEvents)
            assertEquals(initialPageOffset, pageScroll.value)
        }
        assertTrue(scrollPosition() < initialPosition)
        repeat(3) { grid.performTouchInput { swipeUp(durationMillis = 220) } }
        grid.performTouchInput {
            swipe(
                start = Offset(width * .52f, height * .80f),
                end = Offset(width * .82f, height * .20f),
                durationMillis = 260,
            )
        }
        assertTrue(scrollPosition() > initialPosition)
        compose.runOnIdle {
            assertEquals(0, parentScrollEvents)
            assertEquals("Fling velocity must stay with the covers", 0, parentFlings)
            assertEquals(initialPageOffset, pageScroll.value)
            pageScroll.dispatchRawDelta(-initialPageOffset.toFloat())
            pageHeight = 600.dp
        }
        assertEquals(510f, grid.fetchSemanticsNode().boundsInRoot.height, 1f)

        // Jump close to the virtual start and verify the idle position wraps back near the middle.
        scrollable.performSemanticsAction(SemanticsActions.ScrollToIndex) { it(4) }
        assertTrue(scrollPosition() >= initialPosition)
        val positionBeforeScrollAction = scrollPosition()
        scrollable.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 140f) }
        assertTrue(scrollPosition() > positionBeforeScrollAction)
        compose.runOnIdle { assertEquals("Accessibility scroll reached the page", 0, parentScrollEvents) }
        val positionBeforeWheel = scrollPosition()
        grid.performMouseInput {
            moveTo(center)
            scroll(1f)
        }
        assertTrue(scrollPosition() > positionBeforeWheel)
        compose.runOnIdle { assertEquals("Mouse wheel reached the page", 0, parentScrollEvents) }
        compose.runOnIdle { inputModeManager.requestInputMode(InputMode.Keyboard) }
        val frame = grid.fetchSemanticsNode().boundsInRoot
        val focusableCover = compose.onAllNodes(
            hasAnyAncestor(hasContentDescription(label)) and hasClickAction() and
                SemanticsMatcher("cover inside the header") { node ->
                    node.boundsInRoot.top > frame.top && node.boundsInRoot.bottom < frame.bottom
                },
        ).onFirst()
        focusableCover.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        val eventsBeforePageKey = compose.runOnIdle { parentScrollEvents }
        val positionBeforePageKey = scrollPosition()
        focusableCover.performKeyInput { pressKey(Key.PageDown) }
        assertTrue(scrollPosition() > positionBeforePageKey)
        compose.runOnIdle {
            assertEquals(eventsBeforePageKey, parentScrollEvents)
            assertEquals(0, pageScroll.value)
        }

        compose.onNodeWithTag("standard_content").performTouchInput { swipeUp(durationMillis = 500) }
        compose.runOnIdle {
            assertTrue(pageScroll.value > 0)
            assertTrue(parentScrollEvents > eventsBeforePageKey)
        }
    }

    @Test
    fun eachSpineDotUsesItsBookCoverColor() {
        val red = "cover-fixture://red"
        val green = "cover-fixture://green"
        val fixtureColors = mapOf(red to android.graphics.Color.RED, green to android.graphics.Color.GREEN)
        val application = RuntimeEnvironment.getApplication()
        val loader = ImageLoader.Builder(application).components {
            add(Interceptor { chain ->
                val color = fixtureColors[chain.request.data.toString()] ?: return@Interceptor chain.proceed()
                val bitmap = Bitmap.createBitmap(60, 84, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(color)
                SuccessResult(bitmap.asImage(), chain.request)
            })
        }.build()
        loadKoinModules(module { single { loader } })
        try {
            val books = listOf(
                HomeRecentBookUi("book:red", "Red book", "", null, red, null, null),
                HomeRecentBookUi("book:green", "Green book", "", null, green, null, null),
            ).toImmutableList()
            compose.setContent {
                AppTheme(AppUiConfiguration()) {
                    Box(Modifier.width(400.dp)) {
                        HomeDashboardContent(
                            state = HomeUiState(
                                headerStyle = BookshelfHeaderStyle.Dimensional,
                                headerBooks = books,
                            ),
                            onIntent = {},
                            onNavigateToReadRecord = {},
                            onNavigateToReadRecordOverview = {},
                            onBookDetails = {},
                            diagonalHeaderHeight = 0.dp,
                        )
                    }
                }
            }

            fun sampleDot(title: String, channel: (androidx.compose.ui.graphics.Color) -> Float) {
                val book = compose.onNodeWithContentDescription(title).assertIsSelected()
                val screen = compose.onRoot()
                compose.waitUntil(timeoutMillis = 5_000) {
                    val bounds = book.fetchSemanticsNode().boundsInRoot
                    val x = (bounds.left + 8f).roundToInt()
                    val y = (bounds.bottom - 8f).roundToInt()
                    val pixels = screen.captureToImage().toPixelMap(x - 2, y - 2, 5, 5)
                    (0 until 5).any { col -> (0 until 5).any { row -> channel(pixels[col, row]) > 0.4f } }
                }
            }

            sampleDot("Red book") { it.red - maxOf(it.green, it.blue) }
            compose.onNodeWithContentDescription(
                application.getString(R.string.dimensional_bookshelf_next_book),
            ).performClick()
            sampleDot("Green book") { it.green - maxOf(it.red, it.blue) }
        } finally {
            loader.shutdown()
        }
    }

    @Test
    fun reportsTheAlreadyLoadedCustomDefaultWhenTheOriginalCoverFails() {
        val bitmap = Bitmap.createBitmap(60, 84, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.MAGENTA)
        val defaultImage = bitmap.asImage()
        val png = ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            it.toByteArray()
        }
        val album = GlobalContext.get().get<CoverAlbumUseCase>()
        val previousAlbum = album.selection.value.albumId
        val (testAlbum, defaultPath) = runBlocking {
            val input = CoverAlbumImageInput("fallback.png") { png.inputStream() }
            val albumId = album.importAlbum("Fallback cover", listOf(input), listOf(input))
            album.selectAlbum(albumId)
            albumId to album.selectedImagePaths(isDark = false).single()
        }
        val failOriginal = CompletableDeferred<Unit>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication()).components {
            add(Interceptor { chain ->
                if (chain.request.data == defaultPath) {
                    SuccessResult(defaultImage, chain.request)
                } else {
                    failOriginal.await()
                    ErrorResult(null, chain.request, IOException("Fixture cover failed"))
                }
            })
        }.build()
        loadKoinModules(module { single { loader } })
        try {
            var reported by mutableStateOf<Image?>(null)
            var failed by mutableStateOf(false)
            compose.setContent {
                AppTheme(AppUiConfiguration()) {
                    BookCoverImage(
                        name = "Missing cover",
                        author = "",
                        path = "cover-fixture://missing",
                        modifier = Modifier.size(width = 60.dp, height = 84.dp),
                        onImageLoaded = { reported = it },
                        onError = { failed = true },
                    )
                }
            }

            val cover = compose.onRoot()
            compose.waitUntil(timeoutMillis = 5_000) {
                val pixel = cover.captureToImage().toPixelMap(30, 42, 1, 1)[0, 0]
                pixel.red > 0.8f && pixel.blue > 0.8f && pixel.green < 0.2f
            }
            compose.runOnIdle { assertEquals(null, reported) }
            failOriginal.complete(Unit)
            compose.waitUntil(timeoutMillis = 5_000) { failed && reported != null }
        } finally {
            failOriginal.complete(Unit)
            loader.shutdown()
            runBlocking {
                album.selectAlbum(previousAlbum)
                album.deleteAlbum(testAlbum)
            }
        }
    }

    @Test
    fun shelfHeightStaysFixedWhenCaptionAndPagerChange() {
        val books = listOf(
            HomeRecentBookUi("book:1", "Volume 1", "Author", null, null, null, null),
            HomeRecentBookUi("book:2", "夜航图书馆📚", "", null, null, null, null),
        ).toImmutableList()
        var state by mutableStateOf(
            HomeUiState(
                headerStyle = BookshelfHeaderStyle.Dimensional,
                headerBooks = books,
            ),
        )

        compose.setContent {
            AppTheme(AppUiConfiguration()) {
                Box(Modifier.width(400.dp)) {
                    HomeDashboardContent(
                        state = state,
                        onIntent = {},
                        onNavigateToReadRecord = {},
                        onNavigateToReadRecordOverview = {},
                        onBookDetails = {},
                        diagonalHeaderHeight = 0.dp,
                    )
                }
            }
        }

        val application = RuntimeEnvironment.getApplication()
        val shelf = compose.onNodeWithContentDescription(application.getString(R.string.dimensional_bookshelf))
        val next = compose.onNodeWithContentDescription(application.getString(R.string.dimensional_bookshelf_next_book))
        val height = shelf.fetchSemanticsNode().boundsInRoot.height
        compose.onNodeWithText("Author").assertExists()
        compose.mainClock.autoAdvance = false
        try {
            next.performClick()
            repeat(8) {
                compose.mainClock.advanceTimeBy(80)
                assertEquals(height, shelf.fetchSemanticsNode().boundsInRoot.height, 0f)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithContentDescription(books.last().name).assertIsSelected()
        compose.onNodeWithText("Author").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(headerBooks = books.takeLast(1).toImmutableList()) }
        assertEquals(height, shelf.fetchSemanticsNode().boundsInRoot.height, 0f)
        next.assertDoesNotExist()
    }

    @Test
    fun shelfFollowsHeaderStyleAndUsesDashboardBookActions() {
        var state by mutableStateOf(HomeUiState(visibleSections = persistentSetOf()))
        var viewportWidth by mutableStateOf(400.dp)
        var opened: HomeIntent? = null
        var details: HomeRecentBookUi? = null
        val books = (1..18).map { index ->
            HomeRecentBookUi(
                bookUrl = "book:$index",
                name = if (index == 3) "夜航图书馆与失落的星辰地图" else "Volume $index",
                author = "Author $index",
                origin = null,
                coverPath = null,
                chapterTitle = null,
                chapterProgress = null,
            )
        }.toImmutableList()

        compose.setContent {
            AppTheme(AppUiConfiguration(), darkTheme = true) {
                Box(Modifier.width(viewportWidth).background(LegadoTheme.colorScheme.surface)) {
                    HomeDashboardContent(
                        state = state,
                        onIntent = { opened = it },
                        onNavigateToReadRecord = {},
                        onNavigateToReadRecordOverview = {},
                        onBookDetails = { details = it },
                        diagonalHeaderHeight = 0.dp,
                    )
                }
            }
        }

        val shelfLabel = RuntimeEnvironment.getApplication().getString(R.string.dimensional_bookshelf)
        val next = RuntimeEnvironment.getApplication().getString(R.string.dimensional_bookshelf_next_book)
        val previous = RuntimeEnvironment.getApplication().getString(R.string.dimensional_bookshelf_previous_book)
        val shelf = compose.onNodeWithContentDescription(shelfLabel)
        shelf.assertDoesNotExist()
        compose.runOnIdle {
            state = state.copy(headerStyle = BookshelfHeaderStyle.Dimensional)
        }
        shelf.assertDoesNotExist()
        compose.runOnIdle { state = state.copy(headerBooks = books) }
        val firstBook = compose.onNodeWithContentDescription("Volume 1")
        val secondBook = compose.onNodeWithContentDescription("Volume 2")
        val thirdBook = compose.onNodeWithContentDescription(books[2].name)
        val fourthBook = compose.onNodeWithContentDescription("Volume 4")
        val baseline = fourthBook.fetchSemanticsNode().boundsInRoot.top
        val raisedSecond = secondBook.fetchSemanticsNode().boundsInRoot
        firstBook.assertIsSelected()
        val openFirst = firstBook.fetchSemanticsNode().boundsInRoot
        val compactShelf = shelf.fetchSemanticsNode().boundsInRoot
        assertEquals(400f, compactShelf.width, 1f)
        compose.onNodeWithText("01 / 18").assertExists()
        shelf.performTouchInput {
            click(Offset(openFirst.left - compactShelf.left - 14f, 152f))
        }
        compose.runOnIdle { assertEquals(null, opened) }
        val (coverTitle, title) = compose.onAllNodesWithText("Volume 1", useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        val (coverAuthor, author) = compose.onAllNodesWithText("Author 1", useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        assertTrue(coverTitle.top >= openFirst.top)
        assertTrue(coverAuthor.bottom <= openFirst.bottom)
        val nextButton = compose.onNodeWithContentDescription(next).fetchSemanticsNode().boundsInRoot
        assertEquals(title.left, author.left, 1f)
        assertTrue(title.bottom <= author.top)
        assertTrue(author.bottom <= nextButton.top)
        assertTrue(nextButton.center.x > compactShelf.center.x)
        assertTrue(openFirst.top + 24 < raisedSecond.top)
        assertTrue(raisedSecond.top + 8 < baseline)
        assertTrue(
            "The next book should overlap only a narrow edge of the focused cover",
            openFirst.right - raisedSecond.left in 16f..20f,
        )
        shelf.performTouchInput {
            swipeLeft(startX = width - 2f, endX = width - 54f, durationMillis = 650)
        }
        secondBook.assertIsSelected()
        val openSecond = secondBook.fetchSemanticsNode().boundsInRoot
        val leftHandBook = firstBook.fetchSemanticsNode().boundsInRoot
        val rightHandBook = thirdBook.fetchSemanticsNode().boundsInRoot
        assertEquals(3f, rightHandBook.top - leftHandBook.top, 1f)
        assertTrue(openSecond.top + 24 < leftHandBook.top)
        assertTrue(rightHandBook.top + 8 < baseline)
        val fourthAfterSwipe = fourthBook.fetchSemanticsNode().boundsInRoot
        val fifthAfterSwipe = compose.onNodeWithContentDescription("Volume 5").fetchSemanticsNode().boundsInRoot
        val sixthAfterSwipe = compose.onNodeWithContentDescription("Volume 6").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "The rail must rise as a distant book approaches the focus",
            fourthAfterSwipe.top < baseline - 1f,
        )
        assertEquals(openSecond.size, fourthAfterSwipe.size)
        assertEquals(fourthAfterSwipe.size, sixthAfterSwipe.size)
        assertEquals(
            fifthAfterSwipe.left - fourthAfterSwipe.left,
            sixthAfterSwipe.left - fifthAfterSwipe.left,
            1f,
        )
        assertTrue(
            "Regularly spaced books must follow a progressively sloping rail",
            sixthAfterSwipe.top - fifthAfterSwipe.top > fifthAfterSwipe.top - fourthAfterSwipe.top,
        )
        assertTrue(openSecond.left - leftHandBook.left >= 15f)
        secondBook.performTouchInput { click() }
        secondBook.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.runOnIdle {
            assertEquals(HomeIntent.RecentHistoryBookClick("book:2"), opened)
            assertEquals(books[1], details)
        }
        compose.onNodeWithContentDescription(next).performClick()
        val chineseBook = compose.onNodeWithContentDescription(books[2].name).assertIsSelected()
        val volumePixels = chineseBook.captureToImage().toPixelMap()
        val spineInk = (3 until 11).sumOf { x ->
            (60 until 150).count { y -> volumePixels[x, y].luminance() > 0.3f }
        }
        assertTrue("The spine must draw the title between its number and foot", spineInk > 35)
        compose.onNodeWithContentDescription(next).performClick()
        compose.onNodeWithContentDescription("Volume 4").assertIsSelected()
        compose.runOnIdle { viewportWidth = 680.dp }
        val expandedShelf = shelf.fetchSemanticsNode().boundsInRoot
        assertEquals(680f, expandedShelf.width, 1f)
        compose.onNodeWithContentDescription("Volume 4").assertIsSelected()
        val rightRail = (11..13).map { number ->
            compose.onNodeWithContentDescription("Volume $number").fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue("The visible rail must keep bending past the seventh slot", rightRail.zipWithNext().all { it.first < it.second })
        compose.mainClock.autoAdvance = false
        try {
            shelf.performTouchInput {
                // 32 px 匀速滑动 41 ms，松手速度约 780 px/s，避免短距离手势反算轨迹失败。
                swipe(
                    start = center + Offset(16f, 0f),
                    end = center - Offset(16f, 0f),
                    durationMillis = 41L,
                )
            }
            compose.mainClock.advanceTimeBy(96)
            val earlyCoast = thirdBook.fetchSemanticsNode().boundsInRoot.left
            compose.mainClock.advanceTimeBy(112)
            val lateCoast = thirdBook.fetchSemanticsNode().boundsInRoot.left
            assertTrue(
                "The book bank must keep moving after release ($earlyCoast → $lateCoast)",
                earlyCoast - lateCoast >= 8f,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithContentDescription("Volume 8").assertIsSelected()
        repeat(10) { compose.onNodeWithContentDescription(next).performClick() }
        val lastBook = compose.onNodeWithContentDescription("Volume 18").assertIsSelected()
        compose.onNodeWithText("18 / 18").assertExists()
        compose.onNodeWithContentDescription(next).performClick()
        firstBook.assertIsSelected()
        compose.onNodeWithContentDescription(previous).performClick()
        lastBook.assertIsSelected()
        shelf.performTouchInput {
            swipeLeft(startX = centerX + 48f, endX = centerX - 48f, durationMillis = 1300)
        }
        firstBook.assertIsSelected()
        shelf.performTouchInput {
            swipeRight(startX = centerX - 48f, endX = centerX + 48f, durationMillis = 1300)
        }
        lastBook.assertIsSelected()
        compose.runOnIdle { state = state.copy(headerBooks = books.takeLast(2).toImmutableList()) }
        lastBook.assertIsSelected()
        compose.onNodeWithContentDescription(next).performClick()
        compose.onNodeWithContentDescription("Volume 17").assertIsSelected()
        compose.onNodeWithContentDescription(previous).performClick()
        lastBook.assertIsSelected()
        compose.runOnIdle { state = state.copy(headerBooks = books.takeLast(1).toImmutableList()) }
        assertEquals(expandedShelf.center.x, lastBook.fetchSemanticsNode().boundsInRoot.center.x, 1f)
        compose.runOnIdle { state = state.copy(headerStyle = BookshelfHeaderStyle.Hidden) }
        shelf.assertDoesNotExist()
    }
}
