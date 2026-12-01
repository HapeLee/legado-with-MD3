package io.legado.app.core.ui.bookshelf

import android.view.ViewConfiguration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.DragScope
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.scrollByOffset
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.settings.BookshelfHeaderStyle
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.widget.components.LocalScaffoldBackgroundColor
import io.legado.app.ui.widget.components.image.cover.CoilBookCover
import io.legado.app.ui.widget.components.settingItem.CompactDropdownSettingItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val DiagonalHeaderFadeHeight = 64.dp
private val DiagonalCoverMinWidth = 100.dp
private val MinStandardShelfHeight = 48.dp
private const val LoopBufferRows = 512
private const val CoverAspectRatio = 5f / 7f
private val CoverSpacing = 1.dp
private val HeaderStyleValues = BookshelfHeaderStyle.entries.map { it.storageValue }.toTypedArray()

@Stable
internal data class BookshelfHeaderBook(
    val bookUrl: String,
    val title: String,
    val author: String,
    val cover: String?,
    val origin: String?,
)

@Composable
internal fun BookshelfHeaderSetting(
    style: BookshelfHeaderStyle,
    onStyleChange: (BookshelfHeaderStyle) -> Unit,
) {
    CompactDropdownSettingItem(
        title = stringResource(R.string.bookshelf_header_style),
        selectedValue = style.storageValue,
        displayEntries = BookshelfHeaderStyle.entries.map { option ->
            stringResource(
                when (option) {
                    BookshelfHeaderStyle.Hidden -> R.string.bookshelf_header_hidden
                    BookshelfHeaderStyle.Dimensional -> R.string.dimensional_bookshelf
                    BookshelfHeaderStyle.Diagonal -> R.string.bookshelf_header_diagonal
                },
            )
        }.toTypedArray(),
        entryValues = HeaderStyleValues,
        onValueChange = { value ->
            onStyleChange(BookshelfHeaderStyle.entries.first { it.storageValue == value })
        },
    )
}

@Composable
internal fun rememberDiagonalHeaderViewportHeight(availableHeight: Dp): Dp {
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    if (windowHeightPx == 0) return availableHeight

    val density = LocalDensity.current
    val windowHeight = with(density) { windowHeightPx.toDp() }
    val engine = LegadoTheme.composeEngine
    val flexibleTopBar = LocalAppUiConfiguration.current.theme.useFlexibleTopAppBar
    // Keep the initial chrome reservation while using the live height of the actual window.
    val chromeHeight = key(density.density, density.fontScale, engine, flexibleTopBar) {
        rememberSaveable { (windowHeight - availableHeight).coerceAtLeast(0.dp).value }.dp
    }
    return (windowHeight - chromeHeight).coerceAtLeast(0.dp)
}

internal fun diagonalBookshelfHeaderHeight(viewportHeight: Dp, spacing: Dp = 0.dp): Dp {
    val standardShelfHeight = (viewportHeight * .15f).coerceAtLeast(MinStandardShelfHeight)
    return (viewportHeight - standardShelfHeight - spacing).coerceAtLeast(0.dp)
}

@Composable
internal fun BookshelfHeader(
    style: BookshelfHeaderStyle,
    books: ImmutableList<BookshelfHeaderBook>,
    diagonalHeight: Dp,
    onOpen: (Int) -> Unit,
    onPreview: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (books.isEmpty()) return
    when (style) {
        BookshelfHeaderStyle.Hidden -> Unit
        BookshelfHeaderStyle.Dimensional -> DimensionalBookshelf(
            books = books,
            onOpen = onOpen,
            onPreview = onPreview,
            modifier = modifier,
            preferCache = true,
        )
        BookshelfHeaderStyle.Diagonal -> if (diagonalHeight > 0.dp) {
            DiagonalCoverGrid(books, diagonalHeight, onOpen, onPreview, modifier)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiagonalCoverGrid(
    books: ImmutableList<BookshelfHeaderBook>,
    height: Dp,
    onOpen: (Int) -> Unit,
    onPreview: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridLabel = stringResource(R.string.bookshelf_header_diagonal)
    val openLabel = stringResource(R.string.dimensional_bookshelf_open_book)
    val previewLabel = stringResource(R.string.dimensional_bookshelf_preview_book)
    val background = LocalScaffoldBackgroundColor.current
    val solidBackground = background != Color.Unspecified && background.alpha == 1f
    val clip = if (solidBackground) {
        Modifier.clipToBounds()
    } else {
        Modifier.graphicsLayer(clip = true, compositingStrategy = CompositingStrategy.Offscreen)
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .then(clip)
            .drawWithCache {
                if (size.height == 0f) return@drawWithCache onDrawWithContent { drawContent() }
                val fadeHeight = DiagonalHeaderFadeHeight.toPx().coerceAtMost(size.height / 2)
                val fadeFraction = fadeHeight / size.height
                val edge = if (solidBackground) background else Color.Transparent
                val center = if (solidBackground) background.copy(alpha = 0f) else Color.Black
                val mask = Brush.verticalGradient(
                    0f to edge,
                    fadeFraction to center,
                    1f - fadeFraction to center,
                    1f to edge,
                    startY = 0f,
                    endY = size.height,
                )
                val fadeSize = Size(size.width, fadeHeight)
                val bottom = Offset(0f, size.height - fadeHeight)
                onDrawWithContent {
                    drawContent()
                    if (solidBackground) {
                        drawRect(brush = mask, size = fadeSize)
                        drawRect(brush = mask, size = fadeSize, topLeft = bottom)
                    } else {
                        drawRect(brush = mask, blendMode = BlendMode.DstIn)
                    }
                }
            }
            .semantics { contentDescription = gridLabel },
        contentAlignment = Alignment.Center,
    ) {
        // Keep the rotation's vertical reach bounded as the window gets wider.
        val angle = 12f * (360.dp / maxWidth).coerceAtMost(1f)
        val radians = angle * (PI / 180)
        // Inverse-rotate the viewport corners to size the grid beyond the clipped frame.
        val cosine = cos(radians).toFloat()
        val sine = sin(radians).toFloat()
        val gridWidth = maxWidth * cosine + maxHeight * sine + 2.dp
        val gridHeight = maxWidth * sine + maxHeight * cosine + 2.dp
        val columns = ((gridWidth + CoverSpacing) / (DiagonalCoverMinWidth + CoverSpacing))
            .toInt().coerceAtLeast(1)
        val coverWidth = (gridWidth - CoverSpacing * (columns - 1)) / columns
        val stagger = (coverWidth / CoverAspectRatio + CoverSpacing) / 2
        // The period must align both the book sequence and the column offsets.
        val period = books.size * columns
        val middle = period * (LoopBufferRows / books.size).coerceAtLeast(1)
        val itemCount = 2 * middle + period
        val cacheWindow = remember(stagger) {
            val rowHeight = stagger * 2
            LazyLayoutCacheWindow(ahead = rowHeight, behind = rowHeight)
        }
        val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = middle)
        LaunchedEffect(gridState, middle, period) {
            snapshotFlow {
                val index = gridState.firstVisibleItemIndex
                val nearEdge = index < middle / 2 || index >= itemCount - middle / 2
                if (nearEdge && !gridState.isScrollInProgress) {
                    index to gridState.firstVisibleItemScrollOffset
                } else {
                    null
                }
            }.filterNotNull().collect { (index, offset) ->
                if (!gridState.isScrollInProgress) {
                    gridState.requestScrollToItem(middle + index % period, offset)
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            cacheWindow = cacheWindow,
            userScrollEnabled = false,
            modifier = Modifier
                .diagonalCoverScroll(gridState)
                // Only the start needs extra room for the shifted columns.
                .requiredSize(gridWidth, gridHeight + stagger)
                .graphicsLayer {
                    val overscan = stagger.toPx() / 2
                    rotationZ = -angle
                    translationX = -sine * overscan
                    translationY = -cosine * overscan
                }
                .semantics { collectionInfo = CollectionInfo(rowCount = -1, columnCount = columns) },
            horizontalArrangement = Arrangement.spacedBy(CoverSpacing),
            verticalArrangement = Arrangement.spacedBy(CoverSpacing),
        ) {
            items(count = itemCount) { index ->
                val bookIndex = index % books.size
                val book = books[bookIndex]
                val columnOffset = if (index % columns % 2 == 1) stagger else 0.dp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = columnOffset)
                        .aspectRatio(CoverAspectRatio)
                        .combinedClickable(
                            role = Role.Button,
                            onClickLabel = openLabel,
                            onLongClickLabel = previewLabel,
                            onLongClick = { onPreview(bookIndex) },
                            onClick = { onOpen(bookIndex) },
                        )
                        .semantics { contentDescription = book.title },
                ) {
                    CoilBookCover(
                        name = book.title,
                        author = book.author,
                        path = book.cover,
                        radius = 0.dp,
                        modifier = Modifier.fillMaxSize().clearAndSetSemantics {},
                        sourceOrigin = book.origin,
                        bookUrl = book.bookUrl,
                        preferCache = true,
                        showLoadingPlaceholder = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun Modifier.diagonalCoverScroll(gridState: LazyGridState): Modifier {
    val dragState = remember(gridState) {
        object : DraggableState {
            override suspend fun drag(dragPriority: MutatePriority, block: suspend DragScope.() -> Unit) {
                gridState.scroll(dragPriority) {
                    val scrollScope = this
                    val dragScope = object : DragScope {
                        override fun dragBy(pixels: Float) {
                            scrollScope.scrollBy(pixels)
                        }
                    }
                    dragScope.block()
                }
            }

            override fun dispatchRawDelta(delta: Float) {
                gridState.dispatchRawDelta(delta)
            }
        }
    }
    val flingBehavior = ScrollableDefaults.flingBehavior()
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val wheelScale = remember(context) { ViewConfiguration.get(context).scaledVerticalScrollFactor }

    // The parent receives pre-scroll before a nested child can consume it.
    // Drag and fling the lazy state directly so this looping grid owns its gestures.
    return draggable(
        state = dragState,
        orientation = Orientation.Vertical,
        reverseDirection = true,
        startDragImmediately = gridState.isScrollInProgress,
        onDragStopped = { velocity ->
            if (velocity != 0f) {
                gridState.scroll {
                    with(flingBehavior) { performFling(velocity) }
                }
            }
        },
    ).pointerInput(gridState, wheelScale) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Scroll) continue
                val change = event.changes.firstOrNull() ?: continue
                val delta = change.scrollDelta.y * wheelScale
                if (change.isConsumed || delta == 0f) continue
                change.consume()
                coroutineScope.launch { gridState.scroll(MutatePriority.UserInput) { scrollBy(delta) } }
            }
        }
    }.onKeyEvent { event ->
        val direction = when (event.key) {
            Key.PageUp -> -1
            Key.PageDown -> 1
            else -> return@onKeyEvent false
        }
        if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onKeyEvent false
        coroutineScope.launch {
            gridState.animateScrollBy(direction * gridState.layoutInfo.viewportSize.height.toFloat())
        }
        true
    }.semantics {
        scrollBy { _, y ->
            coroutineScope.launch { gridState.animateScrollBy(y) }
            true
        }
        scrollByOffset { offset -> Offset(0f, gridState.animateScrollBy(offset.y)) }
        scrollToIndex { index ->
            require(index in 0 until gridState.layoutInfo.totalItemsCount)
            coroutineScope.launch { gridState.scrollToItem(index) }
            true
        }
    }
}
