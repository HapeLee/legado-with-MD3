package io.legado.app.ui.widget.components.mochi

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import kotlinx.collections.immutable.ImmutableList
import ui.feice.mochi.basic.MochiTabBar
import ui.feice.mochi.basic.MochiTabBarDefaults
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.theme.MochiGlassDefaults

@Composable
internal fun AppMochiNavigationBar(
    items: ImmutableList<MochiTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    alwaysShowLabel: Boolean = true,
    floating: Boolean = false,
    glass: Boolean = false,
) {
    val uiConfig = LocalAppUiConfiguration.current
    val isEInkTheme = uiConfig.appShell.eInkGlobalMode || uiConfig.theme.appTheme == "4"
    val outlineColor = LegadoTheme.colorScheme.outline
    val eInkColors = if (isEInkTheme) {
        MochiTabBarDefaults.colors(
            container = LegadoTheme.colorScheme.surface,
            indicator = LegadoTheme.colorScheme.onSurface,
            selectedContent = LegadoTheme.colorScheme.surface,
            content = LegadoTheme.colorScheme.onSurfaceVariant,
            shadow = Color.Transparent,
        )
    } else {
        MochiTabBarDefaults.colors()
    }
    val eInkModifier = when {
        !isEInkTheme -> Modifier
        floating -> Modifier.border(1.5.dp, outlineColor, CircleShape)
        else -> Modifier.drawBehind {
            val strokePx = 1.dp.toPx()
            drawLine(
                color = outlineColor,
                start = Offset(0f, strokePx / 2f),
                end = Offset(size.width, strokePx / 2f),
                strokeWidth = strokePx,
            )
        }
    }
    MochiTabBar(
        items = items,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        onReselect = onSelect,
        modifier = modifier
            .then(eInkModifier)
            .onKeyEvent { event ->
                val target = when (event.key) {
                    Key.DirectionLeft -> (selectedIndex - 1).coerceAtLeast(0)
                    Key.DirectionRight -> (selectedIndex + 1).coerceAtMost(items.lastIndex)
                    Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter -> selectedIndex
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyUp && target in items.indices) onSelect(target)
                true
            }
            .focusable(),
        colors = eInkColors,
        behavior = MochiTabBarDefaults.behavior(
            itemWidth = if (floating) 76.dp else 92.dp,
            showLabels = showLabel,
            selectedLabelOnly = showLabel && !alwaysShowLabel,
        ),
        windowInsets = if (floating) WindowInsets(0) else MochiTabBarDefaults.windowInsets,
        material = if (glass && !isEInkTheme) MochiGlassDefaults.Regular else null,
    )
}
