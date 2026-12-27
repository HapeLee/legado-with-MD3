package io.legado.app.ui.book.read

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.usecase.ReaderAiInsightKind
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.toastOnUi
import kotlin.math.roundToInt

/**
 * 阅读页半透明可拖动 AI 快捷悬浮按钮与弹出菜单。
 *
 * - 平时保持半透明以减少对阅读正文的视线干扰，拖动或展开菜单时自动恢复高清晰度；
 * - 支持全屏拖动并在松手后自动吸附到屏幕左侧或右侧安全边距，位置按「停靠侧 + 垂直百分比」
 *   持久化，适配旋转、分屏与折叠屏；
 * - 展开菜单时按按钮所在象限自动向上/向下、向左/向右对齐展开，点击外部空白处或返回键收起。
 */
@Composable
fun ReadAiFloatingButton(
    visible: Boolean,
    dockRight: Boolean,
    yFraction: Float,
    isEInkMode: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onPositionChanged: (dockRight: Boolean, yFraction: Float) -> Unit,
    onIntent: (ReadBookIntent) -> Unit,
) {
    LaunchedEffect(visible) {
        if (!visible && expanded) {
            onExpandedChange(false)
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + scaleIn(tween(200), initialScale = 0.85f),
        exit = fadeOut(tween(140)) + scaleOut(tween(160), targetScale = 0.85f),
    ) {
        val context = LocalContext.current
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        val safePadding = WindowInsets.safeDrawing.asPaddingValues()

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val containerWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val containerHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
            val touchSizePx = with(density) { FAB_TOUCH_SIZE.toPx() }
            val edgeMarginPx = with(density) { FAB_EDGE_MARGIN.toPx() }
            val topInsetPx = with(density) { (safePadding.calculateTopPadding() + 14.dp).toPx() }
            val bottomInsetPx = with(density) { (safePadding.calculateBottomPadding() + 20.dp).toPx() }
            val startInsetPx = with(density) { safePadding.calculateLeftPadding(layoutDirection).toPx() }
            val endInsetPx = with(density) { safePadding.calculateRightPadding(layoutDirection).toPx() }

            val minX = (startInsetPx + edgeMarginPx).coerceAtLeast(0f)
            val maxX = (containerWidthPx - endInsetPx - edgeMarginPx - touchSizePx).coerceAtLeast(minX)
            val minY = topInsetPx.coerceAtLeast(0f)
            val maxY = (containerHeightPx - bottomInsetPx - touchSizePx).coerceAtLeast(minY)
            val verticalSpan = (maxY - minY).coerceAtLeast(1f)

            val savedX = if (dockRight) maxX else minX
            val savedY = minY + yFraction.coerceIn(MIN_Y_FRACTION, MAX_Y_FRACTION) * verticalSpan

            var dragging by remember { mutableStateOf(false) }
            var currentX by remember { mutableFloatStateOf(savedX) }
            var currentY by remember { mutableFloatStateOf(savedY) }

            LaunchedEffect(savedX, savedY, dragging) {
                if (!dragging) {
                    currentX = savedX
                    currentY = savedY
                }
            }

            val animatedX by animateFloatAsState(
                targetValue = currentX,
                animationSpec = if (dragging) snap() else spring(
                    dampingRatio = 0.78f,
                    stiffness = Spring.StiffnessMedium,
                ),
                label = "aiFabX",
            )
            val animatedY by animateFloatAsState(
                targetValue = currentY,
                animationSpec = if (dragging) snap() else spring(
                    dampingRatio = 0.78f,
                    stiffness = Spring.StiffnessMedium,
                ),
                label = "aiFabY",
            )

            val active = dragging || expanded
            val buttonAlpha by animateFloatAsState(
                targetValue = when {
                    active -> 0.96f
                    isEInkMode -> 0.90f
                    else -> 0.48f
                },
                animationSpec = tween(180),
                label = "aiFabAlpha",
            )
            val buttonScale by animateFloatAsState(
                targetValue = if (active) 1.06f else 1f,
                animationSpec = spring(
                    dampingRatio = 0.7f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                label = "aiFabScale",
            )

            val latestOnPositionChanged by rememberUpdatedState(onPositionChanged)
            val latestOnExpandedChange by rememberUpdatedState(onExpandedChange)
            val latestMinX by rememberUpdatedState(minX)
            val latestMaxX by rememberUpdatedState(maxX)
            val latestMinY by rememberUpdatedState(minY)
            val latestMaxY by rememberUpdatedState(maxY)
            val latestContainerWidthPx by rememberUpdatedState(containerWidthPx)

            // 展开菜单时的全屏点击关闭遮罩（提供明确无障碍用途说明）
            if (expanded) {
                val dismissDesc = stringResource(R.string.ai_fab_dismiss_menu_desc)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = dismissDesc }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClickLabel = dismissDesc,
                            onClick = { onExpandedChange(false) },
                        ),
                )
            }

            // 根据按钮位置自动计算的悬浮菜单浮层
            var menuSize by remember { mutableStateOf(IntSize.Zero) }
            val menuWidthPx = with(density) { MENU_WIDTH.toPx() }
            val menuGapPx = with(density) { MENU_GAP.toPx() }
            val openUpward = yFraction >= 0.45f
            val menuX = if (dockRight) {
                (animatedX + touchSizePx - menuWidthPx).coerceIn(minX, (containerWidthPx - menuWidthPx - minX).coerceAtLeast(minX))
            } else {
                animatedX.coerceIn(minX, (containerWidthPx - menuWidthPx - minX).coerceAtLeast(minX))
            }
            val measuredMenuHeight = menuSize.height.toFloat().takeIf { it > 0f }
                ?: with(density) { ESTIMATED_MENU_HEIGHT.toPx() }
            val rawMenuY = if (openUpward) {
                animatedY - measuredMenuHeight - menuGapPx
            } else {
                animatedY + touchSizePx + menuGapPx
            }
            val menuY = rawMenuY.coerceIn(
                minY,
                (containerHeightPx - bottomInsetPx - measuredMenuHeight).coerceAtLeast(minY),
            )

            Box(
                modifier = Modifier
                    .offset { IntOffset(menuX.roundToInt(), menuY.roundToInt()) },
            ) {
                AnimatedVisibility(
                    visible = expanded && !dragging,
                    enter = fadeIn(tween(150)) + scaleIn(
                        animationSpec = tween(180),
                        initialScale = 0.88f,
                        transformOrigin = TransformOrigin(
                            pivotFractionX = if (dockRight) 0.9f else 0.1f,
                            pivotFractionY = if (openUpward) 1f else 0f,
                        ),
                    ),
                    exit = fadeOut(tween(120)) + scaleOut(
                        animationSpec = tween(140),
                        targetScale = 0.9f,
                        transformOrigin = TransformOrigin(
                            pivotFractionX = if (dockRight) 0.9f else 0.1f,
                            pivotFractionY = if (openUpward) 1f else 0f,
                        ),
                    ),
                ) {
                    ReadAiQuickMenuCard(
                        isEInkMode = isEInkMode,
                        modifier = Modifier
                            .width(MENU_WIDTH)
                            .onSizeChanged { menuSize = it },
                        onSummaryClick = {
                            onExpandedChange(false)
                            onIntent(ReadBookIntent.OpenChapterSummary)
                        },
                        onRecapClick = {
                            onExpandedChange(false)
                            onIntent(
                                ReadBookIntent.OpenReaderAiInsight(
                                    ReaderAiInsightKind.RecapPreviousChapters,
                                ),
                            )
                        },
                        onCharactersClick = {
                            onExpandedChange(false)
                            onIntent(
                                ReadBookIntent.OpenReaderAiInsight(
                                    ReaderAiInsightKind.ChapterCharacters,
                                ),
                            )
                        },
                        onForeshadowingClick = {
                            onExpandedChange(false)
                            onIntent(
                                ReadBookIntent.OpenReaderAiInsight(
                                    ReaderAiInsightKind.ChapterForeshadowing,
                                ),
                            )
                        },
                        onAskAiClick = {
                            onExpandedChange(false)
                            onIntent(ReadBookIntent.OpenAiChat)
                        },
                        onHideFabClick = {
                            onExpandedChange(false)
                            onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.ReadAiFabEnabled(false)))
                            context.toastOnUi(R.string.ai_fab_hidden_hint)
                        },
                    )
                }
            }

            // 定位必须位于 graphicsLayer(alpha) 之外，避免离屏图层裁切问题
            val fabDesc = stringResource(R.string.ai_fab_content_desc)
            Box(
                modifier = Modifier
                    .offset { IntOffset(animatedX.roundToInt(), animatedY.roundToInt()) }
                    .size(FAB_TOUCH_SIZE)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                dragging = true
                                latestOnExpandedChange(false)
                            },
                            onDragCancel = {
                                dragging = false
                            },
                            onDragEnd = {
                                val centerX = currentX + touchSizePx / 2f
                                val nextDockRight = centerX >= latestContainerWidthPx / 2f
                                val snappedX = if (nextDockRight) latestMaxX else latestMinX
                                val span = (latestMaxY - latestMinY).coerceAtLeast(1f)
                                val nextYFraction = ((currentY - latestMinY) / span)
                                    .coerceIn(MIN_Y_FRACTION, MAX_Y_FRACTION)
                                currentX = snappedX
                                dragging = false
                                latestOnPositionChanged(nextDockRight, nextYFraction)
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            currentX = (currentX + dragAmount.x).coerceIn(latestMinX, latestMaxX)
                            currentY = (currentY + dragAmount.y).coerceIn(latestMinY, latestMaxY)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val containerColor = when {
                    expanded -> LegadoTheme.colorScheme.primaryContainer
                    isEInkMode -> LegadoTheme.colorScheme.surface
                    else -> LegadoTheme.colorScheme.surfaceContainerHigh
                }
                val iconTint = when {
                    expanded -> LegadoTheme.colorScheme.onPrimaryContainer
                    isEInkMode -> LegadoTheme.colorScheme.onSurface
                    else -> LegadoTheme.colorScheme.primary
                }
                val borderColor = if (isEInkMode) {
                    LegadoTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                } else {
                    LegadoTheme.colorScheme.outlineVariant.copy(alpha = if (active) 0.55f else 0.38f)
                }

                Surface(
                    modifier = Modifier
                        .size(FAB_VISUAL_SIZE)
                        .graphicsLayer {
                            alpha = buttonAlpha
                            scaleX = buttonScale
                            scaleY = buttonScale
                        }
                        .semantics { contentDescription = fabDesc },
                    shape = CircleShape,
                    color = containerColor,
                    contentColor = iconTint,
                    border = BorderStroke(if (isEInkMode) 1.dp else 0.75.dp, borderColor),
                    shadowElevation = if (isEInkMode) 0.dp else if (active) 6.dp else 2.dp,
                    onClick = { onExpandedChange(!expanded) },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadAiQuickMenuCard(
    isEInkMode: Boolean,
    modifier: Modifier = Modifier,
    onSummaryClick: () -> Unit,
    onRecapClick: () -> Unit,
    onCharactersClick: () -> Unit,
    onForeshadowingClick: () -> Unit,
    onAskAiClick: () -> Unit,
    onHideFabClick: () -> Unit,
) {
    val surfaceColor = if (isEInkMode) {
        LegadoTheme.colorScheme.surface
    } else {
        LegadoTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f)
    }
    val borderColor = if (isEInkMode) {
        LegadoTheme.colorScheme.onSurface.copy(alpha = 0.65f)
    } else {
        LegadoTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = surfaceColor,
        contentColor = LegadoTheme.colorScheme.onSurface,
        border = BorderStroke(if (isEInkMode) 1.dp else 0.75.dp, borderColor),
        shadowElevation = if (isEInkMode) 0.dp else 8.dp,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            AppText(
                text = stringResource(R.string.ai_fab_title),
                style = LegadoTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = LegadoTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            AiQuickMenuActionRow(
                icon = Icons.Default.AutoAwesome,
                label = stringResource(R.string.ai_chapter_summary),
                onClick = onSummaryClick,
            )
            AiQuickMenuActionRow(
                icon = Icons.Default.History,
                label = stringResource(R.string.ai_recap_previous_chapters),
                onClick = onRecapClick,
            )
            AiQuickMenuActionRow(
                icon = Icons.Default.Groups,
                label = stringResource(R.string.ai_chapter_characters),
                onClick = onCharactersClick,
            )
            AiQuickMenuActionRow(
                icon = Icons.Default.Lightbulb,
                label = stringResource(R.string.ai_chapter_foreshadowing),
                onClick = onForeshadowingClick,
            )
            AiQuickMenuActionRow(
                icon = Icons.AutoMirrored.Filled.Chat,
                label = stringResource(R.string.ai_fab_ask_ai),
                onClick = onAskAiClick,
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                color = LegadoTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )
            AiQuickMenuActionRow(
                icon = Icons.Default.VisibilityOff,
                label = stringResource(R.string.ai_fab_hide_button),
                subtle = true,
                onClick = onHideFabClick,
            )
        }
    }
}

@Composable
private fun AiQuickMenuActionRow(
    icon: ImageVector,
    label: String,
    subtle: Boolean = false,
    onClick: () -> Unit,
) {
    val contentColor = if (subtle) {
        LegadoTheme.colorScheme.onSurfaceVariant
    } else {
        LegadoTheme.colorScheme.onSurface
    }
    val iconColor = if (subtle) {
        LegadoTheme.colorScheme.onSurfaceVariant
    } else {
        LegadoTheme.colorScheme.primary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        AppText(
            text = label,
            style = if (subtle) LegadoTheme.typography.bodySmall else LegadoTheme.typography.bodyMedium,
            color = contentColor,
        )
    }
}

private val FAB_TOUCH_SIZE = 48.dp
private val FAB_VISUAL_SIZE = 42.dp
private val FAB_EDGE_MARGIN = 10.dp
private val MENU_WIDTH = 204.dp
private val MENU_GAP = 10.dp
private val ESTIMATED_MENU_HEIGHT = 310.dp
private const val MIN_Y_FRACTION = 0.06f
private const val MAX_Y_FRACTION = 0.90f
