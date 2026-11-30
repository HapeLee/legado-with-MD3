package io.legado.app.ui.widget.components.button.series

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.text.AppText

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val SeriesIconSize: Dp
    get() = IconButtonDefaults.mediumIconSize
internal val MediumSeriesIconButtonSize = DpSize(40.dp, 40.dp)
internal val MediumSeriesIconSize = SeriesIconSize
internal val TopBarSeriesIconButtonSize = DpSize(36.dp, 36.dp)
internal val TopBarSeriesIconSize = 20.dp
internal val SmallButtonShape = RoundedCornerShape(50)

internal enum class SeriesIconButtonStyle {
    Plain,
    Tonal,
    Outlined
}

/**
 * 系列按钮的公共外壳。
 *
 * [onClick] 为 `null` 时只画容器与内容，不安装点击节点、涟漪和 `Role.Button` 语义：
 * 用于 `AppChoiceDropdown` 一类「入口自己包唯一可点节点」的 trigger 槽，
 * 避免内外两层可点节点（重复播报、锚点触点被吞）。这类调用方必须把锚点
 * modifier 透传给内容根节点。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SeriesButton(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    size: DpSize? = null,
    enforceMinimumInteractiveSize: Boolean = true,
    clipToShape: Boolean = true,
    indication: Indication? = LocalIndication.current,
    shape: Shape = IconButtonDefaults.extraSmallRoundShape,
    style: SeriesIconButtonStyle = SeriesIconButtonStyle.Plain,
    contentColor: Color = LegadoTheme.colorScheme.onSurfaceVariant,
    containerColor: Color? = null,
    selectedContainerColor: Color = LegadoTheme.colorScheme.primaryContainer,
    selectedContentColor: Color = LegadoTheme.colorScheme.onPrimaryContainer,
    selectedBorderColor: Color? = null,
    onLongClickLabel: String? = null,
    content: @Composable (Color) -> Unit
) {
    var lastEnabled by remember { mutableStateOf(enabled) }
    var lastSelected by remember { mutableStateOf(selected) }
    val isStateChanged = enabled != lastEnabled || selected != lastSelected

    SideEffect {
        lastEnabled = enabled
        lastSelected = selected
    }

    val animSpec = if (isStateChanged) tween<Color>(150) else snap()

    val containerColor by animateColorAsState(
        targetValue = when {
            !enabled -> disabledContainerColor(style)
            selected -> selectedContainerColor
            else -> containerColor ?: containerColor(style)
        },
        animationSpec = animSpec,
        label = "SeriesIconContainerColor"
    )
    val resolvedContentColor by animateColorAsState(
        targetValue = when {
            !enabled -> disabledContentColor(contentColor)
            selected -> selectedContentColor
            else -> contentColor
        },
        animationSpec = animSpec,
        label = "SeriesIconContentColor"
    )
    // 描边只由 style 决定，选中态仅覆盖颜色，因此 Tonal 不会凭空多出描边
    val border = if (enabled && selected && selectedBorderColor != null) {
        borderStroke(style, enabled)?.copy(brush = SolidColor(selectedBorderColor))
    } else {
        borderStroke(style, enabled)
    }
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .then(if (enforceMinimumInteractiveSize) Modifier.minimumInteractiveComponentSize() else Modifier)
            .then(modifier)
            .then(if (size != null) Modifier.size(size) else Modifier)
            .then(if (clipToShape) Modifier.clip(shape) else Modifier)
            .background(containerColor, shape)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = indication,
                        enabled = enabled,
                        role = Role.Button,
                        onLongClickLabel = onLongClickLabel,
                        onLongClick = onLongClick,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
            .semantics {
                if (selected) {
                    this.selected = true
                }
            },
        contentAlignment = Alignment.Center
    ) {
        content(resolvedContentColor)
    }
}

@Composable
internal fun SeriesIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    size: DpSize,
    iconSize: Dp,
    style: SeriesIconButtonStyle = SeriesIconButtonStyle.Plain,
    contentColor: Color = LegadoTheme.colorScheme.onSurfaceVariant,
    containerColor: Color? = null,
    selectedContainerColor: Color = LegadoTheme.colorScheme.primaryContainer,
    selectedContentColor: Color = LegadoTheme.colorScheme.onPrimaryContainer,
) {
    require(!contentDescription.isNullOrBlank()) {
        "Icon-only buttons must provide a contentDescription"
    }
    SeriesButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        selected = selected,
        onLongClick = onLongClick,
        size = size,
        style = style,
        contentColor = contentColor,
        containerColor = containerColor,
        selectedContainerColor = selectedContainerColor,
        selectedContentColor = selectedContentColor
    ) { resolvedContentColor ->
        AppIcon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = resolvedContentColor,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
internal fun SeriesButtonContent(
    icon: ImageVector?,
    text: String?,
    contentDescription: String?,
    iconSize: Dp,
    textStyle: TextStyle,
    contentColor: Color,
    padding: PaddingValues,
    spacing: Dp
) {
    val hasText = text != null
    require(hasText || !contentDescription.isNullOrBlank()) {
        "Icon-only buttons must provide a contentDescription"
    }
    Row(
        modifier = Modifier.padding(if (hasText) padding else PaddingValues(0.dp)),
        horizontalArrangement = Arrangement.spacedBy(
            if (hasText) spacing else 0.dp,
            Alignment.CenterHorizontally
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            AppIcon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(iconSize)
            )
        }
        if (text != null) {
            AppText(
                text = text,
                style = textStyle,
                color = contentColor
            )
        }
    }
}

@Composable
internal fun SeriesAnimatedButtonContent(
    icon: ImageVector,
    text: String?,
    contentDescription: String?,
    showText: Boolean,
    iconSize: Dp,
    textStyle: TextStyle,
    contentColor: Color,
    padding: PaddingValues,
    spacing: Dp
) {
    val hasText = text != null
    val label = contentDescription?.takeIf { it.isNotBlank() } ?: text
    Row(
        // The visual label only appears briefly after a click. Keep one stable accessible
        // name while suppressing duplicate icon/text announcements during the animation.
        modifier = Modifier
            .padding(if (hasText) padding else PaddingValues(0.dp))
            .clearAndSetSemantics {
                label?.let { this.contentDescription = it }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize)
        )
        AnimatedVisibility(visible = showText && text != null) {
            if (text != null) {
                AppText(
                    text = text,
                    style = textStyle,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    // 间距并入动画内容，随文字一起伸缩；Row 级 spacedBy 间距不参与
                    // 动画，会在文字移除瞬间突变造成顿挫
                    modifier = Modifier.padding(start = spacing)
                )
            }
        }
    }
}

internal fun squareSize(size: Dp) = DpSize(size, size)

@Composable
private fun containerColor(style: SeriesIconButtonStyle): Color {
    return when (style) {
        SeriesIconButtonStyle.Plain -> Color.Transparent
        SeriesIconButtonStyle.Tonal -> LegadoTheme.colorScheme.surfaceContainerLow
        SeriesIconButtonStyle.Outlined -> LegadoTheme.colorScheme.surface.copy(alpha = 0f)
    }
}

@Composable
private fun disabledContainerColor(style: SeriesIconButtonStyle): Color {
    val config = LocalAppUiConfiguration.current
    val isEInkTheme = config.appShell.eInkGlobalMode || config.theme.appTheme == "4"
    return when (style) {
        SeriesIconButtonStyle.Plain -> Color.Transparent
        SeriesIconButtonStyle.Outlined -> LegadoTheme.colorScheme.surface.copy(alpha = 0f)
        SeriesIconButtonStyle.Tonal -> if (isEInkTheme) {
            LegadoTheme.colorScheme.onSurface.copy(alpha = 0.08f)
        } else {
            LegadoTheme.colorScheme.outlineVariant
        }
    }
}

private fun disabledContentColor(contentColor: Color): Color {
    return contentColor.copy(alpha = 0.38f)
}

@Composable
private fun borderStroke(style: SeriesIconButtonStyle, enabled: Boolean): BorderStroke? {
    val config = LocalAppUiConfiguration.current
    val isEInkTheme = config.appShell.eInkGlobalMode || config.theme.appTheme == "4"
    return when (style) {
        SeriesIconButtonStyle.Outlined -> if (enabled) {
            BorderStroke(1.dp, LegadoTheme.colorScheme.outlineVariant)
        } else {
            val alpha = if (isEInkTheme) 0.38f else 0.2f
            BorderStroke(1.dp, LegadoTheme.colorScheme.outlineVariant.copy(alpha = alpha))
        }

        SeriesIconButtonStyle.Plain,
        SeriesIconButtonStyle.Tonal -> null
    }
}
