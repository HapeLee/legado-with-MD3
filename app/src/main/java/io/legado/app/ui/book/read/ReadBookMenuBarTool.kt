package io.legado.app.ui.book.read

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.capsule.ContinuousCapsule
import io.legado.app.ui.animation.DampedDragAnimation
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.text.AppText
import kotlin.math.roundToInt
import io.legado.app.ui.widget.components.reader.ReaderMenuSlider as BaseReaderMenuSlider

@Composable
internal fun ReadMenuSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    onValueCommit: ((Float) -> Unit)? = null,
    backdrop: Backdrop?,
    glassThumbEnabled: Boolean,
    accessibilityLabel: String? = null,
    accessibilityValue: String? = null,
    onDragCancel: (() -> Unit)? = null,
) {
    if (glassThumbEnabled && backdrop != null) {
        ReadMenuLiquidSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            visibilityThreshold = 0.001f,
            backdrop = backdrop,
            modifier = modifier,
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            onValueCommit = onValueCommit,
            onDragCancel = onDragCancel,
            accessibilityLabel = accessibilityLabel,
            accessibilityValue = accessibilityValue,
        )
        return
    }

    val commitAction = onValueChangeFinished ?: onValueCommit?.let { commit -> { commit(value) } }

    BaseReaderMenuSlider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.padding(horizontal = 5.dp),
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = commitAction,
        accessibilityLabel = accessibilityLabel,
        accessibilityValue = accessibilityValue,
    )
}

@Composable
private fun ReadMenuLiquidSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    visibilityThreshold: Float,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    onValueCommit: ((Float) -> Unit)? = null,
    onDragCancel: (() -> Unit)? = null,
    accessibilityLabel: String? = null,
    accessibilityValue: String? = null,
) {
    val accentColor = LegadoTheme.colorScheme.secondary
    val trackColor = LegadoTheme.colorScheme.surfaceContainerLow
    val thumbColor =
        Color.White.copy(alpha = 0.9f).compositeOver(LegadoTheme.colorScheme.surfaceContainerLow)
    val enabledAlpha = if (enabled) 1f else 0.38f

    // Keep callbacks fresh without recreating an in-flight drag animation.
    val currentEnabled by rememberUpdatedState(enabled)
    // BrightnessBar passes ::commitSliderValue. References from successive compositions
    // can compare equal despite different captures, so rememberUpdatedState can keep the old callback.
    var currentOnValueChange by remember {
        mutableStateOf(onValueChange, referentialEqualityPolicy())
    }
    var currentOnValueCommit by remember {
        mutableStateOf(onValueCommit, referentialEqualityPolicy())
    }
    var currentOnValueChangeFinished by remember {
        mutableStateOf(onValueChangeFinished, referentialEqualityPolicy())
    }
    var currentOnDragCancel by remember {
        mutableStateOf(onDragCancel, referentialEqualityPolicy())
    }
    currentOnValueChange = onValueChange
    currentOnValueCommit = onValueCommit
    currentOnValueChangeFinished = onValueChangeFinished
    currentOnDragCancel = onDragCancel
    val trackBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .semantics {
                accessibilityLabel?.let { contentDescription = it }
                accessibilityValue?.let { stateDescription = it }
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = value.coerceIn(valueRange),
                    range = valueRange,
                    steps = steps,
                )
                if (!enabled) {
                    disabled()
                }
                setProgress { target ->
                    if (!currentEnabled) {
                        false
                    } else {
                        val nextValue = target.coerceIn(valueRange)
                        currentOnValueChange(nextValue)
                        currentOnValueCommit?.invoke(nextValue) ?: currentOnValueChangeFinished?.invoke()
                        true
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackWidth = constraints.maxWidth
        val rangeStart = valueRange.start
        val rangeEnd = valueRange.endInclusive
        val range = rangeEnd - rangeStart
        val animationScope = rememberCoroutineScope()
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        var currentDragAnimation by remember { mutableStateOf<DampedDragAnimation?>(null) }
        var activeDrag by remember { mutableStateOf<DampedDragAnimation?>(null) }
        val dampedDragAnimation =
            remember(animationScope, trackWidth, rangeStart, rangeEnd, isLtr) {
                DampedDragAnimation(
                    animationScope = animationScope,
                    initialValue = value,
                    valueRange = valueRange,
                    visibilityThreshold = visibilityThreshold,
                    initialScale = 1f,
                    pressedScale = 1.5f,
                    onDragStarted = { activeDrag = this },
                    onDragStopped = {
                        if (currentEnabled && this === currentDragAnimation && this === activeDrag) {
                            activeDrag = null
                            currentOnValueChange(targetValue)
                            currentOnValueCommit?.invoke(targetValue) ?: currentOnValueChangeFinished?.invoke()
                        }
                    },
                    onDrag = { _, dragAmount ->
                        if (currentEnabled && this === currentDragAnimation) {
                            val delta = range * (dragAmount.x / trackWidth)
                            val nextValue = if (isLtr) {
                                (targetValue + delta).coerceIn(valueRange)
                            } else {
                                (targetValue - delta).coerceIn(valueRange)
                            }
                            updateValue(nextValue)
                            currentOnValueChange(nextValue)
                        }
                    },
                )
            }

        // A replaced thumb can receive a cancellation while its old node is detached.
        // Ignore that gesture before it can submit an old chapter's value to fresh callbacks.
        currentDragAnimation = dampedDragAnimation
        // 替换或禁用滑块时，旧手势不能提交，但宿主必须结束预览并重新跟随真实进度。
        DisposableEffect(dampedDragAnimation, enabled) {
            onDispose {
                if (activeDrag === dampedDragAnimation) {
                    activeDrag = null
                    currentOnDragCancel?.invoke()
                }
            }
        }

        LaunchedEffect(dampedDragAnimation, value) {
            if (dampedDragAnimation.targetValue != value) {
                dampedDragAnimation.updateValue(value)
            }
        }

        val progress = if (range == 0f) {
            0f
        } else {
            ((dampedDragAnimation.value - rangeStart) / range).coerceIn(0f, 1f)
        }

        Box(Modifier.layerBackdrop(trackBackdrop)) {
            Box(
                Modifier
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { ContinuousCapsule },
                        effects = {},
                        highlight = null,
                        shadow = {
                            Shadow(
                                radius = 8.dp,
                                color = Color.Black.copy(alpha = 0.12f),
                            )
                        },
                        innerShadow = null,
                        onDrawSurface = {
                            drawRect(trackColor.copy(alpha = enabledAlpha))
                        },
                    )
                    .pointerInput(enabled, dampedDragAnimation) {
                        if (!enabled) return@pointerInput
                        detectTapGestures { position ->
                            if (!currentEnabled) return@detectTapGestures
                            val delta = range * (position.x / trackWidth)
                            val targetValue =
                                (if (isLtr) rangeStart + delta else rangeEnd - delta)
                                    .coerceIn(valueRange)
                            dampedDragAnimation.animateToValue(targetValue)
                            currentOnValueChange(targetValue)
                            currentOnValueCommit?.invoke(targetValue) ?: currentOnValueChangeFinished?.invoke()
                        }
                    }
                    .height(6f.dp)
                    .fillMaxWidth(),
            )
            Box(
                Modifier
                    .clip(ContinuousCapsule)
                    .background(accentColor.copy(alpha = enabledAlpha))
                    .height(6f.dp)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val width = (constraints.maxWidth * progress).roundToInt()
                        layout(width, placeable.height) {
                            placeable.place(0, 0)
                        }
                    },
            )
        }

        // Its pointer-input modifier captures the animation instance for the gesture lifetime.
        key(dampedDragAnimation) {
            Box(
                Modifier
                    .graphicsLayer {
                        alpha = enabledAlpha
                        translationX =
                            (-size.width / 2f + trackWidth * progress)
                                .coerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f) *
                                    if (isLtr) 1f else -1f
                    }
                    .then(if (enabled) dampedDragAnimation.modifier else Modifier)
                    .drawBackdrop(
                        backdrop = rememberCombinedBackdrop(
                            backdrop,
                            rememberBackdrop(trackBackdrop) { drawBackdrop ->
                                val pressProgress = dampedDragAnimation.pressProgress
                                val scaleX = 2f / 3f + (1f / 3f) * pressProgress
                                scale(scaleX, pressProgress) {
                                    drawBackdrop()
                                }
                            },
                        ),
                        shape = { ContinuousCapsule },
                        effects = {
                            val pressProgress = dampedDragAnimation.pressProgress
                            blur(8.dp.toPx() * (1f - pressProgress))
                            lens(
                                10.dp.toPx() * pressProgress,
                                14.dp.toPx() * pressProgress,
                                chromaticAberration = true,
                            )
                        },
                        highlight = {
                            Highlight.Ambient.copy(
                                width = Highlight.Ambient.width / 1.5f,
                                blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                                alpha = dampedDragAnimation.pressProgress,
                            )
                        },
                        shadow = {
                            Shadow(
                                radius = 8.dp,
                                color = Color.Black.copy(alpha = 0.12f),
                            )
                        },
                        innerShadow = {
                            InnerShadow(
                                radius = 4.dp * dampedDragAnimation.pressProgress,
                                alpha = dampedDragAnimation.pressProgress,
                            )
                        },
                        layerBlock = {
                            scaleX = dampedDragAnimation.scaleX
                            scaleY = dampedDragAnimation.scaleY
                            val velocity = dampedDragAnimation.velocity / 10f
                            scaleX /= 1f - (velocity * 0.75f).coerceIn(-0.2f, 0.2f)
                            scaleY *= 1f - (velocity * 0.25f).coerceIn(-0.2f, 0.2f)
                        },
                        onDrawSurface = {
                            val pressProgress = dampedDragAnimation.pressProgress
                            drawRect(thumbColor.copy(alpha = 1f - pressProgress))
                        },
                    )
                    .size(40f.dp, 24f.dp),
            )
        }
    }
}

@Composable
internal fun ToolButtonItem(
    button: ToolButtonDef,
    state: ReadBookUiState,
    colors: ReadMenuColors,
    backdrop: Backdrop?,
    glassEnabled: Boolean,
    labelColor: Color,
    onIntent: (ReadBookIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val badgeCount = when (button.id) {
        "replace_badge" -> state.effectiveReplaceCount
        else -> 0
    }
    var expandedMenu by remember { mutableStateOf(false) }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box {
            ReadMenuGlassButtonSurface(
                onClick = button.onClick,
                colors = colors,
                backdrop = backdrop,
                menuConfig = state.menuConfig,
                glassEnabled = glassEnabled,
                selected = button.isActive,
                onLongClick = when {
                    button.longPressMenu != null -> ({ expandedMenu = true })
                    else -> button.onLongClick
                },
                contentDescription = button.description,
            ) { tint ->
                ToolButtonContent(
                    button = button,
                    tint = tint,
                    badgeCount = badgeCount,
                )
            }
            ReadMenuLongPressDropdown(
                menu = button.longPressMenu,
                expanded = expandedMenu,
                modifier = Modifier.matchParentSize(),
                onDismissRequest = { expandedMenu = false },
                onIntent = onIntent,
            )
        }
        if (state.menuConfig.readMenuIconShowText) {
            Spacer(Modifier.height(2.dp))
            AppText(
                text = button.description,
                style = LegadoTheme.typography.labelSmall.copy(
                    shadow = menuTextShadow
                ),
                color = labelColor,
                maxLines = 1,
                modifier = Modifier.wrapContentWidth(
                    align = Alignment.CenterHorizontally,
                    unbounded = true,
                ),
            )
        }
    }
}

@Composable
private fun ToolButtonContent(
    button: ToolButtonDef,
    tint: Color,
    badgeCount: Int,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
    ) {
        if (button.customIconPath.isNullOrBlank()) {
            AppIcon(
                imageVector = button.icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = tint,
            )
        } else {
            AsyncImage(
                model = button.customIconPath,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape),
            )
        }
        if (badgeCount > 0) {
            AppText(
                text = badgeCount.toString(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(
                        LegadoTheme.colorScheme.error,
                        RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                style = LegadoTheme.typography.labelSmall,
                color = LegadoTheme.colorScheme.onError,
            )
        }
    }
}

internal data class ToolButtonDef(
    val id: String,
    val icon: ImageVector,
    val description: String,
    val customIconPath: String?,
    val isActive: Boolean = false,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
    /** 与顶栏同一按钮保持一致的长按二级菜单。 */
    val longPressMenu: ReadMenuLongPressMenu? = null,
)

internal fun loadToolButtons(
    context: Context,
    state: ReadBookUiState,
    eyeProtectionEnabled: Boolean,
    onIntent: (ReadBookIntent) -> Unit,
): List<ToolButtonDef> {
    val customIcons = state.menuConfig.readMenuCustomIcons
    val defs = buildAllReadMenuActionDefs(
        context = context,
        state = state,
        eyeProtectionActive = eyeProtectionEnabled,
        onIntent = onIntent,
    )
    return state.menuConfig.bottomBarButtons
        .asSequence()
        .filter { it.enabled }
        .mapNotNull { defs[it.id] }
        .filter { it.applicable }
        .map { def ->
            ToolButtonDef(
                id = def.id,
                icon = def.icon,
                description = def.label,
                customIconPath = customIcons[def.id],
                isActive = def.isActive,
                onClick = def.onClick,
                onLongClick = def.onLongClick,
                longPressMenu = def.longPressMenu,
            )
        }
        .toList()
}
