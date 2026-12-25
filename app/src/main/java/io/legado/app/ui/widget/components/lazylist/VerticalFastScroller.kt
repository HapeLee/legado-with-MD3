package io.legado.app.ui.widget.components.lazylist

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastLastOrNull
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.lazylist.Scroller.STICKY_HEADER_KEY_PREFIX
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * Draws vertical fast scroller to a lazy list.
 *
 * Set key with [STICKY_HEADER_KEY_PREFIX] prefix to any sticky header item in the list.
 * Scroll position is read strictly in the placement phase (`Modifier.offset { ... }`) so
 * scrolling never recomposes the list or the scrollbar overlay.
 */
@Composable
fun VerticalFastScroller(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    thumbColor: Color = LegadoTheme.colorScheme.primary,
    topContentPadding: Dp = Dp.Hairline,
    bottomContentPadding: Dp = Dp.Hairline,
    endContentPadding: Dp = Dp.Hairline,
    content: @Composable () -> Unit,
) {
    var contentHeight by remember { mutableIntStateOf(0) }
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
    }

    Box(
        modifier = modifier.onSizeChanged { size ->
            if (contentHeight != size.height) {
                contentHeight = size.height
            }
        },
    ) {
        content()

        if (contentHeight > 0 && canScroll) {
            ListFastScrollerThumb(
                listState = listState,
                contentHeight = contentHeight,
                thumbColor = thumbColor,
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                endContentPadding = endContentPadding,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

@Composable
private fun ListFastScrollerThumb(
    listState: LazyListState,
    contentHeight: Int,
    thumbColor: Color,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    endContentPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val thumbTopPadding = with(density) { topContentPadding.toPx() }
    val thumbBottomPadding = with(density) { bottomContentPadding.toPx() }
    val thumbHeightPx = with(density) { ThumbLength.toPx() }

    val dragInteractionSource = remember { MutableInteractionSource() }
    val isThumbDragged by dragInteractionSource.collectIsDraggedAsState()
    var dragThumbOffsetY by remember(thumbTopPadding) { mutableFloatStateOf(thumbTopPadding) }
    val lastRenderedOffsetY = remember { MutableData(thumbTopPadding) }
    val layoutChangeTracker = remember { MutableData(0f) }
    val estimateConfidence = remember { MutableData(-1f) }
    val cachedMaxSections = remember { MutableData(1f) }

    var recentlyTouched by remember { mutableStateOf(false) }
    LaunchedEffect(isThumbDragged) {
        if (isThumbDragged) {
            recentlyTouched = true
        } else {
            delay(ThumbActiveDurationMillis.milliseconds)
            recentlyTouched = false
        }
    }
    val thumbActive = isThumbDragged || recentlyTouched

    val isScrollInProgress by remember(listState) { derivedStateOf { listState.isScrollInProgress } }
    var capsuleVisible by remember { mutableStateOf(true) }
    LaunchedEffect(isThumbDragged, isScrollInProgress, recentlyTouched) {
        if (isThumbDragged || isScrollInProgress || recentlyTouched) {
            capsuleVisible = true
        } else {
            delay(ThumbHideDelayMillis.milliseconds)
            capsuleVisible = false
        }
    }

    val idleThumbColor = LegadoTheme.colorScheme.outlineVariant.copy(alpha = IdleThumbAlpha)
    val thumbFormProgress by animateFloatAsState(
        targetValue = if (thumbActive) 1f else 0f,
        animationSpec = tween(durationMillis = ThumbFormDurationMillis),
        label = "thumbForm",
    )
    val animatedThumbColor by animateColorAsState(
        targetValue = if (thumbActive) thumbColor else idleThumbColor,
        animationSpec = tween(durationMillis = ThumbFormDurationMillis),
        label = "thumbColor",
    )
    val thumbVisibilityAlpha = animateFloatAsState(
        targetValue = if (capsuleVisible) 1f else 0f,
        animationSpec = tween(durationMillis = ThumbHideFadeMillis),
        label = "thumbVisibility",
    )
    val thumbDraggable = isThumbDragged || (!isScrollInProgress && capsuleVisible)
    val thumbWidth = IdleThumbThickness + (ThumbThickness - IdleThumbThickness) * thumbFormProgress
    val thumbHeight = IdleThumbLength + (ThumbLength - IdleThumbLength) * thumbFormProgress

    Box(
        modifier = modifier
            .offset {
                val y = if (isThumbDragged) {
                    dragThumbOffsetY
                } else {
                    val layoutInfo = listState.layoutInfo
                    val visibleItems = layoutInfo.visibleItemsInfo
                    val heightPx = contentHeight.toFloat() -
                        thumbTopPadding -
                        thumbBottomPadding -
                        layoutInfo.afterContentPadding
                    val trackHeightPx = heightPx - thumbHeightPx
                    if (visibleItems.isEmpty() || layoutInfo.totalItemsCount == 0 || trackHeightPx <= 0f) {
                        thumbTopPadding
                    } else {
                        val scrollHeightPx = contentHeight.toFloat() -
                            layoutInfo.beforeContentPadding -
                            layoutInfo.afterContentPadding -
                            thumbBottomPadding
                        val topItem = visibleItems.fastFirstOrNull {
                            it.bottom >= 0 &&
                                ((it.key as? String)?.startsWith(STICKY_HEADER_KEY_PREFIX)?.not() ?: true)
                        } ?: visibleItems.first()
                        val bottomItem = visibleItems.fastLastOrNull {
                            it.top <= scrollHeightPx &&
                                ((it.key as? String)?.startsWith(STICKY_HEADER_KEY_PREFIX)?.not() ?: true)
                        } ?: visibleItems.last()
                        val topHiddenProportion = -1f * topItem.top / topItem.size.coerceAtLeast(1)
                        val bottomHiddenProportion =
                            (bottomItem.bottom - scrollHeightPx) / bottomItem.size.coerceAtLeast(1)
                        val previousSections = topHiddenProportion + topItem.index
                        val remainingSections =
                            bottomHiddenProportion + (layoutInfo.totalItemsCount - (bottomItem.index + 1))
                        val scrollableSections = previousSections + remainingSections
                        val anyScrollInProgress = listState.isScrollInProgress || isThumbDragged
                        val layoutChanged =
                            !anyScrollInProgress && abs(layoutChangeTracker.value - scrollableSections) > 0.1f
                        layoutChangeTracker.value = scrollableSections
                        if (layoutChanged || estimateConfidence.value < 0f) {
                            estimateConfidence.value = remainingSections
                            cachedMaxSections.value = scrollableSections.coerceAtLeast(0.5f)
                        } else if (remainingSections > estimateConfidence.value) {
                            estimateConfidence.value = remainingSections
                            cachedMaxSections.value = scrollableSections.coerceAtLeast(0.5f)
                        }
                        val proportion = (1f - remainingSections / cachedMaxSections.value).coerceIn(0f, 1f)
                        trackHeightPx * proportion + thumbTopPadding
                    }
                }
                lastRenderedOffsetY.value = y
                IntOffset(0, y.roundToInt())
            }
            .then(
                if (thumbDraggable) {
                    Modifier.draggable(
                        interactionSource = dragInteractionSource,
                        orientation = Orientation.Vertical,
                        onDragStarted = {
                            dragThumbOffsetY = lastRenderedOffsetY.value
                        },
                        state = rememberDraggableState { delta ->
                            val layoutInfo = listState.layoutInfo
                            val visibleItems = layoutInfo.visibleItemsInfo
                            if (layoutInfo.totalItemsCount == 0 || visibleItems.isEmpty()) return@rememberDraggableState
                            val heightPx = contentHeight.toFloat() -
                                thumbTopPadding -
                                thumbBottomPadding -
                                layoutInfo.afterContentPadding
                            val trackHeightPx = (heightPx - thumbHeightPx).coerceAtLeast(1f)
                            dragThumbOffsetY = (dragThumbOffsetY + delta).coerceIn(
                                thumbTopPadding,
                                thumbTopPadding + trackHeightPx,
                            )
                            val scrollHeightPx = contentHeight.toFloat() -
                                layoutInfo.beforeContentPadding -
                                layoutInfo.afterContentPadding -
                                thumbBottomPadding
                            val thumbProportion =
                                ((dragThumbOffsetY - thumbTopPadding) / trackHeightPx).coerceIn(0f, 1f)
                            if (thumbProportion <= 0.001f) {
                                estimateConfidence.value = -1f
                                listState.requestScrollToItem(index = 0, scrollOffset = 0)
                                return@rememberDraggableState
                            }
                            val maxRemainingSections = cachedMaxSections.value.coerceAtLeast(0.5f)
                            val scrollRemainingSections = (1f - thumbProportion) * maxRemainingSections
                            val currentSection = layoutInfo.totalItemsCount - scrollRemainingSections
                            val scrollSectionIndex =
                                currentSection.toInt().coerceAtMost(layoutInfo.totalItemsCount)
                            val expectedScrollItem =
                                visibleItems.find { it.index == scrollSectionIndex } ?: visibleItems.first()
                            val bottomItem = visibleItems.fastLastOrNull {
                                it.top <= scrollHeightPx &&
                                    ((it.key as? String)?.startsWith(STICKY_HEADER_KEY_PREFIX)?.not() ?: true)
                            } ?: visibleItems.last()
                            val scrollRelativeOffset =
                                expectedScrollItem.size * (currentSection - scrollSectionIndex)
                            val scrollSectionOffset = (scrollRelativeOffset - scrollHeightPx).roundToInt()
                            val scrollItemIndex =
                                scrollSectionIndex.coerceIn(0, layoutInfo.totalItemsCount - 1)
                            val scrollItemOffset =
                                scrollSectionOffset + (scrollSectionIndex - scrollItemIndex) * bottomItem.size
                            listState.requestScrollToItem(
                                index = scrollItemIndex,
                                scrollOffset = scrollItemOffset,
                            )
                        },
                    )
                } else {
                    Modifier
                },
            )
            .then(
                if (thumbDraggable && !isThumbDragged) {
                    Modifier.systemGestureExclusion()
                } else {
                    Modifier
                },
            )
            .height(ThumbLength)
            .testTag("fast-scroll-list-thumb")
            .padding(start = 8.dp, end = 4.dp)
            .padding(end = endContentPadding)
            .width(ThumbThickness),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            modifier = Modifier
                .size(thumbWidth, thumbHeight)
                .graphicsLayer { alpha = thumbVisibilityAlpha.value }
                .background(
                    color = animatedThumbColor,
                    shape = RoundedCornerShape(thumbWidth / 2),
                ),
        )
    }
}

@Composable
private fun rememberColumnWidthSums(
    columns: GridCells,
    horizontalArrangement: Arrangement.Horizontal,
    contentPadding: PaddingValues,
) = remember<Density.(Constraints) -> List<Int>>(
    columns,
    horizontalArrangement,
    contentPadding,
) {
    { constraints ->
        require(constraints.maxWidth != Constraints.Infinity) {
            "LazyVerticalGrid's width should be bound by parent"
        }
        val horizontalPadding = contentPadding.calculateStartPadding(LayoutDirection.Ltr) +
                contentPadding.calculateEndPadding(LayoutDirection.Ltr)
        val gridWidth = constraints.maxWidth - horizontalPadding.roundToPx()
        with(columns) {
            calculateCrossAxisCellSizes(
                gridWidth,
                horizontalArrangement.spacing.roundToPx(),
            ).toMutableList().apply {
                for (i in 1..<size) {
                    this[i] += this[i - 1]
                }
            }
        }
    }
}

/*
    VerticalGridFastScroller was written with a regularity assumption, so it is slightly inaccurate for layouts with
    varying row sizes.
 */
@Composable
fun VerticalGridFastScroller(
    state: LazyGridState,
    columns: GridCells,
    arrangement: Arrangement.Horizontal,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    thumbColor: Color = LegadoTheme.colorScheme.primary,
    topContentPadding: Dp = Dp.Hairline,
    bottomContentPadding: Dp = Dp.Hairline,
    endContentPadding: Dp = Dp.Hairline,
    leadingItemExtent: Int? = null,
    content: @Composable () -> Unit,
) {
    val slotSizesSums = rememberColumnWidthSums(
        columns = columns,
        horizontalArrangement = arrangement,
        contentPadding = contentPadding,
    )
    var contentWidth by remember { mutableIntStateOf(0) }
    var contentHeight by remember { mutableIntStateOf(0) }
    val canScroll by remember(state) {
        derivedStateOf { state.canScrollBackward || state.canScrollForward }
    }

    Box(
        modifier = modifier.onSizeChanged { size ->
            if (contentWidth != size.width) contentWidth = size.width
            if (contentHeight != size.height) contentHeight = size.height
        },
    ) {
        content()

        if (contentWidth > 0 && contentHeight > 0 && canScroll) {
            GridFastScrollerThumb(
                state = state,
                slotSizesSums = slotSizesSums,
                contentWidth = contentWidth,
                contentHeight = contentHeight,
                thumbColor = thumbColor,
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                endContentPadding = endContentPadding,
                leadingItemExtent = leadingItemExtent,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

@Composable
private fun GridFastScrollerThumb(
    state: LazyGridState,
    slotSizesSums: Density.(Constraints) -> List<Int>,
    contentWidth: Int,
    contentHeight: Int,
    thumbColor: Color,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    endContentPadding: Dp,
    leadingItemExtent: Int?,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val thumbTopPadding = with(density) { topContentPadding.toPx() }
    val thumbBottomPadding = with(density) { bottomContentPadding.toPx() }
    val thumbHeightPx = with(density) { ThumbLength.toPx() }
    val firstGridIndex = if (leadingItemExtent == null) 0 else 1
    val leadingExtent = leadingItemExtent ?: 0
    val columnCount = remember(slotSizesSums, contentWidth, density) {
        with(density) {
            slotSizesSums(Constraints(maxWidth = contentWidth, maxHeight = contentHeight)).size.coerceAtLeast(1)
        }
    }

    val dragInteractionSource = remember { MutableInteractionSource() }
    val isThumbDragged by dragInteractionSource.collectIsDraggedAsState()
    var dragThumbOffsetY by remember(thumbTopPadding) { mutableFloatStateOf(thumbTopPadding) }
    val lastRenderedOffsetY = remember { MutableData(thumbTopPadding) }
    val lastRowHeight = remember(state, firstGridIndex, columnCount) { MutableData(0f) }
    val dragRowHeight = remember { MutableData(0f) }

    var recentlyTouched by remember { mutableStateOf(false) }
    LaunchedEffect(isThumbDragged) {
        if (isThumbDragged) {
            recentlyTouched = true
        } else {
            delay(ThumbActiveDurationMillis)
            recentlyTouched = false
        }
    }
    val thumbActive = isThumbDragged || recentlyTouched

    val isScrollInProgress by remember(state) { derivedStateOf { state.isScrollInProgress } }
    var capsuleVisible by remember { mutableStateOf(true) }
    LaunchedEffect(isThumbDragged, isScrollInProgress, recentlyTouched) {
        if (isThumbDragged || isScrollInProgress || recentlyTouched) {
            capsuleVisible = true
        } else {
            delay(ThumbHideDelayMillis)
            capsuleVisible = false
        }
    }

    val idleThumbColor = LegadoTheme.colorScheme.outlineVariant.copy(alpha = IdleThumbAlpha)
    val thumbFormProgress by animateFloatAsState(
        targetValue = if (thumbActive) 1f else 0f,
        animationSpec = tween(durationMillis = ThumbFormDurationMillis),
        label = "thumbForm",
    )
    val animatedThumbColor by animateColorAsState(
        targetValue = if (thumbActive) thumbColor else idleThumbColor,
        animationSpec = tween(durationMillis = ThumbFormDurationMillis),
        label = "thumbColor",
    )
    val thumbVisibilityAlpha = animateFloatAsState(
        targetValue = if (capsuleVisible) 1f else 0f,
        animationSpec = tween(durationMillis = ThumbHideFadeMillis),
        label = "thumbVisibility",
    )
    val thumbDraggable = isThumbDragged || (!isScrollInProgress && capsuleVisible)
    val thumbWidth = IdleThumbThickness + (ThumbThickness - IdleThumbThickness) * thumbFormProgress
    val thumbHeight = IdleThumbLength + (ThumbLength - IdleThumbLength) * thumbFormProgress

    Box(
        modifier = modifier
            .offset {
                val y = if (isThumbDragged) {
                    dragThumbOffsetY
                } else {
                    val layoutInfo = state.layoutInfo
                    val heightPx = contentHeight.toFloat() -
                        thumbTopPadding -
                        thumbBottomPadding -
                        layoutInfo.afterContentPadding
                    val trackHeightPx = heightPx - thumbHeightPx
                    if (layoutInfo.totalItemsCount == 0 || trackHeightPx <= 0f) {
                        thumbTopPadding
                    } else {
                        val firstBook = layoutInfo.visibleItemsInfo.firstOrNull { it.index >= firstGridIndex }
                        val rowsBefore = firstBook?.let { (it.index - firstGridIndex) / columnCount } ?: 0
                        val measuredRowHeight = firstBook?.let { first ->
                            val last = layoutInfo.visibleItemsInfo.last()
                            val rows = 1 + (last.index - firstGridIndex) / columnCount - rowsBefore
                            (last.offset.y + last.size.height - first.offset.y).toFloat() / rows
                        }
                        if (measuredRowHeight != null && measuredRowHeight > 0f) {
                            lastRowHeight.value = measuredRowHeight
                        }
                        val rowHeight = dragRowHeight.value.takeIf { it > 0f }
                            ?: measuredRowHeight?.takeIf { it > 0f }
                            ?: lastRowHeight.value.takeIf { it > 0f }
                            ?: (heightPx / 3f).coerceAtLeast(1f)
                        val bookCount = (layoutInfo.totalItemsCount - firstGridIndex).coerceAtLeast(0)
                        val rowCount = if (bookCount == 0) 0 else 1 + (bookCount - 1) / columnCount
                        val extraScrollRange = (leadingExtent + rowCount * rowHeight - heightPx).coerceAtLeast(1f)
                        val proportion = when {
                            !state.canScrollBackward -> 0f
                            !state.canScrollForward -> 1f
                            else -> {
                                val scrollOffset =
                                    if (state.firstVisibleItemIndex < firstGridIndex || firstBook == null) {
                                        state.firstVisibleItemScrollOffset.toFloat()
                                    } else {
                                        leadingExtent + rowsBefore * rowHeight - firstBook.offset.y
                                    }
                                (scrollOffset / extraScrollRange).coerceIn(0f, 1f)
                            }
                        }
                        trackHeightPx * proportion + thumbTopPadding
                    }
                }
                lastRenderedOffsetY.value = y
                IntOffset(0, y.roundToInt())
            }
            .then(
                if (thumbDraggable) {
                    Modifier.draggable(
                        interactionSource = dragInteractionSource,
                        orientation = Orientation.Vertical,
                        onDragStarted = {
                            dragThumbOffsetY = lastRenderedOffsetY.value
                            val heightPx = (contentHeight.toFloat() - thumbTopPadding - thumbBottomPadding).coerceAtLeast(1f)
                            dragRowHeight.value = lastRowHeight.value.takeIf { it > 0f } ?: (heightPx / 3f).coerceAtLeast(1f)
                        },
                        onDragStopped = { dragRowHeight.value = 0f },
                        state = rememberDraggableState { delta ->
                            val layoutInfo = state.layoutInfo
                            val heightPx = contentHeight.toFloat() -
                                thumbTopPadding -
                                thumbBottomPadding -
                                layoutInfo.afterContentPadding
                            val trackHeightPx = (heightPx - thumbHeightPx).coerceAtLeast(1f)
                            dragThumbOffsetY = (dragThumbOffsetY + delta).coerceIn(
                                thumbTopPadding,
                                thumbTopPadding + trackHeightPx,
                            )
                            val rowHeight = dragRowHeight.value.takeIf { it > 0f }
                                ?: lastRowHeight.value.takeIf { it > 0f }
                                ?: (heightPx / 3f).coerceAtLeast(1f)
                            val bookCount = (layoutInfo.totalItemsCount - firstGridIndex).coerceAtLeast(0)
                            val rowCount = if (bookCount == 0) 0 else 1 + (bookCount - 1) / columnCount
                            val extraScrollRange = (leadingExtent + rowCount * rowHeight - heightPx).coerceAtLeast(1f)
                            val scrollRatio = (dragThumbOffsetY - thumbTopPadding) / trackHeightPx
                            val scrollAmt = scrollRatio * extraScrollRange
                            when {
                                scrollRatio <= 0f -> state.requestScrollToItem(0)
                                scrollRatio >= 1f -> state.requestScrollToItem(layoutInfo.totalItemsCount - 1)
                                scrollAmt < leadingExtent || rowCount == 0 -> {
                                    state.requestScrollToItem(0, scrollAmt.roundToInt())
                                }
                                else -> {
                                    val bookScroll = scrollAmt - leadingExtent
                                    val rowNumber = (bookScroll / rowHeight).toInt().coerceIn(0, rowCount - 1)
                                    state.requestScrollToItem(
                                        index = firstGridIndex + columnCount * rowNumber,
                                        scrollOffset = (bookScroll - rowNumber * rowHeight).roundToInt(),
                                    )
                                }
                            }
                        },
                    )
                } else {
                    Modifier
                },
            )
            .then(
                if (thumbDraggable && !isThumbDragged) {
                    Modifier.systemGestureExclusion()
                } else {
                    Modifier
                },
            )
            .height(ThumbLength)
            .testTag("fast-scroll-grid-thumb")
            .padding(start = 8.dp, end = 4.dp)
            .padding(end = endContentPadding)
            .width(ThumbThickness),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            modifier = Modifier
                .size(thumbWidth, thumbHeight)
                .graphicsLayer { alpha = thumbVisibilityAlpha.value }
                .background(
                    color = animatedThumbColor,
                    shape = RoundedCornerShape(thumbWidth / 2),
                ),
        )
    }
}

private class MutableData<T>(var value: T)

object Scroller {
    const val STICKY_HEADER_KEY_PREFIX = "sticky:"
}

private val ThumbLength = 48.dp
private val ThumbThickness = 12.dp
private val IdleThumbLength = 36.dp
private val IdleThumbThickness = 4.dp
private const val IdleThumbAlpha = 0.8f
private const val ThumbFormDurationMillis = 250
private const val ThumbActiveDurationMillis = 3000L
private const val ThumbHideDelayMillis = 3000L
private const val ThumbHideFadeMillis = 250

private val LazyListItemInfo.top: Int
    get() = offset

private val LazyListItemInfo.bottom: Int
    get() = offset + size
