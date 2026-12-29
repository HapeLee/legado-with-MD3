package io.legado.app.ui.book.read

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.Restore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kyant.backdrop.Backdrop
import dev.chrisbanes.haze.HazeState
import io.legado.app.R
import io.legado.app.constant.ReadMenuBlurMode
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.ChapterSourceOverride
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import io.legado.app.ui.widget.components.menu.AppActionMenu
import io.legado.app.ui.widget.components.menuItem.RoundDropdownMenu
import io.legado.app.ui.widget.components.menuItem.RoundDropdownMenuItem
import io.legado.app.ui.widget.components.reader.ReaderMenuEffect
import io.legado.app.ui.widget.components.reader.ReaderMenuPlacement
import io.legado.app.ui.widget.components.reader.ReaderMenuTintStyle
import io.legado.app.ui.widget.components.reader.ReaderMenuVisualState
import io.legado.app.ui.widget.components.reader.readerMenuHazeEffect
import io.legado.app.ui.widget.components.reader.readerMenuLiquidGlassAvailable
import io.legado.app.ui.widget.components.reader.readerMenuSurfaceBrush
import io.legado.app.ui.widget.components.settingItem.LocalSliderDragState
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.collections.immutable.persistentListOf
import kotlin.math.roundToInt

@Composable
internal fun MenuTitleBar(
    state: ReadBookUiState,
    colors: ReadMenuColors,
    onIntent: (ReadBookIntent) -> Unit,
    backdrop: Backdrop?,
    hazeState: HazeState?,
    titleBarMode: String,
    eyeProtectionActive: Boolean,
) {

    val topBarBorderWidth = state.menuConfig.readMenuBorderWidth
    val topBarBorderColor = readMenuBorderColor(state.menuConfig)
    val isSliderDragging = LocalSliderDragState.current?.isDragging == true
    val isEInkMode = LocalAppUiConfiguration.current.isEInkTheme
    val topBarSurfaceAlpha = resolveReadMenuSurfaceAlpha(
        configuredAlpha = state.menuConfig.readMenuBlurAlpha,
        isDragging = isSliderDragging,
        isEInkMode = isEInkMode,
    )
    val animatedTopBarAlpha by animateFloatAsState(
        targetValue = topBarSurfaceAlpha.toFloat(),
        animationSpec = tween(durationMillis = 200),
        label = "ReadMenuTopBarAlpha",
    )
    val topBarAlpha = animatedTopBarAlpha / 100f
    val useTopBarBlur = readMenuTopBarHazeEnabled(hazeState, state.menuConfig)
    val topBarVisualState = ReaderMenuVisualState(
        effect = if (useTopBarBlur) ReaderMenuEffect.Haze else ReaderMenuEffect.None,
        tintStyle = state.menuConfig.readMenuTopBarBlurStyle.toReaderMenuTintStyle(),
        styleEnabled = true,
        tintAllowed = true,
        tintFill = true,
    )
    val topBarTintColor = readMenuTintColor(state.menuConfig)
        .takeIf { topBarVisualState.useTint }
        ?: colors.background
    val titleTextColor = readMenuTextColor(state.menuConfig)
    val labelStyle = LegadoTheme.typography.labelSmallEmphasized.copy(
        shadow = menuTextShadow
    )
    val useTitleCapsule = state.menuConfig.readMenuTopBarTitleCapsule

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (useTopBarBlur && hazeState != null) {
                    Modifier.readerMenuHazeEffect(
                        state = hazeState,
                        visualState = topBarVisualState,
                        placement = ReaderMenuPlacement.Top,
                        baseColor = colors.background,
                        tintColor = readMenuTintColor(state.menuConfig),
                        blurRadius = state.menuConfig.readMenuBlurRadius,
                        surfaceAlpha = animatedTopBarAlpha.roundToInt(),
                    )
                } else {
                    Modifier.background(
                        if (topBarVisualState.isGradient) {
                            readerMenuSurfaceBrush(
                                style = ReaderMenuTintStyle.Gradient,
                                placement = ReaderMenuPlacement.Top,
                                color = topBarTintColor,
                                alpha = topBarAlpha,
                            )
                        } else {
                            readerMenuSurfaceBrush(
                                style = ReaderMenuTintStyle.Fill,
                                placement = ReaderMenuPlacement.Top,
                                color = topBarTintColor,
                                alpha = topBarAlpha,
                            )
                        }
                    )
                }
            )
            .then(
                if (topBarBorderWidth > 0 && !useTitleCapsule) {
                    Modifier.drawBehind {
                        val strokeWidth = topBarBorderWidth.dp.toPx()
                        drawLine(
                            color = Color(topBarBorderColor),
                            start = Offset(0f, size.height),
                            end = Offset(size.width, size.height),
                            strokeWidth = strokeWidth,
                        )
                    }
                } else Modifier
            )
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                )
            )
    ) {
        // Title row: left group (back + capsule/title) + right group (actions)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (useTitleCapsule) 12.dp else 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (useTitleCapsule) 8.dp else 16.dp),
        ) {
            // Left group: back + capsule/title — fills remaining space
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MenuTitleGlassButton(
                    onClick = { onIntent(ReadBookIntent.CloseReadBook()) },
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    state = state,
                    colors = colors,
                    backdrop = backdrop,
                )

                if (useTitleCapsule) {
                    // 胶囊自己就装了书名 + 章名，不再受「标题栏模式」的换行控制；
                    // 只有 mode "3"（不显示）才整体隐藏，否则默认 mode "1" 会让标题整个消失。
                    if (titleBarMode != "3") {
                        TitleCapsuleGlassLayout(
                            state = state,
                            colors = colors,
                            onIntent = onIntent,
                            backdrop = backdrop,
                            titleTextColor = titleTextColor,
                        )
                    }
                } else if (titleBarMode != "1" && titleBarMode != "3") {
                    AppText(
                        text = state.bookName,
                        modifier = Modifier
                            .weight(1f)
                            .combinedClickable(
                                onClick = { onIntent(ReadBookIntent.OpenBookInfo) },
                                onLongClick = { onIntent(ReadBookIntent.OpenBookInfoDirect) },
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        style = LegadoTheme.typography.titleMedium.copy(
                            shadow = menuTextShadow
                        ),
                        color = titleTextColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Right group: actions — 按钮由配置决定，见 ReadBookSheet.TitleBarActionConfig
            TitleBarActionButtons(
                state = state,
                colors = colors,
                onIntent = onIntent,
                backdrop = backdrop,
                eyeProtectionActive = eyeProtectionActive,
                merged = state.menuConfig.readMenuTopBarMergeButtons,
            )
        }

        // Book name on its own line (mode "1") — hidden when capsule is active
        if (titleBarMode == "1" && !useTitleCapsule) {
            AppText(
                text = state.bookName,
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { onIntent(ReadBookIntent.OpenBookInfo) },
                        onLongClick = { onIntent(ReadBookIntent.OpenBookInfoDirect) },
                    )
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                style = LegadoTheme.typography.titleMedium.copy(
                    shadow = menuTextShadow
                ),
                color = titleTextColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Chapter name + source action (modes "0" and "1") — hidden when capsule is active
        if ((titleBarMode == "0" || titleBarMode == "1") && !useTitleCapsule) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                val rowWidth = maxWidth
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppText(
                        text = state.chapterName,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (!state.isLocalBook) {
                                    Modifier.combinedClickable(
                                        onClick = { onIntent(ReadBookIntent.OpenChapterUrl) },
                                        onLongClick = {
                                            onIntent(ReadBookIntent.ToggleReadUrlInBrowser)
                                        },
                                    )
                                } else {
                                    Modifier
                                }
                            ),
                        style = labelStyle,
                        color = titleTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (!state.isLocalBook && state.bookSource != null) {
                        var sourceMenuExpanded by remember(
                            state.book?.bookUrl, state.durChapterIndex, state.chapterSource,
                        ) { mutableStateOf(false) }
                        val content = readMenuSourceContent(
                            hasChapterSource = state.chapterSource != null,
                            loginVisible = !state.bookSource.loginUrl.isNullOrBlank(),
                            payVisible = state.chapterPayable,
                        )
                        Spacer(Modifier.width(8.dp))
                        Box {
                            val chapterSource = state.chapterSource
                            if (chapterSource == null) {
                                AppText(
                                    text = state.bookSource.bookSourceName,
                                    modifier = Modifier.clickable(enabled = content.hasContent) {
                                        sourceMenuExpanded = true
                                    },
                                    style = labelStyle,
                                    color = titleTextColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                ReadMenuChapterSourceLabel(
                                    defaultSourceName = state.bookSource.bookSourceName,
                                    chapterSourceName = chapterSource.originName,
                                    labelStyle = labelStyle,
                                    rowWidth = rowWidth,
                                    expanded = sourceMenuExpanded,
                                    titleTextColor = titleTextColor,
                                    onClick = { sourceMenuExpanded = true },
                                )
                            }
                            ReadMenuSourceDropdown(
                                expanded = sourceMenuExpanded,
                                modifier = Modifier.matchParentSize(),
                                onDismissRequest = { sourceMenuExpanded = false },
                                bookSource = state.bookSource,
                                chapterSource = state.chapterSource,
                                restoring = state.restoringChapterSource,
                                payVisible = state.chapterPayable,
                                onLogin = { onIntent(ReadBookIntent.ShowLogin) },
                                onPay = { onIntent(ReadBookIntent.PayAction) },
                                onRestore = { onIntent(ReadBookIntent.RestoreChapterSource) },
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }
}

@Composable
internal fun ReadMenuSingleChapterBadge(compactStyle: TextStyle? = null) {
    val compact = compactStyle != null
    Box(
        modifier = Modifier
            .background(LegadoTheme.colorScheme.primaryContainer, RoundedCornerShape(if (compact) 4.dp else 6.dp))
            .then(
                if (compact) Modifier.padding(horizontal = 4.dp)
                else Modifier.heightIn(min = 20.dp).widthIn(min = 35.dp)
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        AppText(
            text = stringResource(R.string.reader_source_single_chapter),
            style = compactStyle ?: LegadoTheme.typography.labelSmallEmphasized.copy(
                fontSize = 11.sp, lineHeight = 14.sp,
            ),
            color = LegadoTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
        )
    }
}

@Composable
internal fun readMenuSourceDescription(defaultSourceName: String, chapterSourceName: String): String =
    stringResource(R.string.reader_source_description, chapterSourceName, defaultSourceName)

@Composable
private fun ReadMenuChapterSourceLabel(
    defaultSourceName: String,
    chapterSourceName: String,
    labelStyle: TextStyle,
    rowWidth: Dp,
    expanded: Boolean,
    titleTextColor: Color,
    onClick: () -> Unit,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val badgeStyle = labelStyle.copy(
        fontSize = labelStyle.fontSize * 0.85f,
        lineHeight = 1.4.em,
        shadow = null,
    )
    val gap = 4.dp
    val nameSize = measurer.measure(chapterSourceName, labelStyle, maxLines = 1).size
    val arrowSize = with(density) { nameSize.height.toDp().coerceAtMost(14.dp) }
    val defaultLabel = stringResource(R.string.reader_source_default_prefix)
    val badgeLabel = stringResource(R.string.reader_source_single_chapter)
    val defaultNameWidth = with(density) {
        measurer.measure(defaultSourceName, labelStyle, maxLines = 1).size.width.toDp().coerceAtMost(160.dp)
    }
    val prefixLabelWidth = with(density) { measurer.measure(defaultLabel, labelStyle).size.width.toDp() }
    val badgeWidth = with(density) {
        measurer.measure(badgeLabel, badgeStyle).size.width.toDp() + 8.dp
    }
    val prefixWidth = prefixLabelWidth + defaultNameWidth + arrowSize + gap * 3
    val layout = with(density) {
        readMenuSourceLayout(
            rowWidth = rowWidth.toPx(),
            sourceNameWidth = nameSize.width.toFloat(),
            decorationWidth = (badgeWidth + arrowSize + gap * 2).toPx(),
            prefixWidth = prefixWidth.toPx(),
        )
    }
    val description = readMenuSourceDescription(defaultSourceName, chapterSourceName)
    val openMenu = stringResource(R.string.reader_source_open_menu)
    val expansion = stringResource(if (expanded) R.string.a11y_expanded else R.string.a11y_collapsed)
    Box(Modifier.width(with(density) { layout.width.toDp() })) {
        Row(
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (layout.prefixVisible) {
                AppText(
                    defaultLabel,
                    style = labelStyle,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                AppText(
                    defaultSourceName,
                    modifier = Modifier.width(defaultNameWidth),
                    style = labelStyle,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AppIcon(
                    Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(arrowSize),
                    tint = LegadoTheme.colorScheme.primary,
                )
            }
            AppText(
                text = chapterSourceName,
                modifier = Modifier.weight(1f),
                style = labelStyle,
                color = titleTextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReadMenuSingleChapterBadge(compactStyle = badgeStyle)
            AppIcon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(arrowSize).rotate(if (expanded) 180f else 0f),
                tint = LegadoTheme.colorScheme.primary,
            )
        }
        // Only the label measures the row and popup anchor. Center the larger hit target over it.
        Box(
            Modifier.matchParentSize()
                .requiredHeightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = openMenu, onClick = onClick)
                .semantics {
                    contentDescription = description
                    stateDescription = expansion
                }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuTitleGlassButton(
    onClick: () -> Unit,
    icon: ImageVector,
    state: ReadBookUiState,
    colors: ReadMenuColors,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    customIconPath: String? = null,
    selected: Boolean = false,
) {
    ReadMenuGlassButtonSurface(
        onClick = onClick,
        colors = colors,
        backdrop = backdrop,
        menuConfig = state.menuConfig,
        glassEnabled = readMenuTopBarButtonLiquidGlassEnabled(backdrop, state.menuConfig),
        iconStyle = state.menuConfig.titleBarIconStyle,
        modifier = modifier,
        onLongClick = onLongClick,
        selected = selected,
        menuBorderEnabled = state.menuConfig.readMenuBorderWidth > 0 &&
                state.menuConfig.readMenuTopBarTitleCapsule,
        contentDescription = contentDescription,
    ) { tint ->
        if (customIconPath.isNullOrBlank()) {
            AppIcon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        } else {
            AsyncImage(
                model = customIconPath,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReadMenuGlassIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    colors: ReadMenuColors,
    backdrop: Backdrop?,
    menuConfig: ReadMenuConfig,
    glassEnabled: Boolean,
    iconStyle: Int = menuConfig.readMenuIconStyle,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    menuBorderEnabled: Boolean = false,
    contentDescription: String? = null,
) {
    ReadMenuGlassButtonSurface(
        onClick = onClick,
        colors = colors,
        backdrop = backdrop,
        menuConfig = menuConfig,
        glassEnabled = glassEnabled,
        iconStyle = iconStyle,
        modifier = modifier,
        onLongClick = onLongClick,
        selected = selected,
        menuBorderEnabled = menuBorderEnabled,
        contentDescription = contentDescription,
    ) { tint ->
        AppIcon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReadMenuGlassButtonSurface(
    onClick: () -> Unit,
    colors: ReadMenuColors,
    backdrop: Backdrop?,
    menuConfig: ReadMenuConfig,
    glassEnabled: Boolean,
    iconStyle: Int = menuConfig.readMenuIconStyle,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    menuBorderEnabled: Boolean = false,
    contentDescription: String? = null,
    content: @Composable (Color) -> Unit,
) {
    val shape = CircleShape
    val tint = when {
        selected -> LegadoTheme.colorScheme.primary
        else -> LegadoTheme.colorScheme.onSurfaceVariant
    }
    val containerColor = readMenuIconButtonContainerColor(
        selected = selected,
        iconStyle = iconStyle,
    )
    val border = when {
        selected -> BorderStroke(1.5.dp, LegadoTheme.colorScheme.secondary)
        menuBorderEnabled -> BorderStroke(
            menuConfig.readMenuBorderWidth.dp,
            Color(readMenuBorderColor(menuConfig)),
        )
        !glassEnabled && iconStyle == 2 -> BorderStroke(1.dp, tint.copy(alpha = 0.45f))
        else -> null
    }
    val outerSize = if (glassEnabled) 48.dp else 40.dp
    val innerSize = 40.dp

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(outerSize),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(innerSize)
                .then(
                    if (glassEnabled) {
                        Modifier.readMenuLiquidGlass(
                            backdrop = backdrop,
                            colors = colors,
                            shape = shape,
                            useTopBarStyle = true,
                            useLens = true,
                            blurRadius = 32.dp,
                            interactive = true,
                            menuConfig = menuConfig,
                        )
                    } else {
                        Modifier
                            .clip(shape)
                            .background(containerColor, shape)
                    }
                )
                .then(if (border != null) Modifier.border(border, shape) else Modifier)
                .combinedClickable(
                    indication = if (glassEnabled) null else LocalIndication.current,
                    interactionSource = remember { MutableInteractionSource() },
                    role = Role.Button,
                    onLongClick = onLongClick,
                    onClick = onClick,
                )
                .then(
                    if (contentDescription != null) {
                        Modifier.semantics { this.contentDescription = contentDescription }
                    } else {
                        Modifier
                    }
                ),
        ) {
            content(tint)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.TitleCapsuleGlassLayout(
    state: ReadBookUiState,
    colors: ReadMenuColors,
    onIntent: (ReadBookIntent) -> Unit,
    backdrop: Backdrop?,
    titleTextColor: Color,
) {
    val pillShape = RoundedCornerShape(50)
    val glassEnabled = readerMenuLiquidGlassAvailable(backdrop)
            && state.menuConfig.readMenuTopBarLiquidGlassButtons
    val iconStyle = state.menuConfig.titleBarIconStyle
    val border = when {
        state.menuConfig.readMenuBorderWidth > 0 -> BorderStroke(
            state.menuConfig.readMenuBorderWidth.dp,
            Color(readMenuBorderColor(state.menuConfig)),
        )

        iconStyle == 2 -> BorderStroke(
            1.dp,
            LegadoTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        )

        else -> null
    }

    Box(
        modifier = Modifier
            .weight(1f)
            .padding(start = 4.dp)
            .heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .then(
                    if (glassEnabled) {
                        Modifier.readMenuLiquidGlass(
                            backdrop = backdrop,
                            colors = colors,
                            shape = pillShape,
                            useTopBarStyle = true,
                            useLens = false,
                            blurRadius = 32.dp,
                            menuConfig = state.menuConfig,
                        )
                    } else {
                        val containerColor = when (iconStyle) {
                            1 -> LegadoTheme.colorScheme.surfaceContainerLow
                            else -> Color.Transparent
                        }
                        Modifier
                            .clip(pillShape)
                            .background(containerColor, pillShape)
                    }
                )
                .then(if (border != null) Modifier.border(border, pillShape) else Modifier),
        )
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f).combinedClickable(
                    indication = if (glassEnabled) null else LocalIndication.current,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = { onIntent(ReadBookIntent.OpenBookInfo) },
                    onLongClick = { onIntent(ReadBookIntent.OpenBookInfoDirect) },
                ),
            ) {
                AppText(
                    text = state.bookName,
                    style = LegadoTheme.typography.labelMediumEmphasized,
                    color = titleTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.chapterName.isNotBlank()) {
                    AppText(
                        text = state.chapterName,
                        modifier = Modifier.then(
                            if (!state.isLocalBook) {
                                Modifier.combinedClickable(
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() },
                                    onClick = { onIntent(ReadBookIntent.OpenChapterUrl) },
                                    onLongClick = { onIntent(ReadBookIntent.ToggleReadUrlInBrowser) },
                                )
                            } else Modifier
                        ),
                        style = LegadoTheme.typography.labelSmall,
                        color = titleTextColor.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!state.isLocalBook && state.bookSource != null) {
                var sourceMenuExpanded by remember(
                    state.book?.bookUrl, state.durChapterIndex, state.chapterSource,
                ) { mutableStateOf(false) }
                val chapterSource = state.chapterSource
                val content = readMenuSourceContent(
                    hasChapterSource = chapterSource != null,
                    loginVisible = !state.bookSource.loginUrl.isNullOrBlank(),
                    payVisible = state.chapterPayable,
                )
                val bookSourceLabel = if (chapterSource != null) {
                    readMenuSourceDescription(state.bookSource.bookSourceName, chapterSource.originName)
                } else stringResource(R.string.book_source)
                val openMenu = stringResource(R.string.reader_source_open_menu)
                val expansion = stringResource(
                    if (sourceMenuExpanded) R.string.a11y_expanded else R.string.a11y_collapsed
                )
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .clickable(
                            enabled = content.hasContent,
                            role = Role.Button,
                            onClickLabel = openMenu,
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                            onClick = { sourceMenuExpanded = true },
                        )
                        .semantics(mergeDescendants = true) {
                            contentDescription = bookSourceLabel
                            if (chapterSource != null) stateDescription = expansion
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (chapterSource != null) {
                        ReadMenuSingleChapterBadge()
                    } else Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(titleTextColor, CircleShape),
                    )
                    ReadMenuSourceDropdown(
                        expanded = sourceMenuExpanded,
                        modifier = Modifier.matchParentSize(),
                        onDismissRequest = { sourceMenuExpanded = false },
                        bookSource = state.bookSource,
                        chapterSource = state.chapterSource,
                        restoring = state.restoringChapterSource,
                        payVisible = state.chapterPayable,
                        onLogin = { onIntent(ReadBookIntent.ShowLogin) },
                        onPay = { onIntent(ReadBookIntent.PayAction) },
                        onRestore = { onIntent(ReadBookIntent.RestoreChapterSource) },
                    )
                }
            }
        }
    }
}

/** Three controlled source menus share this content and retain their original Box anchors. */
@Composable
internal fun ReadMenuSourceDropdown(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onDismissRequest: () -> Unit,
    bookSource: BookSource?,
    chapterSource: ChapterSourceOverride? = null,
    restoring: Boolean = false,
    payVisible: Boolean,
    onLogin: () -> Unit,
    onPay: () -> Unit,
    onRestore: () -> Unit,
) {
    val loginVisible = !bookSource?.loginUrl.isNullOrBlank()
    val content = readMenuSourceContent(chapterSource != null, loginVisible, payVisible)
    if (!content.hasContent) return
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val popupWidth = (windowWidth - 32.dp).coerceAtMost(280.dp)
    Box(modifier = modifier) {
        RoundDropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = Modifier.width(popupWidth),
            verticalSpacing = 0.dp,
        ) { dismiss ->
            if (content.summaryVisible && chapterSource != null) {
                ReadMenuSourceSummary(
                    label = stringResource(R.string.reader_source_whole_book_default),
                    name = bookSource?.bookSourceName.orEmpty(),
                    current = false,
                )
                ReadMenuSourceSummary(
                    label = stringResource(R.string.reader_source_this_chapter),
                    name = chapterSource.originName,
                    current = true,
                )
                RoundDropdownMenuItem(
                    text = stringResource(if (restoring) R.string.reader_source_restoring else R.string.reader_source_restore),
                    modifier = Modifier.heightIn(min = 48.dp),
                    color = LegadoTheme.colorScheme.primary,
                    enabled = !restoring,
                    leadingIcon = { AppIcon(Icons.Default.Restore, null, Modifier.size(20.dp)) },
                    onClick = { dismiss(); onRestore() },
                )
            }
            if (!bookSource?.loginUrl.isNullOrBlank()) {
                RoundDropdownMenuItem(
                    text = stringResource(R.string.login),
                    modifier = Modifier.heightIn(min = 48.dp),
                    leadingIcon = { AppIcon(Icons.AutoMirrored.Filled.Login, null, Modifier.size(20.dp)) },
                    onClick = { dismiss(); onLogin() },
                )
            }
            if (payVisible) {
                RoundDropdownMenuItem(
                    text = stringResource(R.string.chapter_pay),
                    modifier = Modifier.heightIn(min = 48.dp),
                    leadingIcon = { AppIcon(Icons.Default.Payment, null, Modifier.size(20.dp)) },
                    onClick = { dismiss(); onPay() },
                )
            }
        }
    }
}

@Composable
private fun ReadMenuSourceSummary(label: String, name: String, current: Boolean) {
    val color = if (current) LegadoTheme.colorScheme.primary else LegadoTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { selected = current },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppText(
            text = label,
            modifier = Modifier.widthIn(min = 56.dp, max = 88.dp),
            style = LegadoTheme.typography.labelMedium,
            color = if (current) color else LegadoTheme.colorScheme.onSurfaceVariant,
        )
        AppText(
            text = name,
            modifier = Modifier.weight(1f),
            style = LegadoTheme.typography.labelLargeEmphasized,
            color = color,
        )
        if (current) AppIcon(Icons.Default.Check, null, Modifier.size(18.dp), tint = color)
        else Spacer(Modifier.width(18.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MergedGlassIconButton(
    icon: ImageVector,
    tint: Color,
    contentDescription: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    customIconPath: String? = null,
) {
    val iconTint = if (selected) LegadoTheme.colorScheme.primary else tint
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        role = Role.Button,
                        onClick = onClick,
                    )
                }
            )
            .semantics { contentDescription?.let { this.contentDescription = it } },
    ) {
        if (customIconPath.isNullOrBlank()) {
            AppIcon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        } else {
            AsyncImage(
                model = customIconPath,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape),
            )
        }
    }
}

@Composable
private fun MergedGlassDivider(tint: Color) {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(20.dp)
            .background(tint.copy(alpha = 0.15f))
            .clearAndSetSemantics { }
    )
}

private const val ReadMenuLongPressGroup = "read_menu_long_press"
private const val ReadMenuLongPressChangeBook = "read_menu_long_press_change_book"
private const val ReadMenuLongPressChangeChapter = "read_menu_long_press_change_chapter"
private const val ReadMenuLongPressRefreshDur = "read_menu_long_press_refresh_dur"
private const val ReadMenuLongPressRefreshAfter = "read_menu_long_press_refresh_after"

/**
 * 「刷新章节」「换源」这类按钮的长按二级菜单。
 * 顶栏、底栏、浮动图标三处共用，保证同一个按钮在哪个位置长按行为都一致。
 *
 * 受控弹层：三处调用点各自传 `Modifier.matchParentSize()` 把按钮所在 `Box` 当锚点；
 * `menu == null` 时连弹层都不组合（旧实现在这种情况下会开出一个空菜单）。
 */
@Composable
internal fun ReadMenuLongPressDropdown(
    menu: ReadMenuLongPressMenu?,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onDismissRequest: () -> Unit,
    onIntent: (ReadBookIntent) -> Unit,
) {
    if (menu == null) return
    val changeBookLabel = stringResource(R.string.change_origin)
    val changeChapterLabel = stringResource(R.string.chapter_change_source)
    val refreshDurLabel = stringResource(R.string.menu_refresh_dur)
    val refreshAfterLabel = stringResource(R.string.menu_refresh_after)
    val actions = when (menu) {
        ReadMenuLongPressMenu.ChangeSource -> persistentListOf(
            AppAction(id = ReadMenuLongPressChangeBook, label = changeBookLabel),
            AppAction(id = ReadMenuLongPressChangeChapter, label = changeChapterLabel),
        )

        ReadMenuLongPressMenu.Refresh -> persistentListOf(
            AppAction(id = ReadMenuLongPressRefreshDur, label = refreshDurLabel),
            AppAction(id = ReadMenuLongPressRefreshAfter, label = refreshAfterLabel),
        )
    }
    AppActionMenu(
        groups = persistentListOf(
            AppActionGroup(id = ReadMenuLongPressGroup, actions = actions),
        ),
        onAction = { id ->
            when (id) {
                ReadMenuLongPressChangeBook -> onIntent(ReadBookIntent.MenuBookChangeSource)
                ReadMenuLongPressChangeChapter -> onIntent(ReadBookIntent.MenuChapterChangeSource)
                ReadMenuLongPressRefreshDur -> onIntent(ReadBookIntent.MenuRefreshDur)
                ReadMenuLongPressRefreshAfter -> onIntent(ReadBookIntent.MenuRefreshAfter)
            }
        },
        modifier = modifier,
        embeddedExpanded = expanded,
        onDismissRequest = onDismissRequest,
        trigger = {},
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuTitleBarMergedGlassButton(
    state: ReadBookUiState,
    colors: ReadMenuColors,
    backdrop: Backdrop?,
    glassEnabled: Boolean,
    actions: List<ReadMenuActionDef>,
    itemContent: @Composable (ReadMenuActionDef) -> Unit,
) {
    val pillShape = RoundedCornerShape(50)
    val tint = LegadoTheme.colorScheme.onSurfaceVariant
    val iconStyle = state.menuConfig.titleBarIconStyle

    Box {
        Row(
            modifier = Modifier
                .height(40.dp)
                .then(
                    if (glassEnabled) {
                        Modifier.readMenuLiquidGlass(
                            backdrop = backdrop,
                            colors = colors,
                            shape = pillShape,
                            useTopBarStyle = true,
                            useLens = true,
                            blurRadius = 32.dp,
                            interactive = true,
                            menuConfig = state.menuConfig,
                        )
                    } else {
                        val containerColor = when (iconStyle) {
                            1 -> LegadoTheme.colorScheme.surfaceContainerLow
                            else -> Color.Transparent
                        }
                        Modifier.background(containerColor, pillShape)
                    }
                )
                .then(
                    when {
                        state.menuConfig.readMenuBorderWidth > 0 &&
                                state.menuConfig.readMenuTopBarTitleCapsule ->
                            Modifier.border(
                                BorderStroke(
                                    state.menuConfig.readMenuBorderWidth.dp,
                                    Color(readMenuBorderColor(state.menuConfig)),
                                ),
                                pillShape,
                            )

                        !glassEnabled && iconStyle == 2 ->
                            Modifier.border(
                                BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
                                pillShape,
                            )

                        else -> Modifier
                    }
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions.forEachIndexed { index, def ->
                if (index > 0) {
                    MergedGlassDivider(tint)
                }
                itemContent(def)
            }
        }
    }
}

/**
 * 顶栏右侧动作区。按钮来自 [loadTitleBarActions]：顶栏专属按钮 + 浮动图标/底栏的共享图标池，
 * 顺序与开关由「顶栏按钮」配置页决定，最多 [MAX_TITLE_BAR_ACTIONS] 个。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.TitleBarActionButtons(
    state: ReadBookUiState,
    colors: ReadMenuColors,
    onIntent: (ReadBookIntent) -> Unit,
    backdrop: Backdrop?,
    eyeProtectionActive: Boolean,
    merged: Boolean,
) {
    val context = LocalContext.current
    val customIcons = state.menuConfig.titleBarCustomIcons
    val actions = remember(
        context,
        state.menuConfig.titleBarActions,
        state.menuConfig.titleBarCompact,
        state.isLocalBook,
        state.isLocalTxt,
        state.bookSource,
        state.isReadAloudRunning,
        state.isAutoPage,
        state.translationMode,
        state.useMultiSpeaker,
        state.multiRoleCast,
        eyeProtectionActive,
    ) {
        loadTitleBarActions(
            context = context,
            state = state,
            eyeProtectionActive = eyeProtectionActive,
            onIntent = onIntent,
        )
    }
    var expandedMenuId by remember { mutableStateOf<String?>(null) }

    val itemContent: @Composable (ReadMenuActionDef) -> Unit = { def ->
        val longPressMenu = def.longPressMenu
        val onLongClick = when {
            longPressMenu != null -> ({ expandedMenuId = def.id })
            def.onLongClick != null -> def.onLongClick
            else -> null
        }
        Box {
            if (merged) {
                MergedGlassIconButton(
                    icon = def.icon,
                    tint = LegadoTheme.colorScheme.onSurfaceVariant,
                    contentDescription = def.label,
                    onClick = def.onClick,
                    onLongClick = onLongClick,
                    selected = def.isActive,
                    customIconPath = customIcons[def.id],
                )
            } else {
                MenuTitleGlassButton(
                    onClick = def.onClick,
                    icon = def.icon,
                    state = state,
                    colors = colors,
                    backdrop = backdrop,
                    onLongClick = onLongClick,
                    contentDescription = def.label,
                    customIconPath = customIcons[def.id],
                    selected = def.isActive,
                )
            }
            ReadMenuLongPressDropdown(
                menu = longPressMenu,
                expanded = expandedMenuId == def.id,
                modifier = Modifier.matchParentSize(),
                onDismissRequest = { expandedMenuId = null },
                onIntent = onIntent,
            )
        }
    }

    if (merged) {
        MenuTitleBarMergedGlassButton(
            state = state,
            colors = colors,
            backdrop = backdrop,
            glassEnabled = readMenuTopBarButtonLiquidGlassEnabled(backdrop, state.menuConfig),
            actions = actions,
            itemContent = itemContent,
        )
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(
                if (state.menuConfig.readMenuTopBarTitleCapsule) 2.dp else 6.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions.forEach { def -> itemContent(def) }
        }
    }
}

private fun readMenuTopBarButtonLiquidGlassEnabled(
    backdrop: Backdrop?,
    menuConfig: ReadMenuConfig,
): Boolean {
    return menuConfig.readMenuTopBarLiquidGlassButtons &&
            readerMenuLiquidGlassAvailable(backdrop)
}

private fun readMenuTopBarHazeEnabled(
    hazeState: HazeState?,
    menuConfig: ReadMenuConfig,
): Boolean {
    return hazeState != null && menuConfig.readMenuTopBarBlurMode == ReadMenuBlurMode.Haze
}

@Composable
private fun readMenuIconButtonContainerColor(selected: Boolean, iconStyle: Int): Color {
    return when {
        selected -> LegadoTheme.colorScheme.secondaryContainer
        iconStyle == 1 -> LegadoTheme.colorScheme.surfaceContainerLow
        else -> Color.Transparent
    }
}
